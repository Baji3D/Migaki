package com.migaki.brush;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * "Condor", the language of the Series 7100: handshake, packets, acknowledgements, requests.
 * Worked out by the philips_sonicare_ble project (MIT, see NOTICE). Knows nothing of Android,
 * so that it can be tested on a computer. Everything runs on one thread.
 */
final class Condor {
    /** Characteristics, by the last digit of e50b000X-af04-4564-92ad-fef019489de6. */
    static final int RX = 1, RX_ACK = 2, TX = 3, TX_ACK = 4, SERVER = 6, CLIENT = 7;

    static final int INIT = 1, PUT = 3, GET = 4, SUBSCRIBE = 5, REPLY = 7, CHANGE = 8, CHANGE_OK = 9;
    static final int LOST = -1;

    interface Wire {
        /** Turn notifications on. Answered by {@link Condor#listening}. */
        void listen(int channel);
        /** Send one packet. An urgent one goes ahead of all that wait. */
        void write(int channel, byte[] data, boolean urgent);
        Object after(long ms, Runnable run);
        void cancel(Object timer);
        void log(String line);
    }

    interface Reply { void on(int status, JSONObject body); }

    interface Events {
        void open();
        void broken(String why);
        void change(String port, JSONObject props);
        void bytes(String port, byte[] data);
    }

    private static final class Ask {
        final byte[] frame; final Reply reply; final String name;
        Ask(byte[] frame, String name, Reply reply) { this.frame = frame; this.name = name; this.reply = reply; }
    }

    private final Wire wire;
    private final Events events;
    private final ArrayDeque<Ask> asks = new ArrayDeque<Ask>();
    private Ask waiting;
    private Object timer;
    private int step, seq = 1, packet = 20;
    private boolean open, closed;
    private byte[] lastIn;
    private long lastInAt;
    private final ByteArrayOutputStream in = new ByteArrayOutputStream();

    Condor(Wire wire, Events events) { this.wire = wire; this.events = events; }

    boolean isOpen() { return open && !closed; }

    // ---- Handshake. The order matters: the brush hangs up if TX is listened to too early.

    void start() {
        step = 1;
        arm("the brush did not say hello");
        wire.listen(SERVER);
    }

    void listening(int channel) {
        if (closed) return;
        if (step == 1 && channel == SERVER) { step = 2; wire.write(CLIENT, new byte[] {3, 4}, false); }
        else if (step == 3 && channel == TX) wire.listen(RX_ACK);
        else if (step == 3 && channel == RX_ACK) { step = 4; wire.write(CLIENT, new byte[] {-1, -1, -1, -1}, false); }
    }

    void received(int channel, byte[] d, long now) {
        if (closed || d == null || d.length == 0) return;
        if (channel == SERVER) {
            if (step == 2 && d.length == 1) {
                if (d[0] != 4) { fail("this brush speaks version " + d[0] + ", only 4 is known"); return; }
                step = 3;
                wire.listen(TX);
            } else if (step == 4 && d.length == 6) {
                packet = Math.max(4, Math.min(20, (d[0] & 255) | (d[1] & 255) << 8));
                step = 5;
                wire.write(RX, new byte[] {0x40}, false);
            }
        } else if (channel == RX_ACK) {
            if (step == 5) {
                step = 6;
                disarm();
                ask(INIT, new byte[0], "init", new Reply() {
                    @Override public void on(int status, JSONObject body) {
                        if (status == LOST) return;
                        open = true;
                        events.open();
                    }
                });
            }
        } else if (channel == TX) packetIn(d, now);
    }

    void close() {
        closed = true;
        open = false;
        disarm();
        asks.clear();
        waiting = null;
    }

    private void fail(String why) {
        if (closed) return;
        close();
        events.broken(why);
    }

    // ---- Packets in

    private void packetIn(byte[] d, long now) {
        // The phone may hand over the same packet twice. A late copy is the brush asking for its answer again.
        boolean copy = lastIn != null && Arrays.equals(lastIn, d);
        if (copy && now - lastInAt < 100) { lastInAt = now; return; }
        lastIn = d;
        lastInAt = now;
        wire.write(TX_ACK, new byte[] {(byte) (d[0] & 0x3F)}, true);
        if (copy) return;
        in.write(d, 1, d.length - 1);
        byte[] b = in.toByteArray();
        int at = 0;
        while (b.length - at >= 5) {
            if (b[at] != (byte) 0xFE || b[at + 1] != (byte) 0xFF) { wire.log("! lost the thread, " + (b.length - at) + " bytes dropped"); at = b.length; break; }
            int n = (b[at + 3] & 255) << 8 | (b[at + 4] & 255);
            if (b.length - at < 5 + n) break;
            byte[] body = Arrays.copyOfRange(b, at + 5, at + 5 + n);
            int type = b[at + 2];
            at += 5 + n;
            frameIn(type, body);
            if (closed) return;
        }
        in.reset();
        if (at < b.length) in.write(b, at, b.length - at);
    }

    private void frameIn(int type, byte[] body) {
        if (type == CHANGE) {
            send(frame(CHANGE_OK, new byte[] {0, 0}));
            int nul = 0;
            while (nul < body.length && body[nul] != 0) nul++;
            if (nul >= body.length) return;
            String head = new String(body, 0, nul, StandardCharsets.US_ASCII);
            String port = head.substring(head.indexOf('/') + 1);
            if (port.endsWith(".b")) { events.bytes(port, Arrays.copyOfRange(body, nul + 1, body.length)); return; }
            JSONObject props = json(body, nul + 1);
            if (props != null) { wire.log("< " + port + " " + props); events.change(port, props); }
            return;
        }
        Ask a = waiting;
        if (a == null) return;
        waiting = null;
        disarm();
        int status = body.length == 0 ? 255 : body[0] & 255;
        JSONObject props = body.length < 2 ? null : json(body, 1);
        wire.log("= " + a.name + " " + (status == 0 || a.name.equals("init") ? "" : "status " + status + " ") + (props == null ? "" : props));
        a.reply.on(status, props == null ? new JSONObject() : props);
        next();
    }

    private static JSONObject json(byte[] b, int from) {
        int to = b.length;
        while (to > from && b[to - 1] == 0) to--;
        try {
            Object o = new JSONTokener(new String(b, from, to - from, StandardCharsets.UTF_8)).nextValue();
            if (o instanceof JSONObject) return (JSONObject) o;
            if (o instanceof JSONArray) return new JSONObject().put("list", o);
        } catch (Exception ignored) { }
        return null;
    }

    // ---- Requests out, one at a time

    void get(String port, Reply r) { ask(GET, address(port, ""), "get " + port, r); }
    void put(String port, JSONObject props, Reply r) { ask(PUT, address(port, props.toString()), "put " + port + " " + props, r); }
    void subscribe(String port, Reply r) { ask(SUBSCRIBE, address(port, "{\"timeout\":31536000}"), "subscribe " + port, r); }

    private static byte[] address(String port, String body) {
        String product = port.equals("firmware") ? "0" : "1";
        return (product + "\0" + port + "\0" + body).getBytes(StandardCharsets.UTF_8);
    }

    private void ask(int type, byte[] body, String name, Reply r) {
        if (closed) return;
        asks.add(new Ask(frame(type, body), name, r));
        next();
    }

    private void next() {
        if (closed || waiting != null || asks.isEmpty()) return;
        waiting = asks.poll();
        send(waiting.frame);
        final Ask mine = waiting;
        timer = wire.after(5000, new Runnable() {
            @Override public void run() {
                if (closed || waiting != mine) return;
                waiting = null;
                timer = null;
                wire.log("! no answer to " + mine.name);
                if (!open) { fail("the brush did not answer"); return; }
                mine.reply.on(LOST, new JSONObject());
                next();
            }
        });
    }

    static byte[] frame(int type, byte[] body) {
        byte[] f = new byte[5 + body.length];
        f[0] = (byte) 0xFE; f[1] = (byte) 0xFF; f[2] = (byte) type;
        f[3] = (byte) (body.length >> 8); f[4] = (byte) body.length;
        System.arraycopy(body, 0, f, 5, body.length);
        return f;
    }

    /** Cut into packets, each led by its number. Queued whole, so two messages never mix. */
    private void send(byte[] f) {
        for (int at = 0; at < f.length; at += packet - 1) {
            int n = Math.min(packet - 1, f.length - at);
            byte[] p = new byte[n + 1];
            p[0] = (byte) seq;
            seq = (seq + 1) & 0x3F;
            System.arraycopy(f, at, p, 1, n);
            wire.write(RX, p, false);
        }
    }

    private void arm(final String why) {
        disarm();
        timer = wire.after(12000, new Runnable() { @Override public void run() { timer = null; fail(why); } });
    }
    private void disarm() { if (timer != null) wire.cancel(timer); timer = null; }
}

package com.migaki.brush;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** A make-believe HX742X on the other end of the wire: strict about order, numbering and acknowledgements. */
public class LinkTest {
    static long now = 1_796_900_000_000L;
    static PriorityQueue<Object[]> timers = new PriorityQueue<>((a, b) -> { int c = Long.compare((long) a[0], (long) b[0]); return c != 0 ? c : Long.compare((long) a[1], (long) b[1]); });
    static long n = 0;
    static Object at(long ms, Runnable r) { Object[] t = {now + ms, n++, r}; timers.add(t); return t; }
    static void runTo(long t) { while (!timers.isEmpty() && (long) timers.peek()[0] <= t) { Object[] x = timers.poll(); now = (long) x[0]; ((Runnable) x[2]).run(); } now = t; }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); System.out.println("ok   " + what); }

    static class Brush implements Condor.Wire {
        Live app; Set<Integer> heard = new HashSet<>(); int phase, expect = 1, out = 0, unacked; boolean version, doubles;
        ByteArrayOutputStream in = new ByteArrayOutputStream(); Set<String> subs = new HashSet<>(); JSONObject ports, stored; int id, type; boolean sensors, mute; int puts;
        List<String> violations = new ArrayList<>(), log = new ArrayList<>();
        public void listen(int ch) { if (ch == 3 && !version) violations.add("TX before version"); at(5, () -> { heard.add(ch); app.condor.listening(ch); }); }
        public Object after(long ms, Runnable r) { return at(ms, r); }
        public void cancel(Object t) { timers.remove(t); }
        public void log(String s) { log.add(s); }
        void push(int ch, byte... d) { at(4, () -> { app.condor.received(ch, d, now); if (doubles) app.condor.received(ch, d, now); }); }
        public void write(int ch, byte[] d, boolean urgent) {
            if (d.length > 20) violations.add("packet of " + d.length);
            if (ch == 7 && d.length == 2) { version = true; push(6, (byte) 4); }
            else if (ch == 7) { if (!heard.contains(2) || !heard.contains(3)) violations.add("config before listening"); push(6, (byte) 200, (byte) 0, (byte) 8, (byte) 0, (byte) 8, (byte) 0); }
            else if (ch == 4) { unacked--; }
            else if (ch == 1) {
                if (d[0] == 0x40) { push(2, (byte) 0); return; }
                if ((d[0] & 63) != expect) violations.add("number " + d[0] + " not " + expect);
                expect = (expect + 1) & 63;
                push(2, d[0]);
                in.write(d, 1, d.length - 1);
                byte[] b = in.toByteArray();
                if (b[0] != (byte) 0xFE) violations.add("mixed frames");
                if (b.length < 5) return;
                int len = (b[3] & 255) << 8 | b[4] & 255;
                if (b.length < 5 + len) return;
                if (b.length > 5 + len) violations.add("overrun");
                in.reset(); if (!mute) asked(b[2], Arrays.copyOfRange(b, 5, 5 + len));
            }
        }
        void send(int type, byte[] body) {
            byte[] f = Condor.frame(type, body);
            for (int i = 0; i < f.length; i += 19) { byte[] p = new byte[Math.min(19, f.length - i) + 1]; p[0] = (byte) (out++ & 63); System.arraycopy(f, i, p, 1, p.length - 1); unacked++; push(3, p); }
        }
        void reply(int st, Object o) { byte[] j = (o == null ? "" : o.toString()).getBytes(StandardCharsets.UTF_8); byte[] b = new byte[j.length + 2]; b[0] = (byte) st; System.arraycopy(j, 0, b, 1, j.length); send(7, b); }
        void change(String port, JSONObject p) { if (subs.contains(port)) send(8, ("1/" + port + "\0" + p + "\0").getBytes(StandardCharsets.UTF_8)); }
        void raw(String port, byte[] d) { if (!subs.contains(port)) return; byte[] h = ("1/" + port + "\0").getBytes(); byte[] b = Arrays.copyOf(h, h.length + d.length); System.arraycopy(d, 0, b, h.length, d.length); send(8, b); }
        void asked(int t, byte[] body) {
            if (t == 1) { send(2, new byte[0]); return; }
            if (t == 9) return;
            String[] a = new String(body, StandardCharsets.UTF_8).split("\0", 3); String port = a[1];
            if (t == 5) { subs.add(port); reply(0, ports.opt(port) instanceof JSONObject ? ports.get(port) : null); return; }
            if (t == 4) { reply(0, port.equals("firmware") ? new JSONObject("{\"name\":\"HX742X\",\"version\":\"1.8.20\"}") : ports.get(port)); return; }
            JSONObject p = new JSONObject(a[2]);
            if (port.equals("SensorData")) { sensors = p.getInt("Sensors") == 3; puts++; reply(0, p); return; }
            if (p.has("ID")) id = p.getInt("ID");
            if (p.has("Type")) type = p.getInt("Type");
            reply(0, new JSONObject().put("Version", type == 0 ? 2 : 1));
            if (p.has("Control")) {
                JSONObject s = stored.getJSONObject("sessions").optJSONObject("" + id);
                if (s == null) return;
                raw("SessionStorage.b", hex(s.getJSONObject("" + type).getString("hex")));
                change("SessionStorage", new JSONObject().put("Control", 128).put("Version", type == 0 ? 2 : 1));
            }
        }
    }
    static byte[] hex(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
    static JSONObject read(String f) throws Exception { return new JSONObject(new String(Files.readAllBytes(Paths.get(f)))); }

    public static void main(String[] x) throws Exception {
        for (boolean twice : new boolean[] {false, true}) {
            System.out.println(twice ? "-- every notification delivered twice" : "-- normal phone");
            Brush b = new Brush(); b.doubles = twice;
            b.stored = read("test/data/stored.json");
            long clock0 = 0x6b18770eL - 60;
            b.ports = new JSONObject("{\"Sonicare\":{\"HandleState\":1,\"RoutineIDs\":[0,5,1,2,0],\"HandleTime\":" + clock0 + "},\"RoutineStatus\":{\"SessionID\":100,\"Mode\":0,\"Duration\":0,\"Length\":120,\"Intensity\":0},\"BrushHead\":{\"LifetimeLimit\":21600,\"LifetimeUsage\":18988},\"SessionStorage\":{\"LatestID\":99,\"Count\":100},\"Battery\":{\"BatteryPercent\":67}}");
            Handle h = new Handle(); String[] broke = {null}; int[] saved = {0};
            Live l = new Live(h, b, new Live.Listener() { public void ready() {} public void broken(String w) { broke[0] = w; } public void changed() {} public void learned() { saved[0]++; } }) { @Override long now() { return now; } };
            b.app = l; l.condor.start();
            long t0 = now; runTo(now + 20_000);
            check(l.condor.isOpen() && broke[0] == null, "handshake");
            check(h.battery == 67 && h.headLimit == 21600 && h.firmware.equals("1.8.20"), "battery, head, firmware");
            check(h.sessions.size() == 10 && h.find(97).mode == 0 && h.find(97).power == 1 && h.find(98).mode == 2 && h.find(97).seconds == 92, "10 old brushings fetched");
            check(h.find(97).hard == 19.35f && h.find(92).hard == 0, "pressure of old brushings");
            check(h.sessions.get(0).id == 90 && h.last().id == 99, "in order of time");
            // The recorded brushing
            JSONArray f = read("test/data/live.json").getJSONArray("frames");
            long start = now; int[] zones = new int[6]; float[] peak = {0}; boolean paused = false, hard = false;
            for (int i = 0; i < f.length(); i++) {
                JSONObject e = f.getJSONObject(i);
                runTo(start + (long) (e.getDouble("t") * 1000));
                if (e.has("props")) b.change(e.getString("port"), e.getJSONObject("props")); else if (b.sensors) b.raw(e.getString("port"), hex(e.getString("hex")));
                if (l.running) zones[Mouth.zone(l.mode(), l.flowing(), l.length)]++;
                peak[0] = Math.max(peak[0], l.seconds); hard |= l.tooHard; paused |= !l.running && l.seconds > 0;
                if (l.seconds == 150) check(l.mode() == 1 && l.length == 160 && l.power == 2, "mode White, 160 s, high");
                if (l.seconds == 159) check(Math.abs(l.hardNow() - 3.49f) < 1f, "watched pressure " + l.hardNow() + " s, brush says 3.49");
            }
            runTo(now + 20_000);
            check(peak[0] == 160 && hard && paused, "160 s, a pause and too much pressure seen");
            for (int z : zones) check(z > 0, "zone visited " + z);
            Session s = h.find(100);
            check(s != null && s.seconds == 160 && s.mode == 1 && s.hard == 3.49f && s.marks != 0, "new brushing kept with " + Integer.bitCount(s.marks) + " marked teeth");
            check(h.sessions.size() == 11, "nothing twice");
            check(s.normal == 152.5f && s.light == 4.82f, "three levels of pressure " + s.hard + " " + s.normal + " " + s.light);
            int red = 0; for (boolean o : s.parts(24)) if (o) red++;
            check(red >= 5 && red <= 14, "moments " + s.moments + " in " + red + " parts");
            check(b.violations.isEmpty(), "brush has no complaint " + b.violations);
            check(b.unacked == 0, "every packet acknowledged");
            Handle again = Handle.of(new JSONObject(h.json().toString()));
            check(again.sessions.size() == 11 && again.find(100).marks == s.marks && again.find(100).hard == 3.49f && again.find(100).normal == 152.5f && again.find(100).moments.equals(s.moments), "saved and read back");
            b.mute = true; l.condor.get("Battery", (st, o) -> check(st == Condor.LOST, "silence is noticed")); runTo(now + 6000);
        }
        // A brush that never answers
        Brush d = new Brush() { public void listen(int ch) { } }; String[] why = {null};
        Live l = new Live(new Handle(), d, new Live.Listener() { public void ready() {} public void broken(String w) { why[0] = w; } public void changed() {} public void learned() {} });
        d.app = l; l.condor.start(); runTo(now + 13_000);
        check(why[0] != null, "gives up: " + why[0]);
        for (int m : new int[] {0, 1, 2}) { int len = Mouth.path(m).length * 20; int full = 0; for (int t = 0; t < 28; t++) if (Mouth.passes(t, m, len, len) >= 1) full++; check(full == 28, "mode " + m + " covers all teeth"); }
        System.out.println("ALL GOOD");
    }
}

package com.migaki.brush;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/** What the connected brush is doing now, and the fetching of what it did while nobody watched. */
class Live implements Condor.Events {
    interface Listener {
        void ready();
        void broken(String why);
        /** Something to draw anew. */
        void changed();
        /** Something to write down. */
        void learned();
    }

    static final int FETCH = 60;

    final Handle handle;
    private final Condor.Wire wire;
    private final Listener out;
    Condor condor;

    boolean running, tooHard;
    int seconds, length = 120, slot, power;
    int marks;
    float hard;
    private long hardSince, secondsAt;
    private int[] routines = {0, 5, 1, 2, 0};
    private boolean sensorsOn;
    int syncing;

    private int latest = -1, misses;
    private boolean fetching;
    private final ArrayDeque<Integer> wanted = new ArrayDeque<Integer>();
    /** What was seen live, by session, until the brush's own record of it comes. */
    private final Map<Integer, Object[]> seen = new HashMap<Integer, Object[]>();
    private final StringBuilder moments = new StringBuilder();
    private float hardFrom;
    private int liveId = -1;
    private long clock, clockAt;

    Live(Handle handle, Condor.Wire wire, Listener out) {
        this.handle = handle;
        this.wire = wire;
        this.out = out;
        condor = new Condor(wire, this);
    }

    long now() { return System.currentTimeMillis(); }

    int mode() { return slot >= 0 && slot < routines.length ? routines[slot] : 0; }
    /** Seconds with the fraction since the last report, so that the ring moves smoothly. */
    float flowing() { return running && seconds > 0 ? Math.min(length, seconds + Math.min(1f, (now() - secondsAt) / 1000f)) : seconds; }
    /** A pause counts too, but not one that lasts. */
    boolean brushing() { return running || seconds > 0 && now() - secondsAt < 90000; }

    @Override public void open() {
        out.ready();
        final Condor.Reply take = new Condor.Reply() { @Override public void on(int st, JSONObject b) { } };
        for (final String port : new String[] {"Sonicare", "RoutineStatus", "Battery", "BrushHead", "SessionStorage"})
            condor.subscribe(port, new Condor.Reply() {
                @Override public void on(int st, JSONObject b) {
                    if (st == 0) change(port, b);
                    if (port.equals("SessionStorage")) sync();
                }
            });
        condor.get("firmware", new Condor.Reply() {
            @Override public void on(int st, JSONObject b) {
                String v = b.optString("version");
                if (st == 0 && v.length() > 0 && !v.equals(handle.firmware)) { handle.firmware = v; out.learned(); }
            }
        });
        condor.subscribe("SensorData.b", new Condor.Reply() {
            @Override public void on(int st, JSONObject b) { sensorsOn = st == 0; if (running) sensors(); }
        });
    }

    @Override public void broken(String why) { out.broken(why); }

    /** Pressure is only sent when asked for, and the brush forgets the asking after every brushing. */
    private void sensors() {
        if (!sensorsOn) return;
        try {
            condor.put("SensorData", new JSONObject().put("Sensors", 3), new Condor.Reply() { @Override public void on(int st, JSONObject b) { } });
        } catch (Exception ignored) { }
    }

    @Override public void change(String port, JSONObject p) {
        if (port.equals("Sonicare")) {
            JSONArray ids = p.optJSONArray("RoutineIDs");
            if (ids != null && ids.length() > 0) {
                routines = new int[ids.length()];
                for (int i = 0; i < routines.length; i++) routines[i] = ids.optInt(i);
            }
            if (p.has("HandleTime")) { clock = p.optLong("HandleTime"); clockAt = now(); }
            if (p.has("HandleState")) {
                boolean run = p.optInt("HandleState") == 2;
                if (run && !running) {
                    if (seconds == 0) { marks = 0; hard = 0; moments.setLength(0); }
                    running = true;
                    secondsAt = now();
                    sensors();
                } else if (!run && running) { easeOff(); running = false; }
            }
        } else if (port.equals("RoutineStatus")) {
            if (p.has("SessionID")) liveId = p.optInt("SessionID");
            if (p.has("Mode")) slot = p.optInt("Mode");
            if (p.has("Length") && p.optInt("Length") > 0) length = p.optInt("Length");
            if (p.has("Intensity")) power = p.optInt("Intensity");
            if (p.has("Duration")) {
                int d = p.optInt("Duration");
                if (d == 0 && seconds > 0) { easeOff(); if (liveId >= 0) seen.put(liveId, new Object[] {marks, moments.toString()}); }
                if (d > 0 && d < seconds) { marks = 0; hard = 0; moments.setLength(0); }
                seconds = d;
                secondsAt = now();
            }
        } else if (port.equals("Battery")) {
            if (p.has("BatteryPercent") && p.optInt("BatteryPercent") != handle.battery) { handle.battery = p.optInt("BatteryPercent"); out.learned(); }
        } else if (port.equals("BrushHead")) {
            // All zeros means no head on the brush, not a new one.
            if (p.optInt("LifetimeLimit") > 0 && (p.optInt("LifetimeUsage") != handle.headUsed || p.optInt("LifetimeLimit") != handle.headLimit)) {
                handle.headLimit = p.optInt("LifetimeLimit");
                handle.headUsed = p.optInt("LifetimeUsage");
                out.learned();
            }
        } else if (port.equals("SessionStorage")) {
            if (p.has("LatestID")) {
                int id = p.optInt("LatestID");
                boolean fresh = latest >= 0 && id != latest;
                latest = id;
                if (fresh) sync();
            }
            if (p.optInt("Control", -1) == 128 && piecesDone != null) { Runnable r = piecesDone; piecesDone = null; r.run(); }
        }
        out.changed();
    }

    @Override public void bytes(String port, byte[] d) {
        if (port.equals("SessionStorage.b")) {
            // Every piece leads with its number; only the first keeps it.
            if (piecesDone != null && d.length > 0) pieces.write(d, pieces.size() == 0 ? 0 : 1, d.length - (pieces.size() == 0 ? 0 : 1));
            return;
        }
        if (!port.equals("SensorData.b") || d.length < 3 || d[0] != 1 || d[1] != 0) return;
        // 1 = pressure. State 2 is too hard; the end comes as 0, sometimes with its zeros cut off.
        int state = d.length >= 7 ? d[6] : d.length >= 5 ? d[4] : 0;
        if (state == 2) {
            if (!tooHard) { tooHard = true; hardSince = now(); hardFrom = flowing(); }
            marks |= 1 << Mouth.tooth(mode(), flowing(), length);
        } else easeOff();
        out.changed();
    }

    private void easeOff() {
        if (tooHard) {
            float s = (now() - hardSince) / 1000f;
            hard += s;
            moments.append(moments.length() > 0 ? "," : "").append(Math.round(hardFrom * 10)).append(',').append(Math.max(1, Math.round(s * 10)));
        }
        tooHard = false;
    }
    float hardNow() { return hard + (tooHard ? (now() - hardSince) / 1000f : 0); }

    // ---- Brushings the brush kept to itself. Asked for newest first, never while it is running.

    private final ByteArrayOutputStream pieces = new ByteArrayOutputStream();
    private Runnable piecesDone;
    private boolean storage;

    void sync() {
        if (latest < 0) return;
        wanted.clear();
        for (int id = latest; id >= 0 && id > latest - 384 && wanted.size() < FETCH; id--) {
            Session s = handle.find(id);
            if (s == null || s.hard >= 0 && s.normal > -2 && s.normal < 0) wanted.add(id);
        }
        syncing = wanted.size();
        if (fetching || wanted.isEmpty()) return;
        fetching = true;
        misses = 0;
        Condor.Reply go = new Condor.Reply() {
            @Override public void on(int st, JSONObject b) {
                storage = st == 0;
                if (!storage) { stop(); return; }
                condor.get("Sonicare", new Condor.Reply() {
                    @Override public void on(int st, JSONObject b) { if (st == 0) change("Sonicare", b); fetch(); }
                });
            }
        };
        if (storage) go.on(0, new JSONObject()); else condor.subscribe("SessionStorage.b", go);
    }

    private void stop() { fetching = false; syncing = 0; wanted.clear(); out.learned(); out.changed(); }

    private void fetch() {
        syncing = wanted.size();
        if (running || misses >= 3 || wanted.isEmpty()) { stop(); return; }
        final int id = wanted.poll();
        put("ID", id, new Condor.Reply() {
            @Override public void on(int st, JSONObject b) {
                if (st != 0) { missed(); return; }
                record(0, new Got() {
                    @Override public void on(byte[] r) {
                        final Session s = r == null ? null : Session.decode(r);
                        if (s == null || s.id != id) { missed(); return; }
                        record(5, new Got() {
                            @Override public void on(byte[] r) {
                                if (r != null) s.pressure(r);
                                keep(s);
                                put("Type", 0, new Condor.Reply() { @Override public void on(int st, JSONObject b) { fetch(); } });
                            }
                        });
                    }
                });
            }
        });
    }

    private void missed() { misses++; fetch(); }

    private void keep(Session s) {
        // The brush counts seconds from some start of its own. Its clock now tells how long ago a stamp was.
        long ago = clock + (now() - clockAt) / 1000 - s.at;
        if (clock == 0 || ago < 0 || ago > 400L * 86400) { wire.log("! no date for session " + s.id); return; }
        misses = 0;
        s.at = now() - ago * 1000;
        Object[] live = seen.remove(s.id);
        if (live != null) { s.marks = (Integer) live[0]; s.moments = (String) live[1]; }
        Session old = handle.find(s.id);
        if (old != null) {   // read by an earlier version, which left the lower levels out
            old.hard = s.hard; old.normal = s.normal; old.light = s.light;
            if (s.hard < 0) old.normal = old.light = -2;
        } else { handle.add(s); if (wanted.size() % 10 == 0) out.learned(); out.changed(); }
    }

    private interface Got { void on(byte[] record); }

    private void put(String key, int value, Condor.Reply r) {
        try { condor.put("SessionStorage", new JSONObject().put(key, value), r); } catch (Exception e) { r.on(Condor.LOST, new JSONObject()); }
    }

    private void record(int type, final Got got) {
        put("Type", type, new Condor.Reply() {
            @Override public void on(int st, JSONObject b) {
                if (st != 0) { got.on(null); return; }
                pieces.reset();
                final boolean[] done = {false};
                final Object late = wire.after(3000, new Runnable() {
                    @Override public void run() { if (!done[0]) { done[0] = true; piecesDone = null; got.on(null); } }
                });
                final boolean[] answered = {false}, arrived = {false};
                final Runnable both = new Runnable() {
                    @Override public void run() {
                        if (done[0] || !answered[0] || !arrived[0]) return;
                        done[0] = true;
                        wire.cancel(late);
                        got.on(pieces.size() == 0 ? null : pieces.toByteArray());
                    }
                };
                piecesDone = new Runnable() { @Override public void run() { arrived[0] = true; both.run(); } };
                put("Control", 0, new Condor.Reply() {
                    @Override public void on(int st, JSONObject b) {
                        if (st != 0) { if (!done[0]) { done[0] = true; piecesDone = null; wire.cancel(late); got.on(null); } return; }
                        answered[0] = true;
                        both.run();
                    }
                });
            }
        });
    }
}

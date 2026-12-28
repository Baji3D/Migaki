package com.migaki.brush;

import org.json.JSONArray;
import org.json.JSONObject;

/** One brushing. */
final class Session {
    static final String[] MODES = {"Clean", "White", "Gum care", "Tongue", "Deep clean", "Sensitive"};
    static final String[] POWER = {"Low", "Medium", "High"};

    int id = -1, seconds, length = 120, mode, power;
    /** When it began, in ms. */
    long at;
    /** Pressed too hard, in seconds; below 0 when not known. */
    float hard = -1;
    /** The two lower levels of pressure, in seconds; below 0 when not known. The brush knows levels, not grams. */
    float normal = -1, light = -1;
    /** Moments of too much pressure that the phone saw: begin and length in tenths of a second, one pair after the other. */
    String moments = "";
    /** Teeth where that happened, one bit each, when the phone was watching. */
    int marks;

    String modeName() { return mode >= 0 && mode < MODES.length ? MODES[mode] : "Mode " + mode; }
    String powerName() { return power >= 0 && power < POWER.length ? POWER[power] : ""; }
    boolean whole() { return seconds >= length - 2; }

    JSONObject json() throws Exception {
        return new JSONObject().put("id", id).put("s", seconds).put("l", length).put("m", mode).put("p", power)
            .put("at", at).put("hard", Math.round(hard * 100)).put("marks", marks).put("n", Math.round(normal * 100)).put("t", Math.round(light * 100)).put("mo", moments);
    }
    static Session of(JSONObject o) {
        Session s = new Session();
        s.id = o.optInt("id"); s.seconds = o.optInt("s"); s.length = o.optInt("l", 120); s.mode = o.optInt("m"); s.power = o.optInt("p");
        s.at = o.optLong("at"); s.hard = o.optInt("hard", -100) / 100f; s.marks = o.optInt("marks");
        s.normal = o.optInt("n", -100) / 100f; s.light = o.optInt("t", -100) / 100f; s.moments = o.optString("mo");
        return s;
    }

    private static long u(byte[] b, int at, int n) {
        long v = 0;
        for (int i = n - 1; i >= 0; i--) v = v << 8 | (b[at + i] & 255);
        return v;
    }

    /** The brush's own record, or null if it does not read as one. {@code at} is still the brush's clock, in seconds. */
    static Session decode(byte[] r) {
        if (r.length < 14) return null;
        Session s = new Session();
        s.at = u(r, 1, 4); s.id = (int) u(r, 5, 2); s.seconds = (int) u(r, 7, 2); s.length = (int) u(r, 9, 2);
        s.power = r[12] & 255; s.mode = r[13] & 255;
        return s.length < 1 || s.length > 600 || s.seconds > s.length * 2 ? null : s;
    }

    /** The summary beside a record: too hard, normal, light. The three must add up to the session, or it is another one's. */
    void pressure(byte[] r) {
        if (r.length < 8) return;
        float a = u(r, 2, 2) / 100f, m = u(r, 4, 2) / 100f, l = u(r, 6, 2) / 100f;
        if (Math.abs(a + m + l - seconds) > Math.max(3, seconds * 0.05f)) return;
        hard = a; normal = m; light = l;
    }

    /** Which parts of the session, cut into n, had too much pressure. */
    boolean[] parts(int n) {
        boolean[] on = new boolean[n];
        if (moments.isEmpty() || seconds < 1) return on;
        String[] v = moments.split(",");
        for (int i = 0; i + 1 < v.length; i += 2) {
            int from = Integer.parseInt(v[i]), to = from + Integer.parseInt(v[i + 1]);
            for (int k = Math.max(0, from * n / (seconds * 10)); k < n && k <= to * n / (seconds * 10); k++) on[k] = true;
        }
        return on;
    }
}

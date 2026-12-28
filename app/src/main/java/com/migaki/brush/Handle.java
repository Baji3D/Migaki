package com.migaki.brush;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** One toothbrush and all that is remembered of it. */
final class Handle {
    String key = "", name = "", firmware = "";
    int battery = -1, headLimit, headUsed;
    final List<Session> sessions = new ArrayList<Session>();

    Session find(int id) {
        for (Session s : sessions) if (s.id == id) return s;
        return null;
    }
    Session last() { return sessions.isEmpty() ? null : sessions.get(sessions.size() - 1); }
    void add(Session s) {
        sessions.add(s);
        Collections.sort(sessions, new Comparator<Session>() {
            @Override public int compare(Session a, Session b) { return a.at < b.at ? -1 : a.at > b.at ? 1 : 0; }
        });
    }

    JSONObject json() throws Exception {
        JSONArray a = new JSONArray();
        for (Session s : sessions) a.put(s.json());
        return new JSONObject().put("key", key).put("name", name).put("fw", firmware).put("bat", battery)
            .put("limit", headLimit).put("used", headUsed).put("sessions", a);
    }
    static Handle of(JSONObject o) {
        Handle h = new Handle();
        h.key = o.optString("key"); h.name = o.optString("name"); h.firmware = o.optString("fw"); h.battery = o.optInt("bat", -1);
        h.headLimit = o.optInt("limit"); h.headUsed = o.optInt("used");
        JSONArray a = o.optJSONArray("sessions");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) h.add(Session.of(a.optJSONObject(i)));
        return h;
    }
}

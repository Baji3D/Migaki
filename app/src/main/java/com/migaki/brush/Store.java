package com.migaki.brush;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The brushes and their brushings, in one file of the app. */
final class Store {
    final List<Handle> handles = new ArrayList<Handle>();
    /** The brush whose name was tapped last, or empty. */
    String chosen = "";
    private final File file;

    Store(File dir) {
        file = new File(dir, "brushes.json");
        if (!file.exists()) return;
        try {
            JSONObject all = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            chosen = all.optString("chosen");
            JSONArray a = all.getJSONArray("handles");
            for (int i = 0; i < a.length(); i++) handles.add(Handle.of(a.getJSONObject(i)));
        } catch (Exception e) {
            handles.clear();
            // Kept aside, not written over.
            file.renameTo(new File(dir, "brushes-unreadable-" + System.currentTimeMillis() + ".json"));
        }
    }

    /**
     * After a restart Android can know a paired brush by another address, and it would show up as a new one.
     * The same brushing at the same time in a brush that is no longer paired: that is this one.
     */
    void reunite(Handle h, Ble ble) {
        for (int i = handles.size() - 1; i >= 0; i--) {
            Handle old = handles.get(i);
            if (old == h || ble.paired(old.key)) continue;
            boolean same = false;
            for (Session s : h.sessions) { Session o = old.find(s.id); same |= o != null && o.seconds == s.seconds && Math.abs(o.at - s.at) < 60000; }
            if (!same) continue;
            for (Session o : new ArrayList<Session>(old.sessions)) { Session s = h.find(o.id); if (s == null) h.add(o); else if (s.marks == 0) { s.marks = o.marks; s.moments = o.moments; } }
            h.name = old.name;
            if (chosen.equals(old.key)) chosen = h.key;
            handles.remove(i);
        }
    }

    Handle chosen() {
        for (Handle h : handles) if (h.key.equals(chosen)) return h;
        return null;
    }

    /** All of it as text, or null. */
    String text() {
        try {
            JSONArray a = new JSONArray();
            for (Handle h : handles) a.put(h.json());
            return new JSONObject().put("chosen", chosen).put("handles", a).toString();
        } catch (Exception e) {
            return null;
        }
    }

    void save() {
        try {
            String all = text();
            if (all == null) return;
            File next = new File(file.getPath() + ".new");
            FileOutputStream o = new FileOutputStream(next);
            try { o.write(all.getBytes(StandardCharsets.UTF_8)); o.getFD().sync(); } finally { o.close(); }
            next.renameTo(file);
        } catch (Exception ignored) { }
    }
}

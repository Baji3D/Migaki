package com.migaki.brush;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** What was said on the wire lately, to be shared when something is off. Never leaves the phone by itself. */
final class Log {
    private final ArrayDeque<String> lines = new ArrayDeque<String>();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
    void add(String s) {
        // The serial of the brush head is nobody's business.
        s = s.replaceAll("\"SerialNumber\":\\[[^\\]]*\\]", "\"SerialNumber\":\"-\"");
        lines.add(clock.format(new Date()) + "  " + s);
        if (lines.size() > 900) lines.poll();
    }
    @Override public String toString() {
        StringBuilder b = new StringBuilder();
        for (String s : lines) b.append(s).append('\n');
        return b.toString();
    }
}

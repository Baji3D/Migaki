package com.migaki.brush;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Everything that is seen. Black paper, white dots; red only ever means "too hard". */
class Face extends View {
    interface Host { void allow(); void chosen(Handle h); void rename(Handle h); void shareLog(); void move(); }

    static final int PAPER = 0xFF0B0B0C, INK = 0xFFF3F1EC, SOFT = 0xFF9A9A9E, FAINT = 0xFF2C2C2F, HALF = 0xFF6A6A6E, RED = 0xFFFF3B30;
    static final int BRUSH = 0, DAYS = 1, CARE = 2;

    List<Handle> handles = new ArrayList<Handle>();
    Handle shown;
    Live live;
    boolean allowed = true, canMove;
    String state = "";
    int page = BRUSH;
    /** Start of a guided timer without the brush, or 0. */
    long byHand;
    float dp = 1, sp = 1, top, bottom;

    private final Host host;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface dots, plain = Typeface.create("sans-serif", Typeface.NORMAL);
    /** The brushing whose pressure is shown, or null. */
    Session open;
    private int monthsBack;
    private long pickedDay;

    private static final class Spot { final RectF at; final Runnable run; Spot(RectF at, Runnable run) { this.at = at; this.run = run; } }
    private final List<Spot> spots = new ArrayList<Spot>();

    Face(Context c, Typeface dots, Host host) { super(c); this.dots = dots; this.host = host; setClickable(true); }

    long now() { return System.currentTimeMillis(); }

    // ---- Small tools

    private float text(Canvas c, String s, float x, float y, float size, int color, Typeface face, Paint.Align align) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(face);
        p.setTextSize(size * sp);
        p.setTextAlign(align);
        p.setColor(color);
        c.drawText(s, x, y, p);
        return p.measureText(s);
    }
    private void mid(Canvas c, String s, float y, float size, int color) { text(c, s, getWidth() / 2f, y, size, color, plain, Paint.Align.CENTER); }

    /** Centred text on as many lines as it needs. Returns the last baseline. */
    private float lines(Canvas c, String s, float y, float size, int color) {
        p.setTypeface(plain);
        p.setTextSize(size * sp);
        StringBuilder line = new StringBuilder();
        for (String w : s.split(" ")) {
            if (line.length() > 0 && p.measureText(line + " " + w) > getWidth() - 64 * dp) {
                mid(c, line.toString(), y, size, color);
                y += size * 1.45f * sp;
                line.setLength(0);
                p.setTextSize(size * sp);
            }
            if (line.length() > 0) line.append(' ');
            line.append(w);
        }
        mid(c, line.toString(), y, size, color);
        return y;
    }

    private void disc(Canvas c, float x, float y, float rad, int color) { p.setStyle(Paint.Style.FILL); p.setColor(color); c.drawCircle(x, y, rad, p); }
    private void ring(Canvas c, float x, float y, float rad, float w, int color) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(color); c.drawCircle(x, y, rad, p); }

    private void spot(float l, float t, float rr, float b, Runnable run) { spots.add(new Spot(new RectF(l, t, rr, b), run)); }

    private void button(Canvas c, String s, float cx, float cy, Runnable run) {
        p.setTypeface(plain);
        p.setTextSize(16 * sp);
        float w = p.measureText(s) / 2 + 28 * dp, h = 25 * dp;
        r.set(cx - w, cy - h, cx + w, cy + h);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * dp);
        p.setColor(HALF);
        c.drawRoundRect(r, h, h, p);
        text(c, s, cx, cy + 5.5f * sp, 16, INK, plain, Paint.Align.CENTER);
        spot(cx - w, cy - h, cx + w, cy + h, run);
    }

    static String time(int s) { return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60; }
    private static String date(String f, long t) { return new SimpleDateFormat(f, Locale.ENGLISH).format(new Date(t)); }
    static long dayOf(long t) {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(t);
        k.set(Calendar.HOUR_OF_DAY, 0); k.set(Calendar.MINUTE, 0); k.set(Calendar.SECOND, 0); k.set(Calendar.MILLISECOND, 0);
        return k.getTimeInMillis();
    }
    static long plusDays(long day, int n) { Calendar k = Calendar.getInstance(); k.setTimeInMillis(day); k.add(Calendar.DAY_OF_MONTH, n); return k.getTimeInMillis(); }
    static boolean morning(long t) { Calendar k = Calendar.getInstance(); k.setTimeInMillis(t); int h = k.get(Calendar.HOUR_OF_DAY); return h >= 4 && h < 15; }
    /** After midnight still belongs to the evening before. */
    static long brushDay(long t) { return dayOf(t - 4 * 3600000L); }

    static String when(long t, long now) {
        long d = brushDay(t), today = brushDay(now);
        if (d == today) return morning(t) ? "this morning" : "this evening";
        if (d == plusDays(today, -1)) return morning(t) ? "yesterday morning" : "last night";
        return date("d MMMM", t);
    }

    // ---- The whole

    @Override protected void onDraw(Canvas c) {
        c.drawColor(PAPER);
        spots.clear();
        boolean brushing = byHand != 0 || live != null && live.running;
        if (!allowed) welcome(c);
        else if (open != null && !brushing) { pressure(c, open); return; }
        else if (page == BRUSH) brush(c);
        else if (page == DAYS) days(c);
        else care(c);
        if (allowed && !(brushing && page == BRUSH)) nav(c);
        if (page == BRUSH && (byHand != 0 || live != null && live.running)) postInvalidateOnAnimation();
    }

    private void nav(Canvas c) {
        String[] names = {"Brush", "Days", "Care"};
        float w = getWidth() / 3f, y = getHeight() - bottom - 30 * dp;
        for (int i = 0; i < 3; i++) {
            final int n = i;
            float x = w * (i + 0.5f);
            text(c, names[i], x, y, 16, page == i ? INK : SOFT, plain, Paint.Align.CENTER);
            if (page == i) disc(c, x, y + 14 * dp, 2.5f * dp, INK);
            spot(w * i, y - 34 * dp, w * (i + 1), getHeight(), new Runnable() { @Override public void run() { page = n; monthsBack = 0; pickedDay = 0; } });
        }
    }

    /** The brushes by name; with two, a tap chooses. */
    private void head(Canvas c) {
        float x = 28 * dp, y = top + 40 * dp;
        for (final Handle h : handles) {
            float w = text(c, h.name, x, y, 20, h == shown ? INK : SOFT, plain, Paint.Align.LEFT);
            if (live != null && live.handle == h && live.condor.isOpen()) disc(c, x + w + 9 * dp, y - 7 * sp, 3 * dp, INK);
            if (handles.size() > 1) spot(x - 10 * dp, y - 34 * dp, x + w + 14 * dp, y + 18 * dp, new Runnable() { @Override public void run() { shown = h; host.chosen(h); } });
            x += w + 34 * dp;
        }
        if (shown != null && shown.battery >= 0 && x < getWidth() - 90 * dp) text(c, shown.battery + "%", getWidth() - 28 * dp, y, 16, SOFT, plain, Paint.Align.RIGHT);
    }

    private void welcome(Canvas c) {
        float cy = getHeight() * 0.36f;
        teeth(c, cy, 0, 120, 120, 0, false, 0);
        text(c, "migaki", getWidth() / 2f, cy + 12 * sp, 40, INK, dots, Paint.Align.CENTER);
        float y = lines(c, "Your toothbrush, without the noise. No account, no internet: everything stays on this phone.", getHeight() * 0.68f, 16, SOFT);
        button(c, "Allow Bluetooth", getWidth() / 2f, y + 62 * dp, new Runnable() { @Override public void run() { host.allow(); } });
    }

    // ---- Brush

    /** The ring of teeth, as in a mirror. A second pass draws a halo round the tooth. */
    private void teeth(Canvas c, float cy, int mode, float seconds, int length, int marks, boolean live, int hot) {
        float cx = getWidth() / 2f, rx = Math.min(getWidth() * 0.375f, 170 * dp), ry = rx * 1.2f;
        int here = live && seconds > 0 ? Mouth.tooth(mode, seconds, length) : -1, zone = live ? Mouth.zone(mode, seconds, length) : -1;
        for (int t = 0; t < Mouth.TEETH; t++) {
            boolean upper = t < 14;
            double a = Math.toRadians((upper ? 180 : 0) + 7 + 166 * ((upper ? t : t - 14) + 0.5) / 14);
            float x = cx + rx * (float) Math.cos(a), y = cy + ry * (float) Math.sin(a) + (upper ? -5 : 5) * dp;
            float big = (Mouth.big(t) ? 12.5f : 10f) * dp * rx / (154 * dp);
            float n = Mouth.passes(t, mode, seconds, length);
            boolean marked = (marks >> t & 1) != 0, inZone = zone >= 0 && t >= Mouth.FIRST[zone] && t < Mouth.FIRST[zone + 1];
            disc(c, x, y, big * (inZone ? 0.62f : 0.42f), inZone ? HALF : FAINT);
            float full = Math.min(1, n);
            if (full > 0) disc(c, x, y, big * (0.42f + 0.58f * full), marked ? RED : INK);
            if (n > 1 && live) ring(c, x, y, big + 4 * dp, 1.8f * dp * Math.min(1, n - 1), INK);
            if (t == here) {
                float breath = 0.5f + 0.5f * (float) Math.sin(now() % 1600 / 1600.0 * 2 * Math.PI);
                ring(c, x, y, big + (5 + 3 * breath) * dp, 1.5f * dp, hot != 0 ? RED : INK);
            }
        }
    }

    private void brush(Canvas c) {
        float h = getHeight(), cy = top + (h - top - bottom) * 0.42f, cx = getWidth() / 2f;
        boolean on = live != null && live.brushing(), hand = !on && byHand != 0;
        if (on || hand) {
            int mode = on ? live.mode() : 0, len = on ? live.length : 120;
            float s = on ? live.flowing() : (now() - byHand) / 1000f;
            if (hand && s >= len) { byHand = 0; hand = false; s = 0; }
            if (on || hand) {
                boolean hot = on && live.tooHard, pause = on && !live.running;
                teeth(c, cy, mode, Math.max(0.01f, s), len, on ? live.marks : 0, true, hot ? 1 : 0);
                mid(c, hot ? "Too hard" : pause ? "Paused" : Mouth.ZONES[Mouth.zone(mode, s, len)], cy - 48 * sp, 20, hot ? RED : INK);
                text(c, time(Math.max(0, len - (int) s)), cx, cy + 24 * sp, 66, INK, dots, Paint.Align.CENTER);
                mid(c, on ? Session.MODES[Math.max(0, Math.min(5, mode))] + ", " + Session.POWER[Math.max(0, Math.min(2, live.power))].toLowerCase(Locale.ROOT) : "Timer only", cy + 62 * sp, 16, SOFT);
                int step = Mouth.step(mode, s, len);
                int[] path = Mouth.path(mode);
                float y = h - bottom - 116 * dp;
                mid(c, step + 1 < path.length ? "Next: " + Mouth.ZONES[path[step + 1]].toLowerCase(Locale.ROOT) : "Last one", y, 18, SOFT);
                if (hand) button(c, "Stop", cx, h - bottom - 58 * dp, new Runnable() { @Override public void run() { byHand = 0; } });
                return;
            }
        }
        head(c);
        Session s = shown == null ? null : shown.last();
        if (s == null) teeth(c, cy, 0, 0, 120, 0, false, 0);
        else teeth(c, cy, s.mode, s.seconds, s.length, s.marks, false, 0);
        float y = cy + (Math.min(getWidth() * 0.375f, 170 * dp) * 1.2f) + 62 * dp;
        boolean here = live != null && live.condor.isOpen();
        if (s != null) {
            text(c, time(s.seconds), cx, cy + 14 * sp, 66, INK, dots, Paint.Align.CENTER);
            mid(c, when(s.at, now()), cy + 50 * sp, 16, SOFT);
            mid(c, s.hard < 0 ? s.modeName() : s.hard < 1 ? "Gentle all the way" : "Too hard for " + Math.round(s.hard) + (Math.round(s.hard) == 1 ? " second" : " seconds"), y, 18, INK);
            if (s.hard >= 0) { final Session last = s; spot(24 * dp, cy - 90 * dp, getWidth() - 24 * dp, y + 14 * dp, new Runnable() { @Override public void run() { open = last; } }); }
            y += 28 * sp;
            mid(c, state.length() > 0 ? state : live != null && live.syncing > 1 ? "Reading " + live.syncing + " older brushings" : here ? "Ready when you are" : "Pick up the brush to connect", y, 16, SOFT);
        } else if (here) {
            mid(c, live.syncing > 0 ? "Reading your brushings" : "Connected", cy + 6 * sp, 18, INK);
            lines(c, "Press the button on the brush and follow the light.", y, 17, SOFT);
        } else if (state.length() > 0) {
            mid(c, state.length() < 24 ? state : "", cy + 6 * sp, 18, INK);
            if (state.length() >= 24) lines(c, state, y, 17, INK);
        } else {
            mid(c, "Looking for", cy - 6 * sp, 18, INK);
            mid(c, "your brush", cy + 20 * sp, 18, INK);
            lines(c, "Close the Philips app. Take the brush off its charger, hold it near and press its button.", y, 17, SOFT);
        }
        if (!here && state.length() == 0) button(c, "Timer without brush", cx, h - bottom - 112 * dp, new Runnable() { @Override public void run() { byHand = now(); } });
    }

    // ---- Pressure of one brushing

    private void pressure(Canvas c, Session s) {
        float x = 28 * dp, w = getWidth() - 2 * x, y = top + 56 * dp;
        text(c, "pressure", x, y, 32, INK, dots, Paint.Align.LEFT);
        text(c, date("d MMMM, HH:mm", s.at) + ",  " + time(s.seconds), x, y + 30 * dp, 16, SOFT, plain, Paint.Align.LEFT);
        y += 88 * dp;
        if (s.normal < 0) { text(c, s.hard < 0 ? "The brush kept no pressure for this one." : Math.round(s.hard) + " s too hard. More after the next connection.", x, y, 15, SOFT, plain, Paint.Align.LEFT); y += 40 * dp; }
        else {
            level(c, "Too hard", s.hard, s.seconds, RED, x, y, w);
            level(c, "Normal", s.normal, s.seconds, INK, x, y + 74 * dp, w);
            level(c, "Light, or off the teeth", s.light, s.seconds, HALF, x, y + 148 * dp, w);
            y += 236 * dp;
        }
        text(c, "when", x, y, 24, INK, dots, Paint.Align.LEFT);
        y += 34 * dp;
        if (s.moments.isEmpty() && s.hard != 0) y = para(c, "Only known when Migaki is open while you brush.", x, y, 15, SOFT) + 52 * dp;
        else {
            boolean[] on = s.parts(24);
            float g = w / 24;
            for (int i = 0; i < 24; i++) {
                disc(c, x + g * (i + 0.5f), y, g * (on[i] ? 0.4f : 0.2f), on[i] ? RED : HALF);
            }
            text(c, "0:00", x, y + 28 * dp, 13, SOFT, plain, Paint.Align.LEFT);
            text(c, time(s.seconds), x + w, y + 28 * dp, 13, SOFT, plain, Paint.Align.RIGHT);
            y += 72 * dp;
        }
        text(c, "how hard?", x, y, 24, INK, dots, Paint.Align.LEFT);
        para(c, "Your brush reports levels, not grams. In a small 2003 study with a power brush, pressing harder than 150 g added almost nothing after two minutes. So: light and long, not hard.", x, y + 30 * dp, 15, SOFT);
        button(c, "Back", getWidth() / 2f, getHeight() - bottom - 56 * dp, new Runnable() { @Override public void run() { open = null; } });
    }

    private void level(Canvas c, String name, float s, int all, int color, float x, float y, float w) {
        text(c, name, x, y, 17, color == RED && s >= 0.5f ? RED : INK, plain, Paint.Align.LEFT);
        text(c, s < 10 && s > 0 ? String.format(Locale.ROOT, "%.1f s", s) : time(Math.round(s)), x + w, y, 17, INK, plain, Paint.Align.RIGHT);
        float g = w / 24, full = s * 24 / Math.max(1, all);
        for (int i = 0; i < 24; i++) {
            float f = Math.max(0, Math.min(1, full - i));
            disc(c, x + g * (i + 0.5f), y + 24 * dp, g * 0.4f, FAINT);
            if (f > 0) disc(c, x + g * (i + 0.5f), y + 24 * dp, g * 0.4f * (0.4f + 0.6f * f), color);
        }
    }

    /** Text from the left, on as many lines as it needs. Returns the last baseline. */
    private float para(Canvas c, String s, float x, float y, float size, int color) {
        p.setTypeface(plain);
        p.setTextSize(size * sp);
        String line = "";
        for (String word : s.split(" ")) {
            if (line.length() > 0 && p.measureText(line + " " + word) > getWidth() - 2 * x) { text(c, line, x, y, size, color, plain, Paint.Align.LEFT); y += size * 1.45f * sp; line = word; }
            else line = line.length() > 0 ? line + " " + word : word;
        }
        text(c, line, x, y, size, color, plain, Paint.Align.LEFT);
        return y;
    }

    // ---- Days

    private void days(Canvas c) {
        head(c);
        final long today = brushDay(now());
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(today);
        k.set(Calendar.DAY_OF_MONTH, 1);
        k.add(Calendar.MONTH, -monthsBack);
        long first = k.getTimeInMillis();
        int count = k.getActualMaximum(Calendar.DAY_OF_MONTH), lead = (k.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        float left = 22 * dp, w = (getWidth() - 2 * left) / 7, y = top + 104 * dp;
        text(c, date("MMMM", first).toLowerCase(Locale.ROOT), 28 * dp, y, 30, INK, dots, Paint.Align.LEFT);
        arrow(c, getWidth() - 84 * dp, y - 9 * dp, -1, true, new Runnable() { @Override public void run() { monthsBack++; pickedDay = 0; } });
        arrow(c, getWidth() - 36 * dp, y - 9 * dp, 1, monthsBack > 0, new Runnable() { @Override public void run() { if (monthsBack > 0) monthsBack--; pickedDay = 0; } });
        y += 46 * dp;
        long picked = pickedDay != 0 ? pickedDay : monthsBack == 0 ? today : 0;
        float cell = 57 * dp, rad = 14 * dp;
        List<Session> on = new ArrayList<Session>();
        for (int d = 0; d < count; d++) {
            final long day = plusDays(first, d);
            float x = left + w * ((lead + d) % 7 + 0.5f), cy = y + cell * ((lead + d) / 7);
            Session am = null, pm = null;
            if (shown != null) for (Session s : shown.sessions) if (brushDay(s.at) == day) {
                if (morning(s.at)) { if (am == null || s.seconds > am.seconds) am = s; } else if (pm == null || s.seconds > pm.seconds) pm = s;
                if (day == picked) on.add(s);
            }
            if (day <= today) { half(c, x, cy, rad, am, true); half(c, x, cy, rad, pm, false); }
            else disc(c, x, cy, 2 * dp, FAINT);
            if (day == picked) ring(c, x, cy, rad + 5 * dp, 1.5f * dp, INK);
            text(c, "" + (d + 1), x, cy + rad + 17 * dp, 12, day == picked ? INK : SOFT, plain, Paint.Align.CENTER);
            if (day <= today) spot(x - w / 2, cy - cell / 2, x + w / 2, cy + cell / 2 + 6 * dp, new Runnable() { @Override public void run() { pickedDay = day; } });
        }
        y += cell * ((lead + count - 1) / 7 + 1) + 14 * dp;
        float end = getHeight() - bottom - 84 * dp;
        if (picked != 0) {
            text(c, picked == today ? "Today" : date("EEEE d", picked), 28 * dp, y, 18, INK, plain, Paint.Align.LEFT);
            y += 30 * dp;
            if (on.isEmpty()) text(c, "Nothing yet", 28 * dp, y, 16, SOFT, plain, Paint.Align.LEFT);
            for (final Session s : on) {
                if (y > end - 48 * dp) break;
                text(c, date("HH:mm", s.at), 28 * dp, y, 16, SOFT, plain, Paint.Align.LEFT);
                text(c, time(s.seconds), 96 * dp, y, 16, INK, plain, Paint.Align.LEFT);
                text(c, s.modeName(), 148 * dp, y, 16, INK, plain, Paint.Align.LEFT);
                if (s.hard >= 1) text(c, Math.round(s.hard) + " s too hard", getWidth() - 28 * dp, y, 16, RED, plain, Paint.Align.RIGHT);
                spot(0, y - 25 * dp, getWidth(), y + 12 * dp, new Runnable() { @Override public void run() { open = s; } });
                y += 37 * dp;
            }
        }
        if (shown != null && !shown.sessions.isEmpty()) {
            int sum = 0, n = 0, run = streak(today);
            for (Session s : shown.sessions) if (s.at > now() - 30L * 86400000) { sum += s.seconds; n++; }
            mid(c, "Top half is morning, bottom half evening", end - 24 * dp, 14, SOFT);
            if (n > 0) mid(c, (run > 1 ? run + " days in a row,  " : "") + time(sum / n) + " on average", end, 15, SOFT);
        }
    }

    int streak(long today) {
        java.util.HashSet<Long> had = new java.util.HashSet<Long>();
        for (Session s : shown.sessions) had.add(brushDay(s.at));
        int n = 0;
        for (long d = had.contains(today) ? today : plusDays(today, -1); had.contains(d); d = plusDays(d, -1)) n++;
        return n;
    }

    /** Upper half of the day is the morning. Grey: cut short. */
    private void half(Canvas c, float x, float y, float rad, Session s, boolean up) {
        r.set(x - rad, y - rad, x + rad, y + rad);
        r.offset(0, (up ? -1 : 1) * 1.2f * dp);
        p.setStyle(Paint.Style.FILL);
        p.setColor(s == null ? FAINT : s.seconds * 10 < s.length * 8 ? HALF : INK);
        c.drawArc(r, up ? 180 : 0, 180, true, p);
    }

    private void arrow(Canvas c, float x, float y, int dir, boolean live, Runnable run) {
        int color = live ? INK : FAINT;
        for (int i = -2; i <= 2; i++) disc(c, x + dir * (2 - Math.abs(i)) * 4.5f * dp, y + i * 4.5f * dp, 2 * dp, color);
        if (live) spot(x - 24 * dp, y - 26 * dp, x + 24 * dp, y + 26 * dp, run);
    }

    // ---- Care

    private void care(Canvas c) {
        head(c);
        float x = 28 * dp, y = top + 104 * dp, w = getWidth() - 2 * x;
        if (shown == null) { lines(c, "Your brush will show up here once it has connected.", getHeight() * 0.4f, 17, SOFT); }
        else {
            text(c, "brush head", x, y, 30, INK, dots, Paint.Align.LEFT);
            y += 32 * dp;
            if (shown.headLimit > 0) {
                // Philips counts seconds; two brushings of two minutes make a day.
                int all = Math.min(120, shown.headLimit / 240), rest = Math.max(0, (shown.headLimit - shown.headUsed) / 240);
                text(c, rest == 0 ? "Time for a new one" : "About " + rest + (rest == 1 ? " day left" : " days left"), x, y, 17, SOFT, plain, Paint.Align.LEFT);
                y += 32 * dp;
                float g = w / 15;
                for (int i = 0; i < all; i++) disc(c, x + g * (i % 15 + 0.5f), y + g * (i / 15), 7.5f * dp, i < all - rest ? FAINT : INK);
                y += g * ((all + 14) / 15) + 40 * dp;
            } else { text(c, "Not read yet", x, y, 17, SOFT, plain, Paint.Align.LEFT); y += 70 * dp; }
            text(c, "battery", x, y, 30, INK, dots, Paint.Align.LEFT);
            y += 32 * dp;
            text(c, shown.battery < 0 ? "Not read yet" : shown.battery + "%" + (shown.battery <= 15 ? ", charge it soon" : ""), x, y, 17, SOFT, plain, Paint.Align.LEFT);
            y += 32 * dp;
            for (int i = 0; i < 10; i++) disc(c, x + w / 10 * (i + 0.5f), y, 11 * dp, i < Math.round(shown.battery / 10f) ? INK : FAINT);
        }
        y = getHeight() - bottom - 176 * dp;
        final Handle h = shown;
        if (h != null) button(c, "Rename", getWidth() * 0.29f, y, new Runnable() { @Override public void run() { host.rename(h); } });
        button(c, "Share log", h != null ? getWidth() * 0.68f : getWidth() / 2f, y, new Runnable() { @Override public void run() { host.shareLog(); } });
        if (canMove && shown != null) button(c, "Move to Red Terminal", getWidth() / 2f, y + 64 * dp, new Runnable() { @Override public void run() { host.move(); } });
        else mid(c, "No account, no internet.", y + 62 * dp, 14, SOFT);
    }

    // ---- Touch: a tap, or a swipe between the pages

    private float downX, downY;
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); return true; }
        if (e.getAction() != MotionEvent.ACTION_UP) return true;
        float dx = e.getX() - downX, dy = e.getY() - downY;
        boolean busy = byHand != 0 || live != null && live.running;
        if (allowed && !busy && open == null && Math.abs(dx) > 70 * dp && Math.abs(dx) > 2 * Math.abs(dy)) { page = Math.max(0, Math.min(2, page + (dx < 0 ? 1 : -1))); monthsBack = 0; pickedDay = 0; invalidate(); return true; }
        if (Math.hypot(dx, dy) < 16 * dp) tap(e.getX(), e.getY());
        return true;
    }
    void tap(float x, float y) {
        for (int i = spots.size() - 1; i >= 0; i--) if (spots.get(i).at.contains(x, y)) { spots.get(i).run.run(); break; }
        invalidate();
    }
}

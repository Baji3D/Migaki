package com.migaki.brush;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

/** What the widget shows: the last brushing as a mouth, and the last seven days. Tall or flat, as there is room. */
final class Panel {
    private final Canvas c;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface dots, plain = Typeface.create("sans-serif", Typeface.NORMAL);
    private final int ink, soft, faint;
    private final long now;

    private Panel(Canvas c, Typeface dots, boolean red, long now) {
        this.c = c;
        this.dots = dots;
        this.now = now;
        ink = 0xFFFFFFFF;
        soft = red ? 0xFFF0D5D3 : Face.SOFT;
        faint = red ? 0xFFB0443F : 0xFF343437;
    }

    static int ground(boolean red) { return red ? 0xFF8C0400 : Face.PAPER; }

    static void draw(Canvas c, int w, int h, float dp, Typeface dots, Handle handle, boolean red, long now) {
        c.drawColor(ground(red));
        Panel a = new Panel(c, dots, red, now);
        Session s = handle == null ? null : handle.last();
        String when = s == null ? handle == null ? "tap to connect" : "no brushing yet" : Face.when(s.at, now);
        String time = s == null ? "migaki" : Face.time(s.seconds);
        float pad = 18 * dp;
        if (h > w * 0.78f) {
            float week = Math.min(60 * dp, h * 0.2f), ry = Math.min((h - week - 2.6f * pad) / 2, (w - 2 * pad) / 2 * 1.2f), rx = ry / 1.2f, cy = pad * 1.2f + ry;
            a.mouth(w / 2f, cy, rx, ry, s, dp);
            a.text(time, w / 2f, cy + rx * 0.12f, rx * (s == null ? 0.3f : 0.44f), a.ink, dots, true);
            if (rx > 78 * dp) a.text(when, w / 2f, cy + rx * 0.12f + Math.max(22 * dp, rx * 0.2f), Math.max(13 * dp, Math.min(17 * dp, rx * 0.12f)), a.soft, a.plain, true);
            a.week(pad, h - week * 0.5f - pad * 0.4f, w - 2 * pad, Math.min(Math.min(week * 0.3f, 12 * dp), (w - 2 * pad) / 18), handle, dp);
        } else {
            float ry = h / 2f - pad * 0.8f, rx = ry / 1.2f, x = pad + 2 * rx + pad * 1.2f, wide = w - x - pad;
            boolean low = h < 105 * dp;
            a.mouth(pad + rx, h / 2f, rx, ry, s, dp);
            float size = Math.min(wide / (s == null ? 4.6f : 3f), h * (low ? 0.36f : 0.26f));
            a.text(time, x, low ? h * 0.5f : h * 0.36f, size, a.ink, dots, false);
            a.text(when, x, low ? h * 0.78f : h * 0.36f + 24 * dp, 14 * dp, a.soft, a.plain, false);
            if (!low) a.week(x, h * 0.79f, wide, Math.min(wide / 18, 11 * dp), handle, dp);
        }
    }

    private void text(String s, float x, float y, float size, int color, Typeface face, boolean mid) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(face);
        p.setTextSize(size);
        p.setTextAlign(mid ? Paint.Align.CENTER : Paint.Align.LEFT);
        p.setColor(color);
        c.drawText(s, x, y, p);
    }

    private void mouth(float cx, float cy, float rx, float ry, Session s, float dp) {
        p.setStyle(Paint.Style.FILL);
        for (int t = 0; t < Mouth.TEETH; t++) {
            boolean upper = t < 14;
            float big = rx * (Mouth.big(t) ? 0.081f : 0.065f);
            double a = Math.toRadians((upper ? 180 : 0) + 7 + 166 * ((upper ? t : t - 14) + 0.5) / 14);
            float full = s == null ? 0 : Math.min(1, Mouth.passes(t, s.mode, s.seconds, s.length));
            p.setColor(full > 0 ? ink : faint);
            c.drawCircle(cx + (rx - rx * 0.081f) * (float) Math.cos(a), cy + (ry - rx * 0.11f) * (float) Math.sin(a) + (upper ? -1 : 1) * rx * 0.03f, big * (0.5f + 0.5f * full), p);
        }
    }

    /** Seven days, today at the right: top half morning, bottom half evening. */
    private void week(float x, float y, float w, float rad, Handle h, float dp) {
        long today = Face.brushDay(now);
        for (int i = 0; i < 7; i++) {
            long day = Face.plusDays(today, i - 6);
            float cx = x + w * (i + 0.5f) / 7;
            for (int half = 0; half < 2; half++) {
                boolean had = false;
                if (h != null) for (Session s : h.sessions) had |= Face.brushDay(s.at) == day && Face.morning(s.at) == (half == 0);
                r.set(cx - rad, y - rad, cx + rad, y + rad);
                r.offset(0, (half == 0 ? -1 : 1) * Math.max(1, rad * 0.08f));
                p.setStyle(Paint.Style.FILL);
                p.setColor(had ? ink : faint);
                c.drawArc(r, half == 0 ? 180 : 0, 180, true, p);
            }
        }
    }
}

package com.migaki.brush;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.os.Bundle;
import android.widget.RemoteViews;

/** The widget, in two colours. It shows what the app has stored, and never talks to the brush by itself. */
public abstract class Widget extends AppWidgetProvider {
    public static final class Red extends Widget { @Override boolean red() { return true; } }
    public static final class Black extends Widget { @Override boolean red() { return false; } }

    abstract boolean red();

    static void renew(Context c) {
        for (Widget w : new Widget[] {new Red(), new Black()}) {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            w.onUpdate(c, m, m.getAppWidgetIds(new ComponentName(c, w.getClass())));
        }
    }

    @Override public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) { onUpdate(c, m, new int[] {id}); }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        if (ids.length == 0) return;
        Store store = new Store(c.getFilesDir());
        Handle h = store.chosen();
        if (h == null) for (Handle x : store.handles) if (h == null || x.last() != null && (h.last() == null || x.last().at > h.last().at)) h = x;
        Typeface dots = Typeface.createFromAsset(c.getAssets(), "dots.ttf");
        for (int id : ids) {
            Bundle o = m.getAppWidgetOptions(id);
            int w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), high = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT);
            if (w < 40) w = 320;
            if (high < 40) high = 320;
            // As sharp as the screen, but not more than a widget may weigh.
            float dp = Math.min(c.getResources().getDisplayMetrics().density, 1100f / Math.max(w, high));
            Bitmap b = Bitmap.createBitmap(Math.round(w * dp), Math.round(high * dp), Bitmap.Config.ARGB_8888);
            Panel.draw(new Canvas(b), b.getWidth(), b.getHeight(), dp, dots, h, red(), System.currentTimeMillis());
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
            v.setInt(R.id.ground, "setBackgroundColor", Panel.ground(red()));
            v.setImageViewBitmap(R.id.picture, b);
            Session s = h == null ? null : h.last();
            v.setContentDescription(R.id.picture, s == null ? "Migaki" : "Last brushing " + Face.time(s.seconds) + ", " + Face.when(s.at, System.currentTimeMillis()));
            v.setOnClickPendingIntent(R.id.ground, PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            m.updateAppWidget(id, v);
        }
    }
}

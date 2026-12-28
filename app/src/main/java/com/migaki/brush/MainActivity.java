package com.migaki.brush;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;

public class MainActivity extends Activity implements Face.Host, Ble.Listener {
    private static final String[] NEEDED = {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
    private final Handler hand = new Handler(Looper.getMainLooper());
    private final Log log = new Log();
    private Store store;
    private Ble ble;
    private Face face;
    private boolean asked;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        store = new Store(getFilesDir());
        ble = new Ble(this, log, this);
        face = new Face(this, Typeface.createFromAsset(getAssets(), "dots.ttf"), this);
        face.dp = getResources().getDisplayMetrics().density;
        face.sp = face.dp * Math.min(1.2f, getResources().getConfiguration().fontScale);
        face.handles = store.handles;
        long newest = -1;
        if (store.chosen() != null) face.shown = store.chosen();
        else for (Handle h : store.handles) { long at = h.last() == null ? 0 : h.last().at; if (at > newest) { newest = at; face.shown = h; } }
        face.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets w) {
                Insets i = w.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                face.top = i.top;
                face.bottom = i.bottom;
                face.invalidate();
                return w;
            }
        });
        setContentView(face);
        String version = "?";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException ignored) { }
        log.add("Migaki " + version + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE);
    }

    private boolean allowed() {
        for (String p : NEEDED) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    private final Runnable leave = new Runnable() { @Override public void run() { ble.stop(); ended(); } };

    @Override protected void onStart() {
        super.onStart();
        hand.removeCallbacks(leave);
        face.allowed = allowed();
        face.canMove = terminal().resolveActivity(getPackageManager()) != null;
        if (!ble.has()) face.state = "This phone has no Bluetooth";
        else if (face.allowed) ble.start();
        face.invalidate();
    }

    /** A short look elsewhere keeps the brush; longer lets it sleep. It remembers its brushings by itself. */
    @Override protected void onStop() {
        super.onStop();
        save();
        hand.postDelayed(leave, 60000);
    }

    @Override protected void onDestroy() {
        hand.removeCallbacks(leave);
        ble.stop();
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (face.open == null) { super.onBackPressed(); return; }
        face.open = null;
        face.invalidate();
    }

    // ---- Face

    @Override public void allow() {
        boolean never = asked && !shouldShowRequestPermissionRationale(NEEDED[0]);
        if (never) startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        else requestPermissions(NEEDED, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        asked = true;
        face.allowed = allowed();
        if (face.allowed && ble.has()) ble.start();
        face.invalidate();
    }

    /** The widget follows the brush that was tapped last. */
    @Override public void chosen(Handle h) { store.chosen = h.key; save(); }

    private void save() { store.save(); Widget.renew(this); }

    @Override public void rename(final Handle h) {
        final EditText e = new EditText(this);
        e.setText(h.name);
        e.setSelectAllOnFocus(true);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        e.setFilters(new InputFilter[] {new InputFilter.LengthFilter(12)});
        FrameLayout f = new FrameLayout(this);
        int m = (int) (22 * face.dp);
        f.setPadding(m, m / 2, m, 0);
        f.addView(e);
        new AlertDialog.Builder(this).setTitle("Whose brush is this?").setView(f).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                @Override public void onClick(DialogInterface d, int w) {
                    String s = e.getText().toString().trim();
                    if (s.length() > 0) h.name = s;
                    save();
                    face.invalidate();
                }
            }).show();
    }

    private Intent terminal() { return new Intent().setClassName("com.redterm.launcher", "com.redterm.launcher.BrushImport"); }

    /** Hands all brushings to the brush page of Red Terminal, which asks before it takes them. */
    @Override public void move() {
        store.save();
        try { startActivity(terminal().putExtra("brushes", store.text())); }
        catch (android.content.ActivityNotFoundException e) { android.widget.Toast.makeText(this, "Update Red Terminal first", android.widget.Toast.LENGTH_LONG).show(); }
    }

    @Override public void shareLog() {
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Migaki log").putExtra(Intent.EXTRA_TEXT, log.toString()), "Share log"));
    }

    // ---- Brush

    @Override public Live connected(String address) {
        Handle h = null;
        for (Handle x : store.handles) if (x.key.equals(address)) h = x;
        if (h == null) {
            h = new Handle();
            h.key = address;
            h.name = "Brush " + (store.handles.size() + 1);
            store.handles.add(h);
        }
        save();
        face.shown = h;
        face.state = "";
        final Handle mine = h;
        face.live = new Live(h, ble, new Live.Listener() {
            @Override public void ready() { log.add("ready"); face.byHand = 0; face.invalidate(); }
            @Override public void broken(String why) { ble.drop(why); }
            @Override public void changed() { if (face.live != null && face.live.running) face.page = Face.BRUSH; face.invalidate(); }
            @Override public void learned() { store.reunite(mine, ble); save(); face.invalidate(); }
        });
        return face.live;
    }

    @Override public void state(String text) { face.state = text; face.invalidate(); }
    @Override public void ended() { face.live = null; if (!face.state.startsWith("Bluetooth")) face.state = ""; face.invalidate(); save(); }
}

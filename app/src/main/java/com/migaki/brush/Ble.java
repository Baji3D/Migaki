package com.migaki.brush;

import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.*;
import java.util.ArrayDeque;
import java.util.UUID;

/** Bluetooth: finds the brush, pairs, and carries Condor's packets. All of it on the main thread. */
@SuppressLint("MissingPermission")
final class Ble implements Condor.Wire {
    interface Listener { Live connected(String address); void state(String text); void ended(); }

    private static UUID id(int n) { return new UUID(0xe50b0000af044564L | (long) n << 32, 0x92adfef019489de6L); }
    private static final UUID SERVICE = UUID.fromString("e50ba3c0-af04-4564-92ad-fef019489de6");
    private static final UUID NOTIFY = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private final Context context;
    private final Listener out;
    private final Log log;
    private final Handler hand = new Handler(Looper.getMainLooper());
    private final BluetoothAdapter adapter;
    private boolean wantOn, scanning, waitingForPair, begun, watching;
    private BluetoothGatt gatt;
    private Live live;

    Ble(Context context, Log log, Listener out) {
        this.context = context;
        this.log = log;
        this.out = out;
        BluetoothManager m = context.getSystemService(BluetoothManager.class);
        adapter = m == null ? null : m.getAdapter();
    }

    boolean has() { return adapter != null; }
    boolean on() { return adapter != null && adapter.isEnabled(); }

    /** Whether this address is still paired with the phone. */
    boolean paired(String address) {
        try { for (BluetoothDevice d : adapter.getBondedDevices()) if (d.getAddress().equals(address)) return true; } catch (RuntimeException ignored) { }
        return false;
    }

    void start() {
        if (wantOn) return;
        wantOn = true;
        if (!watching) {
            IntentFilter f = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            context.registerReceiver(news, f, Context.RECEIVER_EXPORTED);
            watching = true;
        }
        if (gatt == null) scan();
    }

    void stop() {
        wantOn = false;
        hand.removeCallbacksAndMessages(null);
        endScan();
        hangUp();
        if (watching) context.unregisterReceiver(news);
        watching = false;
    }

    // ---- Finding. The brush only calls out for a short while after it was moved or switched.

    private final Runnable rescan = new Runnable() { @Override public void run() { endScan(); scan(); } };

    private void scan() {
        if (!wantOn || scanning || gatt != null) return;
        if (!on()) { out.state("Bluetooth is off"); return; }
        BluetoothLeScanner s = adapter.getBluetoothLeScanner();
        if (s == null) return;
        try {
            // Android itself hears for a filter, so other people's devices never reach the app.
            java.util.List<ScanFilter> f = new java.util.ArrayList<ScanFilter>();
            f.add(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build());
            f.add(new ScanFilter.Builder().setDeviceName("Philips Sonicare").build());
            f.add(new ScanFilter.Builder().setDeviceName("Philips OHC").build());
            s.startScan(f, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), found);
            scanning = true;
            out.state("");
            log("looking");
            // Android quietly slows a search after half an hour.
            hand.postDelayed(rescan, 10 * 60000);
        } catch (RuntimeException e) { log("! search: " + e); }
    }

    private void endScan() {
        hand.removeCallbacks(rescan);
        if (!scanning) return;
        scanning = false;
        try { BluetoothLeScanner s = adapter.getBluetoothLeScanner(); if (s != null) s.stopScan(found); } catch (RuntimeException ignored) { }
    }

    private final ScanCallback found = new ScanCallback() {
        @Override public void onScanResult(int type, final ScanResult r) {
            hand.post(new Runnable() { @Override public void run() { if (scanning && gatt == null) { endScan(); connect(r.getDevice(), r.getRssi()); } } });
        }
        @Override public void onScanFailed(final int code) {
            hand.post(new Runnable() { @Override public void run() { scanning = false; log("! search failed " + code); again(10000); } });
        }
    };

    private void again(long ms) { hand.postDelayed(new Runnable() { @Override public void run() { scan(); } }, ms); }

    // ---- Connecting

    private void connect(BluetoothDevice d, int rssi) {
        log("found one, signal " + rssi + (d.getBondState() == BluetoothDevice.BOND_BONDED ? ", paired" : ", not paired yet"));
        out.state("Connecting");
        begun = waitingForPair = false;
        writes.clear();
        retrying = false;
        gatt = d.connectGatt(context, false, talk, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, hand);
        if (gatt == null) { again(2000); return; }
        limit(20000);
    }

    private final Runnable tooLong = new Runnable() { @Override public void run() { log("! connecting took too long"); lost(); } };
    private void limit(long ms) { hand.removeCallbacks(tooLong); if (ms > 0) hand.postDelayed(tooLong, ms); }

    private void hangUp() {
        limit(0);
        if (live != null) live.condor.close();
        live = null;
        writes.clear();
        BluetoothGatt g = gatt;
        gatt = null;
        if (g != null) try { g.disconnect(); g.close(); } catch (RuntimeException ignored) { }
    }

    private void lost() {
        hangUp();
        out.ended();
        again(1000);
    }

    private final BroadcastReceiver news = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(i.getAction())) {
                int s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0);
                if (s == BluetoothAdapter.STATE_ON) scan();
                if (s == BluetoothAdapter.STATE_OFF) { scanning = false; hangUp(); out.ended(); out.state("Bluetooth is off"); }
                return;
            }
            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
            if (gatt == null || d == null || !d.equals(gatt.getDevice()) || !waitingForPair) return;
            int s = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, 0);
            if (s == BluetoothDevice.BOND_BONDED) { log("paired"); begin(); }
            else if (s == BluetoothDevice.BOND_NONE) { log("! pairing refused"); lost(); }
        }
    };

    private void begin() {
        if (gatt == null || begun) return;
        begun = true;
        waitingForPair = false;
        limit(0);
        if (gatt.getService(SERVICE) == null) {
            log("! no Condor service here");
            hangUp();
            out.ended();
            out.state("This brush speaks another language than the 7100");
            again(30000);
            return;
        }
        live = out.connected(gatt.getDevice().getAddress());
        live.condor.start();
    }

    private final BluetoothGattCallback talk = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (g != gatt) return;
            log("link " + (state == BluetoothProfile.STATE_CONNECTED ? "up" : "down") + (status == 0 ? "" : ", status " + status));
            if (state == BluetoothProfile.STATE_CONNECTED) g.discoverServices();
            else if (state == BluetoothProfile.STATE_DISCONNECTED) lost();
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            if (g != gatt || begun || waitingForPair) return;
            if (status != 0) { log("! its services could not be read, " + status); lost(); return; }
            if (g.getDevice().getBondState() == BluetoothDevice.BOND_BONDED) { hand.postDelayed(new Runnable() { @Override public void run() { begin(); } }, 300); return; }
            waitingForPair = true;
            out.state("Tap Pair when the phone asks");
            limit(45000);
            if (g.getDevice().getBondState() == BluetoothDevice.BOND_NONE && !g.getDevice().createBond()) { log("! could not ask to pair"); lost(); }
        }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            if (g != gatt || live == null) return;
            if (status != 0) { log("! listening refused, status " + status); lost(); return; }
            live.condor.listening((int) (d.getCharacteristic().getUuid().getMostSignificantBits() >>> 32) & 0xFFFF);
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) {
            if (g != gatt || live == null) return;
            live.condor.received((int) (c.getUuid().getMostSignificantBits() >>> 32) & 0xFFFF, v, SystemClock.elapsedRealtime());
        }
    };

    // ---- Condor's wire

    @Override public void listen(final int channel) { listen(channel, 0); }

    private void listen(final int channel, final int tries) {
        final BluetoothGatt g = gatt;
        if (g == null) return;
        BluetoothGattCharacteristic c = g.getService(SERVICE).getCharacteristic(id(channel));
        BluetoothGattDescriptor d = c == null ? null : c.getDescriptor(NOTIFY);
        if (d == null) { log("! channel " + channel + " is missing"); return; }
        g.setCharacteristicNotification(c, true);
        if (g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS) return;
        if (tries < 100) hand.postDelayed(new Runnable() { @Override public void run() { if (g == gatt) listen(channel, tries + 1); } }, 20);
        else log("! channel " + channel + " cannot be listened to");
    }

    private static final class Packet { final int channel; final byte[] data; int tries; Packet(int c, byte[] d) { channel = c; data = d; } }
    private final ArrayDeque<Packet> writes = new ArrayDeque<Packet>();
    private boolean retrying;

    @Override public void write(int channel, byte[] data, boolean urgent) {
        // Late acknowledgements make the brush hang up, so they go first.
        if (urgent) writes.addFirst(new Packet(channel, data)); else writes.addLast(new Packet(channel, data));
        if (!retrying) pump();
    }

    private void pump() {
        retrying = false;
        BluetoothGatt g = gatt;
        while (g != null && g == gatt && !writes.isEmpty()) {
            Packet p = writes.peekFirst();
            BluetoothGattCharacteristic c = g.getService(SERVICE).getCharacteristic(id(p.channel));
            if (c == null) { writes.pollFirst(); continue; }
            int r = g.writeCharacteristic(c, p.data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
            if (r == BluetoothStatusCodes.SUCCESS) { writes.pollFirst(); continue; }
            // Android is still busy with the one before: the same packet once more in a moment.
            if (++p.tries > 300) { log("! a packet would not go out, " + r); lost(); return; }
            retrying = true;
            hand.postDelayed(new Runnable() { @Override public void run() { pump(); } }, 6);
            return;
        }
    }

    @Override public Object after(long ms, Runnable run) { hand.postDelayed(run, ms); return run; }
    @Override public void cancel(Object timer) { hand.removeCallbacks((Runnable) timer); }
    @Override public void log(String line) { log.add(line); }

    /** The handshake failed or the brush fell silent. */
    void drop(String why) { log("! " + why); hand.post(new Runnable() { @Override public void run() { if (gatt != null) lost(); } }); }
}

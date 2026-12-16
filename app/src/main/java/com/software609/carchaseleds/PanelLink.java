package com.software609.carchaseleds;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.util.Calendar;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

/**
 * One Bluetooth connection to one iPixel Color LED panel.
 * Every Bluetooth step runs on this panel's own worker thread, one at a time,
 * because Android only allows one step at a time per connection.
 */
@SuppressLint("MissingPermission")
final class PanelLink {

    interface Listener { void onPanelChanged(PanelLink p); }

    private static final String TAG = "EmergencyResponseSign";
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int WINDOW = 12 * 1024;          // panel takes 12 KB per window
    private static final int CHUNK_MAX = 180;

    // panel type byte -> size (from the panel's own reply)
    private static final int[] TYPE_W = {64, 96, 32, 64, 32, 64, 128, 144, 192, 48, 64, 96, 128, 96, 160, 192, 256, 320, 384, 448};
    private static final int[] TYPE_H = {64, 16, 32, 16, 16, 20, 32, 16, 16, 24, 32, 32, 32, 32, 32, 32, 32, 32, 32, 32};
    private static final int[] TYPE_FROM_BYTE = {0, 2, 4, 3, 1, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19};

    final BluetoothDevice device;
    final String address;
    final String name;
    volatile boolean connected = false;
    volatile boolean wanted = true;           // false after you tap Disconnect
    volatile String status = "connecting...";
    int w = 64, h = 16;
    byte[] lastPng;                           // what the panel shows now (for Identify)

    private final Context ctx;
    private final Listener listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final LinkedBlockingQueue<byte[]> replies = new LinkedBlockingQueue<>();
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic writeChar, notifyChar;
    private volatile int mtu = 23;
    private volatile CountDownLatch step;
    private volatile boolean stepOk;

    PanelLink(Context ctx, BluetoothDevice device, String name, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.device = device;
        this.address = device.getAddress();
        this.name = name;
        this.listener = listener;
    }

    // ---------------- Bluetooth callbacks ----------------
    private final BluetoothGattCallback callback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int newState) {
            if (newState == BluetoothProfile.STATE_CONNECTED && st == BluetoothGatt.GATT_SUCCESS) {
                done(true);
            } else {
                boolean was = connected;
                connected = false;
                status = wanted ? "dropped - reconnecting..." : "disconnected";
                done(false);
                if (was) listener.onPanelChanged(PanelLink.this);
            }
        }
        @Override public void onMtuChanged(BluetoothGatt g, int m, int st) {
            if (st == BluetoothGatt.GATT_SUCCESS) mtu = m;
            done(true);
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int st) { done(st == BluetoothGatt.GATT_SUCCESS); }
        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int st) { done(st == BluetoothGatt.GATT_SUCCESS); }
        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int st) { done(st == BluetoothGatt.GATT_SUCCESS); }
        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v != null) replies.offer(v.clone());
        }
    };

    private void done(boolean ok) {
        stepOk = ok;
        CountDownLatch l = step;
        if (l != null) l.countDown();
    }

    private boolean waitStep(long ms) {
        try {
            CountDownLatch l = step;
            return l != null && l.await(ms, TimeUnit.MILLISECONDS) && stepOk;
        } catch (InterruptedException e) {
            return false;
        }
    }

    // ---------------- connect / disconnect ----------------
    Future<Boolean> connect() {
        wanted = true;
        return worker.submit(this::doConnect);
    }

    private boolean doConnect() {
        try {
            status = "connecting...";
            listener.onPanelChanged(this);
            closeGatt();
            step = new CountDownLatch(1);
            gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE);
            if (!waitStep(15000)) return fail("could not connect");

            step = new CountDownLatch(1);
            if (gatt.requestMtu(247)) waitStep(3000);
            Thread.sleep(200);

            step = new CountDownLatch(1);
            if (!gatt.discoverServices() || !waitStep(10000)) return fail("no services found");

            writeChar = null; notifyChar = null;
            for (BluetoothGattService s : gatt.getServices()) {
                for (BluetoothGattCharacteristic c : s.getCharacteristics()) {
                    String u = c.getUuid().toString().toLowerCase();
                    if (u.startsWith("0000fa02")) writeChar = c;
                    if (u.startsWith("0000fa03")) notifyChar = c;
                }
            }
            if (writeChar == null || notifyChar == null) return fail("not an iPixel panel");

            // turn on replies from the panel
            gatt.setCharacteristicNotification(notifyChar, true);
            BluetoothGattDescriptor d = notifyChar.getDescriptor(CCCD);
            if (d != null) {
                step = new CountDownLatch(1);
                boolean started;
                if (Build.VERSION.SDK_INT >= 33) {
                    started = gatt.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothGatt.GATT_SUCCESS;
                } else {
                    d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    started = gatt.writeDescriptor(d);
                }
                if (started) waitStep(3000);
            }
            connected = true;

            // ask the panel its size
            Calendar now = Calendar.getInstance();
            replies.clear();
            write(new byte[] {8, 0, 1, (byte) 0x80, (byte) now.get(Calendar.HOUR_OF_DAY),
                    (byte) now.get(Calendar.MINUTE), (byte) now.get(Calendar.SECOND), 0});
            byte[] r = replies.poll(2000, TimeUnit.MILLISECONDS);
            if (r != null && r.length >= 5) {
                int t = r[4] & 0xFF;
                if (t >= 128 && t <= 147) {
                    int ty = TYPE_FROM_BYTE[t - 128];
                    w = TYPE_W[ty]; h = TYPE_H[ty];
                }
            }
            // switch the panel on
            sendCommandNow(new byte[] {5, 0, 7, 1, 1});
            status = w + "x" + h + " connected";
            listener.onPanelChanged(this);
            return true;
        } catch (Exception e) {
            Log.e(TAG, "connect", e);
            return fail("error: " + e.getMessage());
        }
    }

    private boolean fail(String why) {
        connected = false;
        status = why;
        closeGatt();
        listener.onPanelChanged(this);
        return false;
    }

    void disconnect() {
        wanted = false;
        connected = false;
        status = "disconnected";
        worker.submit(this::closeGatt);
    }

    private void closeGatt() {
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (Exception ignored) {}
            gatt = null;
        }
    }

    // ---------------- sending ----------------
    /** Writes one packet and waits until Android confirms it went out. */
    @SuppressWarnings("deprecation")
    private boolean write(byte[] data) throws InterruptedException {
        if (gatt == null || writeChar == null) return false;
        for (int attempt = 0; attempt < 5; attempt++) {
            step = new CountDownLatch(1);
            boolean started;
            if (Build.VERSION.SDK_INT >= 33) {
                started = gatt.writeCharacteristic(writeChar, data,
                        BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS;
            } else {
                writeChar.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                writeChar.setValue(data);
                started = gatt.writeCharacteristic(writeChar);
            }
            if (started) return waitStep(3000);
            Thread.sleep(30);                      // Bluetooth busy - try again
        }
        return false;
    }

    /** Sends a message in pieces; optionally waits for the panel's "got it" reply. */
    private boolean sendMessage(byte[] msg, boolean waitReply) throws InterruptedException {
        if (!connected) return false;
        replies.clear();
        int chunk = Math.max(20, Math.min(CHUNK_MAX, mtu - 3));
        for (int pos = 0; pos < msg.length; pos += chunk) {
            int n = Math.min(chunk, msg.length - pos);
            byte[] part = new byte[n];
            System.arraycopy(msg, pos, part, 0, n);
            if (!write(part)) return false;
        }
        if (!waitReply) return true;
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            byte[] r = replies.poll(end - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
            if (r == null) break;
            if (r.length >= 5 && r[0] == 5 && ((r[4] & 0xFF) <= 1 || (r[4] & 0xFF) == 3)) return true;
        }
        return false;
    }

    private void sendCommandNow(byte[] cmd) throws InterruptedException {
        sendMessage(cmd, true);
    }

    /** Sends a picture (PNG) to show now. Runs on this panel's worker thread. */
    Future<Boolean> sendPng(byte[] png) {
        lastPng = png;
        return worker.submit(() -> {
            if (!connected) return false;
            CRC32 crc = new CRC32();
            crc.update(png);
            long c = crc.getValue();
            int windows = (png.length + WINDOW - 1) / WINDOW;
            for (int wi = 0; wi < windows; wi++) {
                int off = wi * WINDOW;
                int len = Math.min(WINDOW, png.length - off);
                byte[] m = new byte[2 + 13 + len];
                int total = m.length;
                m[0] = (byte) total; m[1] = (byte) (total >> 8);
                m[2] = 0x02; m[3] = 0x00; m[4] = (byte) (wi == 0 ? 0x00 : 0x02);   // PNG, first/next window
                m[5] = (byte) png.length; m[6] = (byte) (png.length >> 8);
                m[7] = (byte) (png.length >> 16); m[8] = (byte) (png.length >> 24);
                m[9] = (byte) c; m[10] = (byte) (c >> 8); m[11] = (byte) (c >> 16); m[12] = (byte) (c >> 24);
                m[13] = 0x00; m[14] = 0x00;                                        // slot 0 = show now
                System.arraycopy(png, off, m, 15, len);
                if (!sendMessage(m, true)) return false;
            }
            return true;
        });
    }

    Future<Boolean> setBrightness(int level) {
        int lvl = Math.max(0, Math.min(100, level));
        return worker.submit(() -> sendMessage(new byte[] {5, 0, 4, (byte) 0x80, (byte) lvl}, true));
    }

    Future<Boolean> setPower(boolean on) {
        return worker.submit(() -> sendMessage(new byte[] {5, 0, 7, 1, (byte) (on ? 1 : 0)}, true));
    }

    void shutdown() {
        wanted = false;
        worker.submit(this::closeGatt);
        worker.shutdown();
    }
}

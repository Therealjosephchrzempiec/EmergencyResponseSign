package com.software609.carchaseleds;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Emergency Response Sign - controls two iPixel Color LED panels over Bluetooth. */
@SuppressLint({"MissingPermission", "SetTextI18n"})
public class MainActivity extends Activity implements PanelLink.Listener {

    static final String VERSION = "0.3.0";

    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());

    // Two connection slots. roleSlot[0] = slot that is "Panel 1", roleSlot[1] = "Panel 2".
    // Panels are remembered by Bluetooth address so each keeps its number.
    private final PanelLink[] slots = new PanelLink[2];
    private final int[] roleSlot = {0, 1};

    private final Map<String, BluetoothDevice> found = new LinkedHashMap<>();
    private final Map<String, String> foundNames = new LinkedHashMap<>();
    private boolean scanning = false;

    // marquee + colors
    private volatile boolean marqueeOn = false;
    private Thread marqueeThread;
    private volatile String marqueeText = "";
    private volatile int speed = 2;
    private volatile boolean stacked = false;
    private static final int COLOR = 0xFF0000;   // red only

    // views
    private Button scanBtn, sideBtn, stackBtn, mqBtn;
    private LinearLayout foundList, panelCards;
    private EditText mqText;

    private static final int BG = 0xFF111111, CARD = 0xFF1E1E1E, BTN = 0xFF2E2E2E, BLUE = 0xFF0066CC,
            RED = 0xFFAA0000, GREEN = 0xFF009955, GOLD = 0xFFAA8800;

    // =====================================================================
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("emergencyresponsesign", MODE_PRIVATE);
        stacked = prefs.getBoolean("stacked", false);
        speed = prefs.getInt("speed", 2);
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        adapter = bm != null ? bm.getAdapter() : null;
        buildUi();
        refresh();
    }

    @Override
    protected void onDestroy() {
        stopMarquee();
        stopScan();
        for (PanelLink p : slots) if (p != null) p.shutdown();
        super.onDestroy();
    }

    // =====================================================================
    // Screen
    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        TextView title = text("Emergency Response Sign", 24, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("v" + VERSION + "  ·  designed by 609Software LLC", 13, 0xFF999999));

        // 1. find panels
        root.addView(heading("1. Find panels"));
        LinearLayout c1 = card(root);
        scanBtn = button("Scan Bluetooth", GREEN, v -> startScan());
        c1.addView(scanBtn, full());
        foundList = new LinearLayout(this);
        foundList.setOrientation(LinearLayout.VERTICAL);
        c1.addView(foundList);

        // 2. panels
        root.addView(heading("2. Panels"));
        panelCards = new LinearLayout(this);
        panelCards.setOrientation(LinearLayout.VERTICAL);
        root.addView(panelCards);

        // 3. marquee
        root.addView(heading("3. Marquee (runs across both panels)"));
        LinearLayout c4 = card(root);
        LinearLayout lr = row();
        sideBtn = button("Side by side", BTN, v -> setLayout(false));
        stackBtn = button("Stacked", BTN, v -> setLayout(true));
        lr.addView(sideBtn, weight());
        lr.addView(stackBtn, weight());
        c4.addView(lr);
        c4.addView(text("Side by side: Panel 1 is on the left.  Stacked: Panel 1 is on top.", 12, 0xFF999999));
        mqText = edit("Scrolling text", 40);
        mqText.setText(prefs.getString("mq", ""));
        c4.addView(mqText, full());
        LinearLayout mr = row();
        mqBtn = button("Start", BLUE, v -> startMarquee());
        mr.addView(mqBtn, weight());
        mr.addView(button("Stop", BTN, v -> { stopMarquee(); clearPanels(); refresh(); }), weight());
        c4.addView(mr);
        c4.addView(text("Speed", 14, 0xFFCCCCCC));
        SeekBar sp = new SeekBar(this);
        sp.setMax(7);
        sp.setProgress(speed - 1);
        sp.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { speed = p + 1; prefs.edit().putInt("speed", speed).apply(); }
        });
        c4.addView(sp, full());

        // 4. brightness / power
        root.addView(heading("4. Brightness and power"));
        LinearLayout c6 = card(root);
        SeekBar br = new SeekBar(this);
        br.setMin(5);
        br.setMax(100);
        br.setProgress(prefs.getInt("bri", 80));
        br.setOnSeekBarChangeListener(new SimpleSeek() {
            @Override public void onStopTrackingTouch(SeekBar s) {
                int v = s.getProgress();
                prefs.edit().putInt("bri", v).apply();
                for (PanelLink p : slots) if (p != null && p.connected) p.setBrightness(v);
            }
        });
        c6.addView(br, full());
        LinearLayout pr = row();
        pr.addView(button("Panels on", BTN, v -> { for (PanelLink p : slots) if (p != null && p.connected) p.setPower(true); }), weight());
        pr.addView(button("Panels off", BTN, v -> { stopMarquee(); for (PanelLink p : slots) if (p != null && p.connected) p.setPower(false); }), weight());
        c6.addView(pr);

        setContentView(sv);
    }

    /** Redraws the parts of the screen that change. */
    private void refresh() {
        ui.post(() -> {
            scanBtn.setText(scanning ? "Scanning... (5 seconds)" : "Scan Bluetooth");
            scanBtn.setEnabled(!scanning);
            sideBtn.setBackground(round(stacked ? BTN : BLUE));
            stackBtn.setBackground(round(stacked ? BLUE : BTN));
            mqBtn.setText(marqueeOn ? "Running..." : "Start");

            foundList.removeAllViews();
            for (String addr : found.keySet()) {
                LinearLayout r = row();
                r.setGravity(Gravity.CENTER_VERTICAL);
                TextView t = text(foundNames.get(addr) + "\n" + addr, 14, Color.WHITE);
                r.addView(t, weight());
                int slot = slotOf(addr);
                if (slot >= 0) {
                    r.addView(text("Panel " + (roleOf(slot) + 1), 15, 0xFF99CC99));
                } else {
                    r.addView(button("Connect", BLUE, v -> connect(addr)));
                }
                foundList.addView(r);
            }
            if (found.isEmpty() && !scanning && prefs.getBoolean("scannedOnce", false)) {
                foundList.addView(text("No panels found. Close the iPixel app and make sure the panels have power.", 13, 0xFFCC9999));
            }

            panelCards.removeAllViews();
            for (int r = 0; r < 2; r++) {
                int s = roleSlot[r];
                PanelLink p = slots[s];
                LinearLayout c = card(panelCards);
                TextView h = text("Panel " + (r + 1), 17, Color.WHITE);
                h.setTypeface(Typeface.DEFAULT_BOLD);
                c.addView(h);
                if (p == null) {
                    c.addView(text("not connected", 14, 0xFFCC9999));
                    continue;
                }
                c.addView(text(p.status + "\n" + p.name + "  " + p.address, 13, p.connected ? 0xFF99CC99 : 0xFFCC9999));
                LinearLayout br = row();
                br.addView(button("Identify", GOLD, v -> identify(s)), weight());
                br.addView(button("Disconnect", BTN, v -> disconnect(s)), weight());
                c.addView(br);
            }
            if (bothConnected()) {
                LinearLayout c = card(panelCards);
                LinearLayout br = row();
                br.addView(button("Identify both", GOLD, v -> { identify(0); identify(1); }), weight());
                br.addView(button("Swap 1 / 2", BLUE, v -> swapRoles()), weight());
                c.addView(br);
                c.addView(text("Swap is remembered: each panel keeps its number next time.", 12, 0xFF999999));
            }
        });
    }

    // =====================================================================
    // Scanning
    private String[] neededPermissions() {
        if (Build.VERSION.SDK_INT >= 31)
            return new String[] {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        return new String[] {Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean hasPermissions() {
        for (String p : neededPermissions())
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (hasPermissions()) startScan();
        else toast("Bluetooth permission is needed to find the panels");
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            String n = r.getScanRecord() != null ? r.getScanRecord().getDeviceName() : null;
            if (n == null) n = r.getDevice().getName();
            if (n == null || !n.contains("LED")) return;
            String a = r.getDevice().getAddress();
            if (!found.containsKey(a)) {
                found.put(a, r.getDevice());
                foundNames.put(a, n);
                refresh();
            }
        }
        @Override public void onScanFailed(int err) { toast("Scan failed (" + err + ")"); scanning = false; refresh(); }
    };

    private void startScan() {
        if (adapter == null) { toast("This phone has no Bluetooth"); return; }
        if (!hasPermissions()) { requestPermissions(neededPermissions(), 1); return; }
        if (!adapter.isEnabled()) { startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return; }
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) { toast("Turn Bluetooth on and try again"); return; }
        // keep connected panels in the list (they stop advertising once connected)
        Map<String, BluetoothDevice> keep = new LinkedHashMap<>();
        Map<String, String> keepNames = new LinkedHashMap<>();
        for (PanelLink p : slots) if (p != null) { keep.put(p.address, p.device); keepNames.put(p.address, p.name); }
        found.clear(); foundNames.clear();
        found.putAll(keep); foundNames.putAll(keepNames);
        ScanSettings set = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build();
        scanner.startScan(null, set, scanCb);
        scanning = true;
        prefs.edit().putBoolean("scannedOnce", true).apply();
        refresh();
        ui.postDelayed(this::stopScan, 5000);
    }

    private void stopScan() {
        if (!scanning) return;
        try { if (scanner != null) scanner.stopScan(scanCb); } catch (Exception ignored) {}
        scanning = false;
        refresh();
    }

    // =====================================================================
    // Connecting and panel numbers
    private int slotOf(String addr) {
        for (int i = 0; i < 2; i++) if (slots[i] != null && slots[i].address.equals(addr)) return i;
        return -1;
    }

    private int roleOf(int slot) { return roleSlot[0] == slot ? 0 : 1; }

    private boolean bothConnected() {
        return slots[0] != null && slots[0].connected && slots[1] != null && slots[1].connected;
    }

    private void connect(String addr) {
        if (slotOf(addr) >= 0) return;
        int slot = slots[0] == null ? 0 : (slots[1] == null ? 1 : -1);
        if (slot < 0) { toast("Two panels are already connected. Disconnect one first."); return; }
        stopScan();
        PanelLink p = new PanelLink(this, found.get(addr), foundNames.get(addr), this);
        slots[slot] = p;
        updateRoles();
        refresh();
        new Thread(() -> {
            boolean ok = waitFor(p.connect(), 40);
            if (ok) {
                updateRoles();
                saveRoles();
                p.setBrightness(prefs.getInt("bri", 80));
                // start from a blank panel so old pictures do not show
                waitFor(p.sendPng(PixelArt.png(new PixelArt.Frame(p.w, p.h))), 10);
                refresh();
                identify(slot);
            } else {
                toast("Could not connect: " + p.status);
                if (slots[slot] == p) slots[slot] = null;
                p.shutdown();
                refresh();
            }
        }).start();
    }

    private void disconnect(int slot) {
        PanelLink p = slots[slot];
        if (p == null) return;
        slots[slot] = null;
        p.shutdown();
        if (marqueeOn && !anyConnected()) stopMarquee();
        refresh();
    }

    private boolean anyConnected() {
        for (PanelLink p : slots) if (p != null && p.connected) return true;
        return false;
    }

    /** Puts each connected panel in its remembered position. */
    private void updateRoles() {
        String r1 = prefs.getString("r1", ""), r2 = prefs.getString("r2", "");
        for (int s = 0; s < 2; s++) {
            if (slots[s] == null) continue;
            if (slots[s].address.equals(r1)) { roleSlot[0] = s; roleSlot[1] = 1 - s; return; }
            if (slots[s].address.equals(r2)) { roleSlot[1] = s; roleSlot[0] = 1 - s; return; }
        }
    }

    private void saveRoles() {
        SharedPreferences.Editor e = prefs.edit();
        PanelLink p1 = slots[roleSlot[0]], p2 = slots[roleSlot[1]];
        if (p1 != null) e.putString("r1", p1.address);
        if (p2 != null) e.putString("r2", p2.address);
        if (p1 != null && p1.address.equals(prefs.getString("r2", ""))) e.putString("r2", p2 != null ? p2.address : "");
        if (p2 != null && p2.address.equals(prefs.getString("r1", ""))) e.putString("r1", p1 != null ? p1.address : "");
        e.apply();
    }

    private void swapRoles() {
        int t = roleSlot[0]; roleSlot[0] = roleSlot[1]; roleSlot[1] = t;
        saveRoles();
        refresh();
        boolean was = marqueeOn;
        stopMarquee();
        identify(0); identify(1);
        if (was) ui.postDelayed(this::startMarquee, 3000);
    }

    @Override
    public void onPanelChanged(PanelLink p) {
        refresh();
        // reconnect a panel that dropped by itself
        if (!p.connected && p.wanted && slotOf(p.address) >= 0 && !p.status.startsWith("connecting")) {
            ui.postDelayed(() -> {
                if (!p.connected && p.wanted && slotOf(p.address) >= 0) new Thread(() -> waitFor(p.connect(), 40)).start();
            }, 4000);
        }
    }

    /** Shows "P1" / "P2" on a panel for 2.5 seconds, then puts back what it showed. */
    private void identify(int slot) {
        PanelLink p = slots[slot];
        if (p == null || !p.connected) return;
        new Thread(() -> {
            byte[] before = p.lastPng;
            PixelArt.Frame f = PixelArt.centeredText(p.w, p.h, "P" + (roleOf(slot) + 1), 0xFFC800);
            waitFor(p.sendPng(PixelArt.png(f)), 10);
            sleep(2500);
            byte[] back = before != null ? before : PixelArt.png(new PixelArt.Frame(p.w, p.h));
            waitFor(p.sendPng(back), 10);
        }).start();
    }

    // =====================================================================
    // Text and marquee
    private int currentColor(int step) { return COLOR; }

    /** Makes every connected panel blank (black). */
    private void clearPanels() {
        for (PanelLink p : slots)
            if (p != null && p.connected) p.sendPng(PixelArt.png(new PixelArt.Frame(p.w, p.h)));
    }

    private void setLayout(boolean st) {
        stacked = st;
        prefs.edit().putBoolean("stacked", st).apply();
        refresh();
        if (marqueeOn) startMarquee();
    }

    private void startMarquee() {
        String t = mqText.getText().toString().trim();
        if (t.isEmpty()) { toast("Type some text first"); return; }
        if (!anyConnected()) { toast("Connect a panel first"); return; }
        prefs.edit().putString("mq", t).apply();
        stopMarquee();
        marqueeText = t;
        marqueeOn = true;
        marqueeThread = new Thread(this::marqueeLoop);
        marqueeThread.start();
        refresh();
    }

    private void stopMarquee() {
        marqueeOn = false;
        Thread th = marqueeThread;
        if (th != null && th != Thread.currentThread()) {
            try { th.join(3000); } catch (InterruptedException ignored) {}
        }
        marqueeThread = null;
    }

    /** Each step draws both panels as parts of one sign, then sends both at the same time. */
    private void marqueeLoop() {
        int offset = Integer.MIN_VALUE;
        int stepCount = 0;
        while (marqueeOn) {
            List<PanelLink> order = new ArrayList<>();
            for (int r = 0; r < 2; r++) {
                PanelLink p = slots[roleSlot[r]];
                if (p != null && p.connected) order.add(p);
            }
            if (order.isEmpty()) { sleep(300); continue; }

            int W = 0, H = 0;
            for (PanelLink p : order) {
                if (stacked) { W = Math.max(W, p.w); H += p.h; }
                else { W += p.w; H = Math.max(H, p.h); }
            }
            int scale = Math.max(1, Math.min(4, H / 10));     // 20 px -> 2x letters, 40 px -> 4x
            String txt = marqueeText;
            int tw = PixelArt.textWidth(txt, scale);
            if (offset == Integer.MIN_VALUE) offset = W;
            int col = currentColor(stepCount);
            int y0 = (H - 8 * scale) / 2;

            List<Future<Boolean>> sends = new ArrayList<>();
            int segX = 0, segY = 0;
            for (PanelLink p : order) {
                PixelArt.Frame f = new PixelArt.Frame(p.w, p.h);
                PixelArt.drawText(f, txt, offset - segX, y0 - segY, scale, col);
                sends.add(p.sendPng(PixelArt.png(f)));
                if (stacked) segY += p.h; else segX += p.w;
            }
            for (Future<Boolean> s : sends) waitFor(s, 8);

            offset -= speed;
            if (offset < -tw) offset = W;
            stepCount++;
            sleep(15);
        }
        ui.post(this::refresh);
    }

    // =====================================================================
    // Small helpers
    private static boolean waitFor(Future<Boolean> f, int seconds) {
        try { Boolean b = f.get(seconds, TimeUnit.SECONDS); return b != null && b; }
        catch (Exception e) { return false; }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private void toast(String s) { ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable round(int c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(c);
        d.setCornerRadius(dp(10));
        return d;
    }

    private TextView text(String s, int sp, int c) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(c);
        t.setPadding(0, dp(3), 0, dp(3));
        return t;
    }

    private TextView heading(String s) {
        TextView t = text(s, 17, 0xFFCCCCCC);
        t.setPadding(0, dp(16), 0, dp(6));
        return t;
    }

    private Button button(String s, int c, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(Color.WHITE);
        b.setBackground(round(c));
        b.setPadding(dp(8), dp(12), dp(8), dp(12));
        b.setOnClickListener(l);
        return b;
    }

    private EditText edit(String hint, int max) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setTextSize(17);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(0xFF777777);
        e.setBackground(round(0xFF2A2A2A));
        e.setPadding(dp(12), dp(12), dp(12), dp(12));
        e.setFilters(new InputFilter[] {new InputFilter.LengthFilter(max)});
        return e;
    }

    private LinearLayout card(ViewGroup parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD));
        int p = dp(12);
        c.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(0, dp(4), 0, dp(4));
        return r;
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private LinearLayout.LayoutParams full() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(4), 0, dp(4));
        return lp;
    }

    private abstract static class SimpleSeek implements SeekBar.OnSeekBarChangeListener {
        @Override public void onProgressChanged(SeekBar s, int p, boolean u) {}
        @Override public void onStartTrackingTouch(SeekBar s) {}
        @Override public void onStopTrackingTouch(SeekBar s) {}
    }
}

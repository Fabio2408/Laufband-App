package de.fabio.hg6puls;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Tacho und Steuerung des Laufbands von der Uhr aus.
 * Verbindet sich wie die Telefon-App mit dem FTMS-Dienst (0x1826) und sendet dieselben Befehle.
 * Das Höchsttempo folgt dem Bereich, den das Band selbst meldet (0x2AD4) – es wird nichts erzwungen.
 */
public class TreadmillActivity extends Activity {
    static UUID uuid(int id) {
        return UUID.fromString(String.format("%08x-0000-1000-8000-00805f9b34fb", id));
    }

    static final UUID FTMS = uuid(0x1826);
    static final UUID CONTROL = uuid(0x2ad9);   // Steuerpunkt (schreiben, Indicate)
    static final UUID DATA = uuid(0x2acd);      // Laufbanddaten (Notify)
    static final UUID RANGE = uuid(0x2ad4);     // Tempobereich (lesen)
    static final UUID STATUS = uuid(0x2ada);    // Maschinenstatus (Notify)
    static final UUID CCCD = uuid(0x2902);
    static final String NAME_PREFIX = "CITYSPORTS";
    static final String ADDR_KEY = "hg6.laufband.adresse";

    static final int STEP = 50;                 // 0,5 km/h in 0,01-Einheiten
    static final long SCAN_MS = 15000;
    static final long ECHO_MS = 2000;           // eigene Befehle kommen verspätet als Status zurück

    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothAdapter adapter;
    private BluetoothLeScanner scanner;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic control, rangeChar;
    private boolean scanning = false;

    // Alles in 0,01 km/h
    private int speed = 0;          // aktuelles Tempo vom Band
    private int target = 0;         // Soll
    private int minSpd = 100, maxSpd = 600;
    private boolean connected = false, running = false, controlAsked = false;
    private long lastSetAt = 0;
    private String note = "Verbinde …";

    // GATT-Operationen nacheinander ausführen
    private final ArrayDeque<Runnable> ops = new ArrayDeque<>();
    private boolean opBusy = false;

    private GaugeView gauge;
    private TextView noteView, targetView;
    private Button minus, plus, startStop;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int w = getResources().getDisplayMetrics().widthPixels;
        int pad = Math.round(w * 0.06f);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B1A33);

        gauge = new GaugeView(this);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(
                Math.round(w * 0.74f), Math.round(w * 0.74f), Gravity.CENTER);
        root.addView(gauge, gp);

        noteView = label(12, 0xFF9AA4B2);
        noteView.setPadding(pad, Math.round(w * 0.10f), pad, 0);
        root.addView(noteView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        targetView = label(13, 0xFFC9D1DC);
        targetView.setPadding(0, Math.round(w * 0.34f), 0, 0);
        root.addView(targetView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        minus = round("−", 0xFF2C3440);
        minus.setOnClickListener(v -> change(-STEP));
        root.addView(minus, new FrameLayout.LayoutParams(
                Math.round(w * 0.17f), Math.round(w * 0.17f), Gravity.START | Gravity.CENTER_VERTICAL));

        plus = round("+", 0xFF2C3440);
        plus.setOnClickListener(v -> change(STEP));
        root.addView(plus, new FrameLayout.LayoutParams(
                Math.round(w * 0.17f), Math.round(w * 0.17f), Gravity.END | Gravity.CENTER_VERTICAL));

        startStop = new Button(this);
        startStop.setAllCaps(false);
        startStop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        startStop.setTextColor(0xFFFFFFFF);
        startStop.setMinWidth(Math.round(w * 0.42f));
        startStop.setOnClickListener(v -> toggleRun());
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sp.bottomMargin = Math.round(w * 0.05f);
        root.addView(startStop, sp);

        setContentView(root);
        render();
    }

    private TextView label(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private Button round(String text, int color) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setTextColor(0xFFFFFFFF);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        b.setBackground(g);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------- Verbindung ----------

    @Override
    protected void onResume() {
        super.onResume();
        String[] need = missing();
        if (need.length > 0) {
            requestPermissions(need, 1);
            return;
        }
        connect();
    }

    @Override
    protected void onPause() {
        stopScan();
        closeGatt();
        super.onPause();
    }

    private String[] missing() {
        if (Build.VERSION.SDK_INT < 31) return new String[0];
        java.util.List<String> out = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
            out.add(Manifest.permission.BLUETOOTH_SCAN);
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            out.add(Manifest.permission.BLUETOOTH_CONNECT);
        return out.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (missing().length == 0) connect();
        else setNote("Ohne Bluetooth-Berechtigung geht es nicht.");
    }

    private void connect() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            setNote("Bluetooth ist aus.");
            return;
        }
        // Bekanntes Band direkt verbinden, sonst suchen
        String addr = getPreferences(Context.MODE_PRIVATE).getString(ADDR_KEY, null);
        if (addr != null) {
            try {
                open(adapter.getRemoteDevice(addr));
                return;
            } catch (IllegalArgumentException e) { /* Adresse ungültig, dann suchen */ }
        }
        scan();
    }

    private void scan() {
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            setNote("Suche nicht möglich.");
            return;
        }
        setNote("Suche Laufband …");
        scanning = true;
        try {
            scanner.startScan(scanCb);
        } catch (SecurityException e) {
            setNote("Keine Scan-Berechtigung.");
            return;
        }
        handler.postDelayed(() -> {
            if (scanning && !connected) {
                stopScan();
                setNote("Kein Laufband gefunden. Band an und in der Nähe?");
            }
        }, SCAN_MS);
    }

    private void stopScan() {
        if (scanner != null && scanning) {
            try { scanner.stopScan(scanCb); } catch (SecurityException e) { /* egal */ }
        }
        scanning = false;
    }

    private final ScanCallback scanCb = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult result) {
            BluetoothDevice d = result.getDevice();
            boolean ftms = result.getScanRecord() != null
                    && result.getScanRecord().getServiceUuids() != null
                    && result.getScanRecord().getServiceUuids().contains(new android.os.ParcelUuid(FTMS));
            String name = null;
            try { name = d.getName(); } catch (SecurityException e) { /* egal */ }
            boolean byName = name != null && name.toUpperCase().startsWith(NAME_PREFIX);
            if (!ftms && !byName) return;
            stopScan();
            open(d);
        }

        @Override
        public void onScanFailed(int code) {
            handler.post(() -> setNote("Suche fehlgeschlagen (" + code + ")."));
        }
    };

    private void open(BluetoothDevice d) {
        setNote("Verbinde …");
        try {
            gatt = d.connectGatt(this, false, cb, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            setNote("Keine Verbindungsberechtigung.");
        }
    }

    private void closeGatt() {
        ops.clear();
        opBusy = false;
        controlAsked = false;
        connected = false;
        control = rangeChar = null;
        if (gatt != null) {
            try { gatt.disconnect(); gatt.close(); } catch (SecurityException e) { /* egal */ }
            gatt = null;
        }
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED) {
                try { g.discoverServices(); } catch (SecurityException e) { /* egal */ }
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                handler.post(() -> {
                    boolean war = connected;
                    connected = false;
                    running = false;
                    control = null;
                    setNote(war ? "Verbindung getrennt. Band läuft eventuell weiter!" : "Nicht verbunden.");
                });
            }
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            BluetoothGattService s = g.getService(FTMS);
            if (s == null) {
                handler.post(() -> setNote("Kein Laufband-Dienst gefunden."));
                return;
            }
            control = s.getCharacteristic(CONTROL);
            rangeChar = s.getCharacteristic(RANGE);
            BluetoothGattCharacteristic data = s.getCharacteristic(DATA);
            BluetoothGattCharacteristic st = s.getCharacteristic(STATUS);
            // Adresse merken, damit wir beim nächsten Mal direkt verbinden
            try {
                getPreferences(Context.MODE_PRIVATE).edit().putString(ADDR_KEY, g.getDevice().getAddress()).apply();
            } catch (Exception e) { /* egal */ }
            handler.post(() -> {
                connected = true;
                setNote("Verbunden");
                if (control != null) enableNotify(control, true);   // Indicate
                if (data != null) enableNotify(data, false);
                if (st != null) enableNotify(st, false);
                if (rangeChar != null) enqueue(() -> read(rangeChar));
                if (control != null) enqueue(() -> write(control, new byte[]{0x00}));   // Steuerung anfordern
                controlAsked = true;
            });
        }

        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (RANGE.equals(c.getUuid())) applyRange(c.getValue());
            opDone();
        }

        // Ab Android 13 wird diese Variante aufgerufen, nicht die obere
        @Override
        public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value, int status) {
            if (RANGE.equals(c.getUuid())) applyRange(value);
            opDone();
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            opDone();
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            opDone();
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            route(c.getUuid(), value);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            route(c.getUuid(), c.getValue());
        }
    };

    private void route(UUID id, byte[] v) {
        if (v == null) return;
        if (DATA.equals(id)) handler.post(() -> onData(v));
        else if (STATUS.equals(id)) handler.post(() -> onStatus(v));
    }

    // ---------- Daten vom Band ----------

    private int u16(byte[] v, int i) {
        return (v[i] & 0xff) | ((v[i + 1] & 0xff) << 8);
    }

    private void onData(byte[] v) {
        // Flag-Bit 0 = 0: aktuelles Tempo enthalten (Bytes 2-3, 0,01 km/h)
        if (v.length >= 4 && (u16(v, 0) & 1) == 0) {
            speed = u16(v, 2);
            if (speed > 0) running = true;
            render();
        }
    }

    private void onStatus(byte[] v) {
        if (v.length < 1) return;
        int op = v[0] & 0xff;
        if (op == 0x02 || op == 0x03) {             // gestoppt/pausiert bzw. Sicherheitsschlüssel
            running = false;
        } else if (op == 0x04) {                     // gestartet
            running = true;
            if (rangeChar != null) enqueue(() -> read(rangeChar));   // Modus kann wechseln
        } else if (op == 0x05 && v.length >= 3) {    // Tempo geändert (auch per Fernbedienung)
            int kmh = u16(v, 1);
            if (running && kmh >= minSpd && SystemClock.elapsedRealtime() - lastSetAt >= ECHO_MS) target = kmh;
        }
        render();
    }

    private void applyRange(byte[] v) {
        if (v == null || v.length < 4) return;
        int lo = u16(v, 0), hi = u16(v, 2);
        if (lo > 0 && hi > lo) {
            minSpd = lo;
            maxSpd = hi;
            if (target > maxSpd) target = maxSpd;
            handler.post(this::render);
        }
    }

    // ---------- Befehle ----------

    private void toggleRun() {
        if (!connected || control == null) return;
        if (running) {
            running = false;
            render();
            enqueue(() -> write(control, new byte[]{0x08, 0x01}));   // Stopp
        } else {
            running = true;
            target = minSpd;
            lastSetAt = 0;
            render();
            if (!controlAsked) { enqueue(() -> write(control, new byte[]{0x00})); controlAsked = true; }
            enqueue(() -> write(control, new byte[]{0x07}));         // Start
            if (rangeChar != null) enqueue(() -> read(rangeChar));
        }
    }

    private void change(int delta) {
        if (!connected || control == null || !running) return;
        int t = target + delta;
        if (t < minSpd) t = minSpd;
        if (t > maxSpd) t = maxSpd;
        if (t == target) return;
        target = t;
        lastSetAt = SystemClock.elapsedRealtime();
        render();
        enqueue(() -> write(control, new byte[]{0x02, (byte) (target & 0xff), (byte) (target >> 8)}));
    }

    // ---------- GATT-Warteschlange ----------

    private void enqueue(Runnable op) {
        ops.add(op);
        if (!opBusy) nextOp();
    }

    private void nextOp() {
        Runnable op = ops.poll();
        if (op == null) { opBusy = false; return; }
        opBusy = true;
        op.run();
    }

    private void opDone() {
        handler.post(this::nextOp);
    }

    private void enableNotify(BluetoothGattCharacteristic c, boolean indicate) {
        enqueue(() -> {
            try {
                gatt.setCharacteristicNotification(c, true);
                BluetoothGattDescriptor d = c.getDescriptor(CCCD);
                if (d == null) { opDone(); return; }
                byte[] val = indicate ? BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                        : BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;
                if (Build.VERSION.SDK_INT >= 33) {
                    gatt.writeDescriptor(d, val);
                } else {
                    d.setValue(val);
                    gatt.writeDescriptor(d);
                }
            } catch (SecurityException e) { opDone(); }
        });
    }

    private void write(BluetoothGattCharacteristic c, byte[] value) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            } else {
                c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
                c.setValue(value);
                gatt.writeCharacteristic(c);
            }
        } catch (SecurityException e) { opDone(); }
    }

    private void read(BluetoothGattCharacteristic c) {
        try { gatt.readCharacteristic(c); } catch (SecurityException e) { opDone(); }
    }

    // ---------- Anzeige ----------

    private void setNote(String s) {
        note = s;
        render();
    }

    private String fmt(int hundredths) {
        return String.format(java.util.Locale.GERMANY, "%.1f", hundredths / 100.0);
    }

    private void render() {
        boolean on = connected && running;
        gauge.set(speed, maxSpd, connected);
        noteView.setText(note);
        targetView.setText(connected && running ? "Ziel " + fmt(target) + " km/h" : "");
        startStop.setText(running ? "Stopp" : "Start");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(!connected ? 0xFF3A4453 : running ? 0xFFC62828 : 0xFF2E7D32);
        startStop.setBackground(bg);
        startStop.setEnabled(connected);
        minus.setEnabled(on);
        plus.setEnabled(on);
        minus.setAlpha(on ? 1f : 0.4f);
        plus.setAlpha(on ? 1f : 0.4f);
    }

    /** Runder Tacho: Bogen plus großes Tempo in der Mitte, im Stil der Telefon-App. */
    static class GaugeView extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint num = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private int speed = 0, max = 600;
        private boolean connected = false;

        GaugeView(Context c) {
            super(c);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeCap(Paint.Cap.ROUND);
            track.setColor(0xFF26324A);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            arc.setColor(0xFF35E4FF);
            num.setColor(0xFFFFFFFF);
            num.setTextAlign(Paint.Align.CENTER);
            num.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            unit.setColor(0xFF9AA4B2);
            unit.setTextAlign(Paint.Align.CENTER);
        }

        void set(int speed, int max, boolean connected) {
            this.speed = speed;
            this.max = max > 0 ? max : 600;
            this.connected = connected;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float size = Math.min(w, h);
            float stroke = size * 0.07f;
            track.setStrokeWidth(stroke);
            arc.setStrokeWidth(stroke);
            float r = size / 2f - stroke;
            float cx = w / 2f, cy = h / 2f;
            box.set(cx - r, cy - r, cx + r, cy + r);
            float startA = 135f, sweep = 270f;
            c.drawArc(box, startA, sweep, false, track);
            float frac = Math.max(0f, Math.min(1f, speed / (float) max));
            if (connected && frac > 0f) c.drawArc(box, startA, sweep * frac, false, arc);

            num.setTextSize(size * 0.30f);
            String s = connected ? String.format(java.util.Locale.GERMANY, "%.1f", speed / 100.0) : "–";
            float baseline = cy - (num.ascent() + num.descent()) / 2f - size * 0.03f;
            c.drawText(s, cx, baseline, num);
            unit.setTextSize(size * 0.10f);
            c.drawText("km/h", cx, baseline + size * 0.16f, unit);
        }
    }
}

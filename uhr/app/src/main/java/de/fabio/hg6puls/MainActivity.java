package de.fabio.hg6puls;

import android.Manifest;
import androidx.activity.ComponentActivity;
import android.view.View;
import android.widget.FrameLayout;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Ein Bildschirm: Puls, Zustand, Start/Stopp und darunter das Protokoll. */
public class MainActivity extends ComponentActivity implements Ambient.Screen {
    static final String READ_HEART_RATE = "android.permission.health.READ_HEART_RATE";
    // Ursprünglicher Bluetooth-Name dieser Uhr; eine andere App hatte ihn auf „CyferBLETX_303“ geändert
    static final String ORIGINAL_NAME = "Galaxy Watch8 (3KAX)";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView bpmView, stateView, logView;
    private Button button, renameButton, modeButton, remoteButton, tachoButton;
    private TextView modeLabel;
    private TextView nameView;
    private String hint = null;
    // Gedimmte Ansicht (Always-On)
    private ScrollView scroll;
    private LinearLayout ambientBox;
    private TextView ambientBpm, ambientState;
    private boolean ambient = false;



    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        int pad = Math.round(w * 0.13f);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setGravity(Gravity.CENTER);
        top.setMinimumHeight(h);
        top.setPadding(pad, pad / 2, pad, pad / 2);

        TextView label = text("Puls", 13, 0xFF9AA4B2);
        bpmView = text("–", 46, 0xFFFFFFFF);
        bpmView.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        stateView = text("", 13, 0xFFC9D1DC);
        stateView.setPadding(0, dp(2), 0, dp(10));

        button = new Button(this);
        button.setAllCaps(false);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        button.setTextColor(0xFFFFFFFF);
        button.setMinWidth(Math.round(w * 0.5f));
        button.setOnClickListener(v -> toggle());

        Button tacho = new Button(this);
        tachoButton = tacho;
        tacho.setAllCaps(false);
        tacho.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tacho.setTextColor(0xFFFFFFFF);
        tacho.setText("Laufband steuern");
        GradientDrawable tb = new GradientDrawable();
        tb.setCornerRadius(dp(22));
        tb.setColor(0xFF1C2838);
        tacho.setBackground(tb);
        tacho.setOnClickListener(v -> startActivity(new Intent(this, TreadmillActivity.class)));

        top.addView(label);
        top.addView(bpmView);
        top.addView(stateView);
        top.addView(button);
        top.addView(tacho);
        modeLabel = text("", 12, 0xFF9AA4B2);
        top.addView(modeLabel);

        logView = text("", 10, 0xFF7F8A99);
        logView.setGravity(Gravity.START);
        logView.setPadding(pad, 0, pad, pad);

        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setBackgroundColor(0xFF000000);
        all.addView(top);
        nameView = text("", 11, 0xFF9AA4B2);
        nameView.setPadding(pad, dp(8), pad, dp(4));
        renameButton = new Button(this);
        renameButton.setAllCaps(false);
        renameButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        renameButton.setTextColor(0xFFFFFFFF);
        renameButton.setText("Namen zurücksetzen");
        GradientDrawable rb = new GradientDrawable();
        rb.setCornerRadius(dp(20));
        rb.setColor(0xFF2C3440);
        renameButton.setBackground(rb);
        renameButton.setOnClickListener(v -> resetName());
        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        nameBox.setGravity(Gravity.CENTER);
        nameBox.setPadding(0, 0, 0, dp(12));
        nameBox.addView(nameView);
        nameBox.addView(renameButton);
        all.addView(nameBox);
        modeButton = new Button(this);
        modeButton.setAllCaps(false);
        modeButton.setOnClickListener(v -> {
            boolean next = !WatchMode.combined(this);
            new android.app.AlertDialog.Builder(this)
                .setTitle(next ? "Kombinationsmodus" : "Standardmodus")
                .setMessage("Bluetooth wird getrennt. Nur bei stillstehendem Laufband wechseln. Danach die gewünschten Funktionen neu starten.")
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Wechseln", (dialog, which) -> {
                    hint=null; WatchMode.change(this,next); show();
                }).show();
        });
        all.addView(modeButton);
        remoteButton = new Button(this);
        remoteButton.setAllCaps(false);
        remoteButton.setText("AS20 Fernbedienung");
        remoteButton.setOnClickListener(v -> {
            if(WatchMode.combined(this) && !WatchMode.switching) startActivity(new Intent(this,RemoteActivity.class));
        });
        all.addView(remoteButton);

        String version = "";
        try {
            version = " · Version " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            // ohne Versionsangabe
        }
        all.addView(text("Protokoll" + version, 11, 0xFF9AA4B2));
        all.addView(logView);

        scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF000000);
        scroll.addView(all);

        // Gedimmte Ansicht: nur Puls und Zustand, grau auf Schwarz, ohne Tasten
        ambientBox = new LinearLayout(this);
        ambientBox.setOrientation(LinearLayout.VERTICAL);
        ambientBox.setGravity(Gravity.CENTER);
        ambientBox.addView(text("Puls", 13, 0xFF6E6E6E));
        ambientBpm = text("–", 46, 0xFFB4B4B4);
        ambientBpm.setTypeface(Typeface.create("sans-serif-condensed", Typeface.NORMAL));
        ambientBox.addView(ambientBpm);
        ambientState = text("", 12, 0xFF6E6E6E);
        ambientState.setPadding(pad, dp(2), pad, 0);
        ambientBox.addView(ambientState);
        ambientBox.setVisibility(View.GONE);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.addView(scroll);
        root.addView(ambientBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        Ambient.attach(this, this);
    }

    @Override
    public void ambient(boolean on) {
        ambient = on;
        scroll.setVisibility(on ? View.GONE : View.VISIBLE);
        ambientBox.setVisibility(on ? View.VISIBLE : View.GONE);
        if (!on) Ambient.unshift(ambientBox);
        show();
    }

    @Override
    public void ambientTick() {
        Ambient.shift(ambientBox);
        show();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        WatchMode.showing(this, MainActivity.class);
        if(!WatchMode.combined(this) && !WatchMode.anyActive() && !WatchMode.switching && (Build.VERSION.SDK_INT<31 || granted(Manifest.permission.BLUETOOTH_CONNECT))) WatchMode.restoreStandardName(this);
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            show();
            handler.postDelayed(this, ambient ? 2000 : 1000);
        }
    };

    private void show() {
        boolean on = WatchMode.running(this);
        boolean combo = WatchMode.combined(this);
        boolean changing = WatchMode.switching;
        modeLabel.setText(combo ? "Modus: Puls + AS20" : "Modus: Standard");
        modeButton.setText(changing ? "Bluetooth wird getrennt …" : combo ? "Zum Standardmodus" : "Zum Kombinationsmodus");
        modeButton.setEnabled(!changing);
        button.setEnabled(!changing);
        tachoButton.setEnabled(!changing);
        remoteButton.setVisibility(combo ? android.view.View.VISIBLE : android.view.View.GONE);
        remoteButton.setEnabled(!changing);
        boolean fresh = WatchMode.bpm(this) > 0 && System.currentTimeMillis() - WatchMode.bpmAt(this) < PulseService.STALE_MS;
        String pulse = on && fresh && WatchMode.contact(this) ? String.valueOf(WatchMode.bpm(this)) : "–";
        if (ambient) {
            ambientBpm.setText(pulse);
            ambientState.setText(on ? WatchMode.state(this) : "Puls wird nicht gesendet");
            return;
        }
        bpmView.setText(pulse);

        stateView.setText(hint != null ? hint : on ? WatchMode.state(this) : "Tippe auf Start, um den Puls zu senden.");
        button.setText(on ? "Stopp" : "Start");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(on ? 0xFFC62828 : 0xFF2E7D32);
        button.setBackground(bg);
        logView.setText(String.join("\n", WatchMode.lines(this,30)));
        String name = btName();
        nameView.setText(name == null ? "" : "Bluetooth-Name: " + name);
        renameButton.setVisibility(!WatchMode.anyActive() && !changing && name != null && !ORIGINAL_NAME.equals(name) ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    private BluetoothAdapter adapter() {
        BluetoothManager m = getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }

    private String btName() {
        try {
            BluetoothAdapter a = adapter();
            return a == null ? null : a.getName();
        } catch (SecurityException e) {
            return null;                        // ohne Bluetooth-Berechtigung nicht lesbar
        }
    }

    // Bluetooth-Namen der Uhr auf den ursprünglichen Namen zurücksetzen
    private void resetName() {
        if(WatchMode.anyActive() || WatchMode.switching) return;
        if (Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 2);
            return;
        }
        try {
            BluetoothAdapter a = adapter();
            boolean ok = a != null && a.setName(ORIGINAL_NAME);
            PulseService.note(ok ? "Bluetooth-Name zurückgesetzt auf " + ORIGINAL_NAME : "Name ließ sich nicht ändern");
        } catch (SecurityException e) {
            PulseService.note("Name ändern nicht erlaubt: " + e.getMessage());
        }
        handler.postDelayed(this::show, 800);
    }

    private void toggle() {
        if(WatchMode.switching) return;
        hint = null;
        if (WatchMode.running(this)) {
            WatchMode.stopPulse(this);
            handler.postDelayed(this::show, 200);
            return;
        }
        String[] missing = missing();
        if (missing.length > 0) {
            requestPermissions(missing, 1);
            return;
        }
        start();
    }

    private void start() {
        WatchMode.startPulse(this);
        handler.postDelayed(this::show, 300);
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean heartGranted() {
        return granted(Manifest.permission.BODY_SENSORS) || (Build.VERSION.SDK_INT >= 36 && granted(READ_HEART_RATE));
    }

    private String[] missing() {
        List<String> out = new ArrayList<>();
        if (!heartGranted()) {
            out.add(Manifest.permission.BODY_SENSORS);
            if (Build.VERSION.SDK_INT >= 36) out.add(READ_HEART_RATE);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (!granted(Manifest.permission.BLUETOOTH_ADVERTISE)) out.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            if (!granted(Manifest.permission.BLUETOOTH_CONNECT)) out.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            out.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        return out.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == 2) {
            if (granted(Manifest.permission.BLUETOOTH_CONNECT)) resetName();
            return;
        }
        boolean bt = Build.VERSION.SDK_INT < 31
                || (granted(Manifest.permission.BLUETOOTH_ADVERTISE) && granted(Manifest.permission.BLUETOOTH_CONNECT));
        if (heartGranted() && bt) {
            start();                        // Benachrichtigungen sind nett, aber nicht nötig
        } else {
            hint = !heartGranted() ? "Ohne Puls-Berechtigung geht es nicht. Bitte erlauben."
                    : "Ohne Bluetooth-Berechtigung geht es nicht. Bitte erlauben.";
            PulseService.note(hint);
            show();
        }
    }
}

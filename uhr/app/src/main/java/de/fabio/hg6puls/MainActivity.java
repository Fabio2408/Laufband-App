package de.fabio.hg6puls;

import android.Manifest;
import android.app.Activity;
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
public class MainActivity extends Activity {
    static final String READ_HEART_RATE = "android.permission.health.READ_HEART_RATE";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView bpmView, stateView, logView;
    private Button button;
    private String hint = null;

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

        top.addView(label);
        top.addView(bpmView);
        top.addView(stateView);
        top.addView(button);

        logView = text("", 10, 0xFF7F8A99);
        logView.setGravity(Gravity.START);
        logView.setPadding(pad, 0, pad, pad);

        LinearLayout all = new LinearLayout(this);
        all.setOrientation(LinearLayout.VERTICAL);
        all.setBackgroundColor(0xFF000000);
        all.addView(top);
        String version = "";
        try {
            version = " · Version " + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            // ohne Versionsangabe
        }
        all.addView(text("Protokoll" + version, 11, 0xFF9AA4B2));
        all.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF000000);
        scroll.addView(all);
        setContentView(scroll);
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
            handler.postDelayed(this, 1000);
        }
    };

    private void show() {
        boolean on = PulseService.running;
        boolean fresh = PulseService.bpm > 0 && System.currentTimeMillis() - PulseService.bpmAt < PulseService.STALE_MS;
        bpmView.setText(on && fresh && PulseService.contact ? String.valueOf(PulseService.bpm) : "–");
        stateView.setText(hint != null ? hint : on ? PulseService.state : "Tippe auf Start, um den Puls zu senden.");
        button.setText(on ? "Stopp" : "Start");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(on ? 0xFFC62828 : 0xFF2E7D32);
        button.setBackground(bg);
        logView.setText(String.join("\n", PulseService.lines(30)));
    }

    private void toggle() {
        hint = null;
        if (PulseService.running) {
            stopService(new Intent(this, PulseService.class));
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
        startForegroundService(new Intent(this, PulseService.class));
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

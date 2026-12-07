package de.fabio.hg6puls;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Tacho und Steuerung des Laufbands von der Uhr aus.
 * Die Uhr baut KEINE eigene Verbindung zum Laufband auf. Stattdessen meldet sie Tastendrücke
 * über den Fernsteuerkanal an die Handy-App (die schon mit Band und Uhr verbunden ist),
 * und die Handy-App schickt den aktuellen Tacho-Zustand zurück. So muss die Uhr das Band nicht finden.
 */
public class TreadmillActivity extends Activity {
    // Befehle an das Handy
    static final int CMD_START = 1, CMD_STOP = 2, CMD_UP = 3, CMD_DOWN = 4;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private GaugeView gauge;
    private TextView noteView, targetView;
    private Button minus, plus, startStop;
    private boolean polling = false;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int w = getResources().getDisplayMetrics().widthPixels;
        int pad = Math.round(w * 0.06f);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B1A33);

        gauge = new GaugeView(this);
        root.addView(gauge, new FrameLayout.LayoutParams(
                Math.round(w * 0.74f), Math.round(w * 0.74f), Gravity.CENTER));

        noteView = label(12, 0xFF9AA4B2);
        noteView.setPadding(pad, Math.round(w * 0.10f), pad, 0);
        root.addView(noteView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        targetView = label(13, 0xFFC9D1DC);
        targetView.setPadding(0, Math.round(w * 0.34f), 0, 0);
        root.addView(targetView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        minus = round("−");
        minus.setOnClickListener(v -> PulseService.sendCommand(CMD_DOWN));
        root.addView(minus, new FrameLayout.LayoutParams(
                Math.round(w * 0.17f), Math.round(w * 0.17f), Gravity.START | Gravity.CENTER_VERTICAL));

        plus = round("+");
        plus.setOnClickListener(v -> PulseService.sendCommand(CMD_UP));
        root.addView(plus, new FrameLayout.LayoutParams(
                Math.round(w * 0.17f), Math.round(w * 0.17f), Gravity.END | Gravity.CENTER_VERTICAL));

        startStop = new Button(this);
        startStop.setAllCaps(false);
        startStop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        startStop.setTextColor(0xFFFFFFFF);
        startStop.setMinWidth(Math.round(w * 0.42f));
        startStop.setOnClickListener(v -> PulseService.sendCommand(PulseService.remoteRunning ? CMD_STOP : CMD_START));
        FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sp.bottomMargin = Math.round(w * 0.05f);
        root.addView(startStop, sp);

        setContentView(root);
    }

    private TextView label(int sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private Button round(String text) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setTextColor(0xFFFFFFFF);
        b.setPadding(0, 0, 0, 0);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFF2C3440);
        b.setBackground(g);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Der Fernsteuerkanal lebt im Puls-Dienst: der muss laufen, damit das Handy die Uhr findet
        String[] need = missing();
        if (need.length > 0) {
            requestPermissions(need, 1);
        } else {
            ensureService();
        }
        polling = true;
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        polling = false;
        handler.removeCallbacks(poll);
        super.onPause();
    }

    private String[] missing() {
        if (Build.VERSION.SDK_INT < 31) return new String[0];
        List<String> out = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED)
            out.add(Manifest.permission.BLUETOOTH_ADVERTISE);
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            out.add(Manifest.permission.BLUETOOTH_CONNECT);
        return out.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (missing().length == 0) ensureService();
    }

    private void ensureService() {
        if (!PulseService.running) {
            try {
                startForegroundService(new Intent(this, PulseService.class));
            } catch (RuntimeException e) { /* dann zeigt der Status, dass es nicht läuft */ }
        }
    }

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            render();
            if (polling) handler.postDelayed(this, 500);
        }
    };

    private String fmt(int hundredths) {
        return String.format(java.util.Locale.GERMANY, "%.1f", hundredths / 100.0);
    }

    private void render() {
        boolean phone = PulseService.remotePhone;
        boolean band = phone && PulseService.remoteTreadmill;
        boolean run = band && PulseService.remoteRunning;

        gauge.set(PulseService.remoteSpeed, PulseService.remoteMax, band);
        noteView.setText(!phone ? "Im Handy den Puls verbinden, dann steuert die Uhr."
                : !band ? "Handy nicht mit dem Laufband verbunden."
                : "Verbunden");
        targetView.setText(run ? "Ziel " + fmt(PulseService.remoteTarget) + " km/h" : "");

        startStop.setText(run ? "Stopp" : "Start");
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(24));
        bg.setColor(!band ? 0xFF3A4453 : run ? 0xFFC62828 : 0xFF2E7D32);
        startStop.setBackground(bg);
        startStop.setEnabled(band);

        minus.setEnabled(run);
        plus.setEnabled(run);
        minus.setAlpha(run ? 1f : 0.4f);
        plus.setAlpha(run ? 1f : 0.4f);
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

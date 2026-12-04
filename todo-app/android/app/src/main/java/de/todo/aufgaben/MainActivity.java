package de.todo.aufgaben;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Zeigt die Oberfläche (assets: index.html, app.css, app.js) in einer WebView und
 * stellt ihr über „AndroidBridge“ Erinnerungen, Dateien und Systemfarben bereit.
 */
public class MainActivity extends Activity {
    static final String ACTION_OPEN_TASK = "de.todo.aufgaben.OPEN_TASK";
    static final String ACTION_DONE_TASK = "de.todo.aufgaben.DONE_TASK";

    private static final String HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://" + HOST + "/index.html";
    private static final int REQ_NOTIFICATIONS = 1;
    private static final int REQ_SAVE_FILE = 2;
    private static final int REQ_OPEN_FILE = 3;

    private static volatile MainActivity current;

    private WebView web;
    private boolean pageReady;
    private String pendingSave;
    private int nightMode;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        current = this;
        Reminders.ensureChannel(this);
        nightMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;

        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor(isNight() ? "#0F1318" : "#F3F5F8"));
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setSupportZoom(false);
        s.setTextZoom(Math.min(130, Math.round(getResources().getConfiguration().fontScale * 100)));

        web.setWebViewClient(new Client());
        web.setWebChromeClient(new WebChromeClient());
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        if (savedInstanceState == null) handleIntent(getIntent());
        web.loadUrl(START_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    /** Tipp auf eine Benachrichtigung oder „Erledigt“ bei wiederkehrenden Aufgaben. */
    private void handleIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        if ((intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return;
        String id = intent.getStringExtra(Reminders.EXTRA_ID);
        if (id == null) return;
        if (ACTION_OPEN_TASK.equals(intent.getAction())) {
            Reminders.addAction(this, "open", id, 0);
        } else if (ACTION_DONE_TASK.equals(intent.getAction())) {
            getSystemService(NotificationManager.class).cancel(Reminders.notificationId(id));
            Reminders.remove(this, id);
            Reminders.addAction(this, "done", id, 0);
        } else {
            return;
        }
        // Aktion ist verbraucht, auch wenn die Activity später neu erstellt wird
        intent.setAction(Intent.ACTION_MAIN);
        if (pageReady) sendEvent("{\"type\":\"actions\"}");
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = this;
        if (pageReady) sendEvent("{\"type\":\"resume\"}");
    }

    @Override
    protected void onDestroy() {
        if (current == this) current = null;
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int mode = newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (mode != nightMode) {
            nightMode = mode;
            sendEvent("{\"type\":\"theme\",\"dark\":" + isNight() + "}");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web == null || !pageReady) {
            super.onBackPressed();
            return;
        }
        web.evaluateJavascript("window.__onBack ? window.__onBack() : false", value -> {
            if (!"true".equals(value)) moveTaskToBack(true);
        });
    }

    /** Wird aus den Benachrichtigungs-Knöpfen aufgerufen, falls die App gerade offen ist. */
    static void notifyActions() {
        MainActivity a = current;
        if (a != null) a.sendEvent("{\"type\":\"actions\"}");
    }

    private void sendEvent(String json) {
        runOnUiThread(() -> {
            if (web != null && pageReady) {
                web.evaluateJavascript("window.__nativeEvent && window.__nativeEvent(" + json + ")", null);
            }
        });
    }

    private void sendEvent(JSONObject o) {
        sendEvent(o.toString());
    }

    private boolean isNight() {
        return nightMode == Configuration.UI_MODE_NIGHT_YES;
    }

    // ---------- Berechtigungen ----------

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATIONS);
        } else if (!Reminders.notificationsAllowed(this)) {
            openNotificationSettings();
        } else {
            sendEvent("{\"type\":\"permission\",\"granted\":true}");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            sendEvent("{\"type\":\"permission\",\"granted\":" + Reminders.notificationsAllowed(this) + "}");
        }
    }

    private void openNotificationSettings() {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        startSafely(i);
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            startSafely(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName())));
        }
    }

    private void startSafely(Intent i) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        }
    }

    // ---------- Systemleisten ----------

    @SuppressWarnings("deprecation")
    private void applyBars(String status, String nav, boolean lightNav) {
        int statusColor, navColor;
        try {
            statusColor = Color.parseColor(status);
            navColor = Color.parseColor(nav);
        } catch (IllegalArgumentException e) {
            return;
        }
        Window w = getWindow();
        w.setStatusBarColor(statusColor);
        w.setNavigationBarColor(navColor);
        if (web != null) web.setBackgroundColor(navColor);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int light = lightNav ? WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS : 0;
                c.setSystemBarsAppearance(light, WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
            }
        } else {
            View d = w.getDecorView();
            int flags = d.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (lightNav) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            d.setSystemUiVisibility(flags);
        }
    }

    // ---------- Backup-Dateien ----------

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        Uri uri = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
        if (requestCode == REQ_SAVE_FILE) {
            boolean ok = false;
            if (uri != null && pendingSave != null) {
                try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                    if (out != null) {
                        out.write(pendingSave.getBytes(StandardCharsets.UTF_8));
                        ok = true;
                    }
                } catch (IOException | SecurityException e) {
                    ok = false;
                }
            }
            pendingSave = null;
            sendEvent("{\"type\":\"saved\",\"ok\":" + ok + "}");
        } else if (requestCode == REQ_OPEN_FILE && uri != null) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return;
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 20_000_000) throw new IOException("Datei zu groß");
                }
                JSONObject o = new JSONObject();
                o.put("type", "file");
                o.put("content", new String(bo.toByteArray(), StandardCharsets.UTF_8));
                sendEvent(o);
            } catch (IOException | JSONException | SecurityException e) {
                sendEvent("{\"type\":\"file\",\"content\":\"\"}");
            }
        }
    }

    // ---------- WebView ----------

    private class Client extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            if (!HOST.equals(u.getHost())) return null;
            String path = u.getPath();
            if (path == null || path.isEmpty() || "/".equals(path)) path = "/index.html";
            try {
                InputStream in = getAssets().open(path.substring(1));
                WebResourceResponse r = new WebResourceResponse(mimeType(path), "UTF-8", in);
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                r.setResponseHeaders(headers);
                return r;
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                        new HashMap<>(), new ByteArrayInputStream(new byte[0]));
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            if (HOST.equals(u.getHost())) return false;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, u));
            } catch (ActivityNotFoundException ignored) {
            }
            return true;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            pageReady = true;
        }
    }

    private static String mimeType(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".json") || p.endsWith(".webmanifest")) return "application/json";
        if (p.endsWith(".woff2")) return "font/woff2";
        return "application/octet-stream";
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** Schnittstelle für app.js (läuft im JavaBridge-Thread). */
    private class Bridge {
        @JavascriptInterface
        public String getInfo() {
            JSONObject o = new JSONObject();
            try {
                o.put("notif", Reminders.notificationsAllowed(MainActivity.this) ? "granted" : "denied");
                o.put("exact", Reminders.canExact(MainActivity.this));
                o.put("dark", isNight());
                o.put("version", versionName());
            } catch (JSONException ignored) {
            }
            return o.toString();
        }

        @JavascriptInterface
        public void requestNotificationPermission() {
            runOnUiThread(MainActivity.this::requestNotifications);
        }

        @JavascriptInterface
        public void openNotificationSettings() {
            runOnUiThread(MainActivity.this::openNotificationSettings);
        }

        @JavascriptInterface
        public void openExactAlarmSettings() {
            runOnUiThread(MainActivity.this::openExactAlarmSettings);
        }

        @JavascriptInterface
        public void syncReminders(String json) {
            Reminders.sync(MainActivity.this, json);
        }

        @JavascriptInterface
        public String consumeActions() {
            return Reminders.consumeActions(MainActivity.this);
        }

        @JavascriptInterface
        public void testReminder(int seconds) {
            Reminders.scheduleTest(MainActivity.this, seconds);
        }

        @JavascriptInterface
        @SuppressWarnings("deprecation")
        public void saveFile(String name, String content) {
            runOnUiThread(() -> {
                pendingSave = content;
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, name);
                try {
                    startActivityForResult(i, REQ_SAVE_FILE);
                } catch (ActivityNotFoundException e) {
                    sendEvent("{\"type\":\"saved\",\"ok\":false}");
                }
            });
        }

        @JavascriptInterface
        @SuppressWarnings("deprecation")
        public void openFile() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
                try {
                    startActivityForResult(i, REQ_OPEN_FILE);
                } catch (ActivityNotFoundException ignored) {
                }
            });
        }

        @JavascriptInterface
        public void setBars(String status, String nav, boolean lightNav) {
            runOnUiThread(() -> applyBars(status, nav, lightNav));
        }
    }
}

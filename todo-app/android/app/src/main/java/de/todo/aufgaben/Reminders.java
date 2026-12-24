package de.todo.aufgaben;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Set;

/**
 * Plant Erinnerungen über den AlarmManager und zeigt Benachrichtigungen.
 * Die Weboberfläche ist die Quelle der Wahrheit: sie übergibt bei jeder Änderung
 * die komplette Liste künftiger Erinnerungen. Die Liste wird gespeichert, damit sie
 * nach einem Neustart des Geräts wieder eingeplant werden kann.
 */
final class Reminders {
    static final String CHANNEL = "erinnerungen";
    static final String EXTRA_ID = "id";
    static final String EXTRA_JSON = "reminder";
    static final String ACTION_ALARM = "de.todo.aufgaben.ALARM";
    static final String ACTION_DONE = "de.todo.aufgaben.DONE";
    static final String ACTION_SNOOZE = "de.todo.aufgaben.SNOOZE";
    static final String TEST_ID = "__test__";
    static final long SNOOZE_MS = 60L * 60L * 1000L;

    private static final String PREFS = "reminders";
    private static final String KEY_LIST = "list";
    private static final String KEY_ACTIONS = "actions";

    private Reminders() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void ensureChannel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) != null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Erinnerungen", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Erinnerungen an Aufgaben zur eingestellten Zeit");
        ch.enableVibration(true);
        ch.enableLights(true);
        ch.setLightColor(Color.parseColor("#0F9D7A"));
        nm.createNotificationChannel(ch);
    }

    // ---------- Gespeicherte Liste ----------

    private static JSONArray loadList(Context c) {
        try {
            return new JSONArray(prefs(c).getString(KEY_LIST, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static void saveList(Context c, JSONArray list) {
        prefs(c).edit().putString(KEY_LIST, list.toString()).apply();
    }

    /** Übernimmt die komplette Liste aus der App: alte Wecker weg, neue setzen. */
    static synchronized void sync(Context c, String json) {
        JSONArray incoming;
        try {
            incoming = new JSONArray(json);
        } catch (JSONException e) {
            return;
        }
        JSONArray old = loadList(c);
        JSONArray next = new JSONArray();
        Set<String> ids = new HashSet<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject r = incoming.optJSONObject(i);
            if (r == null || r.optString("id").isEmpty() || r.optLong("at") <= now) continue;
            ids.add(r.optString("id"));
            next.put(r);
        }
        // Test-Erinnerung bleibt erhalten, sie gehört nicht zur App-Liste
        for (int i = 0; i < old.length(); i++) {
            JSONObject r = old.optJSONObject(i);
            if (r == null) continue;
            String id = r.optString("id");
            if (TEST_ID.equals(id) && r.optLong("at") > now) {
                next.put(r);
                ids.add(id);
            } else if (!ids.contains(id)) {
                cancelAlarm(c, id);
            }
        }
        for (int i = 0; i < next.length(); i++) {
            JSONObject r = next.optJSONObject(i);
            setAlarm(c, r.optString("id"), r.optLong("at"));
        }
        saveList(c, next);
    }

    /** Nach Neustart/Update: alles wieder einplanen; verpasste Erinnerungen kurz danach zeigen. */
    static synchronized void rescheduleAll(Context c) {
        JSONArray list = loadList(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            if (r == null) continue;
            long at = r.optLong("at");
            setAlarm(c, r.optString("id"), Math.max(at, now + 15_000L + i * 2_000L));
        }
    }

    /** Holt eine fällige Erinnerung aus der Liste (und entfernt sie). */
    static synchronized JSONObject take(Context c, String id) {
        JSONArray list = loadList(c);
        JSONArray rest = new JSONArray();
        JSONObject found = null;
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            if (r == null) continue;
            if (found == null && id.equals(r.optString("id"))) found = r;
            else rest.put(r);
        }
        if (found != null) saveList(c, rest);
        return found;
    }

    static synchronized void put(Context c, JSONObject reminder) {
        String id = reminder.optString("id");
        JSONArray list = loadList(c);
        JSONArray next = new JSONArray();
        for (int i = 0; i < list.length(); i++) {
            JSONObject r = list.optJSONObject(i);
            if (r != null && !id.equals(r.optString("id"))) next.put(r);
        }
        next.put(reminder);
        saveList(c, next);
        setAlarm(c, id, reminder.optLong("at"));
    }

    static synchronized void remove(Context c, String id) {
        take(c, id);
        cancelAlarm(c, id);
    }

    static void scheduleTest(Context c, int seconds) {
        try {
            JSONObject r = new JSONObject();
            r.put("id", TEST_ID);
            r.put("at", System.currentTimeMillis() + Math.max(1, seconds) * 1000L);
            r.put("title", "Test-Erinnerung");
            r.put("text", "So sehen deine Erinnerungen aus. Alles funktioniert ✓");
            r.put("color", "#0F9D7A");
            put(c, r);
        } catch (JSONException ignored) {
        }
    }

    // ---------- Wecker ----------

    static boolean canExact(Context c) {
        if (Build.VERSION.SDK_INT < 31) return true;
        return c.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static PendingIntent alarmIntent(Context c, String id, int flags) {
        Intent i = new Intent(c, AlarmReceiver.class)
                .setAction(ACTION_ALARM)
                .setData(Uri.parse("aufgaben://erinnerung/" + Uri.encode(id)))
                .putExtra(EXTRA_ID, id);
        return PendingIntent.getBroadcast(c, id.hashCode(), i, flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void setAlarm(Context c, String id, long at) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        PendingIntent pi = alarmIntent(c, id, PendingIntent.FLAG_UPDATE_CURRENT);
        if (canExact(c)) {
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
                return;
            } catch (SecurityException ignored) {
                // Erlaubnis entzogen: ungenau weiter
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    private static void cancelAlarm(Context c, String id) {
        PendingIntent pi = alarmIntent(c, id, PendingIntent.FLAG_NO_CREATE);
        if (pi != null) {
            c.getSystemService(AlarmManager.class).cancel(pi);
            pi.cancel();
        }
    }

    // ---------- Benachrichtigung ----------

    static int notificationId(String id) {
        return id.hashCode();
    }

    static boolean notificationsAllowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void show(Context c, JSONObject r) {
        ensureChannel(c);
        if (!notificationsAllowed(c)) return;
        String id = r.optString("id");
        int nid = notificationId(id);
        String title = r.optString("title", "Erinnerung");
        String text = r.optString("text", "");
        boolean recurring = r.optBoolean("recurring", false);
        int color;
        try {
            color = Color.parseColor(r.optString("color", "#0F9D7A"));
        } catch (IllegalArgumentException e) {
            color = Color.parseColor("#0F9D7A");
        }

        Intent open = new Intent(c, MainActivity.class)
                .setAction(MainActivity.ACTION_OPEN_TASK)
                .setData(Uri.parse("aufgaben://aufgabe/" + Uri.encode(id)))
                .putExtra(EXTRA_ID, id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(c, nid, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setColor(color)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setShowWhen(true)
                .setWhen(System.currentTimeMillis())
                .setContentIntent(openPi);

        if (!TEST_ID.equals(id)) {
            PendingIntent donePi;
            if (recurring) {
                // Wiederkehrende Aufgaben: die App legt die nächste Aufgabe an, daher kurz öffnen
                Intent done = new Intent(c, MainActivity.class)
                        .setAction(MainActivity.ACTION_DONE_TASK)
                        .setData(Uri.parse("aufgaben://erledigt/" + Uri.encode(id)))
                        .putExtra(EXTRA_ID, id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                donePi = PendingIntent.getActivity(c, nid, done,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            } else {
                donePi = actionIntent(c, ACTION_DONE, r);
            }
            b.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(c, R.drawable.ic_action_done), "Erledigt", donePi).build());
            b.addAction(new Notification.Action.Builder(
                    Icon.createWithResource(c, R.drawable.ic_action_snooze), "1 Std später", actionIntent(c, ACTION_SNOOZE, r)).build());
        }
        c.getSystemService(NotificationManager.class).notify(nid, b.build());
    }

    private static PendingIntent actionIntent(Context c, String action, JSONObject r) {
        String id = r.optString("id");
        Intent i = new Intent(c, ActionReceiver.class)
                .setAction(action)
                .setData(Uri.parse("aufgaben://aktion/" + Uri.encode(id)))
                .putExtra(EXTRA_ID, id)
                .putExtra(EXTRA_JSON, r.toString());
        return PendingIntent.getBroadcast(c, notificationId(id), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ---------- Aktionen für die App (Erledigt/Später/Öffnen) ----------

    static synchronized void addAction(Context c, String type, String id, long until) {
        try {
            JSONArray list = new JSONArray(prefs(c).getString(KEY_ACTIONS, "[]"));
            JSONObject a = new JSONObject();
            a.put("type", type);
            a.put("id", id);
            if (until > 0) a.put("until", until);
            list.put(a);
            prefs(c).edit().putString(KEY_ACTIONS, list.toString()).commit();
        } catch (JSONException ignored) {
        }
    }

    static synchronized String consumeActions(Context c) {
        String s = prefs(c).getString(KEY_ACTIONS, "[]");
        prefs(c).edit().remove(KEY_ACTIONS).commit();
        return s;
    }
}

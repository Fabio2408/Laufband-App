package de.todo.aufgaben;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

/** Knöpfe in der Benachrichtigung: „Erledigt“ und „1 Std später“. */
public class ActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra(Reminders.EXTRA_ID);
        if (id == null || intent.getAction() == null) return;
        context.getSystemService(NotificationManager.class).cancel(Reminders.notificationId(id));

        if (Reminders.ACTION_DONE.equals(intent.getAction())) {
            Reminders.remove(context, id);
            Reminders.addAction(context, "done", id, 0);
            Toast.makeText(context, "Als erledigt markiert", Toast.LENGTH_SHORT).show();
        } else if (Reminders.ACTION_SNOOZE.equals(intent.getAction())) {
            long until = System.currentTimeMillis() + Reminders.SNOOZE_MS;
            try {
                JSONObject r = new JSONObject(intent.getStringExtra(Reminders.EXTRA_JSON));
                r.put("at", until);
                Reminders.put(context, r);
            } catch (JSONException | NullPointerException e) {
                return;
            }
            Reminders.addAction(context, "snooze", id, until);
            Toast.makeText(context, "Erinnerung in 1 Stunde", Toast.LENGTH_SHORT).show();
        }
        MainActivity.notifyActions();
    }
}

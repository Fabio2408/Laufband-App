package de.todo.aufgaben;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONObject;

/** Wird vom AlarmManager zur Erinnerungszeit aufgerufen und zeigt die Benachrichtigung. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra(Reminders.EXTRA_ID);
        if (id == null) return;
        JSONObject reminder = Reminders.take(context, id);
        if (reminder == null) return; // inzwischen gelöscht oder erledigt
        Reminders.show(context, reminder);
    }
}

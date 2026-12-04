package de.todo.aufgaben;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Nach Neustart oder App-Update sind alle Wecker weg: neu einplanen. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Reminders.ensureChannel(context);
        Reminders.rescheduleAll(context);
    }
}

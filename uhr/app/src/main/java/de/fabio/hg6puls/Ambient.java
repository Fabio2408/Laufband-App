package de.fabio.hg6puls;

import android.view.View;

import androidx.activity.ComponentActivity;
import androidx.wear.ambient.AmbientLifecycleObserver;
import androidx.wear.ambient.AmbientLifecycleObserverKt;

/**
 * Always-On: Senkt die Uhr den Bildschirm ab (Arm unten), zeigt der Bildschirm eine gedimmte Ansicht
 * mit weiterlaufenden Werten, statt zum Ziffernblatt zu wechseln. Hebt man den Arm, ist man wieder in der App.
 */
final class Ambient {
    interface Screen {
        void ambient(boolean on);     // Wechsel in die gedimmte Ansicht und zurück
        void ambientTick();           // etwa einmal pro Minute in der gedimmten Ansicht
    }

    private Ambient() {
    }

    /** Im onCreate aufrufen. Fehlt die Wear-Bibliothek der Uhr, bleibt alles wie bisher. */
    static void attach(ComponentActivity activity, Screen screen) {
        try {
            Class.forName("com.google.android.wearable.compat.WearableActivityController");
        } catch (Throwable t) {
            if (WatchMode.combined(activity)) CombinedPulseService.note("Always-On auf dieser Uhr nicht verfügbar");
            else PulseService.note("Always-On auf dieser Uhr nicht verfügbar");
            return;
        }
        AmbientLifecycleObserver observer = AmbientLifecycleObserverKt.AmbientLifecycleObserver(activity,
                new AmbientLifecycleObserver.AmbientLifecycleCallback() {
                    @Override
                    public void onEnterAmbient(AmbientLifecycleObserver.AmbientDetails details) {
                        screen.ambient(true);
                    }

                    @Override
                    public void onUpdateAmbient() {
                        screen.ambientTick();
                    }

                    @Override
                    public void onExitAmbient() {
                        screen.ambient(false);
                    }
                });
        activity.getLifecycle().addObserver(observer);
    }

    /** Schutz vor Einbrennen: die gedimmte Ansicht jede Minute um ein paar Pixel verschieben. */
    static void shift(View v) {
        float d = v.getResources().getDisplayMetrics().density * 4f;
        v.setTranslationX((float) ((Math.random() * 2 - 1) * d));
        v.setTranslationY((float) ((Math.random() * 2 - 1) * d));
    }

    static void unshift(View v) {
        v.setTranslationX(0f);
        v.setTranslationY(0f);
    }
}

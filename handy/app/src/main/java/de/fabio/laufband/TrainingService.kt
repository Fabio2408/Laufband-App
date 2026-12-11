package de.fabio.laufband

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hält Band- und Pulsverbindung am Leben, auch wenn der Bildschirm aus ist.
 * Die Benachrichtigung zeigt Tempo und Zeit und hat eine Stopp-Taste.
 */
class TrainingService : Service() {
    companion object {
        private const val ID = 7
        private const val CHANNEL = "training"
        private const val ACTION_STOP = "de.fabio.laufband.STOPP"

        @Volatile
        private var running = false

        fun sync(ctx: Context, needed: Boolean) {
            if (needed && !running) {
                try {
                    ContextCompat.startForegroundService(ctx, Intent(ctx, TrainingService::class.java))
                } catch (e: Exception) {
                    Hg6.log("Hintergrunddienst nicht startbar: ${e.message}")
                }
            } else if (!needed && running) {
                ctx.stopService(Intent(ctx, TrainingService::class.java))
            }
        }
    }

    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Hg6.treadmill.stop()
            Hg6.status("Band über die Benachrichtigung gestoppt")
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Training", NotificationManager.IMPORTANCE_LOW),
        )
        try {
            ServiceCompat.startForeground(this, ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            running = true
        } catch (e: Exception) {
            Hg6.log("Hintergrunddienst nicht startbar: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (job == null) {
            job = Hg6.scope.launch {
                while (true) {
                    delay(2000)
                    refresh()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        running = false
        super.onDestroy()
    }

    private fun refresh() {
        try {
            getSystemService(NotificationManager::class.java).notify(ID, build())
        } catch (_: SecurityException) {
        }
    }

    private fun build(): Notification {
        val t = Hg6.treadmill
        val w = Hg6.workout
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = when {
            t.ready && t.running() -> "${Fmt.kmh(t.actual)} km/h"
            t.ready -> "Laufband verbunden"
            t.wanted -> "Verbinde mit dem Laufband …"
            else -> "HG6 Laufband"
        }
        val parts = mutableListOf<String>()
        if (w.id != null) parts += "${Fmt.clock(w.sec)} · ${Fmt.distance(w.meters)}"
        Hg6.pulse.fresh()?.let { parts += "♥ $it" }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(title)
            .setContentText(if (parts.isEmpty()) "Bereit" else parts.joinToString("   "))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(open)
        if (t.ready && t.running()) {
            val stop = PendingIntent.getService(
                this, 1,
                Intent(this, TrainingService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
            b.addAction(0, "Stopp", stop)
        }
        return b.build()
    }
}

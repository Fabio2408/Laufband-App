package de.fabio.laufband

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.fabio.laufband.ble.Scanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.min
import kotlin.math.roundToInt

/** Zentrale der App: hält Band, Puls, Training und Verlauf und taktet einmal pro Sekunde. */
@SuppressLint("StaticFieldLeak")
object Hg6 {
    const val STEP = 0.5
    private const val MIN_SAVE = 30.0                    // Sekunden Laufzeit, ab denen gespeichert wird
    private const val NEW_AFTER = 30 * 60 * 1000L        // nach so langer Pause beginnt ein neues Training
    private const val BRIDGE_MAX = 10 * 60.0             // s; längere Verbindungslücken bleiben offen

    lateinit var app: Context
        private set
    lateinit var prefs: SharedPreferences
        private set
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Jede Änderung erhöht diesen Zähler; die Oberfläche liest ihn und zeichnet neu. */
    var rev by mutableIntStateOf(0)
        private set

    fun changed() {
        rev++
    }

    lateinit var scanner: Scanner
        private set
    lateinit var treadmill: Treadmill
        private set
    lateinit var pulse: Pulse
        private set
    lateinit var history: History
        private set
    val workout = Workout()

    data class Status(val text: String, val error: Boolean, val at: Long)

    var status by mutableStateOf<Status?>(null)
        private set

    private val lines = ArrayDeque<String>()
    private var started = false
    private var lastTick = 0L
    private var wasMoving = false
    private var lastSavedAt = 0L
    private var autoDone = false

    var heightCm: Int
        get() = prefs.getInt("groesse", 0)
        set(v) {
            prefs.edit().putInt("groesse", v).apply()
            changed()
        }

    var weightKg: Int
        get() = prefs.getInt("gewicht", 0)
        set(v) {
            prefs.edit().putInt("gewicht", v).apply()
            changed()
        }

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        prefs = app.getSharedPreferences("hg6", Context.MODE_PRIVATE)
        scanner = Scanner(app) { log(it) }
        history = History(prefs)
        treadmill = Treadmill(app)
        pulse = Pulse(app)
        lastTick = System.currentTimeMillis()
        scope.launch {
            while (true) {
                delay(1000)
                tick()
                pulse.sendRemoteState()
            }
        }
    }

    /** Nach erteilter Bluetooth-Berechtigung: bekannte Geräte einmal automatisch verbinden. */
    fun onPermissions() {
        if (autoDone) return
        autoDone = true
        if (treadmill.known) treadmill.connect()
        if (pulse.known) pulse.connectKnown()
    }

    // ---------- Training ----------

    fun tick() {
        val now = System.currentTimeMillis()
        val dt = min((now - lastTick) / 1000.0, 5.0).coerceAtLeast(0.0)
        lastTick = now
        val t = treadmill
        t.tick(now)
        val w = workout
        val kmh = t.actual
        if (!t.ready || kmh == null || kmh <= 0 || now - t.lastDataAt > 5000) {
            if (wasMoving) {
                wasMoving = false
                persist()
            }
            // Nach langer Pause abschließen, damit es kein Endlos-Training wird
            if (w.id != null && now - w.lastMoveAt > NEW_AFTER) finish()
            changed()
            return
        }
        if (w.id != null && now - w.lastMoveAt > NEW_AFTER) finish()
        if (w.id == null) {
            w.begin(now)
            updateService()
        }
        w.move(kmh, dt, heightCm, weightKg, pulse.fresh(now), now)
        wasMoving = true
        if (now - lastSavedAt >= 5000) persist()
        changed()
    }

    /** Aktuelles Training im Verlauf anlegen oder aktualisieren. */
    fun persist() {
        val w = workout
        val id = w.id ?: return
        if (w.sec < MIN_SAVE) return
        history.upsert(
            Training(
                id = id,
                end = if (w.lastMoveAt > 0) w.lastMoveAt else System.currentTimeMillis(),
                sec = w.sec.roundToInt(),
                m = w.meters.roundToInt(),
                steps = w.steps.roundToInt(),
                kcal = w.kcal.roundToInt(),
                hrAvg = w.hrAvg,
                hrMax = if (w.hrTime >= 30) w.hrMax else 0,
                health = false,
                hr = w.samples.toList(),
            ),
        )
        lastSavedAt = System.currentTimeMillis()
    }

    /** Training abschließen und, falls erlaubt, in Health Connect speichern. */
    fun finish() {
        persist()
        val id = workout.id
        workout.clear()
        wasMoving = false
        changed()
        updateService()
        val t = id?.let { history.get(it) } ?: return
        scope.launch { saveHealth(t, auto = true) }
    }

    /** Knopf „Beenden“: Band richtig stoppen und Training abschließen. */
    fun endTraining() {
        if (treadmill.ready) treadmill.hardStop()
        finish()
    }

    suspend fun saveHealth(t: Training, auto: Boolean) {
        when (val r = Health.save(app, t)) {
            Health.Result.Saved -> {
                history.markSaved(t.id)
                status("Training in Health Connect gespeichert")
            }
            Health.Result.NoPermission ->
                status(
                    if (auto) "Training gespeichert. Für Samsung Health im Profil Health Connect erlauben."
                    else "Health Connect: Zugriff fehlt. Im Profil erlauben.", !auto,
                )
            Health.Result.Unavailable ->
                if (!auto) status("Health Connect ist auf diesem Handy nicht verfügbar.", true)
            is Health.Result.Failed -> status("Health Connect: ${r.message}", true)
        }
        changed()
    }

    /** Lief das Band vor dem Abbruch und läuft es nach dem Wiederverbinden, lief es vermutlich durch. */
    fun bridgeGap(at: Long, before: Double, now: Double) {
        val gapSec = (System.currentTimeMillis() - at) / 1000.0
        val w = workout
        if (now <= 0 || w.id == null || gapSec > BRIDGE_MAX) {
            log("Verbindungslücke von ${Fmt.span((gapSec * 1000).toLong())} nicht überbrückt")
            return
        }
        val v = min(before, now)
        val m = w.bridge(gapSec, v, heightCm, System.currentTimeMillis())
        persist()
        status(
            "Verbindung wieder da. Lücke von ${Fmt.span((gapSec * 1000).toLong())} " +
                "mit ca. ${Fmt.distance(m)} ergänzt (geschätzt).",
        )
    }

    // ---------- Hintergrunddienst ----------

    fun updateService() {
        if (!started) return
        val needed = treadmill.wanted || pulse.wanted || workout.id != null
        TrainingService.sync(app, needed)
    }

    // ---------- Meldungen und Protokoll ----------

    fun status(text: String, error: Boolean = false) {
        status = Status(text, error, System.currentTimeMillis())
        log((if (error) "! " else "") + text)
    }

    fun clearStatus() {
        status = null
    }

    @Synchronized
    fun log(text: String) {
        lines.addLast(Fmt.time(System.currentTimeMillis()) + " " + text)
        while (lines.size > 600) lines.removeFirst()
        Log.d("HG6", text)
    }

    @Synchronized
    fun logText(): String = lines.joinToString("\n")
}

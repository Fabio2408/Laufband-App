package de.fabio.laufband

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.fabio.laufband.ble.Scanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/** Zentrale der App: hält Band, Puls, Training, Verlauf und Einstellungen und taktet einmal pro Sekunde. */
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

    lateinit var scanner: Scanner
        private set
    lateinit var treadmill: Treadmill
        private set
    lateinit var pulse: Pulse
        private set
    lateinit var history: History
        private set
    val workout = Workout()

    /** Uhr für zeitabhängige Anzeigen; tickt jede Sekunde. */
    var clock by mutableLongStateOf(System.currentTimeMillis())
        private set

    /** Stand des laufenden Trainings für die Anzeige. */
    data class Live(val id: Long?, val sec: Double, val meters: Double, val steps: Double, val kcal: Double)

    var live by mutableStateOf(Live(null, 0.0, 0.0, 0.0, 0.0))
        private set

    /** Nach jeder Änderung am Training aufrufen, damit die Anzeige den neuen Stand bekommt. */
    fun changed() {
        val w = workout
        live = Live(w.id, w.sec, w.meters, w.steps, w.kcal)
    }

    data class Status(val text: String, val error: Boolean, val at: Long)

    var status by mutableStateOf<Status?>(null)
        private set

    // ---------- Einstellungen ----------

    private var heightState by mutableIntStateOf(0)
    var heightCm: Int
        get() = heightState
        set(v) {
            heightState = v
            prefs.edit().putInt("groesse", v).apply()
        }

    private var weightState by mutableIntStateOf(0)
    var weightKg: Int
        get() = weightState
        set(v) {
            weightState = v
            prefs.edit().putInt("gewicht", v).apply()
        }

    private var ageState by mutableIntStateOf(0)
    /** Alter für den Pulsvorschlag, 0 = nicht angegeben. */
    var age: Int
        get() = ageState
        set(v) {
            ageState = v
            prefs.edit().putInt("alter", v).apply()
        }

    /** Tagesziel in Minuten oder Schritten, wie in der Web-App. */
    data class Goal(val minutes: Boolean, val value: Int) {
        val label: String
            get() = if (minutes) "$value Minuten" else String.format(Locale.GERMANY, "%,d Schritte", value)
    }

    var goal by mutableStateOf(Goal(true, 30))
        private set

    fun saveGoal(g: Goal) {
        goal = g
        prefs.edit().putBoolean("ziel.minuten", g.minutes).putInt("ziel.wert", g.value).apply()
        status("Tagesziel: ${g.label}")
    }

    private val lines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
    private var started = false
    private var lastTick = 0L
    private var wasMoving = false
    private var lastSavedAt = 0L
    private var autoDone = false

    fun init(context: Context) {
        if (started) return
        started = true
        app = context.applicationContext
        prefs = app.getSharedPreferences("hg6", Context.MODE_PRIVATE)
        heightState = prefs.getInt("groesse", 0)
        weightState = prefs.getInt("gewicht", 0)
        ageState = prefs.getInt("alter", 0).takeIf { it in 15..90 } ?: 0
        goal = Goal(prefs.getBoolean("ziel.minuten", true), prefs.getInt("ziel.wert", 30))
        scanner = Scanner(app) { log(it) }
        history = History(prefs)
        treadmill = Treadmill(app)
        pulse = Pulse(app)
        Prog.init()
        Sound.init(app)
        Video.init()
        lastTick = System.currentTimeMillis()
        scope.launch {
            var n = 0
            while (true) {
                delay(1000)
                tick()
                pulse.sendRemoteState()
                // Video: alle 15 s ins Protokoll, ob Bilder ankommen (auch im Vollbild)
                if (++n % 15 == 0 && Video.mode && Video.link != null) Video.stats()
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
        clock = now
        val dt = min((now - lastTick) / 1000.0, 5.0).coerceAtLeast(0.0)
        lastTick = now
        val t = treadmill
        t.tick(now)
        Prog.publish()
        val w = workout
        val kmh = t.actual
        if (!t.ready || kmh == null || kmh <= 0 || now - t.lastDataAt > 5000) {
            if (wasMoving) {
                wasMoving = false
                persist()
            }
            // Nach langer Pause abschließen, damit es kein Endlos-Training wird
            if (w.id != null && now - w.lastMoveAt > NEW_AFTER) finish()
            return
        }
        if (w.id != null && now - w.lastMoveAt > NEW_AFTER) finish()
        if (w.id == null) {
            w.begin(now)
            updateService()
        }
        val bpm = pulse.fresh(now)
        w.move(kmh, dt, heightCm, weightKg, bpm, now)
        wasMoving = true
        if (now - lastSavedAt >= 5000) persist()
        changed()
        Sound.announce(w.sec, w.meters, kmh, bpm, goalSpeech())
        checkGoal()
        Prog.tick(dt)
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
                hrSec = if (w.hrTime >= 30) w.hrTime.roundToInt() else 0,
                health = history.get(id)?.health ?: false,
                prog = Prog.name,
                stepsBand = w.hasSteps,
            ),
        )
        history.saveSamples(id, w.samples)
        lastSavedAt = System.currentTimeMillis()
    }

    /** Training abschließen und, falls erlaubt, in Health Connect speichern. */
    fun finish() {
        persist()
        val id = workout.id
        if (id != null && workout.hasSteps) {
            log("Schritte: Band ${workout.steps.roundToInt()}, geschätzt ${workout.estSteps.roundToInt()}")
        }
        workout.clear()
        Prog.clear()
        Sound.sync(0.0, 0.0)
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

    fun removeTraining(id: Long) {
        if (id == workout.id && (treadmill.actual ?: 0.0) > 0) return   // läuft gerade
        history.remove(id)
        if (id == workout.id) {
            workout.clear()
            Prog.clear()
            Sound.sync(0.0, 0.0)
            changed()
            updateService()
        }
    }

    suspend fun saveHealth(t: Training, auto: Boolean) {
        when (val r = Health.save(app, t, history.samples(t.id))) {
            Health.Result.Saved -> {
                history.markSaved(t.id)
                status("Training in Health Connect gespeichert")
            }
            Health.Result.NoPermission ->
                if (!auto) status("Health Connect: Zugriff fehlt. Im Profil erlauben.", true)
            Health.Result.Unavailable ->
                if (!auto) status("Health Connect ist auf diesem Handy nicht verfügbar.", true)
            is Health.Result.Failed -> status("Health Connect: ${r.message}", true)
        }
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
        changed()
        status(
            "Verbindung wieder da. Lücke von ${Fmt.span((gapSec * 1000).toLong())} " +
                "mit ca. ${Fmt.distance(m)} ergänzt (geschätzt).",
        )
    }

    // ---------- Tagesziel ----------

    fun dayStart(ms: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = ms
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    /** Summe eines Tages in Minuten bzw. Schritten; das laufende Training zählt mit seinem aktuellen Stand. */
    fun dayAmount(day: Long): Double {
        var s = 0.0
        var st = 0.0
        val cur = live
        for (t in history.list) if (dayStart(t.id) == day && t.id != cur.id) { s += t.sec; st += t.steps }
        val id = cur.id
        if (id != null && dayStart(id) == day) { s += cur.sec; st += cur.steps }
        return if (goal.minutes) s / 60 else st
    }

    fun goalText(amount: Double): String = if (goal.minutes) "${amount.toInt()} von ${goal.value} Min"
    else String.format(Locale.GERMANY, "%,d von %,d Schritten", amount.roundToInt(), goal.value)

    private fun checkGoal() {
        val today = dayStart(System.currentTimeMillis())
        if (dayAmount(today) < goal.value) return
        val key = "$today|${goal.minutes}|${goal.value}"
        if (prefs.getString("ziel.erreicht", null) == key) return
        prefs.edit().putString("ziel.erreicht", key).apply()
        Sound.beep(Beep.DONE)
        Sound.say("Tagesziel erreicht.")
        status("Tagesziel erreicht: ${goal.label}")
    }

    /** Zusatz zur Ansage: was bis zum Tagesziel fehlt. */
    private fun goalSpeech(): String {
        val left = goal.value - dayAmount(dayStart(System.currentTimeMillis()))
        if (left <= 0) return ""
        val n = kotlin.math.ceil(left).toInt()
        return if (goal.minutes) " Noch $n Minuten bis zum Tagesziel."
        else String.format(Locale.GERMANY, " Noch %,d Schritte bis zum Tagesziel.", n)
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
        lines.addLast(timeFormat.format(Date()) + " " + text)
        while (lines.size > 800) lines.removeFirst()
        Log.d("HG6", text)
    }

    @Synchronized
    fun logText(): String = lines.joinToString("\n")
}

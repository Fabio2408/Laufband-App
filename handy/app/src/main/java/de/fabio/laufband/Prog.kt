package de.fabio.laufband

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** Programme in der App: Auswahl, Einstellungen und das laufende Programm. */
object Prog {
    private const val CUSTOM_KEY = "eigenesIntervall"
    private const val ZONE_KEY = "pulszone"

    var custom by mutableStateOf(Programs.CUSTOM_DEFAULT)
        private set
    var zone by mutableStateOf(Programs.ZONE_DEFAULT)
        private set
    var pickerOpen by mutableStateOf(false)
        private set
    var picked by mutableStateOf("i21")

    /** Anzeige des laufenden Programms, null = keins. */
    var card by mutableStateOf<ProgCard?>(null)
        private set

    /** Programmname für das aktuelle Training (bleibt nach dem Programmende bis zum Abschluss). */
    var name: String? = null
        private set

    private var run: ProgramRun? = null
    val active: Boolean get() = run != null
    val runningId: String? get() = run?.def?.id

    private val env = object : ProgEnv {
        override val now: Long get() = System.currentTimeMillis()
        override val minKmh: Double get() = Hg6.treadmill.minKmh
        override val maxKmh: Double get() = Hg6.treadmill.maxKmh
        override val target: Double? get() = Hg6.treadmill.target
        override fun running() = Hg6.treadmill.running()
        override fun setSpeed(kmh: Double) = Hg6.treadmill.setSpeed(kmh)
        override fun bpm() = Hg6.pulse.fresh()
        override fun bpmAverage(from: Long, to: Long) = Hg6.pulse.average(from, to)
        override fun say(text: String) = Sound.say(text)
        override fun beep(kind: Beep) = Sound.beep(kind)
        override fun status(text: String) = Hg6.status(text)
        override fun log(text: String) = Hg6.log(text)
    }

    fun init() {
        custom = Programs.load(read(CUSTOM_KEY), Programs.CUSTOM_FIELDS, Programs.CUSTOM_DEFAULT)
        zone = Programs.load(read(ZONE_KEY), Programs.ZONE_FIELDS, Programs.ZONE_DEFAULT)
    }

    private fun read(key: String): Map<String, Double> = try {
        val o = JSONObject(Hg6.prefs.getString(key, null) ?: "{}")
        o.keys().asSequence().associateWith { o.optDouble(it, Double.NaN) }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun write(key: String, values: Map<String, Double>) {
        val o = JSONObject()
        for ((k, v) in values) o.put(k, v)
        Hg6.prefs.edit().putString(key, o.toString()).apply()
    }

    fun defs(): List<Programs.Def> = Programs.programs(custom, zone)

    fun open() {
        Video.pause()
        Video.exitFull()
        pickerOpen = true
        run?.let { picked = it.def.id }
    }

    fun close() {
        pickerOpen = false
    }

    fun toggle() = if (pickerOpen) close() else open()

    fun changeField(zoneSet: Boolean, key: String, dir: Int) {
        if (zoneSet) {
            zone = Programs.change(zone, Programs.ZONE_FIELDS, key, dir)
            write(ZONE_KEY, zone)
        } else {
            custom = Programs.change(custom, Programs.CUSTOM_FIELDS, key, dir)
            write(CUSTOM_KEY, custom)
        }
    }

    fun takeSuggestion(s: Programs.Suggestion) {
        zone = zone + mapOf("lo" to s.lo.toDouble(), "hi" to s.hi.toDouble())
        write(ZONE_KEY, zone)
    }

    fun start(id: String) {
        val def = defs().firstOrNull { it.id == id } ?: return
        run = ProgramRun(def, zone, env)
        name = def.name
        close()
        Hg6.log("Programm: ${def.name}")
        publish()
    }

    fun end() {
        if (run == null) return
        run = null
        Hg6.status(if (Hg6.treadmill.running()) "Programm beendet. Das Band läuft weiter." else "Programm beendet")
        publish()
    }

    /** Training abgeschlossen: Programm und Name vergessen. */
    fun clear() {
        run = null
        name = null
        publish()
    }

    fun pause() {
        run?.pause()
        publish()
    }

    fun onSpeed(target: Double) {
        run?.onSpeed(target)
    }

    fun onManual() {
        run?.onManual()
    }

    fun tick(dt: Double) {
        val r = run ?: return
        val finished = r.tick(dt)
        name = r.name
        if (finished && run === r) run = null
        publish()
    }

    fun publish() {
        card = run?.card()
    }
}

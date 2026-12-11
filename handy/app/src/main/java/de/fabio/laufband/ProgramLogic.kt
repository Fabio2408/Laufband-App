package de.fabio.laufband

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Töne wie in der Web-App: Zählen, Wechsel, Fertig. */
enum class Beep(val freq: Double, val dur: Double) {
    COUNT(880.0, 0.12), CHANGE(1320.0, 0.35), DONE(660.0, 0.6),
}

/** Was ein laufendes Programm von außen braucht. So lässt sich die Regelung ohne Band testen. */
interface ProgEnv {
    val now: Long
    val minKmh: Double
    val maxKmh: Double
    val target: Double?
    fun running(): Boolean
    /** Muss bei Erfolg [ProgramRun.onSpeed] mit dem neuen Soll aufrufen. */
    fun setSpeed(kmh: Double): Boolean
    /** Frischer Puls oder null. */
    fun bpm(): Int?
    fun bpmAverage(from: Long, to: Long): Double?
    fun say(text: String)
    fun beep(kind: Beep)
    fun status(text: String)
    fun log(text: String)
}

/** Programme, Einstellfelder und Regelung, übernommen aus der Web-App. */
object Programs {
    const val STEP = 0.5
    const val WARM = 3.5
    const val HARD_MAX = 12.0

    data class Phase(val name: String, val kmh: Double?, val s: Int)

    data class Def(val id: String, val name: String, val info: String, val phases: List<Phase>) {
        val total: Int = phases.sumOf { it.s }
        val label: String get() = "$info, ${(total / 60.0).roundToInt()} Min"
    }

    /** Einstellbarer Wert: Schlüssel, Bezeichnung, Schritt, Minimum, Maximum. */
    data class Field(val key: String, val label: String, val step: Double, val lo: Double, val hi: Double)

    val CUSTOM_FIELDS = listOf(
        Field("fast", "Tempo zügig", 0.5, 1.0, HARD_MAX), Field("slow", "Tempo locker", 0.5, 1.0, HARD_MAX),
        Field("fastMin", "Dauer zügig", 1.0, 1.0, 10.0), Field("slowMin", "Dauer locker", 1.0, 1.0, 10.0),
        Field("rounds", "Runden", 1.0, 1.0, 20.0),
    )
    val ZONE_FIELDS = listOf(
        Field("lo", "Puls von", 1.0, 80.0, 185.0), Field("hi", "Puls bis", 1.0, 85.0, 190.0),
        Field("dur", "Dauer", 5.0, 10.0, 90.0), Field("warm", "Einlauftempo", 0.5, 1.0, HARD_MAX),
        Field("warmMin", "Einlaufzeit", 1.0, 0.0, 10.0), Field("cap", "Höchsttempo", 0.5, 2.0, HARD_MAX),
    )
    val CUSTOM_DEFAULT = mapOf("fast" to 5.5, "slow" to 4.0, "fastMin" to 2.0, "slowMin" to 1.0, "rounds" to 8.0)
    val ZONE_DEFAULT = mapOf("lo" to 120.0, "hi" to 130.0, "dur" to 30.0, "warm" to 3.5, "warmMin" to 2.0, "cap" to 6.0)

    private fun rounds(n: Int, fast: Double, fastS: Int, slow: Double, slowS: Int) =
        (1..n).flatMap { listOf(Phase("Zügig", fast, fastS), Phase("Locker", slow, slowS)) }

    fun programs(c: Map<String, Double>, z: Map<String, Double>): List<Def> {
        val fast = c.getValue("fast")
        val slow = c.getValue("slow")
        val fastMin = c.getValue("fastMin").toInt()
        val slowMin = c.getValue("slowMin").toInt()
        val n = c.getValue("rounds").toInt()
        val lo = z.getValue("lo").toInt()
        val hi = z.getValue("hi").toInt()
        val warm = z.getValue("warm")
        val warmS = z.getValue("warmMin").toInt() * 60
        val zoneS = max(300, z.getValue("dur").toInt() * 60 - warmS - 180)
        return listOf(
            Def(
                "i21", "Intervall 2:1", "8 × 2 Min zügig, 1 Min locker",
                listOf(Phase("Aufwärmen", WARM, 180)) + rounds(8, 5.5, 120, 4.0, 60) + Phase("Auslaufen", WARM, 180),
            ),
            Def(
                "pyr", "Pyramide", "Alle 3 Min schneller bis 6 km/h, dann zurück",
                listOf(
                    Phase("Aufwärmen", WARM, 180), Phase("Steigern", 4.0, 180), Phase("Steigern", 4.5, 180),
                    Phase("Steigern", 5.0, 180), Phase("Steigern", 5.5, 180), Phase("Spitze", 6.0, 180),
                    Phase("Senken", 5.5, 180), Phase("Senken", 5.0, 180), Phase("Senken", 4.5, 180),
                    Phase("Auslaufen", WARM, 180),
                ),
            ),
            Def(
                "kurz", "Kurz und knackig", "6 × 1 Min schnell, 1 Min locker",
                listOf(Phase("Aufwärmen", WARM, 120)) + rounds(6, 6.0, 60, 4.0, 60) + Phase("Auslaufen", WARM, 60),
            ),
            Def(
                "eigen", "Eigenes Intervall",
                "$n × $fastMin Min ${Fmt.kmh(fast)}, $slowMin Min ${Fmt.kmh(slow)} km/h",
                listOf(Phase("Aufwärmen", WARM, 180)) + rounds(n, fast, fastMin * 60, slow, slowMin * 60) +
                    Phase("Auslaufen", WARM, 180),
            ),
            Def(
                "zone", "Pulszone $lo–$hi", "Tempo regelt sich nach deinem Puls, bis ${Fmt.kmh(z.getValue("cap"))} km/h",
                listOf(Phase("Einlaufen", warm, warmS), Phase("Pulszone", null, zoneS), Phase("Auslaufen", warm, 180))
                    .filter { it.s > 0 },
            ),
        )
    }

    fun fieldText(key: String, v: Double): String = when {
        key == "lo" || key == "hi" -> "${v.toInt()} /min"
        key == "rounds" -> v.toInt().toString()
        key.endsWith("Min") || key == "dur" -> "${v.toInt()} Min"
        else -> Fmt.kmh(v) + " km/h"
    }

    /** Einen Wert ändern; bei der Pulszone bleibt der Bereich mindestens 5 Schläge breit. */
    fun change(values: Map<String, Double>, fields: List<Field>, key: String, dir: Int): Map<String, Double> {
        val f = fields.first { it.key == key }
        val out = values.toMutableMap()
        out[key] = ((values.getValue(key) + dir * f.step).coerceIn(f.lo, f.hi) * 10).roundToInt() / 10.0
        if (fields === ZONE_FIELDS) {
            if (key == "lo" && out.getValue("hi") < out.getValue("lo") + 5) out["hi"] = out.getValue("lo") + 5
            if (key == "hi" && out.getValue("lo") > out.getValue("hi") - 5) out["lo"] = out.getValue("hi") - 5
        }
        return out
    }

    /** Gespeicherte Werte übernehmen, soweit gültig. */
    fun load(saved: Map<String, Double>, fields: List<Field>, defaults: Map<String, Double>): Map<String, Double> {
        val out = defaults.toMutableMap()
        for (f in fields) saved[f.key]?.takeIf { it.isFinite() && it >= f.lo && it <= f.hi }?.let { out[f.key] = it }
        if (fields === ZONE_FIELDS && out.getValue("hi") < out.getValue("lo") + 5) out["hi"] = out.getValue("lo") + 5
        return out
    }

    data class Suggestion(val lo: Int, val hi: Int, val top: Int)

    /** Vorschlag 60–70 % von grob 220 minus Alter. */
    fun zoneSuggestion(age: Int): Suggestion? {
        if (age <= 0) return null
        val top = 220 - age
        val lo = (0.6 * top).roundToInt().coerceIn(80, 185)
        val hi = min(190, max(lo + 5, (0.7 * top).roundToInt()))
        return Suggestion(lo, hi, top)
    }

    fun kmhSpeech(v: Double) = Fmt.kmh(v) + " Kilometer pro Stunde"
    fun distSpeech(m: Double) =
        if (m < 1000) "${floor(m).toInt()} Meter" else String.format(java.util.Locale.GERMANY, "%.2f", m / 1000) + " Kilometer"
}

/**
 * Regelung der Pulszone: Der Puls braucht nach einem Tempowechsel bis zu etwa 3 Minuten, bis er sich einpendelt.
 * Knapp unter dem Bereich darum nur selten schneller; liegt der Puls weit darunter, früher und in größeren Schritten.
 * Schneller immer mit Ankündigung, langsamer früher und ohne Wartezeit.
 */
object Hrz {
    const val WINDOW = 15_000L      // Mittelwert über 15 s, damit Ausreißer nicht steuern
    const val UP_WAIT = 90.0        // s seit dem letzten Wechsel, bevor es schneller wird, wenn der Puls knapp darunter liegt
    const val MID_BPM = 8.0         // so viele Schläge unter der Untergrenze: nach MID_WAIT schneller
    const val MID_WAIT = 45.0
    const val FAR_BPM = 15.0        // so viele darunter: schon nach FAR_WAIT schneller
    const val FAR_WAIT = 30.0
    const val BPM_PER_KMH = 15.0    // angenommener Pulsanstieg je km/h, eher hoch, damit Schritte nicht zu groß werden
    const val BIG_STEP = 1.5        // größter Schritt unter SLOW_KMH
    const val MID_STEP = 1.0        // größter Schritt ab SLOW_KMH
    const val SLOW_KMH = 3.0
    const val MANUAL_WAIT = 60.0    // nach einem Handeingriff mindestens so lange nicht schneller
    const val DOWN_WAIT = 45.0      // s seit dem letzten Wechsel, bevor es langsamer wird
    const val URGENT_WAIT = 20.0    // s bis zur Senkung, wenn der Puls deutlich zu hoch ist
    const val URGENT_BPM = 10.0     // „deutlich“ = so viele Schläge über der Obergrenze, nach Abzug eines laufenden Abfalls
    const val ALARM_BPM = 20.0      // so weit darüber senkt die App weiter, auch wenn der Puls schon fällt
    const val TREND = 3.0           // Schläge pro 30 s, ab denen der Puls als steigend oder fallend gilt
    const val TREND_NOW = 10_000L   // Puls jetzt = Mittel der letzten 10 s …
    const val THEN_FROM = 40_000L   // … verglichen mit dem Mittel von vor 40 bis 25 s
    const val THEN_TO = 25_000L
    const val FLOOR = 2.0           // langsamer regelt die Pulszone nicht
    const val LAST_UP = 30.0        // so kurz vor dem Auslaufen nicht mehr schneller
    const val QUIET_SAY = 10_000L   // ms ohne frischen Puls, bevor „Kein Puls“ angesagt wird
}

/** Zustand der Pulszonen-Regelung. */
class ZoneCtl(val lo: Int, val hi: Int, val cap: Double, var kmh: Double) {
    var since = 0.0
    var upAt = 0L
    var upBy = Programs.STEP
    var manual = false
    var beeped = 0
    var inZone = 0.0
    var total = 0.0
    var lost = false
    var lostAt = 0L
    var capSaid = false
    var floorSaid = false
    var state = ""

    /** Wie viel schneller und wann? Ein noch laufender Anstieg zählt schon mit, damit der Puls nicht über das Ziel schießt. */
    fun upStep(avg: Double, trend: Double): Double {
        val gap = lo - (avg + max(0.0, trend))
        val mid = gap >= Hrz.MID_BPM
        var wait = if (gap >= Hrz.FAR_BPM) Hrz.FAR_WAIT else if (mid) Hrz.MID_WAIT else Hrz.UP_WAIT
        if (manual) wait = max(wait, Hrz.MANUAL_WAIT)
        if (since < wait || (!mid && trend >= Hrz.TREND)) return 0.0
        if (!mid) return Programs.STEP
        val most = if (kmh < Hrz.SLOW_KMH) Hrz.BIG_STEP else Hrz.MID_STEP
        return min(most, max(Programs.STEP, floor(gap / Hrz.BPM_PER_KMH / Programs.STEP) * Programs.STEP))
    }
}

/** Anzeige der Programmkarte (und der Vollbild-Leiste). */
data class ProgCard(
    val title: String,
    val next: String,
    val left: String,
    val progress: Float,
    val dir: Int,            // 1 schneller, −1 langsamer, 0 kein Wechsel
    val soon: Boolean,
    val fsPhase: String,
    val fsLeft: String,
)

/** Ein laufendes Programm. Läuft nur mit dem Band: Bei Stopp bleibt es in seiner Phase stehen. */
class ProgramRun(val def: Programs.Def, zone: Map<String, Double>, private val env: ProgEnv) {
    private class Flash(val up: Boolean, val kmh: Double, val until: Long)

    var i = 0
        private set
    var t = 0.0
        private set
    var done = 0.0
        private set
    var applied = false
        private set
    var fresh = true
        private set
    private var spoke = -1
    private var beeped = ""
    private var flash: Flash? = null
    val ctl: ZoneCtl? = if (def.id == "zone") {
        ZoneCtl(
            zone.getValue("lo").toInt(), zone.getValue("hi").toInt(),
            min(zone.getValue("cap"), Programs.HARD_MAX), zone.getValue("warm"),
        )
    } else null

    /** Programmname für das Training, bei der Pulszone mit Anteil im Bereich. */
    var name: String = def.name
        private set

    private fun clamp(v: Double) = v.coerceIn(env.minKmh, env.maxKmh)
    private fun phaseKmh(ph: Programs.Phase) = clamp(ph.kmh ?: ctl!!.kmh)
    private fun phaseSpeech(ph: Programs.Phase) =
        if (ph.kmh != null) ph.name + ", " + Programs.kmhSpeech(clamp(ph.kmh)) else ph.name

    fun onSpeed(target: Double) {
        ctl?.let { it.kmh = target; it.since = 0.0 }
    }

    /** Pulszone lässt dir nach einem Handeingriff Zeit, angekündigte Erhöhung entfällt. */
    fun onManual() {
        ctl?.let { it.manual = true; it.upAt = 0 }
    }

    fun pause() {
        applied = false
        ctl?.upAt = 0
    }

    private fun flashChange(from: Double?, to: Double?) {
        if (from == null || to == null || to == from) return
        flash = Flash(to > from, to, env.now + 5000)
    }

    // Tempo der aktuellen Phase einstellen, sobald das Band läuft
    private fun applyPhase() {
        val ph = def.phases[i]
        val from = if (fresh) null else env.target
        if (fresh) env.say(def.name + ". " + phaseSpeech(ph) + ".")
        if (env.setSpeed(phaseKmh(ph))) {
            applied = true
            fresh = false
            flashChange(from, env.target)
        }
    }

    /** Einmal pro Takt, solange das Band läuft. Liefert true, wenn das Programm geschafft ist. */
    fun tick(dt: Double): Boolean {
        if (!env.running()) return false
        if (!applied) {
            applyPhase()
            return false
        }
        t += dt
        done += dt
        val ph = def.phases[i]
        val next = def.phases.getOrNull(i + 1)
        val left = ph.s - t
        if (ph.kmh == null) zoneControl(dt, left)
        if (next != null) {
            if (left <= 6 && spoke != i) {
                spoke = i
                env.say("Gleich " + phaseSpeech(next) + ".")
            }
            val n = ceil(left).toInt()
            if (n in 1..3 && beeped != "$i:$n") {
                beeped = "$i:$n"
                env.beep(Beep.COUNT)
            }
        }
        if (left > 0) return false
        if (next == null) {
            env.beep(Beep.DONE)
            env.say("Programm geschafft. Das Band läuft weiter.")
            env.status("Programm „${def.name}“ geschafft. Das Band läuft weiter.")
            return true
        }
        i++
        t = min(-left, 1.0)
        env.beep(Beep.CHANGE)
        applyPhase()
        return false
    }

    // Pulszone: hält den Puls im Zielbereich, indem das Tempo in 0,5-km/h-Schritten nachgeführt wird
    private fun zoneControl(dt: Double, left: Double) {
        val c = ctl ?: return
        val now = env.now
        c.since += dt
        val avg = if (env.bpm() != null) env.bpmAverage(now - Hrz.WINDOW, now) else null
        if (avg == null) {
            c.upAt = 0
            c.state = "lost"
            if (c.lostAt == 0L) c.lostAt = now
            if (!c.lost && now - c.lostAt >= Hrz.QUIET_SAY) {
                c.lost = true
                env.say("Kein Puls. Das Tempo bleibt.")
                env.status("Kein Puls: Die Pulszone hält das Tempo, bis wieder Werte kommen.")
            }
            return
        }
        c.lostAt = 0
        if (c.lost) {
            c.lost = false
            env.log("Pulszone: Puls wieder da")
        }
        c.total += dt
        if (avg >= c.lo && avg <= c.hi) c.inZone += dt
        name = def.name + if (c.total >= 60) ", ${(100 * c.inZone / c.total).roundToInt()} % im Bereich" else ""
        val recent = env.bpmAverage(now - Hrz.TREND_NOW, now)
        val before = env.bpmAverage(now - Hrz.THEN_FROM, now - Hrz.THEN_TO)
        val trend = if (recent != null && before != null) recent - before else 0.0
        val bottom = max(env.minKmh, Hrz.FLOOR)
        c.state = if (avg > c.hi) "high" else if (avg < c.lo) "low" else "in"

        if (c.upAt != 0L) {                                  // angekündigte Erhöhung läuft
            if (avg >= c.lo) {
                c.upAt = 0
                return
            }
            val n = ceil((c.upAt - now) / 1000.0).toInt()
            if (n in 1..3 && c.beeped != n) {
                c.beeped = n
                env.beep(Beep.COUNT)
            }
            if (now >= c.upAt) {
                c.upAt = 0
                env.beep(Beep.CHANGE)
                c.floorSaid = false
                c.manual = false
                val from = c.kmh
                if (env.setSpeed(c.kmh + c.upBy)) flashChange(from, env.target)
            }
            return
        }
        fun slower(delta: Double, text: String) {
            env.beep(Beep.CHANGE)
            env.say(text)
            c.capSaid = false
            c.manual = false
            val from = c.kmh
            if (env.setSpeed(max(bottom, c.kmh - delta))) flashChange(from, env.target)
        }
        val over = avg + min(0.0, trend) - c.hi              // was über dem Bereich bleibt, wenn ein laufender Abfall weitergeht
        var by = 0.0
        if ((over > Hrz.URGENT_BPM || avg > c.hi + Hrz.ALARM_BPM) && c.since >= Hrz.URGENT_WAIT && c.kmh > bottom) {
            slower(2 * Programs.STEP, "Puls deutlich über dem Zielbereich. Langsamer.")
        } else if (avg > c.hi && c.since >= Hrz.DOWN_WAIT && trend > -Hrz.TREND && c.kmh > bottom) {
            slower(Programs.STEP, "Puls über dem Zielbereich. Etwas langsamer.")
        } else if (avg < c.lo && left > Hrz.LAST_UP && c.upStep(avg, trend).also { by = it } > 0) {
            val room = floor((min(c.cap, env.maxKmh) - c.kmh) / Programs.STEP + 1e-9) * Programs.STEP
            if (room >= Programs.STEP) {
                c.upBy = min(by, room)
                c.upAt = now + 3500
                c.beeped = 0
                env.say(
                    if (c.upBy > Programs.STEP) {
                        "Puls deutlich unter dem Zielbereich. Gleich schneller, auf ${Programs.kmhSpeech(c.kmh + c.upBy)}."
                    } else "Puls unter dem Zielbereich. Gleich etwas schneller.",
                )
            } else if (!c.capSaid) {
                c.capSaid = true
                env.say("Höchsttempo erreicht.")
                env.status("Pulszone: Höchsttempo ${Fmt.kmh(min(c.cap, env.maxKmh))} km/h erreicht")
            }
        }
        if (avg > c.hi && c.kmh <= bottom && !c.floorSaid) {
            c.floorSaid = true
            env.status("Der Puls bleibt über dem Zielbereich, obwohl das Band schon langsam läuft.")
        }
    }

    /** Text und Farben der Programmkarte wie `renderProgram` der Web-App. */
    fun card(): ProgCard {
        val now = env.now
        val ph = def.phases[i]
        val next = def.phases.getOrNull(i + 1)
        val left = max(0.0, ph.s - t)
        val nextText = if (next != null) "Danach ${next.name}" + (next.kmh?.let { " " + Fmt.kmh(clamp(it)) } ?: "")
        else "Letzte Phase"
        val title: String
        var sub: String
        if (fresh) {
            title = def.name
            sub = "Startet mit dem Band, zuerst ${ph.name} ${Fmt.kmh(phaseKmh(ph))} km/h"
        } else if (ph.kmh == null) {
            val c = ctl!!
            val bpm = env.bpm()?.toString() ?: "–"
            val pct = if (c.total >= 60) ", ${(100 * c.inZone / c.total).roundToInt()} % der Zeit im Bereich" else ""
            title = "Pulszone ${c.lo}–${c.hi}"                // Tempo steht schon im Tacho
            sub = when {
                !applied -> "Pausiert, geht mit dem Band weiter"
                c.state == "lost" -> "Kein Puls, Tempo bleibt"
                c.upAt != 0L -> "Puls $bpm, gleich schneller"
                else -> "Puls $bpm" + (mapOf("high" to ", zu hoch", "low" to ", zu niedrig", "in" to ", im Bereich")[c.state] ?: "") + pct
            }
        } else {
            title = "${ph.name} ${Fmt.kmh(clamp(ph.kmh))} km/h"
            sub = if (!applied) "Pausiert, geht mit dem Band weiter" else nextText
        }
        val leftText = Fmt.clock(ceil(left))
        val upAt = ctl?.upAt ?: 0L
        val soon = (next != null && applied && left <= 3) || upAt != 0L
        var fsPhase = ph.name
        var fsLeft = leftText
        var dir = 0
        // Automatischer Tempowechsel: Karte färbt sich, Text nennt das neue Tempo
        if (upAt != 0L) {
            val c = ctl!!
            val kmh = clamp(c.kmh + c.upBy)
            val wait = max(1, ceil((upAt - now) / 1000.0).toInt())
            dir = 1
            sub = "Gleich schneller: ${Fmt.kmh(kmh)} km/h in $wait"
            fsPhase = "Gleich schneller"
            fsLeft = Fmt.kmh(kmh)
        } else {
            val f = flash?.takeIf { now < it.until }
            if (f != null) {
                val word = if (f.up) "Schneller" else "Langsamer"
                dir = if (f.up) 1 else -1
                sub = "$word: ${Fmt.kmh(f.kmh)} km/h"
                fsPhase = word
                fsLeft = Fmt.kmh(f.kmh)
            }
        }
        val progress = if (def.total > 0) (done / def.total).toFloat().coerceIn(0f, 1f) else 0f
        return ProgCard(title, sub, leftText, progress, dir, soon, fsPhase, fsLeft)
    }
}

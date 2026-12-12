package de.fabio.laufband

import de.fabio.laufband.ble.TreadmillData
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Körperbezogene Schätzungen, wie in der Web-App. */
object Body {
    // Schrittlänge als Anteil der Körpergröße je Tempo in km/h.
    // Abgeleitet aus Gangmessungen (21 Erwachsene, Ø 166,7 cm): pmc.ncbi.nlm.nih.gov/articles/PMC5430280
    private val STRIDE = listOf(0.68 to 0.258, 1.25 to 0.282, 2.95 to 0.348, 4.74 to 0.420, 7.09 to 0.522)

    /** Schrittlänge in Metern. */
    fun stepLength(kmh: Double, cm: Int): Double {
        var f = STRIDE[0].second
        for (i in 1 until STRIDE.size) {
            val (x0, y0) = STRIDE[i - 1]
            val (x1, y1) = STRIDE[i]
            if (kmh > x0) f = y0 + (y1 - y0) * min(1.0, (kmh - x0) / (x1 - x0))
        }
        return f * cm / 100.0
    }

    /** Grobe MET-Schätzung nach Tempo (ACSM-nah). */
    fun met(kmh: Double): Double {
        val vmin = kmh * 1000 / 60
        val vo2 = if (kmh < 7) 3.5 + 0.1 * vmin else 3.5 + 0.2 * vmin
        return vo2 / 3.5
    }
}

/**
 * Das laufende Training. Zeit, Strecke und Kalorien kommen bevorzugt vom Band;
 * setzt das Band nach einem Stopp auf 0 zurück, wird das über Basiswerte überbrückt.
 * Was das Band nicht meldet, zählt die App selbst.
 */
class Workout {
    var id: Long? = null          // Startzeit in ms, null = kein Training
        private set
    var sec = 0.0
        private set
    var meters = 0.0
        private set
    var steps = 0.0
        private set
    /** Schritte aus Strecke und Schrittlänge, zum Vergleich mit dem Zähler des Bands. */
    var estSteps = 0.0
        private set
    var kcal = 0.0
        private set
    var hrMax = 0
        private set
    var lastMoveAt = 0L
        private set
    val samples = ArrayList<Pair<Long, Int>>()     // Puls alle 5 s, für Health Connect

    private var hrSum = 0.0
    var hrTime = 0.0
        private set
    private var lastSampleAt = 0L

    var hasTime = false
        private set
    var hasDist = false
        private set
    var hasKcal = false
        private set
    var hasSteps = false
        private set
    private var baseSec = 0.0
    private var baseM = 0.0
    private var baseKcal = 0.0
    private var baseSteps = 0.0
    private var lastElapsed: Int? = null
    private var lastDist: Int? = null
    private var lastKcal: Int? = null
    private var lastSteps: Int? = null
    private var sync = true

    val hrAvg: Int get() = if (hrTime >= 30) (hrSum / hrTime).roundToInt() else 0

    fun begin(now: Long) {
        id = now
    }

    /** Bewegung seit dem letzten Takt verbuchen. */
    fun move(kmh: Double, dt: Double, heightCm: Int, weightKg: Int, bpm: Int?, now: Long) {
        val m = kmh / 3.6 * dt
        if (!hasTime) sec += dt                 // Zeit/Strecke vom Band haben Vorrang, sonst selbst zählen
        if (!hasDist) meters += m
        if (heightCm > 0) {
            val est = m / Body.stepLength(kmh, heightCm)
            estSteps += est
            if (!hasSteps) steps += est             // zählt das Band selbst, gilt sein Wert
        }
        if (!hasKcal && weightKg > 0) kcal += Body.met(kmh) * weightKg / 3600.0 * dt
        if (bpm != null) {
            hrSum += bpm * dt
            hrTime += dt
            hrMax = max(hrMax, bpm)
            if (now - lastSampleAt >= 5000) {
                samples += now to bpm
                lastSampleAt = now
            }
        }
        lastMoveAt = now
    }

    /** Verbindungslücke geschätzt ergänzen; liefert die ergänzten Meter. */
    fun bridge(gapSec: Double, kmh: Double, heightCm: Int, now: Long): Double {
        val m = kmh / 3.6 * gapSec
        if (!hasTime) sec += gapSec             // zählt das Band selbst, deckt es die Lücke schon ab
        if (!hasDist) meters += m
        if (heightCm > 0) {
            val est = m / Body.stepLength(kmh, heightCm)
            estSteps += est
            if (!hasSteps) steps += est
        }
        lastMoveAt = now
        return m
    }

    /** Werte des Bands übernehmen. */
    fun applyBand(d: TreadmillData) {
        d.elapsed?.let { e ->
            if (sync) baseSec = max(0.0, sec - e)
            else {
                val last = lastElapsed
                if (last != null && e + 2 < last) baseSec += last
            }
            lastElapsed = e
            hasTime = true
            sec = max(0.0, baseSec + e)
        }
        d.dist?.let { m ->
            if (sync) baseM = max(0.0, meters - m)
            else {
                val last = lastDist
                if (last != null && m + 5 < last) baseM += last
            }
            lastDist = m
            hasDist = true
            meters = max(0.0, baseM + m)
        }
        d.kcal?.let { k ->
            if (k >= 0) {
                if (sync) baseKcal = max(0.0, kcal - k)
                else {
                    val last = lastKcal
                    if (last != null && k + 1 < last) baseKcal += last
                }
                lastKcal = k
                hasKcal = true
                kcal = max(0.0, baseKcal + k)
            }
        }
        d.steps?.let { s ->
            if (sync) baseSteps = max(0.0, steps - s)
            else {
                val last = lastSteps
                if (last != null && s + 5 < last) baseSteps += last
            }
            lastSteps = s
            hasSteps = true
            steps = max(0.0, baseSteps + s)
        }
        if (d.elapsed != null || d.dist != null || d.kcal != null || d.steps != null) sync = false
    }

    fun clear() {
        id = null
        sec = 0.0; meters = 0.0; steps = 0.0; estSteps = 0.0; kcal = 0.0
        hrSum = 0.0; hrTime = 0.0; hrMax = 0
        lastMoveAt = 0L; lastSampleAt = 0L
        samples.clear()
        rebaseBand()
    }

    /**
     * Was das Band bis jetzt gezählt hat, gehört zum abgeschlossenen Training. Pakete, die nach dem Beenden
     * noch mit den alten Ständen kommen, zählen darum nicht neu; setzt das Band auf 0, beginnt es sauber.
     */
    private fun rebaseBand() {
        val known = lastElapsed != null || lastDist != null || lastKcal != null || lastSteps != null
        baseSec = -(lastElapsed ?: 0).toDouble()
        baseM = -(lastDist ?: 0).toDouble()
        baseKcal = -(lastKcal ?: 0).toDouble()
        baseSteps = -(lastSteps ?: 0).toDouble()
        hasTime = false; hasDist = false; hasKcal = false; hasSteps = false
        sync = !known
    }
}

/** Anzeigeformate wie in der Web-App. */
object Fmt {
    private val de = Locale.GERMANY

    fun kmh(v: Double?): String = if (v == null) "–" else String.format(de, "%.1f", v)

    fun clock(s: Double): String {
        val t = s.toLong().coerceAtLeast(0)
        val h = t / 3600
        val m = (t / 60) % 60
        val sec = t % 60
        return if (h > 0) String.format(de, "%d:%02d:%02d", h, m, sec) else String.format(de, "%d:%02d", m, sec)
    }

    fun distance(m: Double): String =
        if (m < 1000) "${m.toInt()} m" else String.format(de, "%.2f km", m / 1000)

    fun span(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 60 -> "$s s"
            s < 3600 -> "${s / 60} min ${s % 60} s"
            else -> "${s / 3600} h ${(s / 60) % 60} min"
        }
    }

    fun hex(v: ByteArray): String = v.joinToString(" ") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xff) }

    fun date(ms: Long): String = SimpleDateFormat("EE dd.MM., HH:mm", de).format(Date(ms))

    fun time(ms: Long): String = SimpleDateFormat("HH:mm:ss", de).format(Date(ms))
}

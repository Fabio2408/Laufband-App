package de.fabio.laufband.ble

import java.util.Locale
import java.util.UUID

/** Bluetooth-Kennungen: FTMS (Fitnessgeräte), Herzfrequenz und die Fernsteuerung der Uhr-App „HG6 Puls“. */
object Uuids {
    private fun of(short: Int): UUID =
        UUID.fromString(String.format(Locale.ROOT, "0000%04x-0000-1000-8000-00805f9b34fb", short))

    val FTMS: UUID = of(0x1826)
    val CONTROL: UUID = of(0x2AD9)
    val DATA: UUID = of(0x2ACD)
    val RANGE: UUID = of(0x2AD4)
    val STATUS: UUID = of(0x2ADA)

    val HR: UUID = of(0x180D)
    val HR_MEASURE: UUID = of(0x2A37)

    val REMOTE: UUID = of(0xFFE0)
    val REMOTE_CMD: UUID = of(0xFFE1)
    val REMOTE_STATE: UUID = of(0xFFE2)

    val CCCD: UUID = of(0x2902)
}

/** Ein Datenpaket des Laufbands; was das Band nicht mitschickt, bleibt null. */
data class TreadmillData(
    val kmh: Double? = null,
    val dist: Int? = null,      // Meter
    val kcal: Int? = null,
    val elapsed: Int? = null,   // Sekunden
    val steps: Int? = null,     // Schrittzähler des Bands (HG6, nicht im FTMS-Standard)
)

object Ftms {
    private fun u8(v: ByteArray, o: Int) = v[o].toInt() and 0xff
    private fun u16(v: ByteArray, o: Int) = u8(v, o) or (u8(v, o + 1) shl 8)

    /** FTMS-Laufbanddaten: variable Felder je nach Flags. Gelesen werden Tempo, Strecke, Kalorien und Zeit. */
    fun parseTreadmill(v: ByteArray): TreadmillData {
        if (v.size < 2) return TreadmillData()
        val flags = u16(v, 0)
        var o = 2
        var kmh: Double? = null
        var dist: Int? = null
        var kcal: Int? = null
        var elapsed: Int? = null
        var steps: Int? = null
        fun out() = TreadmillData(kmh, dist, kcal, elapsed, steps)
        fun need(n: Int) = o + n <= v.size

        if ((flags and 0x001) == 0) {                       // aktuelles Tempo (fehlt, wenn Bit 0 gesetzt)
            if (!need(2)) return out()
            kmh = u16(v, o) / 100.0; o += 2
        }
        if ((flags and 0x002) != 0) o += 2                  // Durchschnittstempo
        if ((flags and 0x004) != 0) {                       // Strecke in Metern (24 Bit)
            if (!need(3)) return out()
            dist = u8(v, o) or (u8(v, o + 1) shl 8) or (u8(v, o + 2) shl 16); o += 3
        }
        if ((flags and 0x008) != 0) o += 4                  // Neigung + Rampenwinkel
        if ((flags and 0x010) != 0) o += 4                  // Höhengewinn
        if ((flags and 0x020) != 0) o += 1                  // Momentan-Pace
        if ((flags and 0x040) != 0) o += 1                  // Durchschnitts-Pace
        if ((flags and 0x080) != 0) {                       // Gesamtenergie (+ pro Stunde + pro Minute)
            if (!need(5)) return out()
            val k = u16(v, o); o += 5
            if (k != 0xFFFF) kcal = k                       // 0xFFFF heißt: nicht verfügbar
        }
        if ((flags and 0x100) != 0) o += 1                  // Herzfrequenz
        if ((flags and 0x200) != 0) o += 1                  // Metabolisches Äquivalent
        if ((flags and 0x400) != 0) {                       // vergangene Zeit in Sekunden
            if (!need(2)) return out()
            elapsed = u16(v, o); o += 2
        }
        if ((flags and 0x800) != 0) o += 2                  // Restzeit
        if ((flags and 0x1000) != 0) o += 4                 // Kraft am Band + Leistung
        // Bit 13 ist im Standard frei. Das HG6 schickt dort 24 Bit, die wie ein Schrittzähler laufen:
        // rund 95 pro Minute bei 3,5 km/h, 117 bei 5 km/h, weiter beim Auslaufen, 0 nach echtem Stopp.
        if ((flags and 0x2000) != 0 && need(3)) {
            steps = u8(v, o) or (u8(v, o + 1) shl 8) or (u8(v, o + 2) shl 16)
        }
        return out()
    }

    /** Tempobereich des Bands: kleinstes und größtes Tempo in km/h. */
    fun parseRange(v: ByteArray): Pair<Double, Double>? {
        if (v.size < 4) return null
        return u16(v, 0) / 100.0 to u16(v, 2) / 100.0
    }

    /** Herzfrequenz-Messung: Bit 0 der Flags entscheidet über 8 oder 16 Bit. */
    fun parseHeartRate(v: ByteArray): Int? {
        if (v.size < 2) return null
        return if ((v[0].toInt() and 1) != 0) {
            if (v.size < 3) null else u16(v, 1)
        } else u8(v, 1)
    }

    /** Befehl „Zieltempo setzen“ (Opcode 0x02, Tempo in 0,01 km/h). */
    fun speedCommand(raw: Int): ByteArray =
        byteArrayOf(0x02, (raw and 0xff).toByte(), ((raw shr 8) and 0xff).toByte())
}

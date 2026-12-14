package de.fabio.laufband

import android.content.Intent
import de.fabio.laufband.ble.TreadmillData

/**
 * Demo-Zustände für Bildschirmfotos im Test-Emulator (Start per adb mit `--es demo <name>`).
 * Greift nur auf einer frischen Installation ohne bekanntes Band und ohne Pulsquelle
 * und sendet nie etwas ans Band. Liefert die Ansicht, die geöffnet werden soll.
 */
object Demo {
    fun apply(intent: Intent?): Int? {
        val mode = intent?.getStringExtra("demo") ?: return null
        if (Hg6.treadmill.known || Hg6.pulse.known) return null
        val now = System.currentTimeMillis()
        Hg6.heightCm = 180
        Hg6.weightKg = 78
        if (Hg6.history.list.isEmpty()) {
            val a = now - 3_600_000
            val b = now - 86_400_000
            Hg6.history.upsert(Training(b, b + 2_710_000, 2710, 2850, 4260, 210))
            Hg6.history.upsert(
                Training(a, a + 1_835_000, 1835, 1920, 2874, 142, hrAvg = 118, hrMax = 131, hrSec = 1800, prog = "Intervall 2:1"),
            )
        }
        val t = Hg6.treadmill
        val w = Hg6.workout
        fun running() {
            w.begin(now - 754_000)
            w.applyBand(TreadmillData(kmh = 4.5, dist = 912, kcal = 61, elapsed = 754))
            w.move(4.5, 701.8, 180, 78, null, now)
        }
        when (mode) {
            "verbunden" -> t.demo(null)
            "countdown" -> t.demo(0.0, countdown = true)
            "laeuft" -> { running(); t.demo(4.5) }
            "pause" -> { running(); t.demo(0.0, stopped = true) }
            "verlauf", "profil" -> { running(); t.demo(0.0) }
            "programm" -> {
                running()
                t.demo(3.5)
                Prog.start("i21")
                Prog.tick(0.0)          // Aufwärmen einstellen
                Prog.tick(168.0)        // kurz vor dem ersten Wechsel
            }
            "auswahl" -> {
                Hg6.age = 45
                t.demo(null)
                Prog.open()
                Prog.picked = "zone"
            }
            "video" -> { t.demo(null); Video.useVideo(true) }
            "videolink", "vollbild", "video3", "video4" -> {
                running()
                t.demo(4.5)
                Video.useVideo(true)
                // Für die Bildschirmfotos: Darstellung wählen und stumm abspielen
                if (mode == "video3" || mode == "video4") Video.demo(mode.last() - '0')
                Video.open("https://www.youtube.com/watch?v=M7lc1UVf-VE")
                if (mode == "vollbild") Video.enterFull()
            }
        }
        Hg6.changed()
        return when (mode) {
            "verlauf" -> 1
            "profil" -> 2
            else -> 0
        }
    }
}

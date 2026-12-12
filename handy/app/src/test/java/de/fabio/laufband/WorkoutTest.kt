package de.fabio.laufband

import de.fabio.laufband.ble.TreadmillData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutTest {
    @Test
    fun schrittlaenge() {
        assertEquals(0.756, Body.stepLength(4.74, 180), 0.001)
        assertEquals(0.258 * 1.8, Body.stepLength(0.5, 180), 0.001)
        assertEquals(0.522 * 1.8, Body.stepLength(9.0, 180), 0.001)
    }

    @Test
    fun met() {
        assertEquals((3.5 + 0.1 * 5000.0 / 60) / 3.5, Body.met(5.0), 0.001)
        assertEquals((3.5 + 0.2 * 8000.0 / 60) / 3.5, Body.met(8.0), 0.001)
    }

    @Test
    fun selbstGezaehltOhneBandwerte() {
        val w = Workout()
        w.begin(0)
        w.move(kmh = 5.0, dt = 60.0, heightCm = 180, weightKg = 75, bpm = null, now = 60_000)
        assertEquals(60.0, w.sec, 0.001)
        assertEquals(5.0 / 3.6 * 60, w.meters, 0.001)
        assertEquals(Body.met(5.0) * 75 / 3600 * 60, w.kcal, 0.001)
        assertTrue(w.steps > 0)
    }

    @Test
    fun bandwerteHabenVorrang() {
        val w = Workout()
        w.begin(0)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 1234, kcal = 56, elapsed = 300))
        assertEquals(300.0, w.sec, 0.001)
        assertEquals(1234.0, w.meters, 0.001)
        assertEquals(56.0, w.kcal, 0.001)
        // Danach zählt die App Zeit und Strecke nicht mehr selbst
        w.move(kmh = 3.5, dt = 10.0, heightCm = 0, weightKg = 75, bpm = null, now = 10_000)
        assertEquals(300.0, w.sec, 0.001)
        assertEquals(1234.0, w.meters, 0.001)
        assertEquals(56.0, w.kcal, 0.001)
    }

    @Test
    fun resetDesBandsWirdUeberbrueckt() {
        val w = Workout()
        w.begin(0)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 1234, kcal = 56, elapsed = 300))
        w.applyBand(TreadmillData(kmh = 3.5, dist = 10, kcal = 1, elapsed = 5))   // Band beginnt nach Stopp bei 0
        assertEquals(305.0, w.sec, 0.001)
        assertEquals(1244.0, w.meters, 0.001)
        assertEquals(57.0, w.kcal, 0.001)
    }

    @Test
    fun pulsStichproben() {
        val w = Workout()
        w.begin(0)
        for (i in 1..12) w.move(kmh = 4.0, dt = 1.0, heightCm = 0, weightKg = 0, bpm = 120, now = i * 1000L)
        assertEquals(2, w.samples.size)            // alle 5 s (bei 5 und 10 s)
        assertEquals(0, w.hrAvg)                   // erst ab 30 s Puls
        for (i in 13..40) w.move(kmh = 4.0, dt = 1.0, heightCm = 0, weightKg = 0, bpm = 130, now = i * 1000L)
        assertTrue(w.hrAvg in 120..130)
        assertEquals(130, w.hrMax)
    }

    @Test
    fun clearSetztAllesZurueck() {
        val w = Workout()
        w.begin(0)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 100, kcal = 5, elapsed = 60))
        w.clear()
        assertEquals(null, w.id)
        assertEquals(0.0, w.sec, 0.0)
        assertFalse(w.hasTime)
    }

    @Test
    fun spaetePaketeNachBeendenZaehlenNicht() {
        val w = Workout()
        w.begin(0)
        w.applyBand(TreadmillData(kmh = 0.0, dist = 180, kcal = 9, elapsed = 171, steps = 321))
        w.clear()
        // Das Band schickt noch einmal die alten Stände, dann setzt es auf 0
        w.applyBand(TreadmillData(kmh = 0.0, dist = 180, kcal = 9, elapsed = 171, steps = 321))
        assertEquals(0.0, w.sec, 0.0)
        assertEquals(0.0, w.steps, 0.0)
        w.applyBand(TreadmillData(kmh = 0.0, dist = 0, kcal = 0, elapsed = 0, steps = 0))
        assertEquals(0.0, w.sec, 0.0)
        w.begin(1000)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 3, kcal = 0, elapsed = 5, steps = 8))
        assertEquals(5.0, w.sec, 0.0)
        assertEquals(3.0, w.meters, 0.0)
        assertEquals(8.0, w.steps, 0.0)
    }

    @Test
    fun schritteVomBandHabenVorrang() {
        val w = Workout()
        w.begin(0)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 0, kcal = 0, elapsed = 0, steps = 0))
        w.move(3.5, 10.0, 180, 0, null, 10_000)
        w.applyBand(TreadmillData(kmh = 3.5, dist = 10, kcal = 0, elapsed = 10, steps = 16))
        assertEquals(16.0, w.steps, 0.0)
        assertTrue(w.estSteps > 0)
        // Pause: Zähler läuft weiter; nach echtem Stopp beginnt er bei 0 und wird überbrückt
        w.applyBand(TreadmillData(kmh = 3.5, dist = 12, kcal = 0, elapsed = 12, steps = 20))
        w.applyBand(TreadmillData(kmh = 3.5, dist = 1, kcal = 0, elapsed = 1, steps = 2))
        assertEquals(22.0, w.steps, 0.0)
    }

    @Test
    fun formate() {
        assertEquals("3,5", Fmt.kmh(3.5))
        assertEquals("1:05", Fmt.clock(65.0))
        assertEquals("1:01:05", Fmt.clock(3665.0))
        assertEquals("999 m", Fmt.distance(999.4))
        assertEquals("1,23 km", Fmt.distance(1234.0))
    }
}

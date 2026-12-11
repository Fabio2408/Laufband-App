package de.fabio.laufband

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramTest {
    /** Band und Puls zum Ausprobieren. */
    private class FakeEnv : ProgEnv {
        override var now = 1_000_000L
        override var minKmh = 1.0
        override var maxKmh = 12.0
        override var target: Double? = null
        var run: ProgramRun? = null
        var moving = true
        var pulse: Int? = null
        val said = mutableListOf<String>()
        val beeps = mutableListOf<Beep>()

        override fun running() = moving
        override fun setSpeed(kmh: Double): Boolean {
            if (!moving) return false
            val t = kmh.coerceIn(minKmh, maxKmh)
            target = t
            run?.onSpeed(t)
            return true
        }
        override fun bpm() = pulse
        override fun bpmAverage(from: Long, to: Long) = pulse?.toDouble()
        override fun say(text: String) { said += text }
        override fun beep(kind: Beep) { beeps += kind }
        override fun status(text: String) {}
        override fun log(text: String) {}
    }

    private fun start(id: String, env: FakeEnv): ProgramRun {
        val def = Programs.programs(Programs.CUSTOM_DEFAULT, Programs.ZONE_DEFAULT).first { it.id == id }
        return ProgramRun(def, Programs.ZONE_DEFAULT, env).also { env.run = it }
    }

    private fun seconds(run: ProgramRun, env: FakeEnv, n: Int) = repeat(n) {
        env.now += 1000
        run.tick(1.0)
    }

    @Test
    fun programmeWieInDerWebApp() {
        val defs = Programs.programs(Programs.CUSTOM_DEFAULT, Programs.ZONE_DEFAULT)
        assertEquals(listOf("i21", "pyr", "kurz", "eigen", "zone"), defs.map { it.id })
        assertEquals("8 × 2 Min zügig, 1 Min locker, 30 Min", defs[0].label)
        assertEquals("Pulszone 120–130", defs[4].name)
        assertEquals(listOf(120, 1500, 180), defs[4].phases.map { it.s })
        // Ohne Einlaufzeit fällt die Phase weg
        val noWarm = Programs.programs(Programs.CUSTOM_DEFAULT, Programs.ZONE_DEFAULT + ("warmMin" to 0.0))
        assertEquals("Pulszone", noWarm[4].phases.first().name)
    }

    @Test
    fun pulsbereichBleibtFuenfBreit() {
        var z = Programs.ZONE_DEFAULT
        repeat(12) { z = Programs.change(z, Programs.ZONE_FIELDS, "lo", 1) }
        assertEquals(132.0, z.getValue("lo"), 0.0)
        assertEquals(137.0, z.getValue("hi"), 0.0)
        assertEquals("132 /min", Programs.fieldText("lo", z.getValue("lo")))
        assertEquals("5,5 km/h", Programs.fieldText("fast", 5.5))
        val s = Programs.zoneSuggestion(45)!!
        assertEquals(Programs.Suggestion(105, 122, 175), s)
        assertNull(Programs.zoneSuggestion(0))
    }

    @Test
    fun intervallWechseltPhasenMitPieptoenen() {
        val env = FakeEnv()
        val run = start("i21", env)
        assertFalse(run.tick(0.0))
        assertEquals(3.5, env.target!!, 0.0)
        assertTrue(env.said.first().startsWith("Intervall 2:1. Aufwärmen"))
        seconds(run, env, 180)
        assertEquals(1, run.i)
        assertEquals(5.5, env.target!!, 0.0)
        assertEquals(listOf(Beep.COUNT, Beep.COUNT, Beep.COUNT, Beep.CHANGE), env.beeps)
        assertTrue(env.said.contains("Gleich Zügig, 5,5 Kilometer pro Stunde."))
        val card = run.card()
        assertEquals("Zügig 5,5 km/h", card.title)
        assertEquals(1, card.dir)                            // eben schneller geworden
    }

    @Test
    fun stoppHaeltDasProgrammAn() {
        val env = FakeEnv()
        val run = start("kurz", env)
        run.tick(0.0)
        seconds(run, env, 30)
        env.moving = false
        run.pause()
        seconds(run, env, 600)
        assertEquals(30.0, run.t, 0.001)
        assertEquals("Pausiert, geht mit dem Band weiter", run.card().next)
    }

    @Test
    fun pulszoneWirdSchnellerWennDerPulsNiedrigIst() {
        val env = FakeEnv()
        env.maxKmh = 6.0
        env.pulse = 90
        val run = start("zone", env)
        run.tick(0.0)
        seconds(run, env, 120)                               // Einlaufen vorbei
        assertEquals(1, run.i)
        seconds(run, env, 36)                                // 30 s Wartezeit, dann 3,5 s Ankündigung
        assertEquals(4.5, env.target!!, 0.0)
        assertTrue(env.said.any { it.startsWith("Puls deutlich unter dem Zielbereich. Gleich schneller, auf 4,5") })
    }

    @Test
    fun pulszoneWirdLangsamerWennDerPulsZuHochIst() {
        val env = FakeEnv()
        env.pulse = 150
        val run = start("zone", env)
        run.tick(0.0)
        seconds(run, env, 120)
        seconds(run, env, 21)
        assertEquals(2.5, env.target!!, 0.0)
        assertTrue(env.said.contains("Puls deutlich über dem Zielbereich. Langsamer."))
    }

    @Test
    fun ohnePulsBleibtDasTempo() {
        val env = FakeEnv()
        val run = start("zone", env)
        run.tick(0.0)
        seconds(run, env, 140)
        assertEquals(3.5, env.target!!, 0.0)
        assertTrue(env.said.contains("Kein Puls. Das Tempo bleibt."))
        assertEquals("Kein Puls, Tempo bleibt", run.card().next)
    }
}

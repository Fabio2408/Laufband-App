package de.fabio.laufband

import de.fabio.laufband.ble.Ftms
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FtmsTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun nurTempo() {
        val d = Ftms.parseTreadmill(bytes(0x00, 0x00, 0x5e, 0x01))   // 3,50 km/h
        assertEquals(3.5, d.kmh!!, 0.001)
        assertNull(d.dist)
        assertNull(d.kcal)
        assertNull(d.elapsed)
    }

    @Test
    fun vollesPaket() {
        // Flags 0x0484: Strecke, Energie, Zeit
        val d = Ftms.parseTreadmill(
            bytes(
                0x84, 0x04,
                0x5e, 0x01,                     // 3,50 km/h
                0xd2, 0x04, 0x00,               // 1234 m
                0x38, 0x00, 0x00, 0x00, 0x00,   // 56 kcal (+ pro Stunde, pro Minute)
                0x2c, 0x01,                     // 300 s
            ),
        )
        assertEquals(3.5, d.kmh!!, 0.001)
        assertEquals(1234, d.dist)
        assertEquals(56, d.kcal)
        assertEquals(300, d.elapsed)
    }

    @Test
    fun schrittzaehlerDesHg6() {
        // Echtes Paket vom 12.12.: 5,0 km/h, 180 m, 9 kcal, 171 s, Schrittzähler 301
        val d = Ftms.parseTreadmill(
            bytes(0x84, 0x25, 0xf4, 0x01, 0xb4, 0x00, 0x00, 0x09, 0x00, 0x00, 0x00, 0x00, 0x00, 0xab, 0x00, 0x2d, 0x01, 0x00),
        )
        assertEquals(5.0, d.kmh!!, 0.001)
        assertEquals(180, d.dist)
        assertEquals(9, d.kcal)
        assertEquals(171, d.elapsed)
        assertEquals(301, d.steps)
    }

    @Test
    fun uebersprungeneFelder() {
        // Flags 0x040C: Strecke, Neigung (übersprungen), Zeit
        val d = Ftms.parseTreadmill(
            bytes(0x0c, 0x04, 0x64, 0x00, 0x0a, 0x00, 0x00, 1, 2, 3, 4, 0x3c, 0x00),
        )
        assertEquals(1.0, d.kmh!!, 0.001)
        assertEquals(10, d.dist)
        assertEquals(60, d.elapsed)
    }

    @Test
    fun kalorienNichtVerfuegbar() {
        val d = Ftms.parseTreadmill(bytes(0x80, 0x00, 0x00, 0x00, 0xff, 0xff, 0, 0, 0))
        assertNull(d.kcal)
    }

    @Test
    fun abgeschnittenesPaket() {
        val d = Ftms.parseTreadmill(bytes(0x84, 0x04, 0x5e, 0x01, 0xd2))
        assertEquals(3.5, d.kmh!!, 0.001)
        assertNull(d.dist)
    }

    @Test
    fun tempobereich() {
        val r = Ftms.parseRange(bytes(0x64, 0x00, 0x58, 0x02, 0x0a, 0x00))!!
        assertEquals(1.0, r.first, 0.001)
        assertEquals(6.0, r.second, 0.001)
    }

    @Test
    fun puls() {
        assertEquals(72, Ftms.parseHeartRate(bytes(0x00, 0x48)))
        assertEquals(300, Ftms.parseHeartRate(bytes(0x01, 0x2c, 0x01)))
        assertNull(Ftms.parseHeartRate(bytes(0x01, 0x2c)))
    }

    @Test
    fun tempoBefehl() {
        assertArrayEquals(bytes(0x02, 0x5e, 0x01), Ftms.speedCommand(350))
    }
}

package de.fabio.laufband

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.fabio.laufband.ble.Ftms
import de.fabio.laufband.ble.GattLink
import de.fabio.laufband.ble.Uuids
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Steuerung des CitySports HG6 über FTMS. Ablauf und Sicherheitslogik wie in der Web-App:
 * Befehle laufen nacheinander, Stopp verwirft alles Wartende, Pause fällt auf echten Stopp zurück,
 * wenn das Band nicht pausieren kann.
 */
@SuppressLint("MissingPermission")
class Treadmill(private val context: Context) {
    enum class Conn { OFF, SEARCHING, CONNECTING, READY, RECONNECTING }
    enum class Belt { MOVING, IDLE, UNKNOWN }

    companion object {
        const val DEFAULT_MAX = 6.0      // bis das Band seinen Bereich meldet
        const val HARD_MAX = 12.0        // darüber geht die App nie, egal was das Band meldet
        const val ECHO_MS = 2000L        // so lange kommen Rückmeldungen zu eigenen Befehlen verspätet an
        const val COUNTDOWN_MS = 6000L   // so lange nach Start gilt das Band als „läuft gleich“
        const val SILENT_MS = 5000L      // Funkstille, nach der eine Stopp-Meldung als Stillstand zählt
        private const val KEY = "band"
        private const val KEY_NAME = "band.name"
        private val RESULTS = mapOf(
            1 to "OK", 2 to "nicht unterstützt", 3 to "ungültiger Wert",
            4 to "fehlgeschlagen", 5 to "keine Steuerfreigabe",
        )
    }

    // Alles, was die Oberfläche zeigt, ist beobachtbarer Zustand: Änderungen erscheinen sofort
    var conn by mutableStateOf(Conn.OFF)
        private set
    var name by mutableStateOf<String?>(null)
        private set
    var actual by mutableStateOf<Double?>(null)
        private set
    var target by mutableStateOf<Double?>(null)
        private set
    var minKmh by mutableDoubleStateOf(1.0)
        private set
    var maxKmh by mutableDoubleStateOf(DEFAULT_MAX)
        private set
    var stopped by mutableStateOf(false)
        private set
    var startedAt by mutableLongStateOf(0L)
        private set
    var haltAt by mutableLongStateOf(0L)
        private set
    var lastDataAt by mutableLongStateOf(0L)
        private set
    var wanted by mutableStateOf(false)
        private set
    /** Beginn des Start-Countdowns (Band meldet „gestartet“), 0 = keiner. */
    var countFrom by mutableLongStateOf(0L)
        private set
    /** Was der Countdown gerade zeigt („3“, „2“, „1“, „GO“), leer = nichts. */
    var countShown by mutableStateOf("")
        private set
    private var goAt = 0L
    private var countJob: Job? = null

    private var hasData = false
    private var lastSetAt = 0L
    private var link: GattLink? = null
    private var job: Job? = null
    private var epoch = 0
    private var rangePending = false
    private var lastHex = ""
    private var knownFails = 0
    private var gap: Pair<Long, Double>? = null

    private sealed class Cmd(val epoch: Int) {
        class Write(val bytes: ByteArray, epoch: Int) : Cmd(epoch)
        class ReadRange(epoch: Int) : Cmd(epoch)
    }

    private val queue = Channel<Cmd>(Channel.UNLIMITED)

    val ready: Boolean get() = conn == Conn.READY
    var known by mutableStateOf(false)
        private set

    init {
        name = Hg6.prefs.getString(KEY_NAME, null)
        known = Hg6.prefs.getString(KEY, null) != null
        Hg6.scope.launch {
            for (c in queue) {
                try {
                    process(c)
                } catch (e: Exception) {
                    Hg6.log("Befehl fehlgeschlagen: ${e.message}")
                }
            }
        }
    }

    // ---------- Verbindung ----------

    private fun adapter(): BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter

    fun connect() {
        if (wanted) return
        val adapter = adapter()
        if (adapter == null || !adapter.isEnabled) {
            Hg6.status("Bluetooth ist aus.", true)
            return
        }
        wanted = true
        job?.cancel()
        job = Hg6.scope.launch { loop(initial = true) }
        Hg6.updateService()
        Hg6.changed()
    }

    private suspend fun loop(initial: Boolean) {
        var attempt = 0
        while (wanted) {
            attempt++
            val dev = find()
            if (dev != null) {
                conn = if (initial) Conn.CONNECTING else Conn.RECONNECTING
                Hg6.changed()
                val l = GattLink(context, dev) { Hg6.log("Band: $it") }
                var adopted = false
                try {
                    adopted = l.connect() && setup(l)
                } finally {
                    if (!adopted) l.close()
                }
                if (adopted) {
                    knownFails = 0
                    return
                }
                if (dev.address == Hg6.prefs.getString(KEY, null)) knownFails++
                Hg6.log("Verbindungsversuch $attempt fehlgeschlagen")
            }
            if (initial && attempt >= 3) {
                wanted = false
                conn = Conn.OFF
                Hg6.status(
                    if (dev == null) "Kein Laufband gefunden. Ist es eingeschaltet?"
                    else "Verbindung zum Band fehlgeschlagen. Bitte nochmal versuchen.", true,
                )
                Hg6.updateService()
                Hg6.changed()
                return
            }
            conn = if (initial) Conn.SEARCHING else Conn.RECONNECTING
            Hg6.changed()
            delay(if (initial) 1000L else if (attempt < 10) 3000L else 10_000L)
        }
    }

    private suspend fun find(): BluetoothDevice? {
        val adapter = adapter() ?: return null
        if (!adapter.isEnabled) return null
        val address = Hg6.prefs.getString(KEY, null)
        // Bekanntes Band direkt ansprechen; klappt das zweimal nicht, neu suchen
        if (address != null && knownFails < 2) return adapter.getRemoteDevice(address)
        conn = Conn.SEARCHING
        Hg6.changed()
        val f = Hg6.scanner.findFirst(10_000) {
            it.name.startsWith("CITYSPORTS", ignoreCase = true) || Uuids.FTMS in it.services
        } ?: return null
        if (f.name.isNotBlank()) name = f.name
        return f.device
    }

    private fun deviceName(d: BluetoothDevice): String? = try { d.name } catch (e: SecurityException) { null }

    private suspend fun setup(l: GattLink): Boolean {
        if (!l.has(Uuids.FTMS, Uuids.CONTROL)) {
            Hg6.log("Gerät hat keine Laufbandsteuerung (FTMS)")
            return false
        }
        l.onNotify = { u, v -> onNotify(l, u, v) }
        l.onLost = { lost(l) }
        link = l      // vor dem Abonnieren, damit erste Daten nicht verloren gehen
        if (!l.enable(Uuids.FTMS, Uuids.CONTROL)) {
            Hg6.log("Steuerpunkt lässt sich nicht abonnieren")
            link = null
            return false
        }
        if (l.has(Uuids.FTMS, Uuids.DATA) && !l.enable(Uuids.FTMS, Uuids.DATA)) Hg6.log("Keine Laufbanddaten")
        if (l.has(Uuids.FTMS, Uuids.STATUS) && !l.enable(Uuids.FTMS, Uuids.STATUS)) Hg6.log("Kein Maschinenstatus")
        minKmh = 1.0
        maxKmh = DEFAULT_MAX
        l.read(Uuids.FTMS, Uuids.RANGE)?.let { applyRange(it, initial = true) }
        if (!l.ready) {
            link = null
            return false
        }
        conn = Conn.READY
        deviceName(l.device)?.let { name = it }
        Hg6.prefs.edit().putString(KEY, l.device.address).putString(KEY_NAME, name).apply()
        known = true
        epoch++
        send(byteArrayOf(0x00))                     // Steuerfreigabe anfordern
        Hg6.log("Verbunden mit ${name ?: l.device.address} (${Fmt.kmh(minKmh)}–${Fmt.kmh(maxKmh)} km/h)")
        Hg6.clearStatus()
        Hg6.changed()
        return true
    }

    private fun lost(l: GattLink) {
        if (link !== l) return
        val a = actual
        // Lief das Band, wird die Lücke nach dem Wiederverbinden geschätzt ergänzt
        if (Hg6.workout.id != null && a != null && a > 0 && !stopped) gap = System.currentTimeMillis() to a
        link = null
        reset()
        Hg6.status("Verbindung zum Band getrennt. Es läuft eventuell weiter!", true)
        if (wanted) {
            conn = Conn.RECONNECTING
            job?.cancel()
            job = Hg6.scope.launch { loop(initial = false) }
        } else conn = Conn.OFF
        Hg6.changed()
    }

    private fun reset() {
        Hg6.persist()
        epoch++
        hasData = false; actual = null; target = null; stopped = false
        startedAt = 0; lastSetAt = 0; haltAt = 0; lastHex = ""; countFrom = 0; goAt = 0
        countJob?.cancel()
        countShown = ""
    }

    /** Countdown mitzählen und dabei piepen, unabhängig davon, ob die Anzeige gerade sichtbar ist. */
    private fun startCountdown() {
        countJob?.cancel()
        countShown = ""
        countJob = Hg6.scope.launch {
            while (true) {
                val s = countdownText()
                if (s != countShown) {
                    countShown = s
                    if (s.isNotEmpty()) Sound.beep(if (s == "GO") Beep.CHANGE else Beep.COUNT)
                }
                if (s.isEmpty()) break
                delay(50)
            }
        }
    }

    /**
     * Nur für Bildschirmfotos im Test-Emulator (siehe Demo): Zustand vorgeben, ohne Verbindung.
     * Befehle gehen dabei nirgendwohin, weil keine Bluetooth-Verbindung besteht.
     */
    fun demo(actual: Double?, stopped: Boolean = false, max: Double = DEFAULT_MAX, countdown: Boolean = false) {
        val now = System.currentTimeMillis()
        conn = Conn.READY
        name = "CITYSPORTS-Linker"
        this.actual = actual
        target = actual?.takeIf { it > 0 }
        minKmh = 1.0
        maxKmh = max
        this.stopped = stopped
        hasData = actual != null
        lastDataAt = now
        haltAt = if (stopped) now else 0
        startedAt = if (countdown) now else 0
        countFrom = if (countdown) now else 0
        goAt = 0
        if (countdown) startCountdown()
    }

    /**
     * Start-Countdown wie in der Web-App: 3, 2, 1 ab der Startmeldung des Bands, bleibt bei 1, bis das Band
     * anläuft, dann kurz „GO“. Leer, wenn nichts anzuzeigen ist.
     */
    fun countdownText(now: Long = System.currentTimeMillis()): String {
        if (countFrom == 0L || stopped || !ready) return ""
        val a = actual ?: 0.0
        if (a > 0) {
            if (goAt == 0L) goAt = now
            return if (now - goAt < 900) "GO" else ""
        }
        val t = (now - countFrom) / 1000.0
        return if (t < 7) maxOf(1, 3 - t.toInt()).toString() else ""
    }

    fun disconnect() {
        wanted = false
        job?.cancel()
        job = null
        val l = link
        link = null
        l?.close()
        reset()
        conn = Conn.OFF
        Hg6.updateService()
        Hg6.changed()
    }

    fun forget() {
        disconnect()
        Hg6.prefs.edit().remove(KEY).remove(KEY_NAME).apply()
        name = null
        known = false
        knownFails = 0
        Hg6.changed()
    }

    // ---------- Befehle ----------

    private fun send(bytes: ByteArray, urgent: Boolean = false) {
        if (urgent) epoch++                          // Dringendes verwirft alles noch Wartende
        queue.trySend(Cmd.Write(bytes, epoch))
    }

    /** Tempobereich neu lesen, eingereiht hinter die Befehle. */
    private fun readRange() {
        if (rangePending || link?.has(Uuids.FTMS, Uuids.RANGE) != true) return
        rangePending = true
        queue.trySend(Cmd.ReadRange(epoch))
    }

    private suspend fun process(c: Cmd) {
        val l = link
        if (c.epoch != epoch || l == null || conn != Conn.READY) {
            if (c is Cmd.ReadRange) rangePending = false
            return
        }
        when (c) {
            is Cmd.Write -> {
                Hg6.log("> " + Fmt.hex(c.bytes))
                if (!l.write(Uuids.FTMS, Uuids.CONTROL, c.bytes, response = true)) {
                    Hg6.status("Senden ans Band fehlgeschlagen", true)
                }
                delay(150)
            }
            is Cmd.ReadRange -> {
                val v = l.read(Uuids.FTMS, Uuids.RANGE)
                rangePending = false
                if (v != null && c.epoch == epoch) applyRange(v, initial = false)
            }
        }
    }

    fun start() {
        if (!ready) return
        stopped = false
        haltAt = 0
        startedAt = System.currentTimeMillis()
        target = minKmh
        lastSetAt = 0
        send(byteArrayOf(0x00))                     // beide sofort einreihen, damit Stopp auch den zweiten verwirft
        send(byteArrayOf(0x07))
        readRange()
        Hg6.changed()
    }

    /** Pause statt Stopp: das Band soll fortsetzen, nicht bei 0 neu beginnen. */
    fun stop() {
        stopped = true
        startedAt = 0
        target = null
        haltAt = 0
        Prog.pause()
        send(byteArrayOf(0x08, 0x02), urgent = true)
        Hg6.changed()
    }

    /** Training beenden: echter Stopp. */
    fun hardStop() {
        stopped = true
        startedAt = 0
        target = null
        Prog.pause()
        send(byteArrayOf(0x08, 0x01), urgent = true)
        Hg6.changed()
    }

    /** Tempo von Hand ändern (App oder Uhr). */
    fun change(delta: Double) {
        if (setSpeed(current() + delta)) Prog.onManual()
    }

    fun setSpeed(kmh: Double): Boolean {
        if (!running()) return false
        val t = (kmh.coerceIn(minKmh, maxKmh) * 10).roundToInt() / 10.0
        target = t
        lastSetAt = System.currentTimeMillis()
        Prog.onSpeed(t)
        send(Ftms.speedCommand((t * 100).roundToInt()))
        Hg6.changed()
        return true
    }

    fun running(now: Long = System.currentTimeMillis()): Boolean {
        if (stopped) return false
        val a = actual
        if (hasData && a != null) return a > 0
        return startedAt > 0 && now - startedAt > 5000    // Countdown abwarten
    }

    /** Tempo, von dem +/− ausgeht: kurz nach eigenem Befehl das Soll, sonst das Ist. */
    fun current(now: Long = System.currentTimeMillis()): Double {
        val fresh = now - lastSetAt < ECHO_MS
        val t = target
        val a = actual
        if (t != null && (fresh || a == null)) return t
        return a ?: minKmh
    }

    /** Was weiß die App über das Band? Im Zweifel bleibt Stopp sichtbar. */
    fun belt(now: Long = System.currentTimeMillis()): Belt {
        if (startedAt > 0 && now - startedAt < COUNTDOWN_MS) return Belt.MOVING
        val a = actual
        if (a != null && a > 0) return Belt.MOVING
        if (a == 0.0 || haltAt > 0) return Belt.IDLE
        return Belt.UNKNOWN
    }

    /** Sekunden bis zum Anlaufen, solange der Start-Countdown läuft. */
    fun countdown(now: Long = System.currentTimeMillis()): Int? {
        if (startedAt == 0L || (actual ?: 0.0) > 0) return null
        val left = COUNTDOWN_MS - (now - startedAt)
        return if (left > 0) ((left + 999) / 1000).toInt() else null
    }

    /** Jede Sekunde: Band meldete Stopp und schweigt, ohne je 0 km/h zu senden. */
    fun tick(now: Long) {
        val a = actual
        if (a != null && a > 0 && haltAt > 0 && now - haltAt > SILENT_MS && now - lastDataAt > SILENT_MS) {
            actual = 0.0
            stopped = false
            Hg6.changed()
        }
    }

    // ---------- Meldungen vom Band ----------

    private fun onNotify(l: GattLink, u: UUID, v: ByteArray) {
        if (link !== l) return
        when (u) {
            Uuids.CONTROL -> onResponse(v)
            Uuids.DATA -> onData(v)
            Uuids.STATUS -> onStatus(v)
        }
    }

    private fun onResponse(v: ByteArray) {
        Hg6.log("< Antwort " + Fmt.hex(v))
        if (v.size >= 3 && (v[0].toInt() and 0xff) == 0x80 && v[2].toInt() != 1) {
            val op = v[1].toInt() and 0xff
            val result = v[2].toInt() and 0xff
            if (op == 0x08 && stopped) {
                // Pause nicht unterstützt: zur Sicherheit sofort richtig stoppen, damit das Band wirklich anhält
                send(byteArrayOf(0x08, 0x01), urgent = true)
                Hg6.status("Band kann nicht pausieren, wurde gestoppt. Es beginnt wieder bei 0.", true)
            } else {
                Hg6.status("Band meldet: " + (RESULTS[result] ?: "Fehler $result"), true)
            }
        }
    }

    private fun onData(v: ByteArray) {
        val h = Fmt.hex(v)
        if (h != lastHex) {
            lastHex = h
            Hg6.log("< Daten $h")
        }
        val d = Ftms.parseTreadmill(v)
        val kmh = d.kmh ?: return                   // ohne aktuelles Tempo ignorieren
        Hg6.tick()                                  // Zeit bis hierher mit dem bisherigen Tempo
        val now = System.currentTimeMillis()
        lastDataAt = now
        if (kmh == 0.0) stopped = false
        // Steigt das Tempo wieder (nicht direkt beim Ausrollen), gilt die Stopp-Meldung nicht mehr
        if (kmh == 0.0 || (kmh > (actual ?: 0.0) && now - haltAt > 3000)) haltAt = 0
        gap?.let {
            gap = null
            Hg6.bridgeGap(it.first, it.second, kmh)
        }
        actual = kmh
        Hg6.workout.applyBand(d)
        hasData = true
        Hg6.changed()
    }

    private fun onStatus(v: ByteArray) {
        if (v.isEmpty()) return
        Hg6.log("< Status " + Fmt.hex(v))
        val now = System.currentTimeMillis()
        when (v[0].toInt() and 0xff) {
            0x02, 0x03 -> {                         // gestoppt/pausiert bzw. Sicherheitsschlüssel
                epoch++
                stopped = true; startedAt = 0; target = null; haltAt = now
                Prog.pause()
            }
            0x04 -> {                               // gestartet
                stopped = false; haltAt = 0; startedAt = now
                countFrom = now; goAt = 0           // Countdown über dem Tacho
                startCountdown()
                readRange()                         // Modus kann sich geändert haben
            }
            0x05 -> if (v.size >= 3) {              // Tempo geändert (auch per Fernbedienung)
                // Echos eigener Befehle und das Ausrollen nach Stopp dürfen das Soll nicht überschreiben
                val kmh = ((v[1].toInt() and 0xff) or ((v[2].toInt() and 0xff) shl 8)) / 100.0
                if (!stopped && kmh >= minKmh && now - lastSetAt >= ECHO_MS) target = kmh
            }
            0xFF -> send(byteArrayOf(0x00))         // Steuerfreigabe verloren
        }
        Hg6.changed()
    }

    // Das HG6 meldet je nach Modus 6 oder 12 km/h als Höchsttempo
    private fun applyRange(v: ByteArray, initial: Boolean) {
        val (lo, hi) = Ftms.parseRange(v) ?: return
        if (!(lo > 0 && hi > lo)) return
        val top = min(hi, HARD_MAX)
        if (!initial && lo == minKmh && top == maxKmh) return
        Hg6.log("< Tempobereich " + Fmt.hex(v))
        val before = maxKmh
        minKmh = lo
        maxKmh = top
        target?.let { target = it.coerceIn(minKmh, maxKmh) }
        if (!initial && maxKmh != before) Hg6.status("Band erlaubt jetzt bis ${Fmt.kmh(maxKmh)} km/h")
        Hg6.changed()
    }
}

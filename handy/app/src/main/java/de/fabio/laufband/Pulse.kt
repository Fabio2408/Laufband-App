package de.fabio.laufband

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import de.fabio.laufband.ble.Ftms
import de.fabio.laufband.ble.GattLink
import de.fabio.laufband.ble.Uuids
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Pulsquelle: die Uhr-App „HG6 Puls“ oder ein Brustgurt (Standard-Herzfrequenzprofil).
 * Bietet die Uhr ihre Fernsteuerung an, steuert sie über diese App das Band und bekommt den Tacho zurück.
 */
@SuppressLint("MissingPermission")
class Pulse(private val context: Context) {
    enum class Conn { OFF, CONNECTING, READY, RECONNECTING }

    companion object {
        private const val KEY = "puls"
        private const val KEY_NAME = "puls.name"
        const val FRESH_MS = 5000L
    }

    var conn by mutableStateOf(Conn.OFF)
        private set
    var name by mutableStateOf<String?>(null)
        private set
    var bpm by mutableStateOf<Int?>(null)
        private set
    var bpmAt by mutableLongStateOf(0L)
        private set
    var remote by mutableStateOf(false)
        private set
    var wanted by mutableStateOf(false)
        private set
    var known by mutableStateOf(false)
        private set

    private var link: GattLink? = null
    private var job: Job? = null
    private val recent = ArrayDeque<Pair<Long, Int>>()     // Pulswerte der letzten Minute, für die Pulszone
    private var lastRemoteWrite = 0L
    private var writing = false

    init {
        name = Hg6.prefs.getString(KEY_NAME, null)
        known = Hg6.prefs.getString(KEY, null) != null
    }

    /** Aktueller Puls, wenn er frisch ist. */
    fun fresh(now: Long = System.currentTimeMillis()): Int? =
        bpm?.takeIf { conn == Conn.READY && now - bpmAt < FRESH_MS }

    /** Mittlerer Puls zwischen zwei Zeitpunkten, null ohne Werte. */
    fun average(from: Long, to: Long): Double? {
        var sum = 0.0
        var n = 0
        for ((t, v) in recent) if (t in from..to) { sum += v; n++ }
        return if (n > 0) sum / n else null
    }

    fun connect(device: BluetoothDevice, label: String?) {
        stopLink()
        wanted = true
        name = label?.takeIf { it.isNotBlank() } ?: name ?: device.address
        Hg6.prefs.edit().putString(KEY, device.address).putString(KEY_NAME, name).apply()
        known = true
        job = Hg6.scope.launch { loop(device, initial = true) }
        Hg6.updateService()
        Hg6.changed()
    }

    fun connectKnown() {
        if (wanted) return
        val address = Hg6.prefs.getString(KEY, null) ?: return
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) return
        connect(adapter.getRemoteDevice(address), name)
    }

    private suspend fun loop(device: BluetoothDevice, initial: Boolean) {
        var attempt = 0
        while (wanted) {
            attempt++
            conn = if (initial) Conn.CONNECTING else Conn.RECONNECTING
            Hg6.changed()
            val l = GattLink(context, device) { Hg6.log("Puls: $it") }
            var adopted = false
            try {
                adopted = l.connect() && setup(l)
            } finally {
                if (!adopted) l.close()
            }
            if (adopted) return
            if (initial && attempt >= 3) {
                wanted = false
                conn = Conn.OFF
                Hg6.status("Puls nicht erreichbar. Läuft „HG6 Puls“ auf der Uhr bzw. ist der Gurt angelegt?", true)
                Hg6.updateService()
                Hg6.changed()
                return
            }
            delay(if (attempt < 5) 2000L else 5000L)
        }
    }

    private suspend fun setup(l: GattLink): Boolean {
        if (!l.has(Uuids.HR, Uuids.HR_MEASURE)) {
            Hg6.log("Puls: Gerät bietet keine Herzfrequenz an")
            return false
        }
        l.onNotify = { u, v -> onNotify(l, u, v) }
        l.onLost = { lost(l) }
        link = l
        if (!l.enable(Uuids.HR, Uuids.HR_MEASURE)) {
            link = null
            return false
        }
        remote = l.has(Uuids.REMOTE, Uuids.REMOTE_CMD) && l.has(Uuids.REMOTE, Uuids.REMOTE_STATE) &&
            l.enable(Uuids.REMOTE, Uuids.REMOTE_CMD)
        if (!l.ready) {
            link = null
            return false
        }
        conn = Conn.READY
        lastRemoteWrite = 0
        Hg6.log("Puls verbunden: $name" + if (remote) " (mit Uhr-Fernsteuerung)" else "")
        Hg6.status("Puls verbunden")                     // ersetzt eine ältere Warnung zum Puls
        Hg6.changed()
        return true
    }

    private fun lost(l: GattLink) {
        if (link !== l) return
        link = null
        remote = false
        bpm = null
        recent.clear()
        if (wanted) {
            Hg6.status("Puls getrennt, verbinde neu …")
            conn = Conn.RECONNECTING
            job?.cancel()
            job = Hg6.scope.launch { loop(l.device, initial = false) }
        } else conn = Conn.OFF
        Hg6.changed()
    }

    private fun stopLink() {
        wanted = false
        job?.cancel()
        job = null
        val l = link
        link = null
        l?.close()
        remote = false
        bpm = null
        recent.clear()
        conn = Conn.OFF
    }

    fun disconnect() {
        stopLink()
        Hg6.updateService()
        Hg6.changed()
    }

    fun forget() {
        disconnect()
        Hg6.prefs.edit().remove(KEY).remove(KEY_NAME).apply()
        name = null
        known = false
        Hg6.changed()
    }

    private fun onNotify(l: GattLink, u: UUID, v: ByteArray) {
        if (link !== l) return
        when (u) {
            Uuids.HR_MEASURE -> {
                val value = Ftms.parseHeartRate(v) ?: return
                if (value < 25 || value > 240) return       // 0 heißt meist: kein Hautkontakt
                val now = System.currentTimeMillis()
                bpm = value
                bpmAt = now
                recent.addLast(now to value)
                while (recent.isNotEmpty() && recent.first().first < now - 60_000) recent.removeFirst()
                Hg6.changed()
            }
            Uuids.REMOTE_CMD -> if (v.isNotEmpty()) onCommand(v.last().toInt() and 0xff)
        }
    }

    // Taste von der Uhr: 1 Start, 2 Stopp, 3 schneller, 4 langsamer
    private fun onCommand(cmd: Int) {
        val t = Hg6.treadmill
        if (!t.ready) return                                 // ohne Laufband nichts tun
        when (cmd) {
            1 -> t.start()
            2 -> t.stop()
            3 -> t.change(Hg6.STEP)
            4 -> t.change(-Hg6.STEP)
        }
    }

    /** Tacho-Zustand an die Uhr schicken, höchstens etwa einmal pro Sekunde. */
    fun sendRemoteState() {
        val l = link ?: return
        if (!remote || writing) return
        val now = System.currentTimeMillis()
        if (now - lastRemoteWrite < 800) return
        lastRemoteWrite = now
        val t = Hg6.treadmill
        val spd = ((t.actual ?: 0.0) * 100).roundToInt()
        val tgt = ((t.target ?: t.actual ?: 0.0) * 100).roundToInt()
        val mx = (t.maxKmh * 100).roundToInt()
        val flags = (if (t.running(now)) 1 else 0) or (if (t.ready) 2 else 0)
        val data = byteArrayOf(
            flags.toByte(), spd.toByte(), (spd shr 8).toByte(),
            tgt.toByte(), (tgt shr 8).toByte(), mx.toByte(), (mx shr 8).toByte(),
        )
        writing = true
        Hg6.scope.launch {
            try {
                l.write(Uuids.REMOTE, Uuids.REMOTE_STATE, data, response = false)
            } finally {
                writing = false
            }
        }
    }
}

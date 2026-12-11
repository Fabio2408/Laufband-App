package de.fabio.laufband.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Sucht Bluetooth-Geräte in der Nähe. Mehrere Stellen können gleichzeitig zuhören;
 * die Suche läuft, solange jemand zuhört. Ergebnisse kommen auf dem Hauptthread an.
 */
@SuppressLint("MissingPermission")
class Scanner(private val context: Context, private val log: (String) -> Unit) {

    data class Found(
        val device: BluetoothDevice,
        val name: String,
        val rssi: Int,
        val services: List<UUID>,
        val at: Long,
    )

    val found = mutableStateListOf<Found>()
    var scanning by mutableStateOf(false)
        private set

    private val listeners = mutableListOf<(Found) -> Unit>()

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            for (r in results) handle(r)
        }

        override fun onScanFailed(errorCode: Int) {
            log("Suche fehlgeschlagen (Code $errorCode)")
            scanning = false
        }
    }

    private fun handle(r: ScanResult) {
        val record = r.scanRecord
        var name = record?.deviceName
        if (name.isNullOrBlank()) name = try { r.device.name } catch (e: SecurityException) { null }
        val services = record?.serviceUuids?.map { it.uuid } ?: emptyList()
        val address = r.device.address
        val i = found.indexOfFirst { it.device.address == address }
        val merged = if (i >= 0) {
            val old = found[i]
            Found(r.device, if (name.isNullOrBlank()) old.name else name, r.rssi,
                (old.services + services).distinct(), System.currentTimeMillis())
        } else Found(r.device, name ?: "", r.rssi, services, System.currentTimeMillis())
        if (i >= 0) found[i] = merged else found.add(merged)
        for (l in listeners.toList()) l(merged)
    }

    private fun adapter(): BluetoothAdapter? =
        context.getSystemService(BluetoothManager::class.java)?.adapter

    /** Zuhören; die zurückgegebene Funktion meldet wieder ab. */
    fun listen(listener: (Found) -> Unit): () -> Unit {
        listeners += listener
        ensureRunning()
        return {
            listeners -= listener
            if (listeners.isEmpty()) stopScan()
        }
    }

    private fun ensureRunning() {
        if (scanning) return
        val adapter = adapter()
        if (adapter == null || !adapter.isEnabled) {
            log("Suche nicht möglich: Bluetooth ist aus")
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: return
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(null, settings, callback)
            scanning = true
        } catch (e: Exception) {
            log("Suche nicht möglich: ${e.message}")
        }
    }

    private fun stopScan() {
        if (!scanning) return
        try { adapter()?.bluetoothLeScanner?.stopScan(callback) } catch (_: Exception) { }
        scanning = false
    }

    /** Erstes passendes Gerät finden; null, wenn nach der Wartezeit keines da ist. */
    suspend fun findFirst(timeoutMs: Long, match: (Found) -> Boolean): Found? {
        val now = System.currentTimeMillis()
        found.firstOrNull { match(it) && now - it.at < 30_000 }?.let { return it }
        val result = CompletableDeferred<Found>()
        val off = listen { if (match(it)) result.complete(it) }
        return try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            off()
        }
    }
}

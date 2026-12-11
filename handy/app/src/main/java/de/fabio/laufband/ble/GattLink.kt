package de.fabio.laufband.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Eine Bluetooth-LE-Verbindung zu einem Gerät. Android verträgt keine gleichzeitigen Zugriffe,
 * deshalb läuft jede Operation einzeln nacheinander und wartet auf ihre Bestätigung.
 * Benachrichtigungen und Verbindungsverlust kommen auf dem Hauptthread an.
 */
@SuppressLint("MissingPermission")
class GattLink(
    private val context: Context,
    val device: BluetoothDevice,
    private val log: (String) -> Unit,
) {
    var onNotify: (UUID, ByteArray) -> Unit = { _, _ -> }
    var onLost: () -> Unit = {}

    @Volatile
    var ready = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val mutex = Mutex()

    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var op: CompletableDeferred<Any?>? = null
    @Volatile private var connecting: CompletableDeferred<Boolean>? = null
    @Volatile private var closed = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                // Kurz warten: manche Geräte melden ihre Dienste sonst unvollständig
                main.postDelayed({
                    if (!closed && gatt === g && !g.discoverServices()) connecting?.complete(false)
                }, 300)
            } else {
                main.post { lost(g, status) }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            connecting?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            op?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            op?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) {
            op?.complete(if (status == BluetoothGatt.GATT_SUCCESS) value.copyOf() else null)
        }

        @Deprecated("Nur für Android 12")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            if (Build.VERSION.SDK_INT < 33) {
                val v = legacyValue(c)
                op?.complete(if (status == BluetoothGatt.GATT_SUCCESS) v?.copyOf() else null)
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            deliver(c.uuid, value.copyOf())
        }

        @Deprecated("Nur für Android 12")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                val v = legacyValue(c) ?: return
                deliver(c.uuid, v.copyOf())
            }
        }
    }

    private fun deliver(uuid: UUID, value: ByteArray) {
        main.post { if (!closed && ready) onNotify(uuid, value) }
    }

    private fun lost(g: BluetoothGatt, status: Int) {
        val wasReady = ready
        ready = false
        try { g.close() } catch (_: Exception) { }
        if (gatt === g) gatt = null
        connecting?.complete(false)
        op?.complete(null)
        if (wasReady && !closed) {
            log("getrennt (Status $status)")
            onLost()
        }
    }

    /** Verbinden und Dienste ermitteln. Liefert false, wenn es nicht klappt. */
    suspend fun connect(timeoutMs: Long = 15_000): Boolean {
        if (closed) return false
        val wait = CompletableDeferred<Boolean>()
        connecting = wait
        val g = try {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: SecurityException) {
            log("keine Bluetooth-Berechtigung")
            null
        }
        if (g == null) {
            connecting = null
            return false
        }
        gatt = g
        val ok = withTimeoutOrNull(timeoutMs) { wait.await() } ?: false
        connecting = null
        if (!ok || closed) {
            shut()
            return false
        }
        ready = true
        return true
    }

    /** Absichtlich trennen; löst kein onLost aus. */
    fun close() {
        closed = true
        connecting?.complete(false)
        shut()
    }

    private fun shut() {
        ready = false
        val g = gatt
        gatt = null
        if (g != null) {
            try { g.disconnect() } catch (_: Exception) { }
            try { g.close() } catch (_: Exception) { }
        }
        op?.complete(null)
    }

    fun has(service: UUID, char: UUID): Boolean = find(service, char) != null

    private fun find(service: UUID, char: UUID): BluetoothGattCharacteristic? =
        gatt?.getService(service)?.getCharacteristic(char)

    private suspend fun exec(timeoutMs: Long, start: (BluetoothGatt) -> Boolean): Any? = mutex.withLock {
        val g = gatt
        if (g == null || !ready) return@withLock null
        val d = CompletableDeferred<Any?>()
        op = d
        val started = try { start(g) } catch (e: SecurityException) { false }
        val result = if (started) withTimeoutOrNull(timeoutMs) { d.await() } else null
        op = null
        result
    }

    /** Benachrichtigungen einschalten (Notify, sonst Indicate). */
    suspend fun enable(service: UUID, char: UUID): Boolean {
        val c = find(service, char) ?: return false
        val g = gatt ?: return false
        val on = try { g.setCharacteristicNotification(c, true) } catch (e: SecurityException) { false }
        if (!on) return false
        val desc = c.getDescriptor(Uuids.CCCD) ?: return true
        val value = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0)
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        return exec(3000) { gg ->
            if (Build.VERSION.SDK_INT >= 33) gg.writeDescriptor(desc, value) == BluetoothStatusCodes.SUCCESS
            else legacyWriteDescriptor(gg, desc, value)
        } == true
    }

    /** Schreiben; ohne Antwort nur, wenn das Gerät das anbietet. */
    suspend fun write(service: UUID, char: UUID, value: ByteArray, response: Boolean = true): Boolean {
        val c = find(service, char) ?: return false
        val noResponse = !response && (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
        val type = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        return exec(3000) { g ->
            if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(c, value, type) == BluetoothStatusCodes.SUCCESS
            else legacyWrite(g, c, value, type)
        } == true
    }

    suspend fun read(service: UUID, char: UUID): ByteArray? {
        val c = find(service, char) ?: return null
        return exec(3000) { g -> g.readCharacteristic(c) } as? ByteArray
    }

    @Suppress("DEPRECATION")
    private fun legacyValue(c: BluetoothGattCharacteristic): ByteArray? = c.value

    @Suppress("DEPRECATION")
    private fun legacyWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, v: ByteArray, type: Int): Boolean {
        c.writeType = type
        c.value = v
        return g.writeCharacteristic(c)
    }

    @Suppress("DEPRECATION")
    private fun legacyWriteDescriptor(g: BluetoothGatt, d: BluetoothGattDescriptor, v: ByteArray): Boolean {
        d.value = v
        return g.writeDescriptor(d)
    }
}

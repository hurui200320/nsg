package info.skyblond.nsp.ble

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
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.UUID

private const val TAG = "CameraBleManager"

/**
 * Thin wrapper around one GATT connection to the camera.
 *
 * Android allows only one in-flight GATT operation per connection; every CCCD and
 * characteristic write is serialized through [GattOperationQueue] on the main looper,
 * with bounded retries on stack refusal, operation/discovery watchdogs, and a generation
 * guard that drops stale callbacks from closed GATT instances.
 */
@SuppressLint("MissingPermission")
class CameraBleManager(
    private val context: Context,
    private val listener: BleListener
) : BluetoothGattCallback() {

    interface BleListener {
        fun onEvent(event: BleEvent)
    }

    private sealed class GattOp(val characteristicUuid: UUID) {
        class WriteChar(
            val characteristic: BluetoothGattCharacteristic,
            val data: ByteArray
        ) : GattOp(characteristic.uuid)

        class WriteCccd(
            val descriptor: BluetoothGattDescriptor,
            characteristicUuidRef: UUID,
            val value: ByteArray
        ) : GattOp(characteristicUuidRef)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val opQueue = GattOperationQueue<GattOp>(MAX_WRITE_ATTEMPTS, RETRY_BASE_DELAY_MS)

    private var gatt: BluetoothGatt? = null
    private var pairCharacteristic: BluetoothGattCharacteristic? = null
    private var not1Characteristic: BluetoothGattCharacteristic? = null
    private var servicesDiscovered = false
    private var sessionGeneration = 0L

    private var retryRunnable: Runnable? = null
    private var opWatchdogRunnable: Runnable? = null
    private var discoveryWatchdogRunnable: Runnable? = null

    @Volatile
    var isConnected: Boolean = false
        private set

    fun connect(device: BluetoothDevice) {
        runOnMain {
            Log.d(TAG, "Connecting to ${device.address} (${device.name ?: "no name"})")
            sessionGeneration++
            val previous = gatt
            gatt = null
            isConnected = false
            resetState()
            previous?.close()
            val created = device.connectGatt(context, false, this, BluetoothDevice.TRANSPORT_LE)
            if (created == null) {
                emitError("connectGatt returned null for ${device.address}")
                return@runOnMain
            }
            gatt = created
        }
    }

    fun disconnect() {
        runOnMain {
            Log.d(TAG, "Disconnecting")
            gatt?.disconnect()
        }
    }

    fun close() {
        runOnMain {
            Log.d(TAG, "Closing GATT")
            sessionGeneration++
            val previous = gatt
            gatt = null
            isConnected = false
            resetState()
            previous?.close()
        }
    }

    private fun resetState() {
        cancelScheduledRunnables()
        opQueue.clear()
        pairCharacteristic = null
        not1Characteristic = null
        servicesDiscovered = false
    }

    private fun cancelScheduledRunnables() {
        retryRunnable?.let { mainHandler.removeCallbacks(it) }
        retryRunnable = null
        opWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        opWatchdogRunnable = null
        discoveryWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        discoveryWatchdogRunnable = null
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    /**
     * Must be called after [BleEvent.ServicesDiscovered] to enable PAIR indications
     * and NOT1 notifications. Both CCCD writes are queued so ordering is guaranteed.
     */
    fun prepare() {
        runOnMain {
            Log.d(TAG, "Preparing: enabling PAIR indications and NOT1 notifications")
            val gatt = this.gatt ?: run {
                emitError("Cannot prepare: gatt is null")
                return@runOnMain
            }
            val service = gatt.getService(SERVICE_UUID)
            if (service == null) {
                emitError("Nikon service not found")
                return@runOnMain
            }
            val pair = service.getCharacteristic(PAIR_UUID)
            val not1 = service.getCharacteristic(NOT1_UUID)
            val id = service.getCharacteristic(ID_UUID)
            val geo = service.getCharacteristic(GEO_UUID)
            if (pair == null || not1 == null) {
                emitError("Missing PAIR or NOT1 characteristic")
                return@runOnMain
            }
            val pairCccd = pair.getDescriptor(CCCD_UUID)
            if (pairCccd == null) {
                emitError("CCCD descriptor missing for ${pair.uuid}")
                return@runOnMain
            }
            val not1Cccd = not1.getDescriptor(CCCD_UUID)
            if (not1Cccd == null) {
                emitError("CCCD descriptor missing for ${not1.uuid}")
                return@runOnMain
            }
            pairCharacteristic = pair
            not1Characteristic = not1
            Log.d(
                TAG,
                "PAIR properties=${pair.properties} NOT1 properties=${not1.properties} " +
                    "ID properties=${id?.properties} GEO properties=${geo?.properties}"
            )
            gatt.setCharacteristicNotification(pair, true)
            gatt.setCharacteristicNotification(not1, true)
            opQueue.enqueue(
                GattOp.WriteCccd(
                    descriptor = pairCccd,
                    characteristicUuidRef = PAIR_UUID,
                    value = BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                )
            )
            opQueue.enqueue(
                GattOp.WriteCccd(
                    descriptor = not1Cccd,
                    characteristicUuidRef = NOT1_UUID,
                    value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                )
            )
            drainQueue()
        }
    }

    fun writePairMessage(bytes: ByteArray) {
        val copy = bytes.copyOf()
        runOnMain {
            Log.d(TAG, "Writing PAIR message (${copy.size} bytes)")
            enqueueCharacteristicWrite(PAIR_UUID, copy)
        }
    }

    fun writeId(nameBytes: ByteArray) {
        val copy = nameBytes.copyOf()
        runOnMain {
            Log.d(TAG, "Writing ID: ${copy.toString(Charsets.US_ASCII)}")
            enqueueCharacteristicWrite(ID_UUID, copy)
        }
    }

    fun writeGeo(bytes: ByteArray) {
        val copy = bytes.copyOf()
        runOnMain {
            Log.d(TAG, "Writing GEO payload (${copy.size} bytes)")
            enqueueCharacteristicWrite(GEO_UUID, copy)
        }
    }

    private fun enqueueCharacteristicWrite(uuid: UUID, data: ByteArray) {
        val gatt = this.gatt ?: run {
            emitError("Cannot write $uuid: gatt is null")
            return
        }
        val service = gatt.getService(SERVICE_UUID)
        if (service == null) {
            emitError("Cannot write $uuid: service not found")
            return
        }
        val characteristic = service.getCharacteristic(uuid)
        if (characteristic == null) {
            emitError("Characteristic not found: $uuid")
            return
        }
        opQueue.enqueue(GattOp.WriteChar(characteristic, data))
        drainQueue()
    }

    private fun drainQueue() {
        if (opQueue.hasInFlight) return
        val op = opQueue.beginNextDispatch() ?: return
        val gatt = this.gatt
        if (gatt == null || !isConnected) {
            opQueue.clear()
            reportDisconnectedFailure(op)
            return
        }
        val gen = sessionGeneration
        val (accepted, statusLabel) = dispatchOp(gatt, op)
        if (accepted) {
            Log.d(TAG, "GATT op accepted: ${op.characteristicUuid}")
            armOpWatchdog(gen, op)
            return
        }
        when (val outcome = opQueue.onDispatchRefused()) {
            is GattOperationQueue.RefusalOutcome.Retry -> {
                Log.w(
                    TAG,
                    "GATT refused ${op.characteristicUuid}: $statusLabel " +
                        "(attempt ${outcome.attempt}/$MAX_WRITE_ATTEMPTS), retrying in ${outcome.delayMs}ms"
                )
                retryRunnable?.let { mainHandler.removeCallbacks(it) }
                val runnable = Runnable {
                    retryRunnable = null
                    if (gen != sessionGeneration) return@Runnable
                    drainQueue()
                }
                retryRunnable = runnable
                mainHandler.postDelayed(runnable, outcome.delayMs)
            }
            is GattOperationQueue.RefusalOutcome.Exhausted -> {
                Log.w(
                    TAG,
                    "GATT rejected ${op.characteristicUuid}: $statusLabel after $MAX_WRITE_ATTEMPTS attempts"
                )
                when (val failed = outcome.operation) {
                    is GattOp.WriteChar -> {
                        listener.onEvent(BleEvent.WriteDone(failed.characteristicUuid, BluetoothGatt.GATT_FAILURE))
                    }
                    is GattOp.WriteCccd -> {
                        emitError(
                            "Descriptor write rejected for ${failed.characteristicUuid} " +
                                "after $MAX_WRITE_ATTEMPTS attempts"
                        )
                    }
                }
            }
            null -> Unit
        }
    }

    private fun reportDisconnectedFailure(op: GattOp) {
        when (op) {
            is GattOp.WriteChar -> {
                listener.onEvent(BleEvent.WriteDone(op.characteristicUuid, BluetoothGatt.GATT_FAILURE))
            }
            is GattOp.WriteCccd -> {
                emitError("Descriptor write failed for ${op.characteristicUuid}: disconnected")
            }
        }
    }

    private fun armOpWatchdog(gen: Long, op: GattOp) {
        opWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            opWatchdogRunnable = null
            if (gen != sessionGeneration || opQueue.inFlight !== op) return@Runnable
            opQueue.onCallbackCompleted()
            Log.w(TAG, "GATT op timed out: ${op.characteristicUuid}")
            when (op) {
                is GattOp.WriteChar -> {
                    listener.onEvent(BleEvent.WriteDone(op.characteristicUuid, BluetoothGatt.GATT_FAILURE))
                    drainQueue()
                }
                is GattOp.WriteCccd -> {
                    opQueue.clear()
                    emitError("Descriptor write timed out for ${op.characteristicUuid}")
                }
            }
        }
        opWatchdogRunnable = runnable
        mainHandler.postDelayed(runnable, OP_TIMEOUT_MS)
    }

    private fun dispatchOp(gatt: BluetoothGatt, op: GattOp): Pair<Boolean, String> = when (op) {
        is GattOp.WriteChar -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                writeCharacteristicApi33(gatt, op.characteristic, op.data)
            } else {
                @Suppress("DEPRECATION")
                op.characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                op.characteristic.value = op.data
                @Suppress("DEPRECATION")
                val ok = gatt.writeCharacteristic(op.characteristic)
                ok to if (ok) "SUCCESS" else "FAILED"
            }
        }
        is GattOp.WriteCccd -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                writeDescriptorApi33(gatt, op.descriptor, op.value)
            } else {
                @Suppress("DEPRECATION")
                op.descriptor.value = op.value
                @Suppress("DEPRECATION")
                val ok = gatt.writeDescriptor(op.descriptor)
                ok to if (ok) "SUCCESS" else "FAILED"
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun writeCharacteristicApi33(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        data: ByteArray
    ): Pair<Boolean, String> {
        val code = gatt.writeCharacteristic(
            characteristic,
            data,
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        )
        return (code == BluetoothStatusCodes.SUCCESS) to statusNameApi33(code)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun writeDescriptorApi33(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray
    ): Pair<Boolean, String> {
        val code = gatt.writeDescriptor(descriptor, value)
        return (code == BluetoothStatusCodes.SUCCESS) to statusNameApi33(code)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun statusNameApi33(code: Int): String = when (code) {
        BluetoothStatusCodes.SUCCESS -> "SUCCESS"
        BluetoothStatusCodes.ERROR_GATT_WRITE_REQUEST_BUSY -> "REQUEST_BUSY"
        BluetoothStatusCodes.ERROR_GATT_WRITE_NOT_ALLOWED -> "WRITE_NOT_ALLOWED"
        BluetoothStatusCodes.ERROR_UNKNOWN -> "UNKNOWN"
        else -> "status=$code"
    }

    private fun discoverServicesOnce(gatt: BluetoothGatt, gen: Long, retriesLeft: Int) {
        if (servicesDiscovered || gatt !== this.gatt || gen != sessionGeneration) return
        discoveryWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        discoveryWatchdogRunnable = null
        val ok = gatt.discoverServices()
        if (!ok) {
            Log.w(TAG, "discoverServices returned false")
            emitError("Service discovery could not be started")
            return
        }
        val runnable = Runnable {
            discoveryWatchdogRunnable = null
            if (servicesDiscovered || gatt !== this.gatt || gen != sessionGeneration) return@Runnable
            if (retriesLeft > 0) {
                Log.w(TAG, "Service discovery timed out; retrying once")
                discoverServicesOnce(gatt, gen, retriesLeft - 1)
            } else {
                Log.w(TAG, "Service discovery timed out after retry; closing GATT")
                sessionGeneration++
                this.gatt = null
                isConnected = false
                resetState()
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                emitError("Service discovery timed out")
            }
        }
        discoveryWatchdogRunnable = runnable
        mainHandler.postDelayed(runnable, DISCOVERY_TIMEOUT_MS)
    }

    override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
        runOnMain {
            if (gatt !== this.gatt) {
                Log.d(TAG, "Ignoring stale onConnectionStateChange status=$status newState=$newState")
                return@runOnMain
            }
            Log.d(TAG, "onConnectionStateChange status=$status newState=$newState")
            val wasConnected = isConnected
            if (status != BluetoothGatt.GATT_SUCCESS) {
                isConnected = false
                resetState()
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    gatt.disconnect()
                    emitError("Connection state change error: status=$status")
                    return@runOnMain
                }
                sessionGeneration++
                this.gatt = null
                try {
                    gatt.close()
                } catch (_: Exception) {
                }
                if (wasConnected && (status == GATT_CONN_TERMINATE_PEER_USER || status == GATT_CONN_TIMEOUT)) {
                    Log.d(TAG, "Established link dropped by peer/supervision (status=$status); emitting Disconnected")
                    listener.onEvent(BleEvent.Disconnected(status))
                } else {
                    emitError("Connection state change error: status=$status")
                }
                return@runOnMain
            }
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    isConnected = true
                    val gen = sessionGeneration
                    listener.onEvent(BleEvent.Connected)
                    if (!gatt.requestMtu(517)) {
                        Log.w(TAG, "requestMtu returned false; discovering services with default MTU")
                        discoverServicesOnce(gatt, gen, retriesLeft = 1)
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    isConnected = false
                    sessionGeneration++
                    this.gatt = null
                    resetState()
                    try {
                        gatt.close()
                    } catch (_: Exception) {
                    }
                    listener.onEvent(BleEvent.Disconnected(0))
                }
            }
        }
    }

    override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onMtuChanged mtu=$mtu status=$status")
            if (status == BluetoothGatt.GATT_SUCCESS) {
                listener.onEvent(BleEvent.MtuChanged(mtu))
            } else {
                emitError("MTU request failed: status=$status")
            }
            discoverServicesOnce(gatt, sessionGeneration, retriesLeft = 1)
        }
    }

    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onServicesDiscovered status=$status")
            discoveryWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
            discoveryWatchdogRunnable = null
            servicesDiscovered = status == BluetoothGatt.GATT_SUCCESS
            if (servicesDiscovered) {
                listener.onEvent(BleEvent.ServicesDiscovered)
            } else {
                emitError("Service discovery failed: status=$status")
            }
        }
    }

    override fun onDescriptorWrite(
        gatt: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        status: Int
    ) {
        val descriptorUuid = descriptor.uuid
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onDescriptorWrite descriptor=$descriptorUuid status=$status")
            opWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
            opWatchdogRunnable = null
            val completed = opQueue.onCallbackCompleted()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                opQueue.clear()
                emitError("Descriptor write failed: status=$status")
                return@runOnMain
            }
            if (completed is GattOp.WriteCccd) {
                drainQueue()
                if (!opQueue.hasInFlight && opQueue.pendingSize == 0 && completed.characteristicUuid == NOT1_UUID) {
                    listener.onEvent(BleEvent.SubscriptionsEnabled)
                }
            } else {
                drainQueue()
            }
        }
    }

    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ) {
        val uuid = characteristic.uuid
        val copy = value.copyOf()
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onCharacteristicChanged (API33) $uuid value=${copy.size} bytes")
            handleCharacteristicChanged(uuid, copy)
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onCharacteristicChanged(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic
    ) {
        val uuid = characteristic.uuid
        @Suppress("DEPRECATION")
        val copy = characteristic.value?.copyOf() ?: byteArrayOf()
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onCharacteristicChanged $uuid value=${copy.size} bytes")
            handleCharacteristicChanged(uuid, copy)
        }
    }

    private fun handleCharacteristicChanged(uuid: UUID, value: ByteArray) {
        when (uuid) {
            PAIR_UUID -> listener.onEvent(BleEvent.PairIndication(value))
            NOT1_UUID -> listener.onEvent(BleEvent.Not1Notification(value))
        }
    }

    override fun onCharacteristicWrite(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        status: Int
    ) {
        val uuid = characteristic.uuid
        runOnMain {
            if (gatt !== this.gatt) return@runOnMain
            Log.d(TAG, "onCharacteristicWrite $uuid status=$status")
            opWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
            opWatchdogRunnable = null
            opQueue.onCallbackCompleted()
            listener.onEvent(BleEvent.WriteDone(uuid, status))
            drainQueue()
        }
    }

    private fun emitError(message: String) {
        listener.onEvent(BleEvent.Error(message))
    }

    companion object {
        private const val MAX_WRITE_ATTEMPTS = 3
        private const val RETRY_BASE_DELAY_MS = 250L
        private const val OP_TIMEOUT_MS = 8_000L
        private const val DISCOVERY_TIMEOUT_MS = 6_000L
        const val GATT_CONN_TIMEOUT = 8
        const val GATT_CONN_TERMINATE_PEER_USER = 19

        val SERVICE_UUID = UUID.fromString("0000de00-3dd4-4255-8d62-6dc7b9bd5561")
        val PAIR_UUID = UUID.fromString("00002000-3dd4-4255-8d62-6dc7b9bd5561")
        val NOT1_UUID = UUID.fromString("00002008-3dd4-4255-8d62-6dc7b9bd5561")
        val ID_UUID = UUID.fromString("00002002-3dd4-4255-8d62-6dc7b9bd5561")
        val GEO_UUID = UUID.fromString("00002007-3dd4-4255-8d62-6dc7b9bd5561")
        val CCCD_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

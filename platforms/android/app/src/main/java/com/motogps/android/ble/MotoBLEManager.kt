package com.motogps.android.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import com.motogps.android.viewmodel.LocalRenderFrame
import android.util.Log
import com.motogps.android.diagnostics.DiagnosticLog
import com.motogps.android.jni.MotoBLEConnectionStatus
import com.motogps.android.jni.MotoBLEDiagnosticRecord
import com.motogps.android.jni.MotoBLEDeviceCommand
import com.motogps.android.jni.MotoBLEMapScene
import com.motogps.android.jni.MotoBLENavigationSnapshot
import com.motogps.android.jni.MotoBLEProtocolCodec
import com.motogps.android.jni.MotoBLERouteGeometry
import com.motogps.android.jni.MotoBLESpeedAlert
import java.util.ArrayDeque
import java.util.UUID

@SuppressLint("MissingPermission")
class MotoBLEManager(private val context: Context) {
    val serviceUuid: UUID = UUID.fromString("7e57a000-b50c-4b6a-9c57-40a54e8e1000")
    val phoneToDeviceUuid: UUID = UUID.fromString("7e57a001-b50c-4b6a-9c57-40a54e8e1000")
    val deviceToPhoneUuid: UUID = UUID.fromString("7e57a002-b50c-4b6a-9c57-40a54e8e1000")
    val cccdUuid: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    var onConnectionStateChange: ((String) -> Unit)? = null
    var onConnectionError: ((String) -> Unit)? = null
    var onDeviceCommandReceived: ((MotoBLEDeviceCommand) -> Unit)? = null
    var onDiagnosticBatchReceived: ((List<MotoBLEDiagnosticRecord>) -> Unit)? = null

    @Volatile private var bluetoothGatt: BluetoothGatt? = null
    private var connectedDevice: BluetoothDevice? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null
    private var readCharacteristic: BluetoothGattCharacteristic? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingDisconnectGatt: BluetoothGatt? = null
    private val gattCloseFallbackRunnable = Runnable {
        pendingDisconnectGatt?.let {
            try { it.close() } catch (_: Exception) {}
            pendingDisconnectGatt = null
        }
    }

    // Heartbeat and BLE lifecycle share the main-looper owner. A callback
    // from a retired GATT cannot create an orphan scheduler.
    private val heartbeatTick = object : Runnable {
        override fun run() {
            if (closed || gracefulClosing || bluetoothGatt == null ||
                handshakeState != HandshakeState.COMPLETED) return
            synchronized(writeQueue) {
                if (codecPtr != 0L && currentSessionId != 0L) {
                    enqueueSendFramesTask(bleCodec.nativeEncodeHeartbeat(codecPtr, currentSessionId,
                        SystemClock.elapsedRealtime() and 0xffffffffL))
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    private val bleCodec = MotoBLEProtocolCodec()
    @Volatile private var codecPtr: Long = 0L

    private enum class HandshakeState {
        IDLE,
        STARTING_SENT,
        READY_SENT,
        COMPLETED
    }

    @Volatile private var handshakeState = HandshakeState.IDLE
    @Volatile private var currentSessionId: Long = 0L
    private val waypointCommands = WaypointCommandGate()
    private var firstDeviceReady: MotoBLEConnectionStatus? = null
    @Volatile private var deviceCapabilities: Long = 0L

    @Volatile private var isScanning = false
    // The user's Connect action opts into recovery until explicit Disconnect/close.
    // Scan windows keep Android from scanning continuously while out of range.
    @Volatile private var reconnectEnabled = false
    @Volatile private var reconnectAttempt = 0
    // Remember only a peripheral that completed our protocol handshake.
    @Volatile private var lastReadyDevice: BluetoothDevice? = null
    @Volatile private var preferSystemReconnect = true
    private val connectionTimeout = Runnable {
        if (!closed && reconnectEnabled && bluetoothGatt != null &&
            handshakeState != HandshakeState.COMPLETED) {
            if (bluetoothGatt?.device?.bondState != BluetoothDevice.BOND_BONDED) {
                reconnectEnabled = false
                onConnectionError?.invoke("Associazione BLE non completata: riprova da fermo")
                disconnect(userRequested = false)
                return@Runnable
            }
            DiagnosticLog.event("BLE_RECONNECT", "phase=connect_timeout handshake=${handshakeState.name}")
            disconnect(userRequested = false)
            scheduleReconnect()
        }
    }
    private val reconnectRunnable = Runnable {
        if (!closed && reconnectEnabled && bluetoothGatt == null && !isScanning) {
            val known = lastReadyDevice
            if (known != null && BleReconnectPolicy.useSystemConnect(true, preferSystemReconnect)) {
                // System-managed autoConnect does not depend on foreground
                // scan callbacks arriving during a short application window.
                preferSystemReconnect = false
                // Reset old codec/MTU/queues just as a fresh scan does.
                disconnect(userRequested = false)
                DiagnosticLog.event("BLE_RECONNECT", "phase=system_connect attempt=${reconnectAttempt}")
                onConnectionStateChange?.invoke("Riconnessione in corso...")
                connectToDevice(known, automatic = true)
            } else {
                preferSystemReconnect = true
                DiagnosticLog.event("BLE_RECONNECT", "phase=scan attempt=${reconnectAttempt}")
                startScan(automaticRetry = true)
            }
        }
    }
    private val scanWindowTimeout = Runnable {
        if (!closed && reconnectEnabled && isScanning && bluetoothGatt == null) {
            stopScan()
            DiagnosticLog.event("BLE_RECONNECT", "phase=scan_timeout")
            scheduleReconnect()
        }
    }
    private fun cancelReconnect() {
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.removeCallbacks(scanWindowTimeout)
        mainHandler.removeCallbacks(connectionTimeout)
    }
    private fun scheduleReconnect() {
        if (closed || !reconnectEnabled || bluetoothGatt != null || isScanning) return
        val delay = BleReconnectPolicy.delayMillis(reconnectAttempt++)
        cancelReconnect()
        DiagnosticLog.event("BLE_RECONNECT", "phase=scheduled delay_ms=$delay")
        mainHandler.postDelayed(reconnectRunnable, delay)
    }
    @Volatile private var closed = false
    @Volatile private var gracefulClosing = false

    // Synchronized FIFO Write Queue for GATT Characteristic Writes
    private val writeQueue = ArrayDeque<ByteArray>()
    private var writeInProgress = false
    // Opt-in per application run, then reconnect for bilateral negotiation.
    // The shadow capability is separate from the future live renderer bit.
    @Volatile private var requestedRenderMode=0 // 0 legacy, 1 shadow, 2 parity trial
    private var renderModeAdvertised=0
    private var shadowFrameSize=20
    private var shadowConnection=0L
    private val shadow=RenderShadowStream()
    private var shadowDispatch:RenderTxPolicy.Dispatch?=null
    private var shadowSequence=0
    private var shadowLastLog=0L
    private var shadowBytes=0L
    private var shadowMessages=0L
    private var shadowDispatchAt=0L
    private var shadowAckSequence=0
    private var shadowAckAt=0L
    private var shadowAckWrittenAt:Long?=null
    private var shadowCameraTimingAt=0L
    private var shadowOfferWakes=0L
    private var shadowAckWakes=0L
    private var shadowDropContinued=0L
    // An offer or ACK may make work eligible while the writer is idle.
    // Acquire the same ownership flag as legacy; the posted drain still
    // checks the legacy queue first, including newly queued messages.
    private fun wakeShadowWriterLocked():Boolean {
        if(writeInProgress || !shadow.enabled || gracefulClosing || closed ||
            bluetoothGatt==null || handshakeState!=HandshakeState.COMPLETED ||
            !shadow.tx.hasImmediateWork()) return false
        writeInProgress=true
        mainHandler.post { processNextWrite() }
        return true
    }
    private val shadowTick=object:Runnable {
        override fun run() {
            synchronized(writeQueue) {
                if(!shadow.enabled || shadow.tx.failure!=null || gracefulClosing ||
                    closed || bluetoothGatt==null || handshakeState!=HandshakeState.COMPLETED) return
                if(!writeInProgress) {
                    writeInProgress=true
                    mainHandler.post { processNextWrite() }
                }
                mainHandler.postDelayed(this,200L)
            }
        }
    }
    fun setRenderModeRequested(mode:Int) {
        require(mode in 0..2)
        synchronized(writeQueue) {
            if(requestedRenderMode==mode) return
            requestedRenderMode=mode
            // Drain the currently owned GATT message; stop offering data.
            // Negotiating a different mode requires a new connection.
            // Receiver freshness/legacy parity protects the old stream.
            shadow.disconnect()
            mainHandler.removeCallbacks(shadowTick)
        }
        DiagnosticLog.event("RENDER_SHADOW","requested_mode=$mode reconnect_required=true")
    }
    fun renderModeRequested():Int=requestedRenderMode
    internal fun offerRenderShadow(frame:LocalRenderFrame?,alert:MotoBLESpeedAlert) {
        synchronized(writeQueue) {
            if(!shadow.enabled || gracefulClosing || closed) return
            val now=SystemClock.elapsedRealtime()
            val reason=shadow.offer(frame,alert,now)
            if(wakeShadowWriterLocked()) shadowOfferWakes++
            if(now-shadowLastLog>=3000L) {
                shadowLastLog=now
                DiagnosticLog.event("RENDER_SHADOW","reason=${reason ?: shadow.tx.failure ?: "ok"} messages=$shadowMessages bytes=$shadowBytes queued_frames=${writeQueue.size} zoom_x100=${shadow.lastZoom?.let { (it*100).toInt() } ?: 0} build_us=${shadow.lastBuildUs ?: -1} offer_wakes=$shadowOfferWakes ack_wakes=$shadowAckWakes drop_continued=$shadowDropContinued")
            }
        }
    }
    private fun clearShadowLocked() {
        shadow.disconnect();shadowDispatch=null;shadowSequence=0
        renderModeAdvertised=0;shadowFrameSize=20;shadowLastLog=0L
        shadowBytes=0L;shadowMessages=0L
        shadowDispatchAt=0L;shadowAckSequence=0;shadowAckAt=0L;shadowAckWrittenAt=null;shadowCameraTimingAt=0L
        shadowOfferWakes=0L;shadowAckWakes=0L;shadowDropContinued=0L
        mainHandler.removeCallbacks(shadowTick)
    }
    // Called only at a completely idle logical-message boundary, under the
    // same lock as all legacy encoding/enqueue pairs. Never interleave START.
    private fun enqueueShadowAtBoundaryLocked() {
        if(!shadow.enabled || gracefulClosing || closed || shadowDispatch!=null ||
            activeMessageSequence!=null || writeQueue.isNotEmpty()) return
        // At most a paired and an ordinary camera can be discarded at
        // this boundary. Do not wait another tick to offer valid work.
        var discardedCamera=false
        repeat(3) {
            val now=SystemClock.elapsedRealtime()
            val d=shadow.tx.poll(now,true) ?: return
            val frames=shadow.frames(bleCodec,codecPtr,d,now)
            if(frames.isEmpty()) {
                if(d.payload is RenderTxPolicy.Payload.Camera) {
                    val camera=d.payload
                    DiagnosticLog.event("RENDER_TX_CAMERA_DROP","revision=${camera.value.identity.sceneRevision} paired=${d.pairedCamera} age_ms=${camera.fixElapsedMs?.let { now-it } ?: -1}")
                    shadow.tx.discardUnencodedCamera(d)
                    discardedCamera=true
                    return@repeat
                } else shadow.tx.written(d,false,now)
                return
            }
            val seq=sequenceOf(frames[0])
            if(!shadow.tx.encoded(d,seq)) {shadow.tx.written(d,false,now);return}
            shadowDispatch=d;shadowSequence=seq;shadowDispatchAt=now
            if(d.payload !is RenderTxPolicy.Payload.Camera) {
                shadowAckSequence=seq;shadowAckAt=now;shadowAckWrittenAt=null
            }
            if(d.payload !is RenderTxPolicy.Payload.Camera || now-shadowCameraTimingAt>=3000L) {
                if(d.payload is RenderTxPolicy.Payload.Camera) shadowCameraTimingAt=now
                DiagnosticLog.event("RENDER_TX_DISPATCH","seq=$seq kind=${d.payload.javaClass.simpleName} attempt=${d.attempt} scene_mode=${shadow.tx.wireScene(d)?.mode ?: 0} paired=${d.pairedCamera} offer_wait_ms=${d.queuedAt?.let { now-it } ?: -1} fix_age_ms=${(d.payload as? RenderTxPolicy.Payload.Camera)?.fixElapsedMs?.let { now-it } ?: -1} frames=${frames.size}")
            }
            frames.forEach { writeQueue.addLast(it) }
            shadowBytes+=frames.sumOf { it.size }.toLong()
            shadowMessages++
            if(discardedCamera) shadowDropContinued++
            return
        }
    }
    private fun finishShadowWriteLocked(frame:ByteArray?,success:Boolean) {
        val d=shadowDispatch ?: return
        if(frame==null || sequenceOf(frame)!=shadowSequence) return
        if(success && (frame[3].toInt() and MotoBLEProtocolCodec.FRAME_END)==0) return
        shadowDispatch=null;shadowSequence=0
        val done=SystemClock.elapsedRealtime()
        if(d.payload !is RenderTxPolicy.Payload.Camera) {
            if(shadowAckSequence==sequenceOf(frame)) shadowAckWrittenAt=done
            DiagnosticLog.event("RENDER_TX_WRITE","seq=${sequenceOf(frame)} write_ms=${done-shadowDispatchAt} success=$success")
        } else if(shadowDispatchAt==shadowCameraTimingAt) {
            DiagnosticLog.event("RENDER_TX_WRITE","seq=${sequenceOf(frame)} write_ms=${done-shadowDispatchAt} success=$success")
        }
        shadow.tx.written(d,success,done)
    }
    // Protect the remaining fragments of a message whose START frame was sent.
    private var activeWriteFrame: ByteArray? = null
    private val writeCallbackTimeout = Runnable {
        if (bluetoothGatt != null && synchronized(writeQueue) { activeWriteFrame != null }) {
            DiagnosticLog.event("BLE_WRITE_FAILURE", "phase=callback_timeout")
            disconnect(userRequested = false)
            if (!closed) scheduleReconnect()
        }
    }
    private var activeMessageSequence: Int? = null
    private fun sequenceOf(frame: ByteArray): Int =
        if (frame.size >= 6) (frame[4].toInt() and 0xff) or ((frame[5].toInt() and 0xff) shl 8) else -1


    // Asynchronous Operation Queue for GATT configuration steps
    private val operationQueue = mutableListOf<() -> Unit>()
    private var operationInProgress = false

    private var cccdRetryCount = 0
    private var cccdWritePending = false
    private val cccdTimeoutRunnable = Runnable {
        if (cccdWritePending) {
            Log.w("MotoBLEManager", "CCCD write timed out after 1000ms, retrying")
            retryCccdWrite()
        }
    }

    init {
        codecPtr = bleCodec.nativeInit(20) // Default ATT MTU 23 permits at most 20 attribute bytes
    }

    @Volatile private var coffeeTimeoutMinutes: Int = context.getSharedPreferences(
        "moto_power_preferences", Context.MODE_PRIVATE)
        .getInt("coffee_minutes", 10).coerceIn(1, 30)

    fun getCoffeeTimeoutMinutes(): Int = coffeeTimeoutMinutes

    fun setCoffeeTimeoutMinutes(minutes: Int) {
        val bounded = minutes.coerceIn(1, 30)
        coffeeTimeoutMinutes = bounded
        context.getSharedPreferences("moto_power_preferences", Context.MODE_PRIVATE)
            .edit().putInt("coffee_minutes", bounded).apply()
        DiagnosticLog.event("BLE_POWER_POLICY", "minutes=$bounded updated")
        sendCoffeeTimeoutPolicy()
    }

    private fun sendCoffeeTimeoutPolicy() {
        synchronized(writeQueue) {
            if (bluetoothGatt == null || handshakeState != HandshakeState.COMPLETED ||
                codecPtr == 0L) return
            val frames = bleCodec.nativeEncodePowerPolicy(codecPtr, coffeeTimeoutMinutes)
            if (frames.isNotEmpty()) {
                enqueueSendFramesTask(frames)
                DiagnosticLog.event("BLE_POWER_POLICY", "minutes=$coffeeTimeoutMinutes sent")
            }
        }
    }

    fun getCurrentSessionId(): Long = currentSessionId

    /** Used when the Activity is recreated: never reset a live BLE session. */
    fun hasActiveConnectionOrScan(): Boolean =
        !closed && (bluetoothGatt != null || isScanning || reconnectEnabled)


    fun supportsDisplayProfile(): Boolean = bluetoothGatt != null &&
        handshakeState == HandshakeState.COMPLETED &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_DISPLAY_PROFILE) != 0L

    fun supportsDisplayPacing(): Boolean = supportsDisplayProfile() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_DISPLAY_PACING) != 0L

    fun supportsDisplayIsolation(): Boolean = supportsDisplayProfile() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_DISPLAY_ISOLATION) != 0L

    fun supportsStationaryBench(): Boolean = supportsDisplayProfile() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_STATIONARY_BENCH) != 0L

    fun supportsDualCore(): Boolean = supportsDisplayIsolation() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_DUAL_CORE) != 0L

    fun supportsFineDirtyTiles(): Boolean = supportsDisplayProfile() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_FINE_DIRTY_TILES) != 0L

    fun supportsCompactDirtyTiles(): Boolean = supportsFineDirtyTiles() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_COMPACT_DIRTY_TILES) != 0L

    fun supportsAutoBenchmark(): Boolean = supportsDisplayProfile() &&
        (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_AUTO_BENCHMARK) != 0L

    fun requestDisplayProfile(mhz: Int? = null, earlyTe: Boolean = false, paced: Boolean = false, core1: Boolean = false, teOff: Boolean = false, stationaryBench: Boolean = false, dualCore: Boolean = false, fineDirtyTiles: Boolean = false, compactDirtyTiles: Boolean = false, autoBenchmark: Boolean = false): Boolean {
        synchronized(writeQueue) {
            if (!supportsDisplayProfile() || codecPtr == 0L || gracefulClosing || closed) return false
            if (paced && !supportsDisplayPacing()) return false
            if ((core1 || teOff) && !supportsDisplayIsolation()) return false
            if (stationaryBench && !supportsStationaryBench()) return false
            if (dualCore && !supportsDualCore()) return false
            if (fineDirtyTiles && !supportsFineDirtyTiles()) return false
            if (compactDirtyTiles && !supportsCompactDirtyTiles()) return false
            if (autoBenchmark && !supportsAutoBenchmark()) return false
            val frames = bleCodec.nativeEncodeDisplayProfile(codecPtr, mhz, earlyTe, paced, core1, teOff, stationaryBench, dualCore, fineDirtyTiles, compactDirtyTiles, autoBenchmark)
            if (frames.isEmpty()) return false
            enqueueSendFramesTask(frames)
            DiagnosticLog.event("DISPLAY_PROFILE", if (mhz == null) "query"
                else "requested_mhz=$mhz early_te=$earlyTe paced=$paced core1=$core1 te_off=$teOff stationary_bench=$stationaryBench dual_core=$dualCore fine_dirty_tiles=$fineDirtyTiles compact_dirty_tiles=$compactDirtyTiles auto_benchmark=$autoBenchmark")
            return true
        }
    }

    /** No diagnostic capture is sent at boot or reconnect: explicit user opt-in only. */
    fun setDiagnosticMode(mode: Int): Boolean {
        synchronized(writeQueue) {
            if (mode !in 0..2 || bluetoothGatt == null ||
                handshakeState != HandshakeState.COMPLETED || codecPtr == 0L) return false
            val frames = bleCodec.nativeEncodeDiagnosticControl(codecPtr, mode)
            if (frames.isEmpty()) return false
            enqueueSendFramesTask(frames)
            return true
        }
    }

    fun sendNavigationSnapshot(snapshot: MotoBLENavigationSnapshot) {
        synchronized(writeQueue) {
            if (bluetoothGatt == null || handshakeState != HandshakeState.COMPLETED) return
            if (codecPtr != 0L) {
                val frames = bleCodec.nativeEncodeNavigationSnapshot(codecPtr, snapshot)
                enqueueSendSnapshotFramesTask(frames)
            }
        }
    }

    private fun enqueueSendSnapshotFramesTask(frames: Array<ByteArray>) {
        synchronized(writeQueue) {
            if (gracefulClosing || closed) return
            val protectedSequence = activeMessageSequence
            val iterator = writeQueue.iterator()
            while (iterator.hasNext()) {
                val frame = iterator.next()
                if (frame.size >= 3 &&
                    frame[2] == MotoBLEProtocolCodec.MSG_NAVIGATION_SNAPSHOT &&
                    sequenceOf(frame) != protectedSequence) {
                    iterator.remove()
                }
            }
            for (frame in frames) writeQueue.addLast(frame)
            if (!writeInProgress) {
                writeInProgress = true
                mainHandler.post { processNextWrite() }
            }
        }
    }

    fun sendRouteGeometry(geometry: MotoBLERouteGeometry) {
        synchronized(writeQueue) {
            if (bluetoothGatt == null || handshakeState != HandshakeState.COMPLETED) return
            if (codecPtr != 0L) {
                val frames = bleCodec.nativeEncodeRouteGeometry(codecPtr, geometry)
                enqueueLatestFramesTask(frames, MotoBLEProtocolCodec.MSG_ROUTE_GEOMETRY)
                if(frames.isNotEmpty()) shadow.route(geometry)
            }
        }
    }

    /** Latest-only extension, never sent to older firmware. */
    fun sendSpeedAlert(alert: MotoBLESpeedAlert): Boolean {
        synchronized(writeQueue) {
            if (bluetoothGatt == null || handshakeState != HandshakeState.COMPLETED ||
                codecPtr == 0L ||
                (deviceCapabilities and MotoBLEProtocolCodec.CAPABILITY_SPEED_ALERT) == 0L) return false
            val frames = bleCodec.nativeEncodeSpeedAlert(codecPtr,currentSessionId,alert)
            if (frames.isEmpty()) return false
            enqueueLatestFramesTask(frames,MotoBLEProtocolCodec.MSG_SPEED_ALERT)
            return true
        }
    }

    fun sendMapScene(scene: MotoBLEMapScene) {
        synchronized(writeQueue) {
            if (bluetoothGatt == null || handshakeState != HandshakeState.COMPLETED) return
            if (codecPtr != 0L) {
                val frames = bleCodec.nativeEncodeMapScene(codecPtr, scene)
                enqueueLatestFramesTask(frames, MotoBLEProtocolCodec.MSG_MAP_SCENE)
                if(frames.isNotEmpty()) shadow.map(scene)
            }
        }
    }

    // Geometry and road context represent replaceable snapshots. Drop older
    // UNSENT complete messages of the same type. Never drop any fragment from
    // an in-flight sequence: that would strand the ESP32 reassembler.
    private fun enqueueLatestFramesTask(frames: Array<ByteArray>, type: Byte) {
        synchronized(writeQueue) {
            if (gracefulClosing || closed) return
            val protectedSequence = activeMessageSequence
            val iterator = writeQueue.iterator()
            var removed = 0
            while (iterator.hasNext()) {
                val queued = iterator.next()
                if (queued.size >= 6 && queued[2] == type &&
                    sequenceOf(queued) != protectedSequence) {
                    iterator.remove()
                    removed++
                }
            }
            for (frame in frames) writeQueue.addLast(frame)
            if (removed > 0) {
                Log.d("MotoBLEManager", "Coalesced $removed obsolete BLE fragments type=${type.toInt() and 0xff}")
            }
            if (!writeInProgress) {
                writeInProgress = true
                mainHandler.post { processNextWrite() }
            }
        }
    }

    private fun enqueueOperation(operation: () -> Unit) {
        val opToRun = synchronized(operationQueue) {
            operationQueue.add(operation)
            if (!operationInProgress) {
                operationInProgress = true
                operationQueue.removeAt(0)
            } else {
                null
            }
        }
        opToRun?.invoke()
    }

    private fun completeOperation() {
        val nextOp = synchronized(operationQueue) {
            if (operationQueue.isNotEmpty()) {
                operationQueue.removeAt(0)
            } else {
                operationInProgress = false
                null
            }
        }
        nextOp?.invoke()
    }

    fun enqueueSendFramesTask(frames: Array<ByteArray>) {
        synchronized(writeQueue) {
            if (gracefulClosing || closed) return
            for (frame in frames) {
                writeQueue.addLast(frame)
            }
            if (!writeInProgress) {
                writeInProgress = true
                mainHandler.post { processNextWrite() }
            }
        }
    }

    private fun processNextWrite() {
        val frame: ByteArray?
        synchronized(writeQueue) {
            if(writeQueue.isEmpty()) enqueueShadowAtBoundaryLocked()
            frame = if (writeQueue.isNotEmpty()) writeQueue.removeFirst() else null
            if (frame == null) {
                activeWriteFrame = null
                activeMessageSequence = null
                writeInProgress = false
                return
            }
            activeWriteFrame = frame
            if (activeMessageSequence == null) activeMessageSequence = sequenceOf(frame)
        }
        val gatt = bluetoothGatt ?: run {
            synchronized(writeQueue) {
                clearShadowLocked()
                writeQueue.clear()
                activeWriteFrame = null
                activeMessageSequence = null
                writeInProgress = false
            }
            return
        }
        val characteristic = writeCharacteristic ?: run {
            synchronized(writeQueue) {
                clearShadowLocked()
                writeQueue.clear()
                activeWriteFrame = null
                activeMessageSequence = null
                writeInProgress = false
            }
            return
        }

        val accepted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(characteristic, frame!!, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                    android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = frame!!
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        } catch (e: Exception) {
            Log.w("MotoBLEManager", "GATT write could not start", e)
            false
        }
        if (accepted) {
            mainHandler.removeCallbacks(writeCallbackTimeout)
            mainHandler.postDelayed(writeCallbackTimeout, 3000L)
        } else {
            // No callback is guaranteed after an unsuccessful write start.
            // Discard the entire remaining message rather than sending orphan fragments.
            synchronized(writeQueue) {
                val failed = activeWriteFrame
                finishShadowWriteLocked(failed,false)
                activeWriteFrame = null
                if (failed != null) {
                    val failedSeq = sequenceOf(failed)
                    writeQueue.removeAll { sequenceOf(it) == failedSeq }
                    Log.w("MotoBLEManager", "GATT write start rejected, dropping seq=$failedSeq")
                    DiagnosticLog.event("BLE_WRITE_FAILURE",
                        "phase=start type=${failed[2].toInt() and 0xff} seq=$failedSeq")
                }
                activeMessageSequence = null
            }
            mainHandler.postDelayed({ if (bluetoothGatt === gatt) processNextWrite() }, 100L)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            // Serialize connection transitions with connectGatt assignment,
            // scan expiry, timeout and explicit user disconnect on the main looper.
            mainHandler.post { handleGattConnectionState(gatt, status, newState) }
        }

        private fun handleGattConnectionState(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (pendingDisconnectGatt === gatt) {
                mainHandler.removeCallbacks(gattCloseFallbackRunnable)
                pendingDisconnectGatt = null
                try { gatt.close() } catch (_: Exception) {}
                return
            }
            if (bluetoothGatt !== gatt) {
                // A closed/stale GATT callback must never overwrite the new
                // session or re-enter discovery after the app has exited.
                try { gatt.close() } catch (_: Exception) {}
                return
            }
            DiagnosticLog.event("BLE_GATT",
                "status=$status state=$newState handshake=${handshakeState.name}")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    mainHandler.removeCallbacks(connectionTimeout)
                    mainHandler.postDelayed(connectionTimeout, if (gatt.device.bondState == BluetoothDevice.BOND_BONDED)
                        BleReconnectPolicy.HANDSHAKE_TIMEOUT_MS else BleReconnectPolicy.PAIRING_TIMEOUT_MS)
                    connectedDevice = gatt.device
                    waypointCommands.begin()
                    firstDeviceReady = null
                    currentSessionId = 0L
                    handshakeState = HandshakeState.IDLE
                    synchronized(operationQueue) {
                        operationQueue.clear()
                        operationInProgress = false
                    }
                    synchronized(writeQueue) {
                        clearShadowLocked()
                        if (codecPtr != 0L) bleCodec.nativeSetMaximumFrameSize(codecPtr, 20)
                        writeQueue.clear()
                        activeWriteFrame = null
                        activeMessageSequence = null
                        writeInProgress = false
                    }
                    awaitBondThenDiscover(gatt, requestBond = true)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val unexpectedLoss = reconnectEnabled && !closed
                    mainHandler.removeCallbacks(connectionTimeout)
                    stopHeartbeat()
                    mainHandler.removeCallbacks(writeCallbackTimeout)
                    mainHandler.removeCallbacks(cccdTimeoutRunnable)
                    cccdWritePending = false
                    cccdRetryCount = 0
                    waypointCommands.begin()
                    firstDeviceReady = null
                    currentSessionId = 0L
                    handshakeState = HandshakeState.IDLE
                    mainHandler.post { onConnectionStateChange?.invoke("Non connesso") }
                    if (status != BluetoothGatt.GATT_SUCCESS && !unexpectedLoss) {
                        mainHandler.post { onConnectionError?.invoke("Errore di connessione GATT ($status)") }
                    }
                    writeCharacteristic = null
                    readCharacteristic = null
                    connectedDevice = null
                    synchronized(operationQueue) {
                        operationQueue.clear()
                        operationInProgress = false
                    }
                    synchronized(writeQueue) {
                        clearShadowLocked()
                        writeQueue.clear()
                        activeWriteFrame = null
                        activeMessageSequence = null
                        writeInProgress = false
                    }
                    try {
                        gatt.disconnect()
                    } catch (_: Exception) {}
                    try {
                        gatt.close()
                    } catch (_: Exception) {}
                    if (bluetoothGatt == gatt) {
                        bluetoothGatt = null
                    }
                    if (closed) {
                        finishDisconnect()
                        return
                    }
                    if (unexpectedLoss) {
                        // Applies to a live navigation session too, not just
                        // GATT 19 before first handshake completion.
                        DiagnosticLog.event("BLE_RECONNECT",
                            "phase=lost status=$status")
                        mainHandler.post { scheduleReconnect() }
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            mainHandler.post { handleServicesDiscovered(gatt, status) }
        }

        private fun handleServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (bluetoothGatt !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                val service = gatt.getService(serviceUuid)
                if (service != null) {
                    writeCharacteristic = service.getCharacteristic(phoneToDeviceUuid)
                    readCharacteristic = service.getCharacteristic(deviceToPhoneUuid)

                    mainHandler.postDelayed({
                        if (bluetoothGatt !== gatt || closed) return@postDelayed
                        enqueueOperation {
                            val started = gatt.requestMtu(185)
                            if (!started) {
                                Log.e("MotoBLEManager", "gatt.requestMtu(185) returned false")
                                completeOperation()
                            }
                        }
                    }, 300)
                } else {
                    mainHandler.post { onConnectionError?.invoke("Errore: Servizio non trovato") }
                }
            } else {
                mainHandler.post { onConnectionError?.invoke("Errore discovery servizi GATT ($status)") }
            }
            completeOperation()
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            mainHandler.post { handleMtuChanged(gatt, mtu, status) }
        }

        private fun handleMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (bluetoothGatt !== gatt) return
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (codecPtr != 0L) {
                    synchronized(writeQueue) {
                        shadowFrameSize=(mtu-3).coerceIn(20,182)
                        bleCodec.nativeSetMaximumFrameSize(codecPtr,shadowFrameSize)
                    }
                }
            }
            enqueueOperation {
                mainHandler.postDelayed({
                    if (bluetoothGatt === gatt && !closed) startCccdWrite(gatt)
                }, 300)
            }
            completeOperation()
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            mainHandler.post { handleDescriptorWrite(gatt, descriptor, status) }
        }

        private fun handleDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (bluetoothGatt !== gatt) return
            if (descriptor.uuid == cccdUuid) {
                if (!cccdWritePending) return
                mainHandler.removeCallbacks(cccdTimeoutRunnable)
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    cccdWritePending = false
                    cccdRetryCount = 0
                    startHandshakeAndHeartbeat()
                } else {
                    retryCccdWrite()
                    return
                }
            }
            completeOperation()
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            mainHandler.post { handleCharacteristicWrite(gatt, characteristic, status) }
        }

        private fun handleCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (bluetoothGatt !== gatt || characteristic.uuid != phoneToDeviceUuid) return
            mainHandler.removeCallbacks(writeCallbackTimeout)
            if (status == BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION || status == BluetoothGatt.GATT_INSUFFICIENT_ENCRYPTION) {
                DiagnosticLog.event("BLE_WRITE_FAILURE", "phase=security status=$status")
                disconnect(userRequested = false)
                scheduleReconnect()
                return
            }
            synchronized(writeQueue) {
                if(bluetoothGatt !== gatt) return
                val failed = activeWriteFrame
                finishShadowWriteLocked(failed,status==BluetoothGatt.GATT_SUCCESS)
                activeWriteFrame = null
                if (failed != null && ((failed[3].toInt() and MotoBLEProtocolCodec.FRAME_END) != 0 || status != BluetoothGatt.GATT_SUCCESS)) {
                    activeMessageSequence = null
                }
                if (status != BluetoothGatt.GATT_SUCCESS && failed != null) {
                    // A failed fragment invalidates the rest of that message.
                    val failedSeq = sequenceOf(failed)
                    val iterator = writeQueue.iterator()
                    while (iterator.hasNext()) {
                        if (sequenceOf(iterator.next()) == failedSeq) iterator.remove()
                    }
                    Log.w("MotoBLEManager", "BLE message dropped after GATT status=$status type=${failed[2].toInt() and 0xff} seq=$failedSeq")
                    DiagnosticLog.event("BLE_WRITE_FAILURE",
                        "phase=callback status=$status type=${failed[2].toInt() and 0xff} seq=$failedSeq")
                }
            }
            mainHandler.post {
                processNextWrite()
            }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (bluetoothGatt !== gatt) return
            @Suppress("DEPRECATION")
            val data = characteristic.value?.copyOf() ?: return
            mainHandler.post { handleInboundFrame(gatt, data) }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (bluetoothGatt !== gatt) return
            val data = value.copyOf()
            mainHandler.post { handleInboundFrame(gatt, data) }
        }
    }

    // Paired RC5 firmware is required. Do not silently downgrade to the old
    // unencrypted GATT profile. The system owns the confirmation UI.
    private fun awaitBondThenDiscover(gatt: BluetoothGatt, requestBond: Boolean) {
        if (bluetoothGatt !== gatt || closed) return
        when (gatt.device.bondState) {
            BluetoothDevice.BOND_BONDED -> {
                mainHandler.removeCallbacks(connectionTimeout)
                mainHandler.postDelayed(connectionTimeout, BleReconnectPolicy.HANDSHAKE_TIMEOUT_MS)
                mainHandler.postDelayed({
                    if (bluetoothGatt !== gatt || closed) return@postDelayed
                    enqueueOperation {
                        if (!gatt.discoverServices()) {
                            disconnect(userRequested = false)
                            scheduleReconnect()
                        }
                    }
                }, 300L)
                return
            }
            BluetoothDevice.BOND_NONE -> {
                if (requestBond) {
                    val started = try { gatt.device.createBond() } catch (_: Exception) { false }
                    if (!started && gatt.device.bondState == BluetoothDevice.BOND_NONE) {
                        onConnectionError?.invoke("Associazione BLE non avviata: verifica firmware RC5")
                        reconnectEnabled = false
                        disconnect(userRequested = false)
                        return
                    }
                }
            }
        }
        mainHandler.postDelayed({ awaitBondThenDiscover(gatt, requestBond = false) }, 300L)
    }

    private fun doWriteDescriptor(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val resCode = gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            resCode == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun startHandshakeAndHeartbeat() {
        if (handshakeState == HandshakeState.IDLE) {
            deviceCapabilities = 0L
            waypointCommands.begin()
            currentSessionId = (UUID.randomUUID().leastSignificantBits and 0xffffffffL).coerceAtLeast(1L)
            firstDeviceReady = null
            handshakeState = HandshakeState.STARTING_SENT
            if (codecPtr != 0L) {
                bleCodec.nativeResetInboundState(codecPtr)
                synchronized(writeQueue) {
                    renderModeAdvertised=requestedRenderMode
                    val frames = bleCodec.nativeEncodePhoneStarting(codecPtr,currentSessionId,renderModeAdvertised==1,renderModeAdvertised==2)
                    enqueueSendFramesTask(frames)
                }
            }
        }
    }

    private fun retryCccdWrite() {
        mainHandler.removeCallbacks(cccdTimeoutRunnable)
        if (cccdRetryCount < 3) {
            cccdRetryCount++
            val expectedGatt = bluetoothGatt
            mainHandler.postDelayed({
                val gatt = bluetoothGatt
                if (gatt != null && gatt === expectedGatt && cccdWritePending) {
                    performCccdWrite(gatt)
                }
            }, 300)
        } else {
            Log.w("MotoBLEManager", "CCCD write failed; reconnect without starting an unconfirmed handshake")
            cccdWritePending = false
            disconnect(userRequested = false)
            scheduleReconnect()
        }
    }

    private fun performCccdWrite(gatt: BluetoothGatt) {
        val characteristic = readCharacteristic ?: run {
            cccdWritePending = false
            completeOperation()
            return
        }
        characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        gatt.setCharacteristicNotification(characteristic, true)
        val descriptor = characteristic.getDescriptor(cccdUuid) ?: run {
            cccdWritePending = false
            completeOperation()
            return
        }

        val success = doWriteDescriptor(gatt, descriptor)
        if (!success) {
            Log.w("MotoBLEManager", "writeDescriptor returned false/error, retrying CCCD write")
            retryCccdWrite()
        } else {
            mainHandler.removeCallbacks(cccdTimeoutRunnable)
            mainHandler.postDelayed(cccdTimeoutRunnable, 1000)
        }
    }

    private fun startCccdWrite(gatt: BluetoothGatt) {
        cccdRetryCount = 0
        cccdWritePending = true
        performCccdWrite(gatt)
    }

    private fun handleInboundFrame(gatt:BluetoothGatt,frame: ByteArray) {
        if (bluetoothGatt !== gatt || codecPtr == 0L) return
        val receivedEpoch = waypointCommands.epoch
        val inboundMessage = bleCodec.nativePushDeviceFrame(codecPtr, frame, SystemClock.elapsedRealtime())
        if (bluetoothGatt !== gatt) return
        if (inboundMessage.complete) {
            val status = inboundMessage.connStatus
            if (status != null && status.role == 2 /* Device */) {
                if (status.sessionId != currentSessionId || currentSessionId == 0L) return
                if (status.state == 2 /* Degraded */ || status.state == 3 /* Closing */) {
                    DiagnosticLog.event("BLE_RECONNECT", "phase=peer_status state=${status.state}")
                    if (!gracefulClosing) {
                        disconnect(userRequested = false)
                        scheduleReconnect()
                    }
                    return
                }
                if (status.state != 1 /* Ready */) return
                if (!BleReadyPolicy.valid(status, currentSessionId)) {
                    disconnect(userRequested = false)
                    scheduleReconnect()
                    return
                }
                if (handshakeState == HandshakeState.STARTING_SENT) {
                    firstDeviceReady = status
                    handshakeState = HandshakeState.READY_SENT
                    synchronized(writeQueue) {
                        shadowFrameSize = minOf(shadowFrameSize, status.maxFrameSize)
                        bleCodec.nativeSetMaximumFrameSize(codecPtr, shadowFrameSize)
                        val frames = bleCodec.nativeEncodePhoneReady(codecPtr,currentSessionId,renderModeAdvertised==1,renderModeAdvertised==2)
                        enqueueSendFramesTask(frames)
                    }
                } else if (handshakeState == HandshakeState.READY_SENT) {
                    if (!BleReadyPolicy.matches(firstDeviceReady, status, currentSessionId)) {
                        DiagnosticLog.event("BLE_RECONNECT", "phase=ready_mismatch")
                        disconnect(userRequested = false)
                        scheduleReconnect()
                        return
                    }
                    deviceCapabilities = status.capabilities
                    synchronized(writeQueue) {
                        val cap=when(renderModeAdvertised) {
                            1 -> MotoBLEProtocolCodec.CAPABILITY_RENDER_SHADOW
                            2 -> MotoBLEProtocolCodec.CAPABILITY_RENDER_PARITY_TRIAL
                            else -> 0L
                        }
                        val mutual=cap!=0L && renderModeAdvertised==requestedRenderMode &&
                            status.sessionId==currentSessionId && status.maxFrameSize>=shadowFrameSize &&
                            (status.capabilities and cap)!=0L
                        shadow.connect(++shadowConnection,currentSessionId,mutual,
                            minOf(shadowFrameSize,status.maxFrameSize),sharedPose=renderModeAdvertised==2,
                            reuseRoads=renderModeAdvertised==2 && (status.capabilities and
                                MotoBLEProtocolCodec.CAPABILITY_RENDER_ROAD_REUSE)!=0L)
                        handshakeState = HandshakeState.COMPLETED
                        if(shadow.enabled) {
                            DiagnosticLog.event("RENDER_SHADOW","negotiated=true mode=$renderModeAdvertised frame=${minOf(shadowFrameSize,status.maxFrameSize)}")
                            mainHandler.removeCallbacks(shadowTick)
                            mainHandler.post(shadowTick)
                        }
                    }
                    lastReadyDevice = bluetoothGatt?.device
                    sendCoffeeTimeoutPolicy()
                    reconnectAttempt = 0
                    preferSystemReconnect = true
                    cancelReconnect()
                    DiagnosticLog.event("BLE_RECONNECT", "phase=ready")
                    mainHandler.post { onConnectionStateChange?.invoke("Connesso") }
                    startHeartbeat()
                }
            }
            inboundMessage.ack?.let { ack ->
                synchronized(writeQueue) {
                    if(bluetoothGatt === gatt) {
                        if(shadowAckSequence!=0 && ack.acknowledgedSequence==shadowAckSequence && ack.commandId==0) {
                            val now=SystemClock.elapsedRealtime()
                            DiagnosticLog.event("RENDER_TX_ACK","seq=$shadowAckSequence status=${ack.status} dispatch_to_ack_ms=${now-shadowAckAt} write_to_ack_ms=${shadowAckWrittenAt?.let { now-it } ?: -1}")
                            shadowAckSequence=0
                        }
                        shadow.tx.ack(shadowConnection,ack)
                        if(wakeShadowWriterLocked()) shadowAckWakes++
                    }
                }
            }
            val cmd = inboundMessage.command
            if (cmd != null && bluetoothGatt === gatt && waypointCommands.epoch == receivedEpoch && !closed) {
                val receipt = when {
                    handshakeState != HandshakeState.COMPLETED -> MotoBLEProtocolCodec.ACK_INVALID_STATE
                    cmd.kind == 21 -> when (waypointCommands.receive(receivedEpoch, cmd)) {
                        WaypointCommandGate.Decision.STALE -> MotoBLEProtocolCodec.ACK_INVALID_STATE
                        WaypointCommandGate.Decision.DUPLICATE -> MotoBLEProtocolCodec.ACK_DUPLICATE
                        WaypointCommandGate.Decision.DELIVER -> {
                            onDeviceCommandReceived?.invoke(cmd)
                            MotoBLEProtocolCodec.ACK_OK
                        }
                    }
                    (cmd.kind == 0 && cmd.page in 0..3) || (cmd.kind == MotoBLEProtocolCodec.COMMAND_DISPLAY_STATUS &&
                        MotoBLEProtocolCodec.validDisplayProfile(cmd.x, cmd.y, cmd.page)) -> {
                        onDeviceCommandReceived?.invoke(cmd)
                        MotoBLEProtocolCodec.ACK_OK
                    }
                    else -> MotoBLEProtocolCodec.ACK_UNSUPPORTED
                }
                // Acknowledgment means receipt, not routing success. Never reorder
                // already encoded sequence numbers or interleave active fragments.
                if (cmd.ackReq && cmd.sequence in 1..0xffff && cmd.commandId in 1..0xffff) {
                    synchronized(writeQueue) {
                        if (codecPtr != 0L && bluetoothGatt === gatt && waypointCommands.epoch == receivedEpoch)
                            enqueueSendFramesTask(bleCodec.nativeEncodeAck(codecPtr, cmd.sequence, receipt, cmd.commandId))
                    }
                }
            }
            if (handshakeState == HandshakeState.COMPLETED && inboundMessage.diagnosticRecords.isNotEmpty()) {
                onDiagnosticBatchReceived?.invoke(inboundMessage.diagnosticRecords)
            }
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val device = result?.device ?: return
            mainHandler.post {
                if (!isScanning || bluetoothGatt != null || closed || !reconnectEnabled) return@post
                onConnectionStateChange?.invoke("Connessione in corso...")
                stopScan()
                connectToDevice(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            mainHandler.post {
                if (!isScanning || bluetoothGatt != null || closed) return@post
                isScanning = false
                mainHandler.removeCallbacks(scanWindowTimeout)
                onConnectionStateChange?.invoke("Non connesso")
                if (reconnectEnabled) {
                    DiagnosticLog.event("BLE_RECONNECT",
                        "phase=scan_failed code=$errorCode")
                    scheduleReconnect()
                } else {
                    onConnectionError?.invoke("Errore di scansione ($errorCode)")
                }
            }
        }
    }

    private fun connectToDevice(device: BluetoothDevice, automatic: Boolean = false) {
        if (closed || !reconnectEnabled || bluetoothGatt != null) return
        try {
            // Keep the API 26-compatible LE connection and tested autoConnect behavior.
            // Newer SDKs deprecate this overload; migration is a separate BLE change.
            @Suppress("DEPRECATION")
            bluetoothGatt = device.connectGatt(context, automatic, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            DiagnosticLog.event("BLE_RECONNECT", "phase=connect_failed automatic=$automatic")
            bluetoothGatt = null
        }
        if (bluetoothGatt == null) {
            onConnectionStateChange?.invoke("Non connesso")
            scheduleReconnect()
            return
        }
        mainHandler.removeCallbacks(connectionTimeout)
        mainHandler.postDelayed(connectionTimeout, if (automatic)
            BleReconnectPolicy.SYSTEM_CONNECT_WINDOW_MS else BleReconnectPolicy.HANDSHAKE_TIMEOUT_MS)
    }

    fun stopScan() {
        mainHandler.removeCallbacks(scanWindowTimeout)
        try {
            val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bluetoothManager?.adapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (e: Exception) {
            Log.w("MotoBLEManager", "Error stopping BLE scan: ${e.message}")
        } finally {
            isScanning = false
        }
    }

    fun startScan(automaticRetry: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { startScan(automaticRetry) }
            return
        }
        if (closed || (automaticRetry && !reconnectEnabled)) return
        if (!automaticRetry) {
            reconnectEnabled = true
            reconnectAttempt = 0
            preferSystemReconnect = true
        }
        // A new scan must not leave an old GATT session or fragmented BLE
        // messages alive when ESP32 is already powered on.
        disconnect(userRequested = false)
        onConnectionStateChange?.invoke("Ricerca in corso...")
        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            DiagnosticLog.event("BLE_RECONNECT", "phase=scanner_unavailable")
            onConnectionStateChange?.invoke("Non connesso")
            if (reconnectEnabled) scheduleReconnect()
            return
        }

        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(serviceUuid))
            .build()

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            isScanning = true
            scanner.startScan(listOf(filter), settings, scanCallback)
            if (automaticRetry) {
                mainHandler.postDelayed(scanWindowTimeout,
                    BleReconnectPolicy.SCAN_WINDOW_MS)
            }
        } catch (e: Exception) {
            isScanning = false
            Log.e("MotoBLEManager", "Failed to start BLE scan: ${e.message}")
            onConnectionStateChange?.invoke("Non connesso")
            if (!automaticRetry) onConnectionError?.invoke("Impossibile avviare la scansione BLE")
            scheduleReconnect()
        }
    }

    private fun startHeartbeat() {
        mainHandler.removeCallbacks(heartbeatTick)
        mainHandler.postDelayed(heartbeatTick, 1000L)
    }

    private fun stopHeartbeat() {
        mainHandler.removeCallbacks(heartbeatTick)
    }

    fun disconnect(userRequested: Boolean = true) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { disconnect(userRequested) }
            return
        }
        if (userRequested) {
            reconnectEnabled = false
            if (gracefulClosing) return
            if (bluetoothGatt != null && handshakeState == HandshakeState.COMPLETED &&
                codecPtr != 0L && currentSessionId != 0L) {
                gracefulClosing = true
                cancelReconnect()
                stopHeartbeat()
                synchronized(writeQueue) {
                    mainHandler.removeCallbacks(shadowTick)
                    shadow.disconnect()
                    val frames = bleCodec.nativeEncodePhoneClosing(codecPtr,currentSessionId)
                    // Preserve the active fragmented message; discard unsent obsolete data.
                    writeQueue.removeAll { sequenceOf(it) != activeMessageSequence }
                    for (frame in frames) writeQueue.addLast(frame)
                    if (!writeInProgress) {
                        writeInProgress = true
                        mainHandler.post { processNextWrite() }
                    }
                }
                DiagnosticLog.event("BLE_POWER_POLICY", "phase=voluntary_closing")
                // Bound shutdown even if the GATT callback is lost. Give the ESP RX
                // worker time to process the Closing message before link teardown.
                val closingGatt = bluetoothGatt
                mainHandler.postDelayed({
                    if (bluetoothGatt === closingGatt && gracefulClosing) finishDisconnect()
                }, 1_500L)
                return
            }
        }
        finishDisconnect()
    }

    private fun finishDisconnect() {
        gracefulClosing = false
        cancelReconnect()
        stopHeartbeat()
        stopScan()
        mainHandler.removeCallbacksAndMessages(null)
        // A second recovery/Connect action must not cancel the previous
        // GATT's close fallback without actually closing that session.
        pendingDisconnectGatt?.let {
            try { it.close() } catch (_: Exception) {}
            pendingDisconnectGatt = null
        }
        val gatt = bluetoothGatt
        bluetoothGatt = null
        writeCharacteristic = null
        readCharacteristic = null
        connectedDevice = null
        currentSessionId = 0L
        firstDeviceReady = null
        waypointCommands.begin()
        deviceCapabilities = 0L
        handshakeState = HandshakeState.IDLE
        cccdWritePending = false
        cccdRetryCount = 0
        synchronized(operationQueue) {
            operationQueue.clear()
            operationInProgress = false
        }
        synchronized(writeQueue) {
            clearShadowLocked()
            writeQueue.clear()
            activeWriteFrame = null
            activeMessageSequence = null
            writeInProgress = false
        }
        if (codecPtr != 0L) {
            bleCodec.nativeResetInboundState(codecPtr)
            bleCodec.nativeSetMaximumFrameSize(codecPtr, 20)
        }
        gatt?.let {
            pendingDisconnectGatt = it
            try { it.disconnect() } catch (_: Exception) {}
            mainHandler.postDelayed(gattCloseFallbackRunnable, 1000L)
        }
        onConnectionStateChange?.invoke("Non connesso")
        synchronized(writeQueue) {
            if (closed && codecPtr != 0L) {
                bleCodec.nativeDestroy(codecPtr)
                codecPtr = 0L
            }
        }
    }

    fun close() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { close() }
            return
        }
        closed = true
        disconnect()
        onConnectionStateChange = null
        onConnectionError = null
        onDeviceCommandReceived = null
        onDiagnosticBatchReceived = null
    }
}

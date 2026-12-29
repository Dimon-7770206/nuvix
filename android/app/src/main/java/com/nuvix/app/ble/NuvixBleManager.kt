package com.nuvix.app.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class ConnectionState {
    DISCONNECTED,
    SCANNING,
    CONNECTING,
    CONNECTED
}

data class BleStatus(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val negotiatedMtu: Int = NuvixProtocol.DEFAULT_MTU,
    val isSending: Boolean = false,
    val sendProgress: Float = 0f,
    val sentBytes: Int = 0,
    val totalBytes: Int = 0,
    val lastAck: String? = null,
    val lastError: String? = null,
    val autoReconnectEnabled: Boolean = true
)

class NuvixBleManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _status = MutableStateFlow(BleStatus())
    val status: StateFlow<BleStatus> = _status.asStateFlow()

    private val writeMutex = Mutex()

    @Volatile
    private var bluetoothGatt: BluetoothGatt? = null

    @Volatile
    private var rxCharacteristic: BluetoothGattCharacteristic? = null

    @Volatile
    private var txCharacteristic: BluetoothGattCharacteristic? = null

    @Volatile
    private var lastDeviceAddress: String? = null

    @Volatile
    private var userRequestedDisconnect = false

    @Volatile
    private var servicesDiscoveryStarted = false

    private var currentScanCallback: ScanCallback? = null
    private var scanTimeoutJob: Job? = null
    private var reconnectJob: Job? = null
    private var mtuFallbackJob: Job? = null
    private var reconnectAttempt = 0

    @Volatile
    private var pendingWriteDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var pendingDescriptorDeferred: CompletableDeferred<Boolean>? = null

    fun isBluetoothAvailable(): Boolean = bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = try {
        bluetoothAdapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    fun setAutoReconnect(enabled: Boolean) {
        _status.value = _status.value.copy(autoReconnectEnabled = enabled)
        if (!enabled) {
            reconnectJob?.cancel()
            reconnectJob = null
        }
    }

    fun clearError() {
        _status.value = _status.value.copy(lastError = null)
    }

    @SuppressLint("MissingPermission")
    fun startScanAndConnect() {
        if (!isBluetoothAvailable()) {
            updateError("This device does not support Bluetooth LE.")
            return
        }
        if (!isBluetoothEnabled()) {
            updateError("Bluetooth is turned off. Enable it and try again.")
            return
        }

        val state = _status.value.connectionState
        if (state == ConnectionState.SCANNING || state == ConnectionState.CONNECTING) {
            return
        }

        userRequestedDisconnect = false
        reconnectJob?.cancel()
        reconnectJob = null
        stopScanInternal()

        val scanner = try {
            bluetoothAdapter?.bluetoothLeScanner
        } catch (_: SecurityException) {
            updateError("Missing Bluetooth scan permission.")
            return
        }

        if (scanner == null) {
            updateError("Could not start BLE scanner. Check Bluetooth.")
            return
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = try {
                    device.name ?: result.scanRecord?.deviceName
                } catch (_: SecurityException) {
                    null
                }
                val hasNusService = result.scanRecord?.serviceUuids?.any {
                    it.uuid == NuvixProtocol.SERVICE_UUID
                } == true

                val isTarget = name.equals(NuvixProtocol.DEVICE_NAME, ignoreCase = true) ||
                    hasNusService ||
                    (lastDeviceAddress != null && device.address == lastDeviceAddress)

                if (isTarget) {
                    stopScanInternal()
                    connectToDevice(device, name ?: NuvixProtocol.DEVICE_NAME)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                stopScanInternal()
                _status.value = _status.value.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    lastError = "BLE scan failed (code $errorCode)."
                )
            }
        }

        currentScanCallback = callback
        _status.value = _status.value.copy(
            connectionState = ConnectionState.SCANNING,
            lastError = null
        )

        try {
            // No strict hardware filter so devices advertising UUID/name in scan response are caught reliably
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, callback)
        } catch (_: SecurityException) {
            currentScanCallback = null
            _status.value = _status.value.copy(
                connectionState = ConnectionState.DISCONNECTED,
                lastError = "Missing Bluetooth permissions to scan for NUVIX."
            )
            return
        } catch (e: Exception) {
            currentScanCallback = null
            _status.value = _status.value.copy(
                connectionState = ConnectionState.DISCONNECTED,
                lastError = "Failed to start scan: ${e.message ?: "unknown error"}."
            )
            return
        }

        scanTimeoutJob?.cancel()
        scanTimeoutJob = scope.launch {
            delay(15_000L)
            if (_status.value.connectionState == ConnectionState.SCANNING) {
                stopScanInternal()
                _status.value = _status.value.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    lastError = "NUVIX device not found. Make sure the board is powered on."
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        userRequestedDisconnect = true
        reconnectJob?.cancel()
        reconnectJob = null
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        stopScanInternal()
        cancelPendingOperations()

        val gatt = bluetoothGatt
        bluetoothGatt = null
        rxCharacteristic = null
        txCharacteristic = null

        if (gatt != null) {
            try {
                gatt.disconnect()
            } catch (_: Exception) {
            }
            try {
                gatt.close()
            } catch (_: Exception) {
            }
        }

        _status.value = _status.value.copy(
            connectionState = ConnectionState.DISCONNECTED,
            negotiatedMtu = NuvixProtocol.DEFAULT_MTU,
            isSending = false,
            sendProgress = 0f,
            sentBytes = 0,
            totalBytes = 0
        )
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice(device: BluetoothDevice, displayName: String) {
        servicesDiscoveryStarted = false
        lastDeviceAddress = device.address
        mtuFallbackJob?.cancel()

        // Close any leftover GATT instance
        bluetoothGatt?.let { old ->
            try {
                old.close()
            } catch (_: Exception) {
            }
        }
        bluetoothGatt = null
        rxCharacteristic = null
        txCharacteristic = null

        _status.value = _status.value.copy(
            connectionState = ConnectionState.CONNECTING,
            deviceName = displayName,
            deviceAddress = device.address,
            lastError = null
        )

        mainHandler.post {
            try {
                bluetoothGatt = device.connectGatt(
                    context,
                    false,
                    gattCallback,
                    BluetoothDevice.TRANSPORT_LE
                )
            } catch (_: SecurityException) {
                _status.value = _status.value.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    lastError = "Missing BLUETOOTH_CONNECT permission."
                )
            } catch (e: Exception) {
                _status.value = _status.value.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    lastError = "Connection failed: ${e.message ?: "unknown error"}."
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopScanInternal() {
        scanTimeoutJob?.cancel()
        scanTimeoutJob = null
        val callback = currentScanCallback ?: return
        currentScanCallback = null
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback)
        } catch (_: Exception) {
        }
    }

    private fun cancelPendingOperations() {
        pendingWriteDeferred?.complete(false)
        pendingWriteDeferred = null
        pendingDescriptorDeferred?.complete(false)
        pendingDescriptorDeferred = null
    }

    @SuppressLint("MissingPermission")
    private fun startServiceDiscoveryOnce(gatt: BluetoothGatt) {
        if (servicesDiscoveryStarted) return
        servicesDiscoveryStarted = true
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        try {
            val started = gatt.discoverServices()
            if (!started) {
                _status.value = _status.value.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    lastError = "Could not start GATT service discovery."
                )
            }
        } catch (_: SecurityException) {
            _status.value = _status.value.copy(
                connectionState = ConnectionState.DISCONNECTED,
                lastError = "Lost BLUETOOTH_CONNECT permission."
            )
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_DISCONNECTED) {
                handleDisconnect(gatt, "Connection lost (GATT code $status).")
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    reconnectAttempt = 0
                    servicesDiscoveryStarted = false
                    _status.value = _status.value.copy(
                        connectionState = ConnectionState.CONNECTING,
                        negotiatedMtu = NuvixProtocol.DEFAULT_MTU,
                        lastError = null
                    )

                    // Request maximum MTU (517) before discovering services
                    val mtuRequested = try {
                        gatt.requestMtu(NuvixProtocol.TARGET_MTU)
                    } catch (_: Exception) {
                        false
                    }

                    if (!mtuRequested) {
                        startServiceDiscoveryOnce(gatt)
                    } else {
                        // Fallback in case the phone never invokes onMtuChanged
                        mtuFallbackJob?.cancel()
                        mtuFallbackJob = scope.launch {
                            delay(1_800L)
                            startServiceDiscoveryOnce(gatt)
                        }
                    }
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    handleDisconnect(gatt, null)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && mtu >= NuvixProtocol.DEFAULT_MTU) {
                _status.value = _status.value.copy(negotiatedMtu = mtu)
            }
            startServiceDiscoveryOnce(gatt)
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                updateError("Failed to read BLE services (code $status).")
                disconnect()
                return
            }

            val service = gatt.getService(NuvixProtocol.SERVICE_UUID)
            val rx = service?.getCharacteristic(NuvixProtocol.CHAR_RX_UUID)
            val tx = service?.getCharacteristic(NuvixProtocol.CHAR_TX_UUID)

            if (service == null || rx == null) {
                updateError("Nordic UART service (NUVIX) not found on device.")
                disconnect()
                return
            }

            rxCharacteristic = rx
            txCharacteristic = tx

            _status.value = _status.value.copy(
                connectionState = ConnectionState.CONNECTED,
                lastError = null
            )

            // Subscribe to TX notifications (optional ACK from board)
            if (tx != null) {
                scope.launch {
                    enableTxNotifications(gatt, tx)
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (characteristic.uuid == NuvixProtocol.CHAR_RX_UUID) {
                pendingWriteDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            pendingDescriptorDeferred?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleTxNotification(characteristic, value)
        }

        @Deprecated("Deprecated on API 33+")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val value = characteristic.value ?: return
                handleTxNotification(characteristic, value)
            }
        }
    }

    private fun handleTxNotification(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (characteristic.uuid == NuvixProtocol.CHAR_TX_UUID) {
            val ack = String(value, Charsets.UTF_8).trim()
            if (ack.isNotEmpty()) {
                _status.value = _status.value.copy(lastAck = ack)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun enableTxNotifications(
        gatt: BluetoothGatt,
        tx: BluetoothGattCharacteristic
    ) {
        try {
            gatt.setCharacteristicNotification(tx, true)
            val cccd = tx.getDescriptor(NuvixProtocol.CCCD_UUID) ?: return
            val deferred = CompletableDeferred<Boolean>()
            pendingDescriptorDeferred = deferred

            val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }

            if (ok) {
                withTimeoutOrNull(3_000L) { deferred.await() }
            }
        } catch (_: Exception) {
            // ACK notifications are optional, so subscription failure does not block text writes
        } finally {
            pendingDescriptorDeferred = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleDisconnect(gatt: BluetoothGatt, errorMessage: String?) {
        mtuFallbackJob?.cancel()
        mtuFallbackJob = null
        cancelPendingOperations()

        try {
            gatt.close()
        } catch (_: Exception) {
        }
        if (bluetoothGatt == gatt) {
            bluetoothGatt = null
        }
        rxCharacteristic = null
        txCharacteristic = null

        _status.value = _status.value.copy(
            connectionState = ConnectionState.DISCONNECTED,
            negotiatedMtu = NuvixProtocol.DEFAULT_MTU,
            isSending = false,
            sendProgress = 0f,
            lastError = errorMessage
        )

        if (!userRequestedDisconnect && _status.value.autoReconnectEnabled && isBluetoothEnabled()) {
            scheduleAutoReconnect()
        }
    }

    @SuppressLint("MissingPermission")
    private fun scheduleAutoReconnect() {
        val address = lastDeviceAddress ?: return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val delayMs = when (reconnectAttempt) {
                0 -> 1_500L
                1 -> 3_000L
                2 -> 5_000L
                else -> 8_000L
            }
            reconnectAttempt++
            delay(delayMs)

            if (userRequestedDisconnect || !_status.value.autoReconnectEnabled) return@launch
            if (_status.value.connectionState != ConnectionState.DISCONNECTED) return@launch
            if (!isBluetoothEnabled()) return@launch

            try {
                val device = bluetoothAdapter?.getRemoteDevice(address)
                if (device != null) {
                    connectToDevice(device, _status.value.deviceName ?: NuvixProtocol.DEVICE_NAME)
                }
            } catch (_: Exception) {
                startScanAndConnect()
            }
        }
    }

    /**
     * Sends text of any length (up to MAX_TEXT_BYTES) sequentially as framed UTF-8 packets.
     */
    suspend fun sendText(text: String): Result<Int> = writeMutex.withLock {
        val gatt = bluetoothGatt
        val rx = rxCharacteristic
        if (gatt == null || rx == null || _status.value.connectionState != ConnectionState.CONNECTED) {
            return@withLock Result.failure(IllegalStateException("Not connected to NUVIX."))
        }

        val byteCount = text.toByteArray(Charsets.UTF_8).size
        if (byteCount > NuvixProtocol.MAX_TEXT_BYTES) {
            return@withLock Result.failure(
                IllegalArgumentException(
                    "Text is too large ($byteCount bytes). Maximum is ${NuvixProtocol.MAX_TEXT_BYTES} bytes."
                )
            )
        }

        val (packets, totalBytes) = NuvixProtocol.buildFramedPackets(text, _status.value.negotiatedMtu)
        _status.value = _status.value.copy(
            isSending = true,
            sendProgress = 0f,
            sentBytes = 0,
            totalBytes = totalBytes,
            lastError = null
        )

        var sentSoFar = 0
        try {
            for (packet in packets) {
                val written = writePacketSuspending(gatt, rx, packet)
                if (!written) {
                    val msg = "Packet transmission failed. Check connection to NUVIX."
                    _status.value = _status.value.copy(
                        isSending = false,
                        lastError = msg
                    )
                    return@withLock Result.failure(IllegalStateException(msg))
                }

                if (packet.isNotEmpty() &&
                    (packet[0] == NuvixProtocol.OP_START || packet[0] == NuvixProtocol.OP_CHUNK)
                ) {
                    sentSoFar += (packet.size - 1)
                }

                val progress = if (totalBytes > 0) {
                    (sentSoFar.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }

                _status.value = _status.value.copy(
                    sendProgress = progress,
                    sentBytes = sentSoFar
                )
            }

            _status.value = _status.value.copy(
                isSending = false,
                sendProgress = 1f,
                sentBytes = totalBytes
            )
            Result.success(totalBytes)
        } catch (e: Exception) {
            val msg = "Send error: ${e.message ?: "unknown error"}."
            _status.value = _status.value.copy(isSending = false, lastError = msg)
            Result.failure(e)
        }
    }

    /**
     * Sends the command to clear the OLED screen.
     */
    suspend fun clearScreen(): Result<Unit> = writeMutex.withLock {
        val gatt = bluetoothGatt
        val rx = rxCharacteristic
        if (gatt == null || rx == null || _status.value.connectionState != ConnectionState.CONNECTED) {
            return@withLock Result.failure(IllegalStateException("Not connected to NUVIX."))
        }

        _status.value = _status.value.copy(isSending = true, lastError = null)
        return@withLock try {
            val ok = writePacketSuspending(gatt, rx, byteArrayOf(NuvixProtocol.OP_CLEAR))
            _status.value = _status.value.copy(isSending = false)
            if (ok) {
                Result.success(Unit)
            } else {
                val msg = "Failed to send clear command."
                _status.value = _status.value.copy(lastError = msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                isSending = false,
                lastError = "Clear error: ${e.message ?: "unknown error"}."
            )
            Result.failure(e)
        }
    }

    /**
     * Sends the command to display animated robot eyes on the OLED screen.
     */
    suspend fun sendRobotEyes(mode: EyeMode): Result<Unit> = writeMutex.withLock {
        val gatt = bluetoothGatt
        val rx = rxCharacteristic
        if (gatt == null || rx == null || _status.value.connectionState != ConnectionState.CONNECTED) {
            return@withLock Result.failure(IllegalStateException("Not connected to NUVIX."))
        }

        _status.value = _status.value.copy(isSending = true, lastError = null)
        return@withLock try {
            val ok = writePacketSuspending(
                gatt,
                rx,
                byteArrayOf(NuvixProtocol.OP_EYES, mode.code)
            )
            _status.value = _status.value.copy(isSending = false)
            if (ok) {
                Result.success(Unit)
            } else {
                val msg = "Failed to send robot eyes command."
                _status.value = _status.value.copy(lastError = msg)
                Result.failure(IllegalStateException(msg))
            }
        } catch (e: Exception) {
            _status.value = _status.value.copy(
                isSending = false,
                lastError = "Robot eyes error: ${e.message ?: "unknown error"}."
            )
            Result.failure(e)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun writePacketSuspending(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingWriteDeferred = deferred

        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(
                    characteristic,
                    payload,
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                ) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                characteristic.value = payload
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }

        if (!started) {
            pendingWriteDeferred = null
            return false
        }

        return try {
            withTimeoutOrNull(5_000L) { deferred.await() } ?: false
        } finally {
            if (pendingWriteDeferred === deferred) {
                pendingWriteDeferred = null
            }
        }
    }

    private fun updateError(message: String) {
        _status.value = _status.value.copy(lastError = message)
    }

    fun release() {
        disconnect()
        scope.cancel()
    }
}

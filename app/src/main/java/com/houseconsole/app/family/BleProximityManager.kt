package com.houseconsole.app.family

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.content.ContextCompat
import com.houseconsole.core.ha.CoreBleProximity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground-only on-demand BLE "Hotter / Colder" Proximity Radar controller (#17).
 * Scans only while the Find Nearby dialog is actively open; stops and releases GATT/audio
 * resources immediately on close or cancellation. Never scans in the background.
 */
class BleProximityManager(context: Context) {

    data class DiscoveredDevice(
        val address: String,
        val name: String,
        val rawRssi: Int,
        val lastSeenMs: Long,
        val connectable: Boolean,
    )

    data class UiState(
        val scanning: Boolean = false,
        val permissionGranted: Boolean = false,
        val bluetoothEnabled: Boolean = false,
        val devices: List<DiscoveredDevice> = emptyList(),
        val selectedAddress: String? = null,
        val reading: CoreBleProximity.ReadingState = CoreBleProximity.ReadingState(),
        val connectedGattActive: Boolean = false,
        val audioEnabled: Boolean = true,
        val errorMessage: String? = null,
    )

    private val appContext = context.applicationContext
    private val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val byAddressLock = Any()
    private val gattLock = Any()
    private val byAddress = LinkedHashMap<String, DiscoveredDevice>()
    private var scanner: BluetoothLeScanner? = null
    private var activeGatt: BluetoothGatt? = null
    private var filterHint: String = ""
    private var loopJob: Job? = null
    private var gattPollJob: Job? = null
    private var toneGenerator: ToneGenerator? = null
    private var lastToneAtMs: Long = 0L

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun hasScanPermission(): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(appContext, it) == PackageManager.PERMISSION_GRANTED
        }

    fun hasConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            hasScanPermission()
        }

    fun refreshCapabilities() {
        val adapter = btManager?.adapter
        _state.value = _state.value.copy(
            permissionGranted = hasScanPermission(),
            bluetoothEnabled = adapter?.isEnabled == true,
        )
    }

    fun setAudioEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(audioEnabled = enabled)
    }

    fun clearSelection() {
        disconnectGatt()
        _state.value = _state.value.copy(
            selectedAddress = null,
            reading = CoreBleProximity.ReadingState(),
            connectedGattActive = false,
        )
    }

    @SuppressLint("MissingPermission")
    fun startScan(initialHint: String = "") {
        filterHint = initialHint.trim()
        val adapter = btManager?.adapter
        if (adapter == null) {
            _state.value = _state.value.copy(errorMessage = "Bluetooth LE hardware is unavailable on this device.")
            return
        }
        if (!hasScanPermission()) {
            _state.value = _state.value.copy(permissionGranted = false, errorMessage = "Bluetooth permission is needed only while this radar is open.")
            return
        }
        if (!adapter.isEnabled) {
            _state.value = _state.value.copy(bluetoothEnabled = false, errorMessage = "Turn on Bluetooth to measure nearby signal strength.")
            return
        }
        val leScanner = adapter.bluetoothLeScanner
        if (leScanner == null) {
            _state.value = _state.value.copy(errorMessage = "Bluetooth LE scanner unavailable.")
            return
        }
        scanner = leScanner
        runCatching { leScanner.stopScan(scanCallback) }
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .build()
        runCatching {
            leScanner.startScan(null, settings, scanCallback)
            _state.value = _state.value.copy(
                scanning = true,
                permissionGranted = true,
                bluetoothEnabled = true,
                errorMessage = null,
            )
            ensureFeedbackLoop()
        }.onFailure { err ->
            _state.value = _state.value.copy(
                scanning = false,
                errorMessage = err.message ?: "Could not start Bluetooth scan.",
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun selectDevice(address: String) {
        val dev = synchronized(byAddressLock) { byAddress[address] } ?: return
        val nowMs = System.currentTimeMillis()
        _state.value = _state.value.copy(
            selectedAddress = address,
            reading = CoreBleProximity.ingestRssi(CoreBleProximity.ReadingState(), dev.rawRssi, nowMs),
        )
        disconnectGatt()
        if (!dev.connectable || !hasConnectPermission()) return
        val remote = runCatching { btManager?.adapter?.getRemoteDevice(address) }.getOrNull() ?: return
        val gatt = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                remote.connectGatt(appContext, false, gattCallback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
            } else {
                remote.connectGatt(appContext, false, gattCallback)
            }
        }.getOrNull()
        synchronized(gattLock) { activeGatt = gatt }
    }

    @SuppressLint("MissingPermission")
    fun stopAll() {
        loopJob?.cancel()
        loopJob = null
        gattPollJob?.cancel()
        gattPollJob = null
        if (hasScanPermission()) {
            runCatching { scanner?.stopScan(scanCallback) }
        }
        scanner = null
        disconnectGatt()
        runCatching { toneGenerator?.release() }
        toneGenerator = null
        _state.value = _state.value.copy(scanning = false, connectedGattActive = false)
    }

    fun release() {
        stopAll()
        scope.cancel()
    }

    @SuppressLint("MissingPermission")
    private fun disconnectGatt() {
        gattPollJob?.cancel()
        gattPollJob = null
        val gatt = synchronized(gattLock) {
            activeGatt.also { activeGatt = null }
        }
        if (hasConnectPermission()) {
            runCatching {
                gatt?.disconnect()
                gatt?.close()
            }
        }
        _state.value = _state.value.copy(connectedGattActive = false)
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val dev = result.device ?: return
            val addr = dev.address ?: return
            val rawName = result.scanRecord?.deviceName
                ?: (if (hasConnectPermission()) runCatching { dev.name }.getOrNull() else null)
                ?: "Bluetooth Device"
            val rssi = result.rssi
            if (rssi >= 0 || rssi < -120) return
            val nowMs = System.currentTimeMillis()
            val connectable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) result.isConnectable else true

            var finalName = rawName
            val sorted = synchronized(byAddressLock) {
                val existing = byAddress[addr]
                finalName = if (rawName == "Bluetooth Device" && existing != null && existing.name != "Bluetooth Device") {
                    existing.name
                } else {
                    rawName
                }
                byAddress[addr] = DiscoveredDevice(
                    address = addr,
                    name = finalName,
                    rawRssi = rssi,
                    lastSeenMs = nowMs,
                    connectable = connectable,
                )
                val staleCutoff = nowMs - 90_000L
                byAddress.entries.removeIf { it.value.lastSeenMs < staleCutoff }
                if (byAddress.size > 80) {
                    val oldestKey = byAddress.entries.minByOrNull { it.value.lastSeenMs }?.key
                    if (oldestKey != null) byAddress.remove(oldestKey)
                }
                byAddress.values
                    .sortedByDescending { it.rawRssi }
                    .take(40)
            }

            var cur = _state.value
            var sel = cur.selectedAddress
            if (sel == null && filterHint.isNotBlank() && finalName.contains(filterHint, ignoreCase = true)) {
                sel = addr
            }
            val nextReading = if (sel == addr && !cur.connectedGattActive) {
                CoreBleProximity.ingestRssi(cur.reading, rssi, nowMs)
            } else {
                cur.reading
            }
            _state.value = cur.copy(
                devices = sorted,
                selectedAddress = sel,
                reading = nextReading,
            )
        }

        override fun onScanFailed(errorCode: Int) {
            _state.value = _state.value.copy(
                scanning = false,
                errorMessage = "BLE scan failed (code $errorCode).",
            )
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            scope.launch {
                if (newState == BluetoothProfile.STATE_CONNECTED && activeGatt == gatt) {
                    _state.value = _state.value.copy(connectedGattActive = true)
                    gattPollJob?.cancel()
                    gattPollJob = scope.launch {
                        while (isActive && activeGatt == gatt && hasConnectPermission()) {
                            runCatching { gatt.readRemoteRssi() }
                            delay(380L)
                        }
                    }
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED && activeGatt == gatt) {
                    disconnectGatt()
                }
            }
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS || rssi >= 0 || rssi < -120) return
            val nowMs = System.currentTimeMillis()
            scope.launch {
                val cur = _state.value
                if (activeGatt == gatt) {
                    _state.value = cur.copy(
                        reading = CoreBleProximity.ingestRssi(cur.reading, rssi, nowMs, fromConnectedGatt = true),
                    )
                }
            }
        }
    }

    private fun ensureFeedbackLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                val cur = _state.value
                val nowMs = System.currentTimeMillis()
                if (cur.selectedAddress != null) {
                    val fresh = CoreBleProximity.evaluateFreshness(cur.reading, nowMs)
                    if (fresh != cur.reading) {
                        _state.value = cur.copy(reading = fresh)
                    }
                    val beepMs = CoreBleProximity.beepIntervalMs(fresh.zone, fresh.smoothedRssi)
                    if (cur.audioEnabled && beepMs != null && nowMs - lastToneAtMs >= beepMs) {
                        lastToneAtMs = nowMs
                        playFeedbackPulse(fresh.zone)
                    }
                }
                delay(120L)
            }
        }
    }

    private fun playFeedbackPulse(zone: CoreBleProximity.WarmthZone) {
        runCatching {
            val tg = toneGenerator ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55).also { toneGenerator = it }
            val tone = if (zone == CoreBleProximity.WarmthZone.RIGHT_HERE) {
                ToneGenerator.TONE_PROP_ACK
            } else {
                ToneGenerator.TONE_PROP_BEEP
            }
            tg.startTone(tone, 65)
        }
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator()) {
                val ms = if (zone == CoreBleProximity.WarmthZone.RIGHT_HERE) 60L else 30L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(ms)
                }
            }
        }
    }
}

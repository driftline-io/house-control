package com.houseconsole.app.positioning

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A single visible Wi-Fi access point radio reading. */
data class ApReading(
    val bssid: String,
    val ssid: String,
    val rssi: Int,
    val frequencyMhz: Int,
) {
    /** 5 GHz and 6 GHz radios attenuate more sharply through walls than 2.4 GHz. */
    val isHighBand: Boolean get() = frequencyMhz >= 4900
    val bandLabel: String get() = when {
        frequencyMhz >= 5925 -> "6 GHz"
        frequencyMhz >= 4900 -> "5 GHz"
        else -> "2.4 GHz"
    }
}

/** Averaged RSSI readings across a burst of scans to smooth out multipath fluctuations. */
data class AveragedScan(
    val readings: Map<String, ApReading>,
    val sampleCount: Int,
    val timestampMs: Long = System.currentTimeMillis(),
)

/**
 * Wraps Android's [WifiManager] (using API 30+ ScanResultsCallback with BroadcastReceiver fallback)
 * to perform burst-averaged Wi-Fi RSSI scans triggered by app start, screen wake, device movement
 * (significant motion / accelerometer pickup-and-set-down), periodic fallback, or manual request.
 */
class WifiFingerprintScanner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val fallbackIntervalMs: Long = 60_000L,
) {
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val sensors = context.applicationContext.getSystemService(SensorManager::class.java)
    private val power = context.applicationContext.getSystemService(PowerManager::class.java)

    private val scanMutex = Mutex()
    @Volatile private var pendingScan: CompletableDeferred<Unit>? = null
    @Volatile private var running = false
    @Volatile var ssidFilter: Set<String> = emptySet()
    @Volatile var bssidPrefixes: Set<String> = emptySet()

    private val _scans = MutableSharedFlow<AveragedScan>(replay = 1, extraBufferCapacity = 4)
    val scans: SharedFlow<AveragedScan> = _scans.asSharedFlow()

    private var scanCallback: WifiManager.ScanResultsCallback? = null
    private var legacyScanReceiver: BroadcastReceiver? = null
    private var screenReceiver: BroadcastReceiver? = null
    private var fallbackJob: Job? = null
    private var burstJob: Job? = null
    private var sigMotionListener: TriggerEventListener? = null
    private var accelListener: SensorEventListener? = null
    private var movedAtMs = 0L
    private var awaitingSettle = false

    fun hasPermissions(): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val nearby = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        } else true
        return fine && nearby
    }

    /** Current connected Wi-Fi SSID (stripped of quotes), if available, for one-tap filtering in Settings. */
    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    fun currentConnectedSsid(): String? {
        if (!hasPermissions()) return null
        val raw = runCatching { wifi?.connectionInfo?.ssid }.getOrNull() ?: return null
        val clean = raw.trim().removeSurrounding("\"")
        return clean.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }

    fun start() {
        if (running) return
        running = true
        registerWifiCallback()
        registerScreenWake()
        registerMotionSensors()
        fallbackJob = scope.launch {
            while (isActive && running) {
                delay(fallbackIntervalMs)
                if (power?.isInteractive != false && hasPermissions()) {
                    triggerBurstScan(reason = "periodic")
                }
            }
        }
        if (hasPermissions()) triggerBurstScan(reason = "start")
    }

    fun stop() {
        if (!running) return
        running = false
        fallbackJob?.cancel(); fallbackJob = null
        burstJob?.cancel(); burstJob = null
        unregisterWifiCallback()
        unregisterScreenWake()
        unregisterMotionSensors()
    }

    /** Kicks off an asynchronous burst scan (3 scans spaced ~1.6 s apart) and emits the averaged result on [scans]. */
    fun triggerBurstScan(scansCount: Int = 3, spacingMs: Long = 1600L, reason: String = "manual") {
        if (!hasPermissions()) return
        burstJob?.cancel()
        burstJob = scope.launch {
            val avg = runCatching { burstScan(scansCount, spacingMs) }.getOrNull() ?: return@launch
            if (avg.readings.isNotEmpty()) {
                Log.d(TAG, "burst($reason): ${avg.readings.size} APs across ${avg.sampleCount} scans")
                _scans.emit(avg)
            }
        }
    }

    /**
     * Runs [scans] sequential Wi-Fi scans spaced by [spacingMs] and averages RSSI per BSSID.
     * Safe to call directly for manual scans or calibration.
     */
    suspend fun burstScan(
        scans: Int = 3,
        spacingMs: Long = 1600L,
        onStep: ((step: Int, total: Int, latest: Map<String, ApReading>) -> Unit)? = null,
    ): AveragedScan = scanMutex.withLock {
        val buckets = LinkedHashMap<String, MutableList<ApReading>>()
        var collected = 0
        for (i in 0 until scans.coerceAtLeast(1)) {
            val reading = singleScanOnce()
            if (reading.isNotEmpty()) {
                collected++
                reading.forEach { (bssid, ap) -> buckets.getOrPut(bssid) { mutableListOf() }.add(ap) }
            }
            onStep?.invoke(i + 1, scans, reading)
            if (i < scans - 1) delay(spacingMs)
        }
        val averaged = buckets.mapValues { (_, list) ->
            val first = list.first()
            val meanRssi = list.map { it.rssi }.average().roundToInt()
            first.copy(rssi = meanRssi)
        }
        AveragedScan(averaged, collected.coerceAtLeast(1), System.currentTimeMillis())
    }

    /**
     * Collects multiple raw scans over [durationMs] (default 10 s) for room calibration,
     * reporting live progress (0f..1f) and the latest visible APs sorted strongest-first.
     */
    suspend fun captureCalibration(
        durationMs: Long = 10_000L,
        intervalMs: Long = 1600L,
        onProgress: (progress: Float, scansCaptured: Int, latest: List<ApReading>) -> Unit,
    ): List<Map<String, ApReading>> = scanMutex.withLock {
        val samples = mutableListOf<Map<String, ApReading>>()
        val started = System.currentTimeMillis()
        while (true) {
            val reading = singleScanOnce()
            if (reading.isNotEmpty()) samples += reading
            val elapsed = System.currentTimeMillis() - started
            val pct = (elapsed.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            onProgress(pct, samples.size, reading.values.sortedByDescending { it.rssi })
            if (elapsed >= durationMs) break
            val remain = durationMs - elapsed
            delay(minOf(intervalMs, remain).coerceAtLeast(250L))
        }
        onProgress(1f, samples.size, samples.lastOrNull()?.values?.sortedByDescending { it.rssi }.orEmpty())
        samples
    }

    @Suppress("DEPRECATION")
    @SuppressLint("MissingPermission")
    private suspend fun singleScanOnce(): Map<String, ApReading> {
        if (!hasPermissions() || wifi == null) return emptyMap()
        val deferred = CompletableDeferred<Unit>()
        pendingScan = deferred
        val triggered = runCatching { wifi.startScan() }.getOrDefault(false)
        if (triggered) {
            withTimeoutOrNull(2500L) { deferred.await() }
        } else {
            delay(350L)
        }
        if (pendingScan === deferred) pendingScan = null
        val raw = runCatching { wifi.scanResults.orEmpty() }.getOrDefault(emptyList())
        return filterScanResults(raw, ssidFilter, bssidPrefixes)
    }

    private fun registerWifiCallback() {
        val wm = wifi ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val cb = object : WifiManager.ScanResultsCallback() {
                override fun onScanResultsAvailable() {
                    pendingScan?.complete(Unit)
                }
            }
            scanCallback = cb
            runCatching { wm.registerScanResultsCallback(context.mainExecutor, cb) }
        } else {
            val rx = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    pendingScan?.complete(Unit)
                }
            }
            legacyScanReceiver = rx
            ContextCompat.registerReceiver(context, rx, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    private fun unregisterWifiCallback() {
        val wm = wifi ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scanCallback?.let { runCatching { wm.unregisterScanResultsCallback(it) } }
            scanCallback = null
        } else {
            legacyScanReceiver?.let { runCatching { context.unregisterReceiver(it) } }
            legacyScanReceiver = null
        }
    }

    private fun registerScreenWake() {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.action == Intent.ACTION_SCREEN_ON) triggerBurstScan(reason = "screen_on")
            }
        }
        screenReceiver = rx
        ContextCompat.registerReceiver(context, rx, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun unregisterScreenWake() {
        screenReceiver?.let { runCatching { context.unregisterReceiver(it) } }
        screenReceiver = null
    }

    private fun registerMotionSensors() {
        val sm = sensors ?: return
        val sig = sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
        if (sig != null) {
            val listener = object : TriggerEventListener() {
                override fun onTrigger(event: TriggerEvent?) {
                    if (!running) return
                    val self = this
                    scope.launch {
                        delay(2000L) // allow tablet to settle in the new room
                        if (running) triggerBurstScan(reason = "significant_motion")
                        if (running) runCatching { sm.requestTriggerSensor(self, sig) }
                    }
                }
            }
            sigMotionListener = listener
            runCatching { sm.requestTriggerSensor(listener, sig) }
        }
        // Accelerometer pickup-and-set-down detector (covers tablets without TYPE_SIGNIFICANT_MOTION or short room moves)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accel != null) {
            val listener = object : SensorEventListener {
                override fun onSensorChanged(ev: SensorEvent) {
                    val x = ev.values[0]; val y = ev.values[1]; val z = ev.values[2]
                    val mag = sqrt(x * x + y * y + z * z)
                    val delta = abs(mag - SensorManager.GRAVITY_EARTH)
                    val now = System.currentTimeMillis()
                    if (delta > 2.2f) {
                        movedAtMs = now
                        awaitingSettle = true
                    } else if (awaitingSettle && now - movedAtMs >= 2000L) {
                        awaitingSettle = false
                        triggerBurstScan(reason = "accel_settled")
                    }
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            accelListener = listener
            runCatching { sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_NORMAL) }
        }
    }

    private fun unregisterMotionSensors() {
        val sm = sensors ?: return
        sigMotionListener?.let { l -> sm.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)?.let { runCatching { sm.cancelTriggerSensor(l, it) } } }
        sigMotionListener = null
        accelListener?.let { runCatching { sm.unregisterListener(it) } }
        accelListener = null
    }

    companion object {
        private const val TAG = "WifiFingerprint"

        fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        /** Filters raw Android ScanResults to valid AP BSSIDs matching optional SSID / BSSID prefix allowlists. */
        internal fun filterScanResults(
            results: List<ScanResult>,
            ssidFilter: Set<String>,
            bssidPrefixes: Set<String>,
        ): Map<String, ApReading> {
            val out = LinkedHashMap<String, ApReading>()
            val normSsids = ssidFilter.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            val normPrefixes = bssidPrefixes.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

            for (r in results) {
                val bssid = r.BSSID?.trim()?.lowercase() ?: continue
                if (bssid.length < 17 || bssid == "00:00:00:00:00:00" || bssid == "ff:ff:ff:ff:ff:ff") continue
                @Suppress("DEPRECATION")
                val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    r.wifiSsid?.toString()?.removeSurrounding("\"").orEmpty()
                } else {
                    r.SSID.orEmpty()
                }
                if (normSsids.isNotEmpty() && ssid.lowercase() !in normSsids) continue
                if (normPrefixes.isNotEmpty() && normPrefixes.none { bssid.startsWith(it) }) continue
                // Without an explicit SSID/prefix filter, skip hidden/nameless ephemeral radios
                if (normSsids.isEmpty() && normPrefixes.isEmpty() && ssid.isBlank()) continue
                val existing = out[bssid]
                if (existing == null || r.level > existing.rssi) {
                    out[bssid] = ApReading(bssid = bssid, ssid = ssid, rssi = r.level, frequencyMhz = r.frequency)
                }
            }
            return out
        }
    }
}

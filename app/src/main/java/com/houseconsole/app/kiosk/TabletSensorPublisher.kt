package com.houseconsole.app.kiosk

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import com.houseconsole.app.core.PresenceSettings
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Publishes this tablet/device's local presence, screen, battery, and ambient light (lux)
 * to Home Assistant via `/api/states/<entity_id>` when opted in under Kiosk / Presence settings.
 */
class TabletSensorPublisher(
    private val context: Context,
    private val ha: HaSocket,
    private val prefs: KioskPreferences,
    private val isWallMode: () -> Boolean = { false },
) : SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val tickMutex = Mutex()
    private var lightRegistered = false
    @Volatile private var running = false
    @Volatile private var started = false
    private var demandJob: Job? = null
    private var loopJob: Job? = null

    @Volatile private var latestLux: Float? = null
    @Volatile private var lastMotionMs = 0L
    @Volatile private var lastFaceMs = 0L
    @Volatile private var screenActive = true

    private var publishedMotion: Boolean? = null
    private var publishedFace: Boolean? = null
    private var publishedScreen: Boolean? = null
    private var lastNumericPushMs = 0L
    private val numericBackoff = ReconnectBackoff()

    fun start() {
        if (started) return
        started = true
        syncDemand()
        demandJob = scope.launch {
            prefs.presence.collect { syncDemand(it) }
        }
    }

    fun syncDemand(pres: PresenceSettings = prefs.presence.value) {
        val needed = BackgroundLoopPolicy.shouldRunTabletSensors(
            presenceEnabled = pres.enabled,
            publishHaSensors = pres.publishHaSensors,
            isWallMode = isWallMode(),
        )
        if (needed) {
            if (loopJob != null) return
            running = true
            val lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
            if (lightSensor != null && !lightRegistered) {
                sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
                lightRegistered = true
            }
            loopJob = scope.launch {
                while (isActive && running) {
                    tick()
                    delay(5_000L)
                }
            }
        } else {
            stopLoop()
        }
    }

    private fun stopLoop() {
        running = false
        loopJob?.cancel()
        loopJob = null
        if (lightRegistered) {
            runCatching { sensorManager.unregisterListener(this) }
            lightRegistered = false
        }
    }

    fun stop() {
        started = false
        demandJob?.cancel()
        demandJob = null
        stopLoop()
    }

    fun onMotionDetected() {
        lastMotionMs = System.currentTimeMillis()
        if (running) scope.launch { tick() }
    }

    fun onFaceDetected() {
        lastFaceMs = System.currentTimeMillis()
        lastMotionMs = lastFaceMs
        if (running) scope.launch { tick() }
    }

    fun setScreenActive(active: Boolean) {
        screenActive = active
        if (running) scope.launch { tick() }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_LIGHT) {
            latestLux = event.values.firstOrNull()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private suspend fun tick() = tickMutex.withLock {
        if (!running) return@withLock
        val pres = prefs.presence.value
        if (!pres.enabled || !pres.publishHaSensors || ha.link.value != HaSocket.Link.Online) return
        val slug = sanitizeDeviceSlug(pres.deviceSlug.ifBlank { Build.MODEL })
        val friendlyPrefix = pres.deviceSlug.ifBlank { Build.MODEL }.trim().ifBlank { "House Control" }
        val now = System.currentTimeMillis()

        val motionOn = lastMotionMs > 0L && (now - lastMotionMs) < PRESENCE_HOLD_MS
        if (publishedMotion != motionOn) {
            val ok = ha.publishSensorState(
                "binary_sensor.house_console_${slug}_motion",
                if (motionOn) "on" else "off",
                buildJsonObject {
                    put("friendly_name", "$friendlyPrefix Motion")
                    put("device_class", "motion")
                },
            )
            if (ok) publishedMotion = motionOn
        }

        val faceOn = lastFaceMs > 0L && (now - lastFaceMs) < PRESENCE_HOLD_MS
        if (publishedFace != faceOn) {
            val ok = ha.publishSensorState(
                "binary_sensor.house_console_${slug}_face",
                if (faceOn) "on" else "off",
                buildJsonObject {
                    put("friendly_name", "$friendlyPrefix Face Presence")
                    put("device_class", "occupancy")
                },
            )
            if (ok) publishedFace = faceOn
        }

        if (publishedScreen != screenActive) {
            val ok = ha.publishSensorState(
                "binary_sensor.house_console_${slug}_screen",
                if (screenActive) "on" else "off",
                buildJsonObject {
                    put("friendly_name", "$friendlyPrefix Screen")
                    put("device_class", "running")
                },
            )
            if (ok) publishedScreen = screenActive
        }

        // Numeric sensors (battery, temperature & ambient lux) every 60s with exponential backoff on failure
        if (now - lastNumericPushMs >= NUMERIC_INTERVAL_MS && numericBackoff.shouldAttempt(now)) {
            lastNumericPushMs = now
            var anyOk = false
            val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (bat != null) {
                val lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
                if (lvl >= 0) {
                    val pct = (lvl * 100f / scale).roundToInt().coerceIn(0, 100)
                    anyOk = ha.publishSensorState(
                        "sensor.house_console_${slug}_battery",
                        pct.toString(),
                        buildJsonObject {
                            put("friendly_name", "$friendlyPrefix Battery")
                            put("device_class", "battery")
                            put("unit_of_measurement", "%")
                            put("charging", charging)
                        },
                    ) || anyOk
                }
                val tempTenths = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                if (tempTenths != Int.MIN_VALUE && tempTenths in -200..900) {
                    val tempC = tempTenths / 10.0
                    anyOk = ha.publishSensorState(
                        "sensor.house_console_${slug}_battery_temperature",
                        String.format(Locale.US, "%.1f", tempC),
                        buildJsonObject {
                            put("friendly_name", "$friendlyPrefix Battery Temperature")
                            put("device_class", "temperature")
                            put("unit_of_measurement", "°C")
                            put("charging", charging)
                        },
                    ) || anyOk
                }
            }
            latestLux?.let { lux ->
                anyOk = ha.publishSensorState(
                    "sensor.house_console_${slug}_lux",
                    lux.roundToInt().toString(),
                    buildJsonObject {
                        put("friendly_name", "$friendlyPrefix Light Level")
                        put("device_class", "illuminance")
                        put("unit_of_measurement", "lx")
                    },
                ) || anyOk
            }
            if (anyOk) numericBackoff.recordSuccess() else numericBackoff.recordFailure(now)
        }
    }

    companion object {
        const val PRESENCE_HOLD_MS = 30_000L
        const val NUMERIC_INTERVAL_MS = 60_000L

        /** Converts a friendly device name into a valid Home Assistant entity slug. */
        fun sanitizeDeviceSlug(raw: String): String =
            raw.trim()
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "tablet" }
                .take(32)
    }
}

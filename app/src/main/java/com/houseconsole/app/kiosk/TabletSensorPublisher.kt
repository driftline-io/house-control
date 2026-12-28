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
    private var ambientDemandJob: Job? = null
    private var loopJob: Job? = null

    @Volatile private var latestLux: Float? = null
    @Volatile private var lastMotionMs = 0L
    @Volatile private var lastFaceMs = 0L
    @Volatile private var screenActive = true
    @Volatile private var panelMode = com.houseconsole.core.ha.CoreWallPanelPolicy.MODE_DAY
    @Volatile private var panelDark = false

    private var publishedMotion: Boolean? = null
    private var publishedFace: Boolean? = null
    private var publishedScreen: Boolean? = null
    private var publishedMode: String? = null
    private var publishedDark: Boolean? = null
    private var lastNumericPushMs = 0L
    private val numericBackoff = ReconnectBackoff()

    fun currentLux(): Float? = latestLux

    fun updatePanelRuntime(mode: String, dark: Boolean) {
        val changed = panelMode != mode || panelDark != dark
        panelMode = mode
        panelDark = dark
        if (changed && running) triggerTick()
    }

    fun start() {
        if (started) return
        started = true
        syncDemand()
        demandJob = scope.launch {
            prefs.presence.collect { syncDemand(it) }
        }
        ambientDemandJob = scope.launch {
            prefs.ambient.collect { syncLightListener() }
        }
    }

    private fun syncLightListener() {
        val pres = prefs.presence.value
        val amb = prefs.ambient.value
        val needLight = (pres.enabled && pres.publishHaSensors) || (amb.luxNightEnabled && amb.luxEntityId.isBlank())
        val lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (needLight && lightSensor != null && !lightRegistered) {
            sensorManager.registerListener(this, lightSensor, SensorManager.SENSOR_DELAY_NORMAL)
            lightRegistered = true
        } else if (!needLight && lightRegistered) {
            runCatching { sensorManager.unregisterListener(this) }
            lightRegistered = false
        }
    }

    fun syncDemand(pres: PresenceSettings = prefs.presence.value) {
        syncLightListener()
        val needed = BackgroundLoopPolicy.shouldRunTabletSensors(
            presenceEnabled = pres.enabled,
            publishHaSensors = pres.publishHaSensors,
            isWallMode = isWallMode(),
        )
        if (needed) {
            if (loopJob != null) return
            running = true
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
        syncLightListener()
    }

    fun stop() {
        started = false
        demandJob?.cancel()
        demandJob = null
        ambientDemandJob?.cancel()
        ambientDemandJob = null
        stopLoop()
        if (lightRegistered) {
            runCatching { sensorManager.unregisterListener(this) }
            lightRegistered = false
        }
    }

    private val tickSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var tickWorkerJob: Job? = null

    fun onMotionDetected() {
        lastMotionMs = System.currentTimeMillis()
        if (running) triggerTick()
    }

    fun onFaceDetected() {
        lastFaceMs = System.currentTimeMillis()
        lastMotionMs = lastFaceMs
        if (running) triggerTick()
    }

    fun setScreenActive(active: Boolean) {
        screenActive = active
        if (running) triggerTick()
    }

    private fun triggerTick() {
        if (tickWorkerJob?.isActive != true) {
            tickWorkerJob = scope.launch {
                for (signal in tickSignal) {
                    if (!running) break
                    com.houseconsole.core.ha.suspendRunCatching { tick() }
                }
            }
        }
        tickSignal.trySend(Unit)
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
        val faceOn = lastFaceMs > 0L && (now - lastFaceMs) < PRESENCE_HOLD_MS
        val amb = prefs.ambient.value
        val hasDevicePanelCap = "wall_panels" in ha.haBrainCapabilities.value
        val discreteChanged = publishedMotion != motionOn ||
            publishedFace != faceOn ||
            publishedScreen != screenActive ||
            publishedMode != panelMode ||
            publishedDark != panelDark
        val numericDue = now - lastNumericPushMs >= NUMERIC_INTERVAL_MS && numericBackoff.shouldAttempt(now)

        if (hasDevicePanelCap && (discreteChanged || numericDue)) {
            if (numericDue) lastNumericPushMs = now
            var batPct: Int? = null
            var batTempC: Double? = null
            if (numericDue) {
                val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                if (bat != null) {
                    val lvl = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                    if (lvl >= 0) batPct = (lvl * 100f / scale).roundToInt().coerceIn(0, 100)
                    val tt = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                    if (tt != Int.MIN_VALUE && tt in -200..900) batTempC = tt / 10.0
                }
            }
            val ok = ha.reportPanelState(
                com.houseconsole.core.ha.HouseControlProtocol.reportPanelStatePayload(
                    slug = slug,
                    name = friendlyPrefix,
                    mode = panelMode,
                    dark = panelDark,
                    lux = latestLux?.toDouble()?.takeIf { it.isFinite() },
                    motion = motionOn,
                    face = faceOn,
                    screen = screenActive,
                    batteryPct = batPct,
                    batteryTempC = batTempC,
                    photosAtNight = amb.photosAtNight,
                    knockAtNight = amb.knockAtNight,
                    reloadAfterRestart = amb.reloadAfterHaRestart,
                ),
            )
            if (ok) {
                publishedMotion = motionOn
                publishedFace = faceOn
                publishedScreen = screenActive
                publishedMode = panelMode
                publishedDark = panelDark
                if (numericDue) numericBackoff.recordSuccess()
            } else if (numericDue) {
                numericBackoff.recordFailure(now)
            }
            return@withLock
        }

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

        if (publishedMode != panelMode) {
            val ok = ha.publishSensorState(
                "sensor.house_console_${slug}_mode",
                panelMode,
                buildJsonObject {
                    put("friendly_name", "$friendlyPrefix Mode")
                },
            )
            if (ok) publishedMode = panelMode
        }

        if (publishedDark != panelDark) {
            val ok = ha.publishSensorState(
                "binary_sensor.house_console_${slug}_dark",
                if (panelDark) "on" else "off",
                buildJsonObject {
                    put("friendly_name", "$friendlyPrefix Dark")
                    latestLux?.let { put("lux", it.roundToInt()) }
                },
            )
            if (ok) publishedDark = panelDark
        }

        // Numeric sensors (battery, temperature & ambient lux) every 60s with exponential backoff on failure
        if (numericDue) {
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
        private val SLUG_NON_ALNUM_REGEX = Regex("[^a-z0-9]+")

        /** Converts a friendly device name into a valid Home Assistant entity slug. */
        fun sanitizeDeviceSlug(raw: String): String =
            raw.trim()
                .lowercase(Locale.US)
                .replace(SLUG_NON_ALNUM_REGEX, "_")
                .trim('_')
                .ifBlank { "tablet" }
                .take(32)
    }
}

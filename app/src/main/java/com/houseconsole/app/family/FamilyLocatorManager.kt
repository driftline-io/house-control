package com.houseconsole.app.family

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.assistant.FamilyRhythm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import androidx.core.content.edit

data class LocalTrackerStatus(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val modeLabel: String = "Off",
    val deviceSlug: String = "",
    val linkedPersonId: String? = null,
    val lastFix: GpsPoint? = null,
    val bufferedCount: Int = 0,
    val boostUntilMs: Long = 0L,
    val permissionMissing: Boolean = false,
    val hasFineLocation: Boolean = false,
    val hasBackgroundLocation: Boolean = false,
    val passiveFixesCount: Int = 0,
    val pausedUntilMs: Long = 0L,
    val lastPublishError: String? = null,
) {
    fun isPaused(nowMs: Long = System.currentTimeMillis()): Boolean = pausedUntilMs > nowMs
}

/**
 * Coordinates the built-in Family Locator on [HouseApp]:
 *  - Evaluates synced [FamilyAlertRule]s (arrivals, departures, late-for-place, speeding)
 *  - Manages this phone's opt-in adaptive GPS tracker + offline ring buffer + HA publishing
 *  - Exposes [FamilyMapNetwork] for OSRM road ETAs, road snapping, and Nominatim street names
 */
class FamilyLocatorManager(private val app: HouseApp) {
    val network = FamilyMapNetwork(app.http)

    private val prefs = app.getSharedPreferences("family_tracker", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val bufferFile = File(app.filesDir, "family-gps-buffer.json")
    private val bufferLock = Any()
    private val flushMutex = Mutex()
    private val diskWriteMutex = Mutex()
    private val buffer = ArrayDeque<GpsPoint>()

    private val alertEvaluator = SmartAlertEvaluator()

    private val _trackerStatus = MutableStateFlow(
        LocalTrackerStatus(
            enabled = prefs.getBoolean("enabled", false),
            deviceSlug = resolvedDeviceSlug(selfPersonId = null),
            pausedUntilMs = prefs.getLong("paused_until_ms", 0L).takeIf { it > System.currentTimeMillis() } ?: 0L,
        ),
    )
    val trackerStatus: StateFlow<LocalTrackerStatus> = _trackerStatus.asStateFlow()

    fun start() {
        app.scope.launch(Dispatchers.IO) { loadBufferFromDisk() }
        // Auto-resume native tracker on handheld phones if previously enabled
        val isWall = app.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false)
        if (!isWall && prefs.getBoolean("enabled", false)) {
            runCatching { FamilyTrackerService.start(app) }
        }

        // Demand-gated background smart alert loop: skip work when offline and neither rules nor tracker are active
        app.scope.launch {
            while (isActive) {
                val online = app.ha.link.value == com.houseconsole.app.ha.HaSocket.Link.Online
                val hasRules = app.config.current.entities.familyLocator.alerts.isNotEmpty()
                val hasTracking = _trackerStatus.value.enabled
                val shouldEval = com.houseconsole.app.kiosk.BackgroundLoopPolicy.shouldEvaluateFamilyAlerts(
                    isOnline = online,
                    hasAlertRules = hasRules,
                    hasLocatorTracking = hasTracking,
                )
                delay(if (shouldEval) 15_000L else 60_000L)
                if (shouldEval) evaluateAlertsOnce()
            }
        }
    }

    private fun modelSlug(): String = (Build.MODEL ?: "phone")
        .lowercase(Locale.US)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
        .ifBlank { "phone" }

    private fun resolveSelfPersonId(): String? {
        val u = app.ha.currentUser.value
        val matched = FamilyLocatorCore.resolveSelfMemberId(
            haUserId = u?.id,
            haUserName = u?.name,
            entities = app.ha.entities.value,
            localDeviceSlug = "",
        )
        return matched?.takeIf { it.startsWith("person.") }
    }

    private fun resolvedDeviceSlug(selfPersonId: String? = resolveSelfPersonId()): String {
        val custom = prefs.getString("slug", "")?.trim().orEmpty()
        if (custom.isNotBlank()) return custom
        val base = modelSlug()
        val personSlug = selfPersonId?.substringAfter('.')?.trim()?.lowercase(Locale.US)
            ?.replace(Regex("[^a-z0-9]+"), "_")
            ?.trim('_')
            .orEmpty()
        return if (personSlug.isNotBlank() && !base.startsWith("${personSlug}_")) {
            "${personSlug}_$base"
        } else {
            base
        }
    }

    private suspend fun cleanupLegacyModelSensorIfMigrated(newSlug: String) {
        val legacySlug = modelSlug()
        if (newSlug == legacySlug || !app.ha.isAdmin.value) return
        val legacyEntityId = "sensor.house_console_${legacySlug}_location"
        if (!app.ha.entities.value.containsKey(legacyEntityId)) return
        app.ha.deleteState(legacyEntityId)
    }

    fun setLocalTrackingEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("enabled", enabled) }
        _trackerStatus.value = _trackerStatus.value.copy(
            enabled = enabled,
            permissionMissing = false,
            modeLabel = if (enabled) "Starting…" else "Off",
        )
        if (enabled) {
            runCatching { FamilyTrackerService.start(app, FamilyTrackerService.ACTION_START) }
        } else {
            FamilyTrackerService.stop(app)
        }
    }

    fun triggerLiveBoost(minutes: Int = 15) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        _trackerStatus.value = _trackerStatus.value.copy(boostUntilMs = until)
        if (_trackerStatus.value.enabled) {
            runCatching { FamilyTrackerService.start(app, FamilyTrackerService.ACTION_BOOST) }
        }
    }

    fun sendFixNow() {
        if (_trackerStatus.value.enabled) {
            runCatching { FamilyTrackerService.start(app, FamilyTrackerService.ACTION_PING_NOW) }
        }
    }

    fun isLiveBoostActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        _trackerStatus.value.boostUntilMs > nowMs

    fun isLocallyPaused(nowMs: Long = System.currentTimeMillis()): Boolean =
        _trackerStatus.value.pausedUntilMs > nowMs

    /** Temporarily pauses (or resumes with `0L`) local GPS publishing from this phone. */
    fun setLocalPauseUntil(untilMs: Long, personId: String? = null) {
        val clean = if (untilMs > System.currentTimeMillis()) untilMs else 0L
        prefs.edit { putLong("paused_until_ms", clean) }
        val cur = _trackerStatus.value
        _trackerStatus.value = cur.copy(
            pausedUntilMs = clean,
            modeLabel = if (clean > 0L) "Paused" else if (cur.running) "Active" else if (cur.enabled) "Starting…" else "Off",
        )
        app.scope.launch { publishPauseStateToHa(clean, personId) }
        if (cur.enabled) {
            val action = if (clean > 0L) FamilyTrackerService.ACTION_START else FamilyTrackerService.ACTION_PING_NOW
            runCatching { FamilyTrackerService.start(app, action) }
        }
    }

    internal fun onTrackerModeChanged(modeLabel: String) {
        _trackerStatus.value = _trackerStatus.value.copy(running = true, modeLabel = modeLabel, permissionMissing = false)
    }

    internal fun onTrackerServiceStopped() {
        _trackerStatus.update { it.copy(running = false, modeLabel = if (it.enabled) "Paused" else "Off") }
    }

    internal fun reportTrackerPermissionMissing() {
        _trackerStatus.update { it.copy(running = false, permissionMissing = true, modeLabel = "Permission needed") }
    }

    internal fun updatePermissionSnapshot(fine: Boolean, background: Boolean) {
        _trackerStatus.update { cur ->
            if (cur.hasFineLocation == fine && cur.hasBackgroundLocation == background) cur
            else cur.copy(hasFineLocation = fine, hasBackgroundLocation = background)
        }
    }

    internal fun recordAndPublishLocalFix(fix: GpsPoint, fromPassive: Boolean = false) {
        val count = synchronized(bufferLock) {
            buffer.addLast(fix)
            while (buffer.size > 1500) buffer.removeFirst()
            buffer.size
        }
        _trackerStatus.update { cur ->
            cur.copy(
                lastFix = fix,
                bufferedCount = count,
                passiveFixesCount = if (fromPassive) cur.passiveFixesCount + 1 else cur.passiveFixesCount,
            )
        }

        app.scope.launch {
            persistBufferAsync()
            flushBufferedFixes()
        }
    }

    suspend fun flushBufferedFixes() = flushMutex.withLock {
        if (isLocallyPaused()) return@withLock
        if (!app.auth.signedIn.value || !app.config.current.hasHaUrl) return@withLock
        val pending = synchronized(bufferLock) { buffer.toList() }
        if (pending.isEmpty()) return@withLock

        // Always publish the freshest fix first to HA state & device_tracker.see, and emit buffered batch event
        val latest = pending.last()
        val ok = publishFixToHa(latest, pending.size)
        if (ok) {
            val remainingCount = synchronized(bufferLock) {
                var removed = 0
                while (buffer.isNotEmpty() && removed < pending.size && buffer.first().epochSec <= latest.epochSec) {
                    buffer.removeFirst()
                    removed++
                }
                buffer.size
            }
            persistBufferAsync()
            _trackerStatus.value = _trackerStatus.value.copy(
                bufferedCount = remainingCount,
                lastPublishError = null,
            )
        }
    }

    /** Publishes a paused/resumed marker on this phone's House Console sensor so all household devices hide the pin. */
    private suspend fun publishPauseStateToHa(untilMs: Long, personId: String?) {
        if (!app.auth.signedIn.value || !app.config.current.hasHaUrl) return
        val resolvedPerson = personId?.takeIf { it.startsWith("person.") } ?: resolveSelfPersonId()
        if (!app.ha.isAdmin.value) {
            if (!resolvedPerson.isNullOrBlank()) {
                app.ha.relaySelfPause(resolvedPerson, untilMs)
            }
            return
        }
        val slug = resolvedDeviceSlug(resolvedPerson)
        if (_trackerStatus.value.deviceSlug != slug || _trackerStatus.value.linkedPersonId != resolvedPerson) {
            _trackerStatus.value = _trackerStatus.value.copy(deviceSlug = slug, linkedPersonId = resolvedPerson)
        }
        val paused = untilMs > System.currentTimeMillis()
        val displayPrefix = app.ha.currentUser.value?.name?.trim()?.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
        val attrs = buildJsonObject {
            put("friendly_name", "${displayPrefix}${Build.MODEL ?: "Phone"} Locator".trim())
            put("paused_until_ms", if (paused) untilMs else 0L)
            if (!resolvedPerson.isNullOrBlank()) put("person_id", resolvedPerson)
            put("updated_epoch", System.currentTimeMillis() / 1000.0)
        }
        runCatching {
            app.ha.setState(
                "sensor.house_console_${slug}_location",
                if (paused) "paused" else "active",
                attrs,
            )
        }
    }

    private suspend fun publishFixToHa(fix: GpsPoint, batchSize: Int): Boolean {
        val selfPersonId = resolveSelfPersonId()
        val slug = resolvedDeviceSlug(selfPersonId)
        if (_trackerStatus.value.deviceSlug != slug || _trackerStatus.value.linkedPersonId != selfPersonId) {
            _trackerStatus.value = _trackerStatus.value.copy(deviceSlug = slug, linkedPersonId = selfPersonId)
        }

        val spdKmh = fix.speedKmh ?: 0.0
        val motion = when {
            spdKmh >= FamilyLocatorCore.DRIVING_LIVE_KMH -> "driving"
            spdKmh >= FamilyLocatorCore.WALKING_LIVE_KMH -> "walking"
            else -> "stationary"
        }
        val displayPrefix = app.ha.currentUser.value?.name?.trim()?.takeIf { it.isNotBlank() }?.let { "$it " }.orEmpty()
        val stateAttrs = buildJsonObject {
            put("friendly_name", "${displayPrefix}${Build.MODEL ?: "Phone"} Locator".trim())
            put("source_type", "gps")
            if (!selfPersonId.isNullOrBlank()) put("person_id", selfPersonId)
            put("device_model", Build.MODEL ?: "Phone")
            put("latitude", fix.lat)
            put("longitude", fix.lon)
            fix.accuracyM?.let { put("gps_accuracy", it.roundToInt()) }
            fix.speedKmh?.let {
                put("speed", it / 3.6) // m/s (HA standard)
                put("velocity", it)    // km/h
            }
            fix.bearingDeg?.let { put("course", it.roundToInt()) }
            fix.altitudeM?.let { put("altitude", it.roundToInt()) }
            fix.batteryPct?.let { put("battery_level", it) }
            put("buffered_batch", batchSize)
            put("updated_epoch", fix.epochSec)
        }

        val stateOk = if (app.ha.isAdmin.value) {
            runCatching {
                app.ha.setState("sensor.house_console_${slug}_location", motion, stateAttrs)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        if (stateOk) {
            cleanupLegacyModelSensorIfMigrated(slug)
        }

        // Also register/update a native HA device_tracker entity via device_tracker.see
        // so non-admin family accounts and HA Person bindings work reliably without requiring /api/states admin privileges.
        val seeOk = runCatching {
            app.ha.service(
                "device_tracker",
                "see",
                buildJsonObject {
                    put("dev_id", "house_console_$slug")
                    put("host_name", "${displayPrefix}${Build.MODEL ?: "Phone"}".trim())
                    put(
                        "gps",
                        kotlinx.serialization.json.buildJsonArray {
                            add(JsonPrimitive(fix.lat))
                            add(JsonPrimitive(fix.lon))
                        },
                    )
                    fix.accuracyM?.let { put("gps_accuracy", it.roundToInt()) }
                    fix.batteryPct?.let { put("battery", it) }
                },
            )
            true
        }.getOrDefault(false)

        // Best-effort HA event so automations can react cleanly
        runCatching {
            app.ha.fireEvent(
                "house_console_location",
                buildJsonObject {
                    put("device", slug)
                    put("lat", fix.lat)
                    put("lon", fix.lon)
                    fix.speedKmh?.let { put("speed_kmh", it) }
                    fix.batteryPct?.let { put("battery", it) }
                    put("motion", motion)
                },
            )
        }
        return stateOk || seeOk
    }

    /** Clears locally buffered GPS history on sign-out. */
    fun clearLocalData() {
        synchronized(bufferLock) {
            buffer.clear()
            runCatching { bufferFile.delete() }
        }
        _trackerStatus.value = _trackerStatus.value.copy(
            lastFix = null,
            bufferedCount = 0,
            pausedUntilMs = 0L,
            lastPublishError = null,
        )
    }

    private suspend fun evaluateAlertsOnce() {
        if (!app.ha.isAdmin.value || app.ha.isRestrictedOrChildSession()) return
        val cfg = app.config.current
        val fl = cfg.entities.familyLocator
        if (fl.alerts.isEmpty()) return
        val ents = app.ha.entities.value
        if (ents.isEmpty()) return

        val nowMs = System.currentTimeMillis()
        val members = FamilyLocatorCore.buildFamilyMembers(cfg, ents, nowMs / 1000.0, includeHidden = true)
        val triggered = alertEvaluator.evaluate(
            rules = fl.alerts,
            members = members,
            speedingThresholdKmh = fl.speedingThresholdKmh.toDouble(),
            useImperial = fl.useImperialUnits,
            nowMs = nowMs,
            zone = app.ha.homeZone.value,
        )
        if (triggered.isEmpty() || !cfg.entities.notifyPhones) return

        val defaultServices = EntityResolver.people(ents).mapNotNull { FamilyRhythm.notifyServiceFor(it, ents) }.distinct()
        for (al in triggered) {
            val targets = al.notifyServices.takeIf { it.isNotEmpty() } ?: defaultServices
            targets.forEach { svc ->
                runCatching {
                    app.ha.service(
                        "notify",
                        svc,
                        buildJsonObject {
                            put("title", al.title)
                            put("message", al.message)
                            put(
                                "data",
                                buildJsonObject {
                                    put("tag", al.dedupeKey.take(64))
                                    put("group", "house-family-locator")
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    /** Creates a native HA zone via WebSocket `zone/create` (best-effort alongside synced [FamilyPlace]). */
    suspend fun tryCreateHaZone(name: String, lat: Double, lon: Double, radiusMeters: Double, icon: String): Boolean =
        runCatching {
            app.ha.call(
                "zone/create",
                buildJsonObject {
                    put("name", name)
                    put("latitude", lat)
                    put("longitude", lon)
                    put("radius", radiusMeters)
                    put("icon", if (icon.startsWith("mdi:")) icon else "mdi:$icon")
                },
            )
            true
        }.getOrDefault(false)

    private fun loadBufferFromDisk() {
        runCatching {
            if (!bufferFile.exists()) return
            val list = json.decodeFromString(ListSerializer(GpsPoint.serializer()), bufferFile.readText())
            synchronized(bufferLock) {
                buffer.clear()
                list.takeLast(1500).forEach { buffer.addLast(it) }
            }
            _trackerStatus.value = _trackerStatus.value.copy(bufferedCount = list.size)
        }
    }

    private suspend fun persistBufferAsync() = diskWriteMutex.withLock {
        val snapshot = synchronized(bufferLock) { buffer.toList() }
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = java.io.File(bufferFile.parentFile, "${bufferFile.name}.tmp")
                tmp.writeText(json.encodeToString(ListSerializer(GpsPoint.serializer()), snapshot))
                if (!tmp.renameTo(bufferFile)) {
                    bufferFile.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    companion object {
        fun declaresBackgroundLocation(ctx: Context): Boolean =
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                false
            } else {
                runCatching {
                    @Suppress("DEPRECATION")
                    val perms = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions
                    perms?.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == true
                }.getOrDefault(false)
            }
    }
}

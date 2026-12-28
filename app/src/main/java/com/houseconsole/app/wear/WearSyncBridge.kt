package com.houseconsole.wear

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.EntityResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** Shared Wearable Data Layer contract between `:app` (phone) and `:wear` (Wear OS). */
object WearSyncContract {
    const val PATH_CREDENTIALS_MSG = "/house/credentials"
    const val PATH_CREDENTIALS_DATA = "/house/credentials_state"
    const val PATH_GLANCE_DATA = "/house/glance"
    const val PATH_REQUEST_SYNC = "/house/request_sync"
    const val PATH_DOORBELL_MSG = "/house/doorbell"
    const val KEY_PAYLOAD = "payload_json"
    const val KEY_TIMESTAMP = "ts"
}

@Serializable
data class WearDoorbellAlert(
    val timestampMs: Long = 0L,
    val cameraName: String = "Front Door",
    val quickReplies: List<String> = emptyList(),
    val speakerEntityId: String = "",
    val porchLightId: String = "",
)

@Serializable
data class WearCredentialPayload(
    val homeName: String = "",
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val authMode: String = "token",
    val oauthClientId: String = "",
    val llatToken: String = "",
    val refreshToken: String = "",
    val accessToken: String = "",
    val issuedAtMs: Long = 0L,
    val signedOut: Boolean = false,
)

@Serializable
data class WearGlanceSnapshot(
    val homeName: String = "Home",
    val updatedAtMs: Long = 0L,
    val isOnline: Boolean = false,
    val lightsOn: Int = 0,
    val lightsTotal: Int = 0,
    val indoorTempC: Double? = null,
    val weatherTempC: Double? = null,
    val weatherCondition: String? = null,
    val primaryLockId: String? = null,
    val primaryLockName: String? = null,
    val primaryLockLocked: Boolean? = null,
    val alarmState: String? = null,
    val solarKw: Double? = null,
    val loadKw: Double? = null,
    val batterySoc: Double? = null,
    val batteryKw: Double? = null,
    val gridKw: Double? = null,
    val freePower: Boolean = false,
    val evName: String? = null,
    val evBatteryPct: Double? = null,
    val evRangeKm: Double? = null,
    val evState: String? = null,
    val peopleHomeCount: Int = 0,
    val isRestricted: Boolean = false,
    val pulseCode: Int = 0,
)

data class WearNodeInfo(
    val id: String,
    val displayName: String,
    val isNearby: Boolean,
)

data class WearSyncState(
    val available: Boolean = false,
    val connectedWatches: List<WearNodeInfo> = emptyList(),
    val lastSyncedAtMs: Long = 0L,
    val lastStatus: String? = null,
)

/**
 * Companion bridge on Android phones that securely syncs Home Assistant credentials and a lightweight
 * glance snapshot to a paired Wear OS watch via Google Play Services Wearable Data Layer.
 *
 * Safe no-op on kiosk tablets or devices without Google Play Services / Wearable APIs.
 */
class WearSyncBridge(private val app: HouseApp) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _state = MutableStateFlow(WearSyncState())
    val state: StateFlow<WearSyncState> = _state.asStateFlow()

    private var observerJob: Job? = null
    private var glanceJob: Job? = null
    @Volatile private var lastGlancePushMs = 0L
    @Volatile private var lastGlanceDigest = ""
    @Volatile private var lastCredDigest = ""

    private fun canSyncWatchCredentials(): Boolean {
        if (app.kioskPrefs.isEnabled()) return false
        if (com.houseconsole.app.ui.GuestModePrefs.load(app).active) return false
        return app.ha.canSyncWatchCredentials()
    }

    fun start() {
        if (observerJob != null) return
        observerJob = app.scope.launch(Dispatchers.IO) {
            refreshConnectedWatches()
            // Auto-sync credentials ONLY when unrestricted/non-kiosk/non-guest; wipe watch immediately otherwise
            combine(
                app.auth.signedIn,
                app.config.config,
                app.ha.policyReady,
                app.kioskPrefs.enabled,
            ) { signedIn, cfg, policyReady, kioskOn ->
                Triple(signedIn, cfg, policyReady to kioskOn)
            }.collect { (signedIn, cfg, _) ->
                if (!signedIn || !cfg.hasHaUrl) {
                    if (lastCredDigest.isNotEmpty()) clearWatchCredentials()
                    return@collect
                }
                if (!canSyncWatchCredentials()) {
                    if (lastCredDigest.isNotEmpty() || app.ha.isRestrictedOrChildSession() || app.kioskPrefs.isEnabled()) {
                        clearWatchCredentials()
                    }
                    return@collect
                }
                val digest = "${cfg.haLocalUrl}|${cfg.haRemoteUrl}|${cfg.homeName}|${cfg.authMode}|${cfg.oauthClientId}"
                if (digest != lastCredDigest) {
                    syncCredentialsNow(reason = "auto")
                }
            }
        }
        glanceJob = app.scope.launch(Dispatchers.IO) {
            // Throttled glance snapshot push so Wear OS Tiles & Complications stay fresh
            app.ha.entities.collect { entities ->
                if (!app.auth.signedIn.value || entities.isEmpty()) return@collect
                val now = System.currentTimeMillis()
                if (now - lastGlancePushMs < 45_000L) return@collect
                val snap = buildGlanceSnapshot()
                val digest = "${snap.lightsOn}|${snap.indoorTempC?.roundToInt()}|${snap.primaryLockLocked}|${snap.batterySoc?.roundToInt()}|${snap.solarKw?.let { (it * 10).roundToInt() }}|${snap.evBatteryPct?.roundToInt()}|${snap.evState}|${snap.alarmState}"
                if (digest == lastGlanceDigest && now - lastGlancePushMs < 5 * 60_000L) return@collect
                pushGlanceSnapshot(snap)
                lastGlanceDigest = digest
                lastGlancePushMs = now
            }
        }
    }

    suspend fun refreshConnectedWatches(): List<WearNodeInfo> = withContext(Dispatchers.IO) {
        val result = runCatching {
            val nodes = Wearable.getNodeClient(app).connectedNodes.await()
            nodes.map { WearNodeInfo(id = it.id, displayName = it.displayName, isNearby = it.isNearby) }
        }
        result.fold(
            onSuccess = { list ->
                _state.value = _state.value.copy(available = true, connectedWatches = list)
                list
            },
            onFailure = {
                _state.value = _state.value.copy(available = false, connectedWatches = emptyList())
                emptyList()
            },
        )
    }

    suspend fun syncCredentialsNow(reason: String = "manual"): Result<Int> = withContext(Dispatchers.IO) {
        if (!canSyncWatchCredentials()) {
            clearWatchCredentials()
            return@withContext Result.failure(SecurityException("Watch credential sync is disabled in Kiosk, Guest, or Restricted mode."))
        }
        val cfg = app.config.current
        val exported = app.auth.exportForWatchSync()
        if (!app.auth.signedIn.value || !cfg.hasHaUrl || exported == null) {
            return@withContext Result.failure(IllegalStateException("Sign in to Home Assistant on this phone first."))
        }
        val payload = WearCredentialPayload(
            homeName = EntityResolver.homeName(cfg, app.ha.entities.value),
            haLocalUrl = cfg.haLocalUrl,
            haRemoteUrl = cfg.haRemoteUrl,
            authMode = if (exported.isLlat) "token" else "oauth",
            oauthClientId = cfg.oauthClientId,
            llatToken = exported.llatToken.orEmpty(),
            refreshToken = exported.refreshToken.orEmpty(),
            accessToken = exported.accessToken.orEmpty(),
            issuedAtMs = System.currentTimeMillis(),
            signedOut = false,
        )
        val encoded = json.encodeToString(payload)
        runCatching {
            // 1. Write to DataClient so even a sleeping/disconnected watch receives it on reconnect
            val req = PutDataMapRequest.create(WearSyncContract.PATH_CREDENTIALS_DATA).apply {
                dataMap.putString(WearSyncContract.KEY_PAYLOAD, encoded)
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP, payload.issuedAtMs)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(app).putDataItem(req).await()

            // 2. Also send immediate MessageClient push to all currently connected watch nodes
            val nodes = Wearable.getNodeClient(app).connectedNodes.await()
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            var sent = 0
            for (node in nodes) {
                runCatching {
                    Wearable.getMessageClient(app).sendMessage(node.id, WearSyncContract.PATH_CREDENTIALS_MSG, bytes).await()
                    sent++
                }
            }
            // 3. Push fresh glance alongside credentials
            if (app.ha.entities.value.isNotEmpty()) {
                runCatching { pushGlanceSnapshot(buildGlanceSnapshot()) }
            }
            lastCredDigest = "${cfg.haLocalUrl}|${cfg.haRemoteUrl}|${cfg.homeName}|${cfg.authMode}|${cfg.oauthClientId}"
            val nodeInfos = nodes.map { WearNodeInfo(it.id, it.displayName, it.isNearby) }
            val statusText = when {
                sent > 0 -> "Synced to ${nodeInfos.joinToString { it.displayName }}"
                else -> "Queued for watch sync (will deliver when watch connects)"
            }
            _state.value = _state.value.copy(
                available = true,
                connectedWatches = nodeInfos,
                lastSyncedAtMs = System.currentTimeMillis(),
                lastStatus = statusText,
            )
            sent
        }.onFailure { err ->
            if (BuildConfig.DEBUG) Log.w(TAG, "syncCredentialsNow($reason): ${err.message}")
            _state.value = _state.value.copy(
                lastStatus = if (reason == "manual") "Wear OS sync unavailable on this device" else _state.value.lastStatus,
            )
        }
    }

    suspend fun clearWatchCredentials() = withContext(Dispatchers.IO) {
        lastCredDigest = ""
        lastGlanceDigest = ""
        val wipe = WearCredentialPayload(issuedAtMs = System.currentTimeMillis(), signedOut = true)
        val encoded = json.encodeToString(wipe)
        runCatching {
            val dataClient = Wearable.getDataClient(app)
            dataClient.deleteDataItems(Uri.parse("wear://*${WearSyncContract.PATH_CREDENTIALS_DATA}")).await()
            dataClient.deleteDataItems(Uri.parse("wear://*${WearSyncContract.PATH_GLANCE_DATA}")).await()
            val wipeReq = PutDataMapRequest.create(WearSyncContract.PATH_CREDENTIALS_DATA).apply {
                dataMap.putString(WearSyncContract.KEY_PAYLOAD, encoded)
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP, wipe.issuedAtMs)
            }.asPutDataRequest().setUrgent()
            dataClient.putDataItem(wipeReq).await()
            val nodes = Wearable.getNodeClient(app).connectedNodes.await()
            val bytes = encoded.toByteArray(Charsets.UTF_8)
            for (node in nodes) {
                runCatching {
                    Wearable.getMessageClient(app).sendMessage(node.id, WearSyncContract.PATH_CREDENTIALS_MSG, bytes).await()
                }
            }
            _state.value = _state.value.copy(lastStatus = "Signed out on paired watch")
        }
    }

    /** Sends an immediate Doorbell alert with quick replies & porch light ID to paired Wear OS watches. */
    fun pushDoorbellAlert(
        cameraName: String,
        quickReplies: List<String>,
        speakerEntityId: String,
        porchLightId: String,
    ) {
        if (!canSyncWatchCredentials()) return
        app.scope.launch(Dispatchers.IO) {
            runCatching {
                val nodes = Wearable.getNodeClient(app).connectedNodes.await()
                if (nodes.isEmpty()) return@runCatching
                val bytes = json.encodeToString(
                    WearDoorbellAlert(
                        timestampMs = System.currentTimeMillis(),
                        cameraName = cameraName,
                        quickReplies = quickReplies,
                        speakerEntityId = speakerEntityId,
                        porchLightId = porchLightId,
                    ),
                ).toByteArray(Charsets.UTF_8)
                for (node in nodes) {
                    runCatching {
                        Wearable.getMessageClient(app).sendMessage(node.id, WearSyncContract.PATH_DOORBELL_MSG, bytes).await()
                    }
                }
            }
        }
    }

    private suspend fun pushGlanceSnapshot(snapshot: WearGlanceSnapshot) {
        runCatching {
            val encoded = json.encodeToString(snapshot)
            val req = PutDataMapRequest.create(WearSyncContract.PATH_GLANCE_DATA).apply {
                dataMap.putString(WearSyncContract.KEY_PAYLOAD, encoded)
                dataMap.putLong(WearSyncContract.KEY_TIMESTAMP, snapshot.updatedAtMs)
            }.asPutDataRequest()
            Wearable.getDataClient(app).putDataItem(req).await()
        }
    }

    private fun buildGlanceSnapshot(): WearGlanceSnapshot {
        val cfg = app.config.current
        val allEntities = app.ha.entities.value
        val hidden = app.ha.hiddenIds.value
        val excluded = cfg.entities.excludedEntities.toSet()
        val user = app.ha.currentUser.value
        val policy = com.houseconsole.app.core.UserAccessControl.resolveActivePolicy(
            userId = user?.id,
            userName = user?.name,
            isAdmin = app.ha.isAdmin.value,
            policies = cfg.entities.userAccessPolicies,
        )
        val selfPersonId = allEntities.values.firstOrNull { it.domain == "person" && it.str("user_id") == user?.id }?.id
        val role = com.houseconsole.app.core.UserAccessControl.resolvePersonRole(selfPersonId, app.ha.labelsOf.value, allEntities)
        val isRestricted = policy != null || (!app.ha.isAdmin.value && com.houseconsole.app.core.UserAccessControl.isForcedKidMode(role))

        val visible = com.houseconsole.app.core.UserAccessControl.filterEntities(
            allEntities.filterKeys { it !in hidden && it !in excluded },
            app.ha.areaOf.value,
            policy,
        )
        val lights = visible.values.filter { it.domain == "light" && it.attrs["entity_id"] == null && it.available }
        val climates = visible.values.filter {
            it.domain == "climate" && !EntityResolver.isEvEntity(cfg, it.id) && it.id != cfg.entities.poolHeater
        }
        val indoorTemps = climates.mapNotNull { it.double("current_temperature") }
        val indoorAvg = if (indoorTemps.isEmpty()) null else indoorTemps.average()
        val allowSecurity = !isRestricted && com.houseconsole.app.core.UserAccessControl.isSubViewAllowed(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_SECURITY, policy)
        val allowEnergy = !isRestricted && com.houseconsole.app.core.UserAccessControl.isSubViewAllowed(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_ENERGY, policy)
        val allowEv = !isRestricted && com.houseconsole.app.core.UserAccessControl.isSubViewAllowed(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_CARS, policy)
        val allowWeather = com.houseconsole.app.core.UserAccessControl.isSubViewAllowed(com.houseconsole.core.ha.SpaceMigration.SUBVIEW_WEATHER, policy)

        val lock = if (allowSecurity) EntityResolver.primaryLock(cfg, visible) else null
        val alarm = if (allowSecurity) EntityResolver.primaryAlarm(visible) else null
        val peopleHome = EntityResolver.people(visible).count { it.state.equals("home", ignoreCase = true) }

        fun powerKw(id: String): Double? {
            if (id.isBlank()) return null
            val e = visible[id]?.takeIf { it.available } ?: return null
            val v = e.state.toDoubleOrNull() ?: return null
            val unit = e.str("unit_of_measurement")?.trim()?.lowercase().orEmpty()
            return if (unit == "w") v / 1000.0 else v
        }
        val ec = cfg.entities
        val solarKw = if (allowEnergy) powerKw(ec.pvPower) else null
        val loadKw = if (allowEnergy) powerKw(ec.loadPower) else null
        val batKw = if (allowEnergy) powerKw(ec.batteryPower) else null
        val impKw = if (allowEnergy) powerKw(ec.gridImportPower) else null
        val expKw = if (allowEnergy) powerKw(ec.gridExportPower) else null
        val gridKw = when {
            impKw != null -> impKw - (expKw ?: 0.0)
            expKw != null -> -expKw
            else -> null
        }
        val batSoc = if (allowEnergy) ec.batterySoc.takeIf { it.isNotBlank() }?.let { visible[it]?.takeIf { e -> e.available }?.state?.toDoubleOrNull() } else null
        val freePower = allowEnergy && (
            (solarKw != null && loadKw != null && solarKw > loadKw + 0.15) ||
                (expKw != null && expKw > 0.1) ||
                (batSoc != null && batSoc >= 95.0 && (solarKw ?: 0.0) > 0.3)
            )

        val primaryEv = if (allowEv) {
            ec.resolvedEvs().firstOrNull { ev ->
                ev.batteryLevel.takeIf { it.isNotBlank() }?.let { visible[it]?.state?.toDoubleOrNull() } != null ||
                    ev.range.takeIf { it.isNotBlank() }?.let { visible[it]?.state?.toDoubleOrNull() } != null
            }
        } else {
            null
        }
        val evBat = primaryEv?.batteryLevel?.takeIf { it.isNotBlank() }?.let { visible[it]?.state?.toDoubleOrNull() }
        val evRange = primaryEv?.range?.takeIf { it.isNotBlank() }?.let { visible[it]?.state?.toDoubleOrNull() }
        val evState = primaryEv?.let { ev ->
            val chargingStr = ev.charging.takeIf { it.isNotBlank() }?.let { visible[it]?.state?.lowercase() }.orEmpty()
            val driving = EntityResolver.isEvDriving(ev, visible)
            when {
                driving -> "Driving"
                chargingStr == "on" || chargingStr == "charging" -> "Charging"
                else -> "Parked"
            }
        }

        val openEntry = visible.values.any { e ->
            (e.domain == "cover" && e.str("device_class") == "garage" && e.state == "open") ||
                (e.domain == "binary_sensor" && e.str("device_class") in setOf("door", "garage_door") && e.state == "on")
        }
        val urgentAlert = alarm?.state == "triggered" || visible.values.any { e ->
            e.domain == "binary_sensor" && e.str("device_class") in setOf("smoke", "gas", "moisture") && e.state == "on"
        }
        val pulseState = com.houseconsole.app.core.HousePulseEngine.evaluate(
            hasUrgentAlert = urgentAlert,
            hasOpenEntry = openEntry,
            isSomeoneArrivingSoon = false,
            hasFreeSolarSurplus = allowEnergy && freePower,
        )

        return WearGlanceSnapshot(
            homeName = EntityResolver.homeName(cfg, allEntities),
            updatedAtMs = System.currentTimeMillis(),
            isOnline = app.ha.link.value == com.houseconsole.app.ha.HaSocket.Link.Online,
            lightsOn = lights.count { it.on },
            lightsTotal = lights.size,
            indoorTempC = indoorAvg,
            weatherTempC = if (allowWeather) EntityResolver.currentWeatherTemp(cfg, visible) else null,
            weatherCondition = if (allowWeather) EntityResolver.currentWeatherCondition(cfg, visible) else null,
            primaryLockId = lock?.id,
            primaryLockName = lock?.name,
            primaryLockLocked = lock?.let { it.state == "locked" },
            alarmState = alarm?.state,
            solarKw = solarKw,
            loadKw = loadKw,
            batterySoc = batSoc,
            batteryKw = batKw,
            gridKw = gridKw,
            freePower = freePower,
            evName = primaryEv?.name?.ifBlank { "EV" },
            evBatteryPct = evBat,
            evRangeKm = evRange,
            evState = evState,
            peopleHomeCount = peopleHome,
            isRestricted = isRestricted,
            pulseCode = pulseState.state.code,
        )
    }

    private companion object {
        const val TAG = "WearSyncBridge"
    }
}

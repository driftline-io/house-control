package com.houseconsole.tv.core

import android.util.Log
import com.houseconsole.app.core.SharedHaHttpFactory
import com.houseconsole.app.core.SharedTlsPinStore
import com.houseconsole.app.core.SharedTofuTlsManager
import com.houseconsole.app.ha.SharedHaWsEngine
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.CoreHaDeltaSync
import com.houseconsole.core.ha.CoreNvrEventClip
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.core.ha.RawDeltaEntity
import com.houseconsole.core.ha.RoleAccessControl
import com.houseconsole.core.ha.SpaceMigration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZoneId
import java.util.Locale

enum class TvLinkState { Offline, Connecting, Online }

data class TvLiveState(
    val link: TvLinkState = TvLinkState.Offline,
    val activeUrl: String = "",
    val configuredHomeName: String = "",
    val entities: Map<String, TvEntity> = emptyMap(),
    val visibleEntities: Map<String, TvEntity> = emptyMap(),
    val areas: List<TvArea> = emptyList(),
    val visibleAreas: List<TvArea> = emptyList(),
    val areaOf: Map<String, String> = emptyMap(),
    val labelsOf: Map<String, Set<String>> = emptyMap(),
    val currentUser: TvHaUser? = null,
    val sharedConfig: TvSharedHomeConfig = TvSharedHomeConfig(),
    val activePolicy: TvUserAccessPolicy? = null,
    val personRole: TvPersonRole = TvPersonRole.UNSPECIFIED,
    val policyReady: Boolean = false,
    val homeZone: ZoneId = ZoneId.systemDefault(),
    val isFahrenheit: Boolean = false,
    val isImperialDistance: Boolean = false,
    val forecasts: List<TvForecastDay> = emptyList(),
    val calendarEvents: List<TvCalendarEvent> = emptyList(),
    val haBrainState: HouseControlProtocol.StateSnapshot? = null,
    val error: String? = null,
) {
    val isAdmin: Boolean get() = currentUser?.isAdmin == true
    val forcedKidMode: Boolean get() = !isAdmin && personRole == TvPersonRole.CHILD
    val isRestricted: Boolean get() = activePolicy != null || forcedKidMode || (!isAdmin && !policyReady)
    val homeName: String
        get() = sharedConfig.homeName.ifBlank {
            configuredHomeName.ifBlank {
                entities["zone.home"]?.name?.takeIf { it.isNotBlank() && !it.equals("Home", ignoreCase = true) }
                    ?: "House Control"
            }
        }
}

/**
 * Direct Home Assistant WebSocket + REST + Media/Camera Proxy client for Google TV / Android TV.
 * Powered by `:core-transport`'s pin-first TLS, HTTP factory, and shared WebSocket engine.
 */
class TvHaClient(
    private val scope: CoroutineScope,
    private val store: TvConfigStore,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val tlsManager = SharedTofuTlsManager(SharedTlsPinStore(store.secrets))

    private val http: OkHttpClient = SharedHaHttpFactory.buildClient(
        tlsManager = tlsManager,
        isLocalUrl = TvUrlPolicy::isLocalAddress,
    )
    private val noRedirectHttp: OkHttpClient = SharedHaHttpFactory.buildNoRedirectClient(http)
    private val wsEngine = SharedHaWsEngine(http, json)

    private val _state = MutableStateFlow(TvLiveState())
    val state: StateFlow<TvLiveState> = _state.asStateFlow()

    private val _haBrainActive = MutableStateFlow(false)
    val haBrainActive: StateFlow<Boolean> = _haBrainActive.asStateFlow()

    private val _haBrainState = MutableStateFlow<HouseControlProtocol.StateSnapshot?>(null)
    val haBrainState: StateFlow<HouseControlProtocol.StateSnapshot?> = _haBrainState.asStateFlow()

    private var rawEntities: Map<String, TvEntity> = emptyMap()
    private var rawAreas: List<TvArea> = emptyList()
    private var rawAreaOf: Map<String, String> = emptyMap()
    private var rawHidden: Set<String> = emptySet()
    private var rawLabelsOf: Map<String, Set<String>> = emptyMap()
    private var loopJob: Job? = null
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        if (loopJob?.isActive == true) {
            wakeChannel.trySend(Unit)
            return
        }
        loopJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 1_500L
            while (true) {
                if (!store.hasCredentials() || !store.currentConfig.hasHaUrl) {
                    _state.value = _state.value.copy(link = TvLinkState.Offline)
                    wakeChannel.receive()
                    continue
                }
                val startAt = System.currentTimeMillis()
                try {
                    runSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "HA TV session ended: ${e.message}")
                    _state.value = _state.value.copy(link = TvLinkState.Offline, error = e.message)
                }
                val lived = System.currentTimeMillis() - startAt
                backoffMs = if (lived > 20_000L) 1_500L else (backoffMs * 2).coerceAtMost(25_000L)
                delay(backoffMs)
            }
        }
    }

    fun reconnectNow() {
        wsEngine.close("reconnect")
        wakeChannel.trySend(Unit)
    }

    fun stopAndClear() {
        loopJob?.cancel()
        loopJob = null
        wsEngine.close("signout")
        tlsManager.sharedPinStore.clearInMemory()
        rawEntities = emptyMap()
        rawAreas = emptyList()
        rawAreaOf = emptyMap()
        rawHidden = emptySet()
        rawLabelsOf = emptyMap()
        _state.value = TvLiveState()
    }

    /** Verifies a Home Assistant URL & Long-Lived Access Token via `/api/config` before saving. */
    suspend fun testConnection(rawUrl: String, token: String): Result<String> = withContext(Dispatchers.IO) {
        val url = TvUrlPolicy.normalizeUrl(rawUrl, defaultHttps = !TvUrlPolicy.isLocalAddress(rawUrl))
        if (url.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a valid Home Assistant URL"))
        val cleanToken = token.trim()
        if (cleanToken.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a Long-Lived Access Token"))
        runCatching {
            val req = Request.Builder()
                .url("$url/api/config")
                .header("Authorization", "Bearer $cleanToken")
                .build()
            noRedirectHttp.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw IOException("Token rejected (HTTP ${resp.code})")
                if (!resp.isSuccessful) throw IOException("Home Assistant returned HTTP ${resp.code}")
                val body = resp.body.string()
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                (obj?.get("location_name") as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: "Home Assistant"
            }
        }
    }

    private suspend fun runSession() {
        val cfg = store.currentConfig
        val token = store.llatToken() ?: return
        val baseUrl = selectReachableBaseUrl(cfg, token) ?: throw IOException("Home Assistant unreachable")
        _state.value = _state.value.copy(link = TvLinkState.Connecting, activeUrl = baseUrl, error = null)

        val wsUrl = TvUrlPolicy.toWebSocketUrl(baseUrl)
        wsEngine.connectAndRun(
            wsUrl = wsUrl,
            tokenProvider = { token },
            onAuthOk = { engine ->
                scope.launch(Dispatchers.IO) {
                    runCatching { bootstrapSession(engine, baseUrl, cfg, token) }
                        .onFailure { Log.w(TAG, "TV bootstrap failed: ${it.message}") }
                }
            },
            onEntityEvent = { ev, replaceAll -> applyCompressedEntityEvent(ev, replaceAll) },
            onSessionClosed = {
                _haBrainActive.value = false
                _haBrainState.value = null
            },
        )
    }

    private suspend fun bootstrapSession(
        engine: SharedHaWsEngine,
        baseUrl: String,
        cfg: TvConnectionConfig,
        token: String,
    ) {
        val areasRes = runCatching { engine.rpc("config/area_registry/list") }.getOrNull()
        val devicesRes = runCatching { engine.rpc("config/device_registry/list") }.getOrNull()
        val displayRegRes = runCatching { engine.rpc("config/entity_registry/list_for_display") }.getOrNull()
        val entitiesRegRes = runCatching { engine.rpc("config/entity_registry/list") }.getOrNull()
        val labelsRegResult = runCatching { engine.rpc("config/label_registry/list") }
        val labelsLoadedOk = labelsRegResult.isSuccess || labelsRegResult.exceptionOrNull()?.message?.let {
            it.contains("unknown_command", ignoreCase = true) || it.contains("not_found", ignoreCase = true)
        } == true
        val userRes = runCatching { engine.rpc("auth/current_user") }.getOrNull()
        val configRes = runCatching { engine.rpc("get_config") }.getOrNull() as? JsonObject
        val parsedHomeZone = (configRes?.get("time_zone") as? JsonPrimitive)?.content
            ?.let { tz -> runCatching { ZoneId.of(tz) }.getOrNull() }
            ?: ZoneId.systemDefault()
        val usObj = configRes?.get("unit_system") as? JsonObject
        val haCountry = (configRes?.get("country") as? JsonPrimitive)?.content?.uppercase(Locale.US).orEmpty()
        val haTempU = (usObj?.get("temperature") as? JsonPrimitive)?.content.orEmpty()
        val haLenU = (usObj?.get("length") as? JsonPrimitive)?.content.orEmpty()
        val isFah = haTempU.contains("F", ignoreCase = true) || (haTempU.isBlank() && haCountry == "US")
        val isImpDist = haLenU.equals("mi", ignoreCase = true) || (haLenU.isBlank() && haCountry in setOf("US", "GB", "UK"))
        val (sharedCfg, sharedLoadedOk) = fetchSharedConfigWithStatus(engine)

        parseRegistries(areasRes, devicesRes, displayRegRes, entitiesRegRes, labelsRegResult.getOrNull(), sharedCfg.entities.excludedEntities)
        val user = TvHaRegistryParser.parseUser(userRes)
        val ready = user != null && sharedLoadedOk && labelsLoadedOk

        runCatching { engine.subscribeEntities() }

        if (rawEntities.isEmpty()) {
            runCatching {
                val statesArr = engine.rpc("get_states") as? JsonArray
                if (statesArr != null) {
                    val map = HashMap<String, TvEntity>(statesArr.size)
                    for (el in statesArr) {
                        val obj = el as? JsonObject ?: continue
                        val eid = (obj["entity_id"] as? JsonPrimitive)?.content ?: continue
                        val st = (obj["state"] as? JsonPrimitive)?.content ?: "unknown"
                        val attrs = obj["attributes"] as? JsonObject ?: JsonObject(emptyMap())
                        map[eid] = TvEntity(eid, st, attrs)
                    }
                    rawEntities = map
                }
            }
        }

        _state.value = _state.value.copy(
            link = TvLinkState.Online,
            activeUrl = baseUrl,
            configuredHomeName = cfg.homeName,
            currentUser = user,
            sharedConfig = sharedCfg,
            policyReady = ready,
            homeZone = parsedHomeZone,
            isFahrenheit = isFah,
            isImperialDistance = isImpDist,
            error = null,
        )
        publishVisibleState()

        if (user != null && !ready) {
            delay(2_500L)
            if (engine.isConnected && !_state.value.policyReady) {
                val (retryCfg, retrySharedOk) = fetchSharedConfigWithStatus(engine)
                val retryLblRes = runCatching { engine.rpc("config/label_registry/list") }
                val retryLblOk = retryLblRes.isSuccess || retryLblRes.exceptionOrNull()?.message?.let {
                    it.contains("unknown_command", ignoreCase = true) || it.contains("not_found", ignoreCase = true)
                } == true
                if (retrySharedOk && retryLblOk) {
                    parseRegistries(
                        runCatching { engine.rpc("config/area_registry/list") }.getOrNull() ?: areasRes,
                        runCatching { engine.rpc("config/device_registry/list") }.getOrNull() ?: devicesRes,
                        runCatching { engine.rpc("config/entity_registry/list_for_display") }.getOrNull() ?: displayRegRes,
                        runCatching { engine.rpc("config/entity_registry/list") }.getOrNull() ?: entitiesRegRes,
                        retryLblRes.getOrNull(),
                        retryCfg.entities.excludedEntities,
                    )
                    _state.value = _state.value.copy(sharedConfig = retryCfg, policyReady = true)
                    publishVisibleState()
                }
            }
        }

        refreshForecasts(engine)
        refreshCalendars(baseUrl, token)
        engine.subscribeHaBrainAndLovelace(
            scope = scope,
            lovelaceUrlPath = HouseControlProtocol.HA_CONFIG_STORAGE_URL_PATH,
            onActiveChanged = { on ->
                _haBrainActive.value = on
                if (!on) {
                    _haBrainState.value = null
                    _state.value = _state.value.copy(haBrainState = null)
                }
            },
            onSnapshot = { snap ->
                _haBrainState.value = snap
                _state.value = _state.value.copy(haBrainState = snap)
            },
            onDelta = { delta ->
                val cur = _haBrainState.value ?: HouseControlProtocol.StateSnapshot()
                val next = HouseControlProtocol.applyDelta(cur, delta)
                _haBrainState.value = next
                _state.value = _state.value.copy(haBrainState = next)
            },
            onSharedConfigReloadNeeded = {
                val (nextCfg, ok) = fetchSharedConfigWithStatus(engine)
                if (ok) {
                    _state.value = _state.value.copy(sharedConfig = nextCfg)
                    publishVisibleState()
                }
            },
        )
    }

    /** No-redirect OkHttpClient for TV Media3 playback enforcing local-cleartext and origin controls. */
    fun buildMediaDataSourceClient(): OkHttpClient = noRedirectHttp

    /** Same-origin authenticated no-redirect OkHttpClient for NVR clip streams hosted behind Home Assistant. */
    fun buildClipDataSourceClient(): OkHttpClient =
        TvHaDataFetchers.buildClipDataSourceClient(_state.value.activeUrl, store.llatToken(), noRedirectHttp)

    private fun selectReachableBaseUrl(cfg: TvConnectionConfig, token: String): String? =
        TvHaDataFetchers.selectReachableBaseUrl(cfg, token, noRedirectHttp)

    private suspend fun fetchSharedConfigWithStatus(engine: SharedHaWsEngine): Pair<TvSharedHomeConfig, Boolean> =
        TvHaDataFetchers.fetchSharedConfigWithStatus(json) { t, ex -> engine.rpc(t, ex) }

    private fun parseRegistries(
        areasEl: JsonElement?,
        devicesEl: JsonElement?,
        displayRegEl: JsonElement?,
        entitiesEl: JsonElement?,
        labelsEl: JsonElement?,
        excludedEntities: List<String> = emptyList(),
    ) {
        val p = TvHaRegistryParser.parseRegistries(areasEl, devicesEl, displayRegEl, entitiesEl, labelsEl, excludedEntities)
        rawAreas = p.areas
        rawAreaOf = p.areaOf
        rawHidden = p.hidden
        rawLabelsOf = p.labelsOf
    }

    private fun applyCompressedEntityEvent(ev: JsonObject, replaceAll: Boolean) {
        val rawBase = if (replaceAll) {
            emptyMap()
        } else {
            rawEntities.mapValues { (id, e) -> RawDeltaEntity(id, e.state, e.attrs, e.lastChangedSec) }
        }
        val updated = CoreHaDeltaSync.applyCompressedDelta(rawBase, ev, replaceAll = replaceAll)
        rawEntities = updated.mapValues { (id, r) -> TvEntity(id, r.state, r.attrs, r.lastChangedSec) }
        publishVisibleState()
    }

    private fun publishVisibleState() {
        _state.value = TvHaDataFetchers.computeVisibleState(_state.value, rawEntities, rawAreas, rawAreaOf, rawHidden, rawLabelsOf)
    }

    private suspend fun refreshForecasts(engine: SharedHaWsEngine) {
        val weatherId = _state.value.sharedConfig.entities.weatherEntity.takeIf { it.isNotBlank() }
            ?: rawEntities.values.firstOrNull { it.domain == "weather" }?.id
            ?: return
        val list = TvHaDataFetchers.fetchForecasts(weatherId) { t, ex -> engine.rpc(t, ex) }
        if (list.isNotEmpty()) _state.value = _state.value.copy(forecasts = list)
    }

    private fun refreshCalendars(baseUrl: String, token: String) {
        val st = _state.value
        val allowCal = st.isAdmin || (st.policyReady && !st.forcedKidMode && (st.activePolicy == null || SpaceMigration.SUBVIEW_CALENDAR in RoleAccessControl.allowedSubViews(st.activePolicy.toCore())))
        if (!allowCal) {
            if (st.calendarEvents.isNotEmpty()) _state.value = st.copy(calendarEvents = emptyList())
            return
        }
        val calIds = st.visibleEntities.values.filter { it.domain == "calendar" }.map { it.id }.take(3)
        if (calIds.isEmpty()) return
        val events = TvHaDataFetchers.fetchCalendars(calIds, baseUrl, token, _state.value.homeZone, noRedirectHttp, json)
        if (events.isNotEmpty()) _state.value = _state.value.copy(calendarEvents = events)
    }

    private fun isCameraAllowed(cameraEntityId: String): Boolean {
        val st = _state.value
        if (st.isAdmin) return true
        if (!st.policyReady || st.forcedKidMode) return false
        val policy = st.activePolicy ?: return true
        if (TvAccessControl.isExpiredPolicy(policy)) return false
        val hasTabRules = policy.allowedTabs.isNotEmpty() || policy.allowedSubViews.isNotEmpty()
        val tabs = TvAccessControl.allowedTabKeys(policy, st.personRole, isAdmin = false)
        if ("Cameras" !in tabs && hasTabRules) return false
        return cameraEntityId in st.visibleEntities
    }

    /** Calls a Home Assistant service safely, enforcing restricted-session & per-entity policy blocks. */
    suspend fun callService(
        domain: String,
        service: String,
        entityId: String? = null,
        data: Map<String, JsonElement> = emptyMap(),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!wsEngine.isConnected) return@withContext false
        TvHaDataFetchers.callService(_state.value, domain, service, entityId, data, hasWs = true) { t, ex -> wsEngine.rpc(t, ex) }
    }

    suspend fun answerAlertCall(callId: String, deviceId: String = "tv"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.answerAlertCall(callId, deviceId) } }

    suspend fun declineAlertCall(callId: String, deviceId: String = "tv"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.declineAlertCall(callId, deviceId) } }

    suspend fun hangupAlertCall(callId: String, deviceId: String = "tv"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.hangupAlertCall(callId, deviceId) } }

    suspend fun runAlertAction(callId: String, actionId: String, deviceId: String = "tv"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) {
            if (_state.value.isRestricted) return@withContext Result.failure(SecurityException("Restricted session"))
            runCatching { wsEngine.runAlertAction(callId, deviceId, actionId) }
        }

    /** Fetches an image (camera snapshot or media album artwork) strictly from the active HA origin. */
    suspend fun proxyImage(path: String): ByteArray? = withContext(Dispatchers.IO) {
        TvHaDataFetchers.proxyImage(_state.value.activeUrl, store.llatToken(), path, ::isCameraAllowed, noRedirectHttp)
    }

    /** Requests a live HLS stream URL for a camera from Home Assistant (`camera/stream`). */
    suspend fun fetchCameraHlsUrl(cameraEntityId: String): String? = withContext(Dispatchers.IO) {
        if (!isCameraAllowed(cameraEntityId) || !wsEngine.isConnected) return@withContext null
        TvHaDataFetchers.fetchCameraHlsUrl(cameraEntityId, _state.value.activeUrl) { t, ex -> wsEngine.rpc(t, ex) }
    }

    /** Loads 24h NVR / Frigate recorded clips for an allowed camera on Google TV. */
    suspend fun loadNvrClips(
        cameraEntityId: String,
        cameraName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): List<CoreNvrEventClip> = withContext(Dispatchers.IO) {
        if (!isCameraAllowed(cameraEntityId)) return@withContext emptyList()
        val st = _state.value
        TvHaDataFetchers.loadNvrClips(
            cameraEntityId = cameraEntityId,
            cameraName = cameraName,
            haBase = st.activeUrl.trimEnd('/'),
            token = store.llatToken(),
            frigateUrlRaw = st.sharedConfig.entities.frigateUrl,
            isRestricted = st.isRestricted,
            noRedirectHttp = noRedirectHttp,
            hasWs = wsEngine.isConnected,
            rpc = { t, ex -> wsEngine.rpc(t, ex) },
            nowMs = nowMs,
        )
    }

    private companion object {
        const val TAG = "TvHaClient"
    }
}

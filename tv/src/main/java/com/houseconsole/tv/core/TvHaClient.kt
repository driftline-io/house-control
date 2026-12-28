package com.houseconsole.tv.core

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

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
    val haBrainState: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot? = null,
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
 * Connects over LAN with HTTPS remote failover, parses House Console's shared Lovelace config,
 * enforces per-user access policies, fetches weather forecasts, calendars, camera snapshots & HLS streams.
 */
class TvHaClient(
    private val scope: CoroutineScope,
    private val store: TvConfigStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !TvUrlPolicy.isLocalAddress(req.url.toString())) {
                throw IOException("Blocked cleartext HTTP request to non-local host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    private val noRedirectHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val _state = MutableStateFlow(TvLiveState())
    val state: StateFlow<TvLiveState> = _state.asStateFlow()

    private val _haBrainActive = MutableStateFlow(false)
    val haBrainActive: StateFlow<Boolean> = _haBrainActive.asStateFlow()

    private val _haBrainState = MutableStateFlow<com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?>(null)
    val haBrainState: StateFlow<com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?> = _haBrainState.asStateFlow()

    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val eventSubs = ConcurrentHashMap<Int, (JsonObject) -> Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var entitySubId = -1
    @Volatile private var replaceOnNextEntityEvent = false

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
        runCatching { socket?.close(1000, "reconnect") }
        socket = null
        wakeChannel.trySend(Unit)
    }

    fun stopAndClear() {
        loopJob?.cancel()
        loopJob = null
        runCatching { socket?.close(1000, "signout") }
        socket = null
        pending.values.forEach { it.cancel() }
        pending.clear()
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
        val authDone = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()

        val listener = object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val type = (root["type"] as? JsonPrimitive)?.content ?: return
                when (type) {
                    "auth_required" -> {
                        val auth = buildJsonObject {
                            put("type", "auth")
                            put("access_token", token)
                        }.toString()
                        webSocket.send(auth)
                    }

                    "auth_ok" -> authDone.complete(Unit)

                    "auth_invalid" -> {
                        val msg = (root["message"] as? JsonPrimitive)?.content ?: "Authentication rejected"
                        authDone.completeExceptionally(IOException(msg))
                        webSocket.close(1000, "auth_invalid")
                    }

                    "result" -> {
                        val id = (root["id"] as? JsonPrimitive)?.intOrNull ?: return
                        val deferred = pending.remove(id) ?: return
                        val ok = (root["success"] as? JsonPrimitive)?.content == "true"
                        if (ok) {
                            deferred.complete(root["result"] ?: JsonObject(emptyMap()))
                        } else {
                            val errMsg = (root["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: "HA error"
                            deferred.completeExceptionally(IOException(errMsg))
                        }
                    }

                    "event" -> {
                        val id = (root["id"] as? JsonPrimitive)?.intOrNull ?: return
                        val ev = root["event"] as? JsonObject ?: return
                        if (id == entitySubId) applyCompressedEntityEvent(ev)
                        else eventSubs[id]?.invoke(ev)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                authDone.completeExceptionally(t)
                closed.complete(Unit)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                closed.complete(Unit)
            }
        }

        val ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
        socket = ws
        try {
            withTimeout(12_000L) { authDone.await() }
            replaceOnNextEntityEvent = true

            // Fetch registries, current user, shared House Console config, and subscribe to live entities
            val areasRes = runCatching { rpc(ws, "config/area_registry/list") }.getOrNull()
            val devicesRes = runCatching { rpc(ws, "config/device_registry/list") }.getOrNull()
            val displayRegRes = runCatching { rpc(ws, "config/entity_registry/list_for_display") }.getOrNull()
            val entitiesRegRes = runCatching { rpc(ws, "config/entity_registry/list") }.getOrNull()
            val labelsRegResult = runCatching { rpc(ws, "config/label_registry/list") }
            val labelsLoadedOk = labelsRegResult.isSuccess || labelsRegResult.exceptionOrNull()?.message?.let {
                it.contains("unknown_command", ignoreCase = true) || it.contains("not_found", ignoreCase = true)
            } == true
            val labelsRegRes = labelsRegResult.getOrNull()
            val userRes = runCatching { rpc(ws, "auth/current_user") }.getOrNull()
            val configRes = runCatching { rpc(ws, "get_config") }.getOrNull() as? JsonObject
            val parsedHomeZone = (configRes?.get("time_zone") as? JsonPrimitive)?.content
                ?.let { tz -> runCatching { ZoneId.of(tz) }.getOrNull() }
                ?: ZoneId.systemDefault()
            val usObj = configRes?.get("unit_system") as? JsonObject
            val haCountry = (configRes?.get("country") as? JsonPrimitive)?.content?.uppercase(Locale.US).orEmpty()
            val haTempU = (usObj?.get("temperature") as? JsonPrimitive)?.content.orEmpty()
            val haLenU = (usObj?.get("length") as? JsonPrimitive)?.content.orEmpty()
            val isFah = haTempU.contains("F", ignoreCase = true) || (haTempU.isBlank() && haCountry == "US")
            val isImpDist = haLenU.equals("mi", ignoreCase = true) || (haLenU.isBlank() && haCountry in setOf("US", "GB", "UK"))
            val (sharedCfg, sharedLoadedOk) = fetchSharedConfigWithStatus(ws)

            parseRegistries(areasRes, devicesRes, displayRegRes, entitiesRegRes, labelsRegRes, sharedCfg.entities.excludedEntities)
            val user = parseUser(userRes)
            val ready = user != null && sharedLoadedOk && labelsLoadedOk

            val subId = ids.getAndIncrement()
            entitySubId = subId
            val subDeferred = CompletableDeferred<JsonElement>()
            pending[subId] = subDeferred
            ws.send(buildJsonObject { put("id", subId); put("type", "subscribe_entities") }.toString())
            runCatching { withTimeout(10_000L) { subDeferred.await() } }

            // Also fetch get_states if subscribe_entities didn't emit immediately
            if (rawEntities.isEmpty()) {
                runCatching {
                    val statesArr = rpc(ws, "get_states") as? JsonArray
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

            // Refresh forecasts + calendars in background (and retry policy load if transient failure occurred)
            scope.launch(Dispatchers.IO) {
                if (user != null && !ready) {
                    delay(2_500L)
                    if (socket === ws && !_state.value.policyReady) {
                        val (retryCfg, retrySharedOk) = fetchSharedConfigWithStatus(ws)
                        val retryLblRes = runCatching { rpc(ws, "config/label_registry/list") }
                        val retryLblOk = retryLblRes.isSuccess || retryLblRes.exceptionOrNull()?.message?.let {
                            it.contains("unknown_command", ignoreCase = true) || it.contains("not_found", ignoreCase = true)
                        } == true
                        if (retrySharedOk && retryLblOk) {
                            parseRegistries(
                                runCatching { rpc(ws, "config/area_registry/list") }.getOrNull() ?: areasRes,
                                runCatching { rpc(ws, "config/device_registry/list") }.getOrNull() ?: devicesRes,
                                runCatching { rpc(ws, "config/entity_registry/list_for_display") }.getOrNull() ?: displayRegRes,
                                runCatching { rpc(ws, "config/entity_registry/list") }.getOrNull() ?: entitiesRegRes,
                                retryLblRes.getOrNull(),
                                retryCfg.entities.excludedEntities,
                            )
                            _state.value = _state.value.copy(sharedConfig = retryCfg, policyReady = true)
                            publishVisibleState()
                        }
                    }
                }
                refreshForecasts(ws)
                refreshCalendars(baseUrl, token)
                subscribeLiveConfigAndBrain(ws)
            }

            closed.await()
        } finally {
            pending.values.forEach { it.cancel() }
            pending.clear()
            eventSubs.clear()
            _haBrainActive.value = false
            _haBrainState.value = null
            runCatching { ws.close(1000, "done") }
            if (socket === ws) socket = null
        }
    }

    private suspend fun subscribeLiveConfigAndBrain(ws: WebSocket) {
        val nextId = { ids.getAndIncrement() }
        val sendTxt: (String) -> Unit = { txt -> ws.send(txt) }
        val reloadShared: suspend () -> Unit = {
            val (nextCfg, ok) = fetchSharedConfigWithStatus(ws)
            if (ok) {
                _state.value = _state.value.copy(sharedConfig = nextCfg)
                publishVisibleState()
            }
        }
        com.houseconsole.core.ha.HaBrainSubscription.registerLovelaceRefresh(
            nextId, pending, eventSubs, sendTxt, com.houseconsole.core.ha.HouseControlProtocol.HA_CONFIG_STORAGE_URL_PATH, scope, reloadShared,
        )
        com.houseconsole.core.ha.HaBrainSubscription.probeAndSubscribe(
            pingRpc = { rpc(ws, com.houseconsole.core.ha.HouseControlProtocol.CMD_PING); true },
            nextId = nextId, pending = pending, eventSubs = eventSubs, sendText = sendTxt, scope = scope,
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
                val cur = _haBrainState.value ?: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot()
                val next = com.houseconsole.core.ha.HouseControlProtocol.applyDelta(cur, delta)
                _haBrainState.value = next
                _state.value = _state.value.copy(haBrainState = next)
            },
            onSharedConfigReloadNeeded = reloadShared,
        )
    }

    /** No-redirect OkHttpClient for TV Media3 playback enforcing local-cleartext and origin controls. */
    fun buildMediaDataSourceClient(): OkHttpClient = noRedirectHttp

    /** Same-origin authenticated no-redirect OkHttpClient for NVR clip streams hosted behind Home Assistant. */
    fun buildClipDataSourceClient(): OkHttpClient =
        TvHaDataFetchers.buildClipDataSourceClient(_state.value.activeUrl, store.llatToken(), noRedirectHttp)

    private fun selectReachableBaseUrl(cfg: TvConnectionConfig, token: String): String? =
        TvHaDataFetchers.selectReachableBaseUrl(cfg, token, noRedirectHttp)

    private suspend fun rpc(ws: WebSocket, type: String, extra: Map<String, JsonElement> = emptyMap()): JsonElement {
        val id = ids.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred
        val payload = buildJsonObject {
            put("id", id)
            put("type", type)
            for ((k, v) in extra) put(k, v)
        }.toString()
        ws.send(payload)
        return withTimeout(10_000L) { deferred.await() }
    }

    private suspend fun fetchSharedConfigWithStatus(ws: WebSocket): Pair<TvSharedHomeConfig, Boolean> =
        TvHaDataFetchers.fetchSharedConfigWithStatus(json) { t, ex -> rpc(ws, t, ex) }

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

    private fun parseUser(el: JsonElement?): TvHaUser? = TvHaRegistryParser.parseUser(el)

    private fun applyCompressedEntityEvent(ev: JsonObject) {
        val rawBase = if (replaceOnNextEntityEvent) {
            emptyMap()
        } else {
            rawEntities.mapValues { (id, e) -> com.houseconsole.core.ha.RawDeltaEntity(id, e.state, e.attrs, e.lastChangedSec) }
        }
        val replaceAll = replaceOnNextEntityEvent
        replaceOnNextEntityEvent = false
        val updated = com.houseconsole.core.ha.CoreHaDeltaSync.applyCompressedDelta(rawBase, ev, replaceAll = replaceAll)
        rawEntities = updated.mapValues { (id, r) -> TvEntity(id, r.state, r.attrs, r.lastChangedSec) }
        publishVisibleState()
    }

    private fun publishVisibleState() {
        _state.value = TvHaDataFetchers.computeVisibleState(_state.value, rawEntities, rawAreas, rawAreaOf, rawHidden, rawLabelsOf)
    }

    private suspend fun refreshForecasts(ws: WebSocket) {
        val weatherId = _state.value.sharedConfig.entities.weatherEntity.takeIf { it.isNotBlank() }
            ?: rawEntities.values.firstOrNull { it.domain == "weather" }?.id
            ?: return
        val list = TvHaDataFetchers.fetchForecasts(weatherId) { t, ex -> rpc(ws, t, ex) }
        if (list.isNotEmpty()) {
            _state.value = _state.value.copy(forecasts = list)
        }
    }

    private fun refreshCalendars(baseUrl: String, token: String) {
        val st = _state.value
        val allowCal = st.isAdmin || (st.policyReady && !st.forcedKidMode && (st.activePolicy == null || com.houseconsole.core.ha.SpaceMigration.SUBVIEW_CALENDAR in com.houseconsole.core.ha.RoleAccessControl.allowedSubViews(st.activePolicy.toCore())))
        if (!allowCal) {
            if (st.calendarEvents.isNotEmpty()) _state.value = st.copy(calendarEvents = emptyList())
            return
        }
        val calIds = st.visibleEntities.values.filter { it.domain == "calendar" }.map { it.id }.take(3)
        if (calIds.isEmpty()) return
        val events = TvHaDataFetchers.fetchCalendars(calIds, baseUrl, token, _state.value.homeZone, noRedirectHttp, json)
        if (events.isNotEmpty()) {
            _state.value = _state.value.copy(calendarEvents = events)
        }
    }

    private fun isCameraAllowed(cameraEntityId: String): Boolean {
        val st = _state.value
        if (st.isAdmin) return true
        if (!st.policyReady) return false
        if (st.forcedKidMode) return false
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
        val ws = socket ?: return@withContext false
        TvHaDataFetchers.callService(_state.value, domain, service, entityId, data, hasWs = true) { t, ex -> rpc(ws, t, ex) }
    }

    /** Fetches an image (camera snapshot or media album artwork) strictly from the active HA origin. */
    suspend fun proxyImage(path: String): ByteArray? = withContext(Dispatchers.IO) {
        TvHaDataFetchers.proxyImage(_state.value.activeUrl, store.llatToken(), path, ::isCameraAllowed, noRedirectHttp)
    }

    /** Requests a live HLS stream URL for a camera from Home Assistant (`camera/stream`). */
    suspend fun fetchCameraHlsUrl(cameraEntityId: String): String? = withContext(Dispatchers.IO) {
        if (!isCameraAllowed(cameraEntityId)) return@withContext null
        val ws = socket ?: return@withContext null
        TvHaDataFetchers.fetchCameraHlsUrl(cameraEntityId, _state.value.activeUrl) { t, ex -> rpc(ws, t, ex) }
    }

    /** Loads 24h NVR / Frigate recorded clips for an allowed camera on Google TV. */
    suspend fun loadNvrClips(
        cameraEntityId: String,
        cameraName: String,
        nowMs: Long = System.currentTimeMillis(),
    ): List<com.houseconsole.core.ha.CoreNvrEventClip> = withContext(Dispatchers.IO) {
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
            hasWs = socket != null,
            rpc = { t, ex -> rpc(socket!!, t, ex) },
            nowMs = nowMs,
        )
    }

    private companion object {
        const val TAG = "TvHaClient"
    }
}

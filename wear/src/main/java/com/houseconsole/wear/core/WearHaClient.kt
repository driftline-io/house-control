package com.houseconsole.wear.core

import android.util.Log
import com.houseconsole.wear.BuildConfig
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

enum class WearLinkState { Offline, Connecting, Online }

data class WearAssistReply(val speech: String, val success: Boolean)

data class WearLiveState(
    val link: WearLinkState = WearLinkState.Offline,
    val activeUrl: String = "",
    val entities: Map<String, WearEntity> = emptyMap(),
    val visibleEntities: Map<String, WearEntity> = emptyMap(),
    val areas: List<WearArea> = emptyList(),
    val visibleAreas: List<WearArea> = emptyList(),
    val areaOf: Map<String, String> = emptyMap(),
    val labelsOf: Map<String, Set<String>> = emptyMap(),
    val currentUser: WearHaUser? = null,
    val sharedConfig: WearSharedHomeConfig = WearSharedHomeConfig(),
    val activePolicy: WearUserAccessPolicy? = null,
    val personRole: WearPersonRole = WearPersonRole.UNSPECIFIED,
    val policyReady: Boolean = false,
    val homeZone: ZoneId = ZoneId.systemDefault(),
    val isFahrenheit: Boolean = false,
    val isImperialDistance: Boolean = false,
    val haBrainState: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot? = null,
    val error: String? = null,
) {
    val isAdmin: Boolean get() = currentUser?.isAdmin == true
    val forcedKidMode: Boolean get() = !isAdmin && personRole == WearPersonRole.CHILD
    val isLockedDown: Boolean get() = forcedKidMode || (!isAdmin && !policyReady)
    val isRestricted: Boolean get() = activePolicy != null || isLockedDown
    val homeName: String
        get() = sharedConfig.homeName.ifBlank {
            entities["zone.home"]?.name?.takeIf { it.isNotBlank() && !it.equals("Home", ignoreCase = true) }
                ?: "House Control"
        }
}

/**
 * Direct Home Assistant WebSocket + REST client for Wear OS.
 * Connects straight to HA over Wi-Fi/LTE (LAN probe with HTTPS remote failover), enforces non-local
 * HTTPS, supports both LLAT and OAuth refresh-token sessions, and applies HA user access policies.
 */
class WearHaClient(
    private val scope: CoroutineScope,
    private val store: WearConfigStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !WearUrlPolicy.isLocalAddress(req.url.toString())) {
                throw IOException("Blocked cleartext HTTP request to non-local host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    private val noRedirectHttp: OkHttpClient = http.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val _state = MutableStateFlow(WearLiveState())
    val state: StateFlow<WearLiveState> = _state.asStateFlow()

    private val _haBrainActive = MutableStateFlow(false)
    val haBrainActive: StateFlow<Boolean> = _haBrainActive.asStateFlow()

    private val _haBrainState = MutableStateFlow<com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?>(null)
    val haBrainState: StateFlow<com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?> = _haBrainState.asStateFlow()

    private val tokenMutex = Mutex()
    @Volatile private var accessToken: String? = store.cachedAccessToken()
    @Volatile private var accessExpiresAtMs: Long = 0L

    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val eventSubs = ConcurrentHashMap<Int, (JsonObject) -> Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var entitySubId = -1
    @Volatile private var replaceOnNextEntityEvent = false
    @Volatile private var lastGlanceUpdateMs = 0L
    private var rawEntities: Map<String, WearEntity> = emptyMap()
    private var rawAreas: List<WearArea> = emptyList()
    private var rawAreaOf: Map<String, String> = emptyMap()
    private var rawHidden: Set<String> = emptySet()
    private var rawLabelsOf: Map<String, Set<String>> = emptyMap()
    private var loopJob: Job? = null
    private var wakeChannel = Channel<Unit>(Channel.CONFLATED)

    fun start() {
        if (loopJob?.isActive == true) {
            wakeChannel.trySend(Unit)
            return
        }
        loopJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 1_500L
            while (true) {
                if (!store.hasCredentials() || !store.currentConfig.hasHaUrl) {
                    _state.value = _state.value.copy(link = WearLinkState.Offline)
                    wakeChannel.receive()
                    continue
                }
                val startAt = System.currentTimeMillis()
                try {
                    runSession()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (BuildConfig.DEBUG) Log.w(TAG, "session ended: ${e.message}")
                    _state.value = _state.value.copy(error = e.message)
                }
                _state.value = _state.value.copy(link = WearLinkState.Offline)
                if (System.currentTimeMillis() - startAt > 15_000L) backoffMs = 1_500L
                val wait = backoffMs
                backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
                kotlinx.coroutines.withTimeoutOrNull(wait) {
                    wakeChannel.receive()
                }
            }
        }
    }

    fun reconnect() {
        socket?.close(1000, "reconnect")
        if (loopJob?.isActive != true) start() else wakeChannel.trySend(Unit)
    }

    fun stopAndClear() {
        loopJob?.cancel()
        loopJob = null
        socket?.close(1000, "signout")
        socket = null
        pending.values.forEach { it.cancel() }
        pending.clear()
        eventSubs.clear()
        accessToken = null
        accessExpiresAtMs = 0L
        rawEntities = emptyMap()
        rawAreas = emptyList()
        rawAreaOf = emptyMap()
        rawHidden = emptySet()
        rawLabelsOf = emptyMap()
        _state.value = WearLiveState()
    }

    suspend fun testConnection(baseUrl: String, token: String): Result<String> = withContext(Dispatchers.IO) {
        val base = WearUrlPolicy.normalizeUrl(baseUrl, defaultHttps = !WearUrlPolicy.isLocalAddress(baseUrl))
        val clean = token.trim()
        if (base.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a Home Assistant URL"))
        if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Enter a Long-Lived Token"))
        runCatching {
            val req = Request.Builder()
                .url("$base/api/config")
                .header("Authorization", "Bearer $clean")
                .build()
            noRedirectHttp.newCall(req).execute().use { res ->
                if (res.code == 401) error("Token rejected (HTTP 401)")
                if (!res.isSuccessful) error("HTTP ${res.code}")
                val body = res.body.string()
                val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                obj?.str("location_name")?.takeIf { it.isNotBlank() } ?: "Home Assistant"
            }
        }
    }

    suspend fun callService(
        domain: String,
        service: String,
        entityIds: List<String> = emptyList(),
        data: JsonObject = JsonObject(emptyMap()),
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cur = _state.value
            if (!cur.isAdmin && !cur.policyReady) {
                throw SecurityException("Access policy is still loading")
            }
            val explicitlyAllowed = entityIds.isNotEmpty() && entityIds.all { eid ->
                cur.activePolicy?.allowedEntitiesByArea?.values?.any { eid in it } == true
            }
            if (SensitiveActionPolicy.isBlockedForRestrictedSession(domain, service, cur.isRestricted, explicitlyAllowed)) {
                throw SecurityException("Restricted for this household account")
            }
            if (cur.isRestricted) {
                if (entityIds.isEmpty()) {
                    if (domain != "tts") throw SecurityException("Domain-wide action $domain.$service is restricted")
                } else {
                    for (id in entityIds) {
                        if (id.equals("all", ignoreCase = true) || id !in cur.visibleEntities) {
                            throw SecurityException("Device is outside this user's access policy")
                        }
                    }
                }
            }
            val targetObj = if (entityIds.isNotEmpty()) {
                buildJsonObject {
                    if (entityIds.size == 1) put("entity_id", entityIds.first())
                    else put("entity_id", JsonArray(entityIds.map { JsonPrimitive(it) }))
                }
            } else null

            callWs(
                "call_service",
                buildJsonObject {
                    put("domain", domain)
                    put("service", service)
                    if (data.isNotEmpty()) put("service_data", data)
                    if (targetObj != null) put("target", targetObj)
                },
            )
            Unit
        }
    }

    /**
     * Executes a service call using WebSocket if already connected, or falls back to HA's
     * REST `/api/services/{domain}/{service}` endpoint for quick watch Tile actions when sleeping.
     * Enforces identical fail-closed access policy & restricted-mode checks before dispatching.
     */
    suspend fun callServiceOrRest(
        domain: String,
        service: String,
        entityIds: List<String> = emptyList(),
        data: JsonObject = JsonObject(emptyMap()),
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (socket != null) {
            return@withContext callService(domain, service, entityIds, data)
        }
        runCatching {
            val cur = _state.value
            if (!cur.isAdmin && !cur.policyReady) {
                throw SecurityException("Access policy is still loading")
            }
            val explicitlyAllowed = entityIds.isNotEmpty() && entityIds.all { eid ->
                cur.activePolicy?.allowedEntitiesByArea?.values?.any { eid in it } == true
            }
            if (SensitiveActionPolicy.isBlockedForRestrictedSession(domain, service, cur.isRestricted, explicitlyAllowed)) {
                throw SecurityException("Restricted for this household account")
            }
            if (cur.isRestricted) {
                if (entityIds.isEmpty()) {
                    if (domain != "tts") throw SecurityException("Domain-wide action $domain.$service is restricted")
                } else {
                    for (id in entityIds) {
                        if (id.equals("all", ignoreCase = true) || id !in cur.visibleEntities) {
                            throw SecurityException("Device is outside this user's access policy")
                        }
                    }
                }
            }
            if (entityIds.any { it.equals("all", ignoreCase = true) }) {
                throw SecurityException("Domain-wide action blocked when restricted or offline")
            }
            val base = cur.activeUrl.ifBlank { resolveActiveHaUrl() }
            if (base.isBlank()) throw IllegalStateException("Home Assistant offline")
            if (!WearUrlPolicy.isLocalAddress(base) && !base.startsWith("https://", ignoreCase = true)) {
                throw IOException("Remote commands require HTTPS")
            }
            val tok = validToken(base)
            val bodyJson = buildJsonObject {
                if (entityIds.size == 1) put("entity_id", entityIds.first())
                else if (entityIds.isNotEmpty()) put("entity_id", JsonArray(entityIds.map { JsonPrimitive(it) }))
                for ((k, v) in data) put(k, v)
            }.toString()
            val req = Request.Builder()
                .url("$base/api/services/$domain/$service")
                .header("Authorization", "Bearer $tok")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            noRedirectHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
            }
        }
    }

    /** Sends a quick spoken reply to the configured doorbell speaker, reply script, or broadcast script. */
    suspend fun sendDoorbellQuickReply(message: String, overrideSpeakerId: String = ""): Result<Unit> = withContext(Dispatchers.IO) {
        val clean = message.trim()
        if (clean.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Empty message"))
        val cur = _state.value
        val ec = cur.sharedConfig.entities
        val ents = cur.visibleEntities
        val replyScript = ec.doorbellReplyScript.takeIf { it.isNotBlank() && it in ents }
        if (replyScript != null) {
            return@withContext callService(
                "script",
                "turn_on",
                listOf(replyScript),
                buildJsonObject { put("variables", buildJsonObject { put("message", clean) }) },
            )
        }
        val speakerId = overrideSpeakerId.takeIf { it.isNotBlank() && it in ents }
            ?: ec.doorbellSpeaker.takeIf { it.isNotBlank() && it in ents }
        if (speakerId != null) {
            val ttsId = ents.values.firstOrNull { it.domain == "tts" && it.available }?.id
            if (ttsId != null) {
                return@withContext callService(
                    "tts",
                    "speak",
                    listOf(ttsId),
                    buildJsonObject {
                        put("media_player_entity_id", speakerId)
                        put("message", clean)
                    },
                )
            }
        }
        val broadcastId = ec.broadcastScript.takeIf { it.isNotBlank() && it in ents }
        if (broadcastId != null) {
            return@withContext callService(
                "script",
                "turn_on",
                listOf(broadcastId),
                buildJsonObject { put("variables", buildJsonObject { put("message", clean) }) },
            )
        }
        Result.failure(IllegalStateException("No doorbell speaker or script configured"))
    }

    suspend fun runAssist(text: String): WearAssistReply = withContext(Dispatchers.IO) {
        val ws = socket ?: return@withContext WearAssistReply("Not connected to Home Assistant.", false)
        WearHaGlanceBuilder.runAssist(text, _state.value.isRestricted, { ws.send(it) }, ids, pending, eventSubs)
    }

    private fun resolveActiveHaUrl(): String = WearHaGlanceBuilder.resolveActiveHaUrl(store, noRedirectHttp)

    private suspend fun validToken(activeBase: String): String = tokenMutex.withLock {
        store.llatToken()?.let { return it }
        accessToken?.let { tok ->
            if (System.currentTimeMillis() < accessExpiresAtMs - 60_000L) return tok
        }
        val (next, expiry) = WearHaGlanceBuilder.fetchAndRefreshToken(store, noRedirectHttp, json, activeBase)
        accessToken = next
        accessExpiresAtMs = expiry
        next
    }

    private suspend fun runSession() {
        val base = resolveActiveHaUrl()
        if (base.isBlank()) {
            _state.value = _state.value.copy(link = WearLinkState.Offline)
            return
        }
        _state.value = _state.value.copy(link = WearLinkState.Connecting, activeUrl = base, error = null)
        val wsUrl = base.replaceFirst("http", "ws") + "/api/websocket"
        val inbox = Channel<String>(Channel.UNLIMITED)
        val ws = http.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(text) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { inbox.close() }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { inbox.close(t) }
            },
        )
        try {
            for (text in inbox) {
                val parsed = json.parseToJsonElement(text)
                val msgs = if (parsed is JsonArray) parsed.map { it.jsonObject } else listOf(parsed.jsonObject)
                for (m in msgs) handleWsMessage(ws, base, m)
            }
        } finally {
            ws.cancel()
            if (socket === ws) socket = null
            pending.values.forEach { it.completeExceptionally(IOException("Connection lost")) }
            pending.clear()
            eventSubs.clear()
            _haBrainActive.value = false
            _haBrainState.value = null
        }
    }

    private suspend fun handleWsMessage(ws: WebSocket, activeBase: String, m: JsonObject) {
        when (m.str("type")) {
            "auth_required" -> {
                val tok = validToken(activeBase)
                ws.send(buildJsonObject { put("type", "auth"); put("access_token", tok) }.toString())
            }
            "auth_invalid" -> {
                accessToken = null
                accessExpiresAtMs = 0L
                store.saveCachedAccessToken(null)
                ws.close(1000, "auth_invalid")
            }
            "auth_ok" -> {
                socket = ws
                _state.value = _state.value.copy(link = WearLinkState.Online, error = null)
                scope.launch(Dispatchers.IO) {
                    runCatching { bootstrapSession() }
                        .onFailure { if (BuildConfig.DEBUG) Log.w(TAG, "bootstrap: ${it.message}") }
                }
            }
            "result" -> {
                val id = m["id"]?.jsonPrimitive?.intOrNull ?: return
                val deferred = pending[id] ?: return
                if ((m["success"] as? JsonPrimitive)?.content == "true") {
                    deferred.complete(m["result"] ?: JsonObject(emptyMap()))
                } else {
                    deferred.completeExceptionally(IllegalStateException(m["error"]?.asObj()?.str("message") ?: "HA refused"))
                }
            }
            "event" -> {
                val evId = m["id"]?.jsonPrimitive?.intOrNull
                val ev = m["event"]?.asObj() ?: return
                if (evId == entitySubId) {
                    val base = if (replaceOnNextEntityEvent) {
                        replaceOnNextEntityEvent = false
                        emptyMap()
                    } else rawEntities
                    rawEntities = WearHaDeltaParser.applyCompressedDelta(base, ev)
                    publishSnapshot()
                } else if (evId != null) {
                    eventSubs[evId]?.invoke(ev)
                }
            }
        }
    }

    private suspend fun bootstrapSession() {
        // Subscribe to compressed entity stream
        val subId = ids.getAndIncrement()
        entitySubId = subId
        replaceOnNextEntityEvent = true
        val done = CompletableDeferred<JsonElement>()
        pending[subId] = done
        socket?.send(buildJsonObject { put("id", subId); put("type", "subscribe_entities") }.toString())
        withTimeout(10_000) { done.await() }
        pending.remove(subId)

        // Load shared household config + registry from HA Lovelace storage (fail-closed on transient RPC failures)
        val wsAtStart = socket
        val (userAndCfg, regAndReady) = WearHaGlanceBuilder.fetchInitialPolicyAndRegistry(
            callWs = { type, extra -> callWs(type, extra) },
            json = json,
            defaultHomeName = store.currentConfig.homeName,
        )
        val (user, shared) = userAndCfg
        val (reg, ready) = regAndReady
        rawAreas = reg.areas
        rawHidden = reg.hidden
        rawAreaOf = reg.areaOf
        rawLabelsOf = reg.labelsOf

        _state.value = _state.value.copy(
            currentUser = user,
            sharedConfig = shared,
            homeZone = reg.homeZone,
            isFahrenheit = reg.isFahrenheit,
            isImperialDistance = reg.isImperialDistance,
            policyReady = ready,
        )
        publishSnapshot(forceGlance = true)
        if (user != null && !ready) {
            scope.launch(Dispatchers.IO) {
                delay(2_500L)
                if (socket === wsAtStart && !_state.value.policyReady) {
                    WearHaGlanceBuilder.retryPolicyAndRegistry(
                        callWs = { type, extra -> callWs(type, extra) },
                        json = json,
                        fallbackConfig = _state.value.sharedConfig,
                    )?.let { (effectiveCfg, retryReg, readyOk) ->
                        rawAreas = retryReg.areas
                        rawHidden = retryReg.hidden
                        rawAreaOf = retryReg.areaOf
                        rawLabelsOf = retryReg.labelsOf
                        _state.value = _state.value.copy(
                            sharedConfig = effectiveCfg,
                            homeZone = retryReg.homeZone,
                            isFahrenheit = retryReg.isFahrenheit,
                            isImperialDistance = retryReg.isImperialDistance,
                            policyReady = readyOk,
                        )
                        publishSnapshot(forceGlance = true)
                    }
                }
            }
        }
        subscribeLiveConfigAndBrain()
    }

    private suspend fun fetchSharedConfigOnly(): WearSharedHomeConfig? =
        WearHaGlanceBuilder.fetchSharedConfig({ type, extra -> callWs(type, extra) }, json)

    private suspend fun subscribeLiveConfigAndBrain() {
        val nextId = { ids.getAndIncrement() }
        val sendTxt: (String) -> Unit = { txt -> socket?.send(txt) }
        val reloadShared: suspend () -> Unit = {
            fetchSharedConfigOnly()?.let { updated ->
                _state.value = _state.value.copy(sharedConfig = updated)
                publishSnapshot(forceGlance = true)
            }
        }
        com.houseconsole.core.ha.HaBrainSubscription.registerLovelaceRefresh(
            nextId, pending, eventSubs, sendTxt, WearSyncContract.HA_CONFIG_STORAGE_URL_PATH, scope, reloadShared,
        )
        com.houseconsole.core.ha.HaBrainSubscription.probeAndSubscribe(
            pingRpc = { callWs(com.houseconsole.core.ha.HouseControlProtocol.CMD_PING); true },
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

    private fun publishSnapshot(forceGlance: Boolean = false) {
        val next = WearHaGlanceBuilder.computeLiveSnapshot(_state.value, rawEntities, rawAreas, rawAreaOf, rawHidden, rawLabelsOf)
        _state.value = next
        val now = System.currentTimeMillis()
        if (forceGlance || now - lastGlanceUpdateMs > 20_000L) {
            lastGlanceUpdateMs = now
            store.saveGlance(buildGlance(next))
        }
    }

    private fun buildGlance(s: WearLiveState): WearGlanceSnapshot = WearHaGlanceBuilder.buildGlance(s)

    private suspend fun callWs(type: String, extra: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 10_000L): JsonElement {
        val ws = socket ?: throw IOException("Not connected to Home Assistant")
        val id = ids.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred
        try {
            val payload = buildJsonObject { put("id", id); put("type", type); extra.forEach { (k, v) -> put(k, v) } }
            ws.send(payload.toString())
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
    private fun JsonElement.asArr(): JsonArray? = this as? JsonArray
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }

    private companion object {
        const val TAG = "WearHaClient"
    }
}

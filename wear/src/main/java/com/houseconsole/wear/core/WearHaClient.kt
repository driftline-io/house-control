package com.houseconsole.wear.core

import android.util.Log
import com.houseconsole.app.core.SharedHaHttpFactory
import com.houseconsole.app.core.SharedTlsPinStore
import com.houseconsole.app.core.SharedTofuTlsManager
import com.houseconsole.app.ha.SharedHaWsEngine
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.HouseControlProtocol
import com.houseconsole.wear.BuildConfig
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZoneId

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
    val haBrainState: HouseControlProtocol.StateSnapshot? = null,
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
 * Powered by `:core-transport`'s pin-first TLS, HTTP factory, and shared WebSocket engine.
 */
class WearHaClient(
    private val scope: CoroutineScope,
    private val store: WearConfigStore,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val tlsManager = SharedTofuTlsManager(SharedTlsPinStore(store.secrets))

    private val http: OkHttpClient = SharedHaHttpFactory.buildClient(
        tlsManager = tlsManager,
        isLocalUrl = WearUrlPolicy::isLocalAddress,
    )
    private val noRedirectHttp: OkHttpClient = SharedHaHttpFactory.buildNoRedirectClient(http)
    private val wsEngine = SharedHaWsEngine(http, json)

    private val _state = MutableStateFlow(WearLiveState())
    val state: StateFlow<WearLiveState> = _state.asStateFlow()

    private val _haBrainActive = MutableStateFlow(false)
    val haBrainActive: StateFlow<Boolean> = _haBrainActive.asStateFlow()

    private val _haBrainState = MutableStateFlow<HouseControlProtocol.StateSnapshot?>(null)
    val haBrainState: StateFlow<HouseControlProtocol.StateSnapshot?> = _haBrainState.asStateFlow()

    private val tokenMutex = Mutex()
    @Volatile private var accessToken: String? = store.cachedAccessToken()
    @Volatile private var accessExpiresAtMs: Long = 0L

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
                kotlinx.coroutines.withTimeoutOrNull(wait) { wakeChannel.receive() }
            }
        }
    }

    fun reconnect() {
        wsEngine.close("reconnect")
        if (loopJob?.isActive != true) start() else wakeChannel.trySend(Unit)
    }

    fun stopAndClear() {
        loopJob?.cancel()
        loopJob = null
        wsEngine.close("signout")
        tlsManager.sharedPinStore.clearInMemory()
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

    private fun enforcePolicy(cur: WearLiveState, domain: String, service: String, entityIds: List<String>) {
        if (!cur.isAdmin && !cur.policyReady) throw SecurityException("Access policy is still loading")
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
    }

    suspend fun callService(
        domain: String,
        service: String,
        entityIds: List<String> = emptyList(),
        data: JsonObject = JsonObject(emptyMap()),
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            enforcePolicy(_state.value, domain, service, entityIds)
            val targetObj = if (entityIds.isNotEmpty()) {
                buildJsonObject {
                    if (entityIds.size == 1) put("entity_id", entityIds.first())
                    else put("entity_id", JsonArray(entityIds.map { JsonPrimitive(it) }))
                }
            } else null
            wsEngine.rpc(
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

    /** Executes via WebSocket if connected, else falls back to HA REST `/api/services` for sleeping Tiles. */
    suspend fun callServiceOrRest(
        domain: String,
        service: String,
        entityIds: List<String> = emptyList(),
        data: JsonObject = JsonObject(emptyMap()),
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (wsEngine.isConnected) return@withContext callService(domain, service, entityIds, data)
        runCatching {
            val cur = _state.value
            enforcePolicy(cur, domain, service, entityIds)
            if (entityIds.any { it.equals("all", ignoreCase = true) }) {
                throw SecurityException("Domain-wide action blocked when restricted or offline")
            }
            val base = cur.activeUrl.ifBlank { resolveActiveHaUrl() }
            val tok = validToken(base)
            SharedHaWsEngine.callRestService(
                noRedirectHttp = noRedirectHttp,
                baseUrl = base,
                token = tok,
                domain = domain,
                service = service,
                entityIds = entityIds,
                data = data,
                isLocalUrl = WearUrlPolicy::isLocalAddress,
            ).getOrThrow()
        }
    }

    suspend fun answerAlertCall(callId: String, deviceId: String = "wear"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.answerAlertCall(callId, deviceId) } }

    suspend fun declineAlertCall(callId: String, deviceId: String = "wear"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.declineAlertCall(callId, deviceId) } }

    suspend fun hangupAlertCall(callId: String, deviceId: String = "wear"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) { runCatching { wsEngine.hangupAlertCall(callId, deviceId) } }

    suspend fun runAlertAction(callId: String, actionId: String, deviceId: String = "wear"): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> =
        withContext(Dispatchers.IO) {
            if (_state.value.isLockedDown) return@withContext Result.failure(SecurityException("Restricted session"))
            runCatching { wsEngine.runAlertAction(callId, deviceId, actionId) }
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
                "script", "turn_on", listOf(replyScript),
                buildJsonObject { put("variables", buildJsonObject { put("message", clean) }) },
            )
        }
        val speakerId = overrideSpeakerId.takeIf { it.isNotBlank() && it in ents }
            ?: ec.doorbellSpeaker.takeIf { it.isNotBlank() && it in ents }
        if (speakerId != null) {
            val ttsId = ents.values.firstOrNull { it.domain == "tts" && it.available }?.id
            if (ttsId != null) {
                return@withContext callService(
                    "tts", "speak", listOf(ttsId),
                    buildJsonObject { put("media_player_entity_id", speakerId); put("message", clean) },
                )
            }
        }
        val broadcastId = ec.broadcastScript.takeIf { it.isNotBlank() && it in ents }
        if (broadcastId != null) {
            return@withContext callService(
                "script", "turn_on", listOf(broadcastId),
                buildJsonObject { put("variables", buildJsonObject { put("message", clean) }) },
            )
        }
        Result.failure(IllegalStateException("No doorbell speaker or script configured"))
    }

    suspend fun runAssist(text: String): WearAssistReply = withContext(Dispatchers.IO) {
        if (!wsEngine.isConnected) return@withContext WearAssistReply("Not connected to Home Assistant.", false)
        WearHaGlanceBuilder.runAssist(
            text = text,
            isRestricted = _state.value.isRestricted,
            sendText = { wsEngine.sendRaw(it) },
            ids = wsEngine.idCounter(),
            pending = wsEngine.pendingMap(),
            eventSubs = wsEngine.eventSubsMap(),
        )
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
        wsEngine.connectAndRun(
            wsUrl = wsUrl,
            tokenProvider = { validToken(base) },
            onAuthOk = { engine ->
                _state.value = _state.value.copy(link = WearLinkState.Online, error = null)
                scope.launch(Dispatchers.IO) {
                    runCatching { bootstrapSession(engine) }
                        .onFailure { if (BuildConfig.DEBUG) Log.w(TAG, "bootstrap: ${it.message}") }
                }
            },
            onAuthInvalid = {
                accessToken = null
                accessExpiresAtMs = 0L
                store.saveCachedAccessToken(null)
            },
            onEntityEvent = { ev, replaceAll ->
                val baseEntities = if (replaceAll) emptyMap() else rawEntities
                rawEntities = WearHaDeltaParser.applyCompressedDelta(baseEntities, ev)
                publishSnapshot()
            },
            onSessionClosed = {
                _haBrainActive.value = false
                _haBrainState.value = null
            },
        )
    }

    private suspend fun bootstrapSession(engine: SharedHaWsEngine) {
        val (userAndCfg, regAndReady) = WearHaGlanceBuilder.fetchInitialPolicyAndRegistry(
            callWs = { type, extra -> engine.rpc(type, extra) },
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

        engine.subscribeEntities()
        if (user != null && !ready) {
            scope.launch(Dispatchers.IO) {
                delay(2_500L)
                if (engine.isConnected && !_state.value.policyReady) {
                    WearHaGlanceBuilder.retryPolicyAndRegistry(
                        callWs = { type, extra -> engine.rpc(type, extra) },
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
        engine.subscribeHaBrainAndLovelace(
            scope = scope,
            lovelaceUrlPath = WearSyncContract.HA_CONFIG_STORAGE_URL_PATH,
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
                WearHaGlanceBuilder.fetchSharedConfig({ type, extra -> engine.rpc(type, extra) }, json)?.let { updated ->
                    _state.value = _state.value.copy(sharedConfig = updated)
                    publishSnapshot(forceGlance = true)
                }
            },
        )
    }

    private fun publishSnapshot(forceGlance: Boolean = false) {
        val next = WearHaGlanceBuilder.computeLiveSnapshot(_state.value, rawEntities, rawAreas, rawAreaOf, rawHidden, rawLabelsOf)
        _state.value = next
        val now = System.currentTimeMillis()
        if (forceGlance || now - lastGlanceUpdateMs > 20_000L) {
            lastGlanceUpdateMs = now
            store.saveGlance(WearHaGlanceBuilder.buildGlance(next))
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }

    private companion object {
        const val TAG = "WearHaClient"
    }
}

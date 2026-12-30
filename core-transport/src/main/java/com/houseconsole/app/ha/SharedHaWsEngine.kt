package com.houseconsole.app.ha

import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.HaBrainSubscription
import com.houseconsole.core.ha.HaUrlPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unified Home Assistant WebSocket RPC, entity delta subscription, HA Brain subscription,
 * alert-call action RPC, and REST service-call engine shared by `:tv` and `:wear`.
 */
class SharedHaWsEngine(
    private val http: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val eventSubs = ConcurrentHashMap<Int, (JsonObject) -> Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var entitySubId = -1
    @Volatile private var replaceOnNextEntityEvent = false

    val isConnected: Boolean get() = socket != null
    val activeSocket: WebSocket? get() = socket

    fun nextId(): Int = ids.getAndIncrement()
    fun pendingMap(): ConcurrentHashMap<Int, CompletableDeferred<JsonElement>> = pending
    fun eventSubsMap(): ConcurrentHashMap<Int, (JsonObject) -> Unit> = eventSubs
    fun idCounter(): AtomicInteger = ids

    fun sendRaw(text: String): Boolean = socket?.send(text) == true

    fun close(reason: String = "close") {
        runCatching { socket?.close(1000, reason) }
        socket = null
    }

    suspend fun connectAndRun(
        wsUrl: String,
        tokenProvider: suspend () -> String,
        onAuthOk: suspend (SharedHaWsEngine) -> Unit,
        onAuthInvalid: () -> Unit = {},
        onEntityEvent: (JsonObject, Boolean) -> Unit,
        onSessionClosed: () -> Unit = {},
    ) {
        val inbox = Channel<String>(Channel.UNLIMITED)
        val ws = http.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    inbox.trySend(text)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    inbox.close()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    inbox.close(t)
                }
            },
        )
        var authJobDone = false
        try {
            for (text in inbox) {
                val parsed = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
                val msgs = if (parsed is JsonArray) parsed.mapNotNull { it as? JsonObject } else listOfNotNull(parsed as? JsonObject)
                for (m in msgs) {
                    when ((m["type"] as? JsonPrimitive)?.content) {
                        "auth_required" -> {
                            val tok = tokenProvider()
                            ws.send(buildJsonObject { put("type", "auth"); put("access_token", tok) }.toString())
                        }
                        "auth_invalid" -> {
                            val msg = (m["message"] as? JsonPrimitive)?.content ?: "Authentication rejected"
                            onAuthInvalid()
                            ws.close(1000, "auth_invalid")
                            throw IOException(msg)
                        }
                        "auth_ok" -> {
                            socket = ws
                            authJobDone = true
                            onAuthOk(this)
                        }
                        "result" -> {
                            val id = (m["id"] as? JsonPrimitive)?.intOrNull ?: continue
                            val deferred = pending.remove(id) ?: continue
                            if ((m["success"] as? JsonPrimitive)?.content == "true") {
                                deferred.complete(m["result"] ?: JsonObject(emptyMap()))
                            } else {
                                val errMsg = (m["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.content ?: "HA error"
                                deferred.completeExceptionally(IOException(errMsg))
                            }
                        }
                        "event" -> {
                            val id = (m["id"] as? JsonPrimitive)?.intOrNull ?: continue
                            val ev = m["event"] as? JsonObject ?: continue
                            if (id == entitySubId) {
                                val replace = replaceOnNextEntityEvent
                                replaceOnNextEntityEvent = false
                                onEntityEvent(ev, replace)
                            } else {
                                eventSubs[id]?.invoke(ev)
                            }
                        }
                    }
                }
            }
            if (!authJobDone) throw IOException("WebSocket closed before authentication completed")
        } finally {
            pending.values.forEach { it.completeExceptionally(IOException("Connection lost")) }
            pending.clear()
            eventSubs.clear()
            entitySubId = -1
            runCatching { ws.close(1000, "done") }
            if (socket === ws) socket = null
            onSessionClosed()
        }
    }

    suspend fun rpc(
        type: String,
        extra: JsonObject = JsonObject(emptyMap()),
        timeoutMs: Long = 10_000L,
    ): JsonElement {
        val ws = socket ?: throw IOException("Not connected to Home Assistant")
        val id = ids.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred
        try {
            val payload = buildJsonObject {
                put("id", id)
                put("type", type)
                extra.forEach { (k, v) -> put(k, v) }
            }.toString()
            ws.send(payload)
            return withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    suspend fun rpc(
        type: String,
        extra: Map<String, JsonElement>,
        timeoutMs: Long = 10_000L,
    ): JsonElement = rpc(type, JsonObject(extra), timeoutMs)

    suspend fun subscribeEntities(timeoutMs: Long = 10_000L) {
        val ws = socket ?: throw IOException("Not connected to Home Assistant")
        val subId = ids.getAndIncrement()
        entitySubId = subId
        replaceOnNextEntityEvent = true
        val deferred = CompletableDeferred<JsonElement>()
        pending[subId] = deferred
        try {
            ws.send(buildJsonObject { put("id", subId); put("type", "subscribe_entities") }.toString())
            withTimeout(timeoutMs) { deferred.await() }
        } finally {
            pending.remove(subId)
        }
    }

    suspend fun subscribeHaBrainAndLovelace(
        scope: CoroutineScope,
        lovelaceUrlPath: String = HouseControlProtocol.HA_CONFIG_STORAGE_URL_PATH,
        onActiveChanged: (Boolean) -> Unit,
        onSnapshot: (HouseControlProtocol.StateSnapshot) -> Unit,
        onDelta: (HouseControlProtocol.DeltaEvent) -> Unit,
        onSharedConfigReloadNeeded: suspend () -> Unit,
    ) {
        val nextId = { ids.getAndIncrement() }
        val sendTxt: (String) -> Unit = { txt -> socket?.send(txt) }
        HaBrainSubscription.registerLovelaceRefresh(
            nextId, pending, eventSubs, sendTxt, lovelaceUrlPath, scope, onSharedConfigReloadNeeded,
        )
        var currentSnap = HouseControlProtocol.StateSnapshot()
        HaBrainSubscription.probeAndSubscribe(
            pingRpc = { rpc(HouseControlProtocol.CMD_PING); true },
            nextId = nextId,
            pending = pending,
            eventSubs = eventSubs,
            sendText = sendTxt,
            scope = scope,
            onActiveChanged = { on ->
                if (!on) currentSnap = HouseControlProtocol.StateSnapshot()
                onActiveChanged(on)
            },
            onSnapshot = { snap ->
                currentSnap = snap
                onSnapshot(snap)
            },
            onDelta = { delta ->
                currentSnap = HouseControlProtocol.applyDelta(currentSnap, delta)
                onDelta(delta)
            },
            onSharedConfigReloadNeeded = onSharedConfigReloadNeeded,
        )
    }

    suspend fun answerAlertCall(callId: String, deviceId: String): CoreAlertCallsAndPairing.AlertCallSnapshot? =
        callAlertCommand(CoreAlertCallsAndPairing.CMD_ALERT_ANSWER, buildJsonObject { put("call_id", callId); put("device_id", deviceId) })

    suspend fun declineAlertCall(callId: String, deviceId: String): CoreAlertCallsAndPairing.AlertCallSnapshot? =
        callAlertCommand(CoreAlertCallsAndPairing.CMD_ALERT_DECLINE, buildJsonObject { put("call_id", callId); put("device_id", deviceId) })

    suspend fun hangupAlertCall(callId: String, deviceId: String): CoreAlertCallsAndPairing.AlertCallSnapshot? =
        callAlertCommand(CoreAlertCallsAndPairing.CMD_ALERT_HANGUP, buildJsonObject { put("call_id", callId); put("device_id", deviceId) })

    suspend fun runAlertAction(callId: String, deviceId: String, actionId: String): CoreAlertCallsAndPairing.AlertCallSnapshot? =
        callAlertCommand(
            CoreAlertCallsAndPairing.CMD_ALERT_RUN_ACTION,
            buildJsonObject { put("call_id", callId); put("device_id", deviceId); put("action_id", actionId) },
        )

    private suspend fun callAlertCommand(cmd: String, payload: JsonObject): CoreAlertCallsAndPairing.AlertCallSnapshot? {
        val res = rpc(cmd, payload) as? JsonObject ?: return null
        return (res["call"] as? JsonObject)?.let(CoreAlertCallsAndPairing::parseAlertCallSnapshot)
    }

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        suspend fun callRestService(
            noRedirectHttp: OkHttpClient,
            baseUrl: String,
            token: String,
            domain: String,
            service: String,
            entityIds: List<String> = emptyList(),
            data: JsonObject = JsonObject(emptyMap()),
            isLocalUrl: (String) -> Boolean = HaUrlPolicy::isLocalAddress,
        ): Result<Unit> = withContext(Dispatchers.IO) {
            runCatching {
                val cleanBase = baseUrl.trimEnd('/')
                if (cleanBase.isBlank()) throw IllegalStateException("Home Assistant offline")
                if (!isLocalUrl(cleanBase) && !cleanBase.startsWith("https://", ignoreCase = true)) {
                    throw IOException("Remote commands require HTTPS")
                }
                val bodyJson = buildJsonObject {
                    if (entityIds.size == 1) put("entity_id", entityIds.first())
                    else if (entityIds.isNotEmpty()) put("entity_id", JsonArray(entityIds.map { JsonPrimitive(it) }))
                    for ((k, v) in data) put(k, v)
                }.toString()
                val req = Request.Builder()
                    .url("$cleanBase/api/services/$domain/$service")
                    .header("Authorization", "Bearer $token")
                    .post(bodyJson.toRequestBody(JSON_MEDIA))
                    .build()
                noRedirectHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                }
            }
        }
    }
}

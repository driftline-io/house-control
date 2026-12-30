package com.houseconsole.app.ha

import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Thin client wrapper for coordinated alert calls (#1–#3), one-time QR pairing (#4),
 * and latency diagnostic configuration (#5). Kept outside `HaSocket.kt` to preserve line caps.
 */
object HaAlertCallClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    data class AlertListSnapshot(
        val calls: List<CoreAlertCallsAndPairing.AlertCallSnapshot>,
        val traceLatency: Boolean,
        val recentTraces: List<JsonObject>,
    )

    data class PairingQrResponse(
        val code: String,
        val url: String,
        val deepLink: String,
        val expiresAtMs: Long,
    )

    data class PairingExchangeResult(
        val accessToken: String,
        val userId: String,
        val homeName: String,
        val baseUrl: String,
    )

    data class PairedDeviceSummary(
        val deviceId: String,
        val name: String,
        val platform: String,
        val userId: String,
        val hasPush: Boolean,
        val lastSeenMs: Long,
    )

    suspend fun startAlertCall(
        ha: HaSocket,
        preset: String,
        title: String? = null,
        body: String? = null,
        cameraEntity: String = "",
        singleScreen: Boolean? = null,
        broadcast: Boolean? = null,
        audioOutput: String? = null,
        isTest: Boolean = false,
    ): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> = runCatching {
        val payload = buildJsonObject {
            put("preset", preset)
            title?.let { put("title", it) }
            body?.let { put("body", it) }
            if (cameraEntity.isNotBlank()) put("camera_entity", cameraEntity)
            singleScreen?.let { put("single_screen", it) }
            broadcast?.let { put("broadcast", it) }
            audioOutput?.let { put("audio_output", it) }
            put("is_test", isTest)
        }
        val res = ha.call("house_control/alert_start", payload) as? JsonObject
        val callObj = res?.get("call") as? JsonObject
        callObj?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
    }

    suspend fun answerAlertCall(ha: HaSocket, callId: String, deviceId: String): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> = runCatching {
        val res = ha.call(
            "house_control/alert_answer",
            buildJsonObject { put("call_id", callId); put("device_id", deviceId) },
        ) as? JsonObject
        (res?.get("call") as? JsonObject)?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
    }

    suspend fun declineAlertCall(ha: HaSocket, callId: String, deviceId: String): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> = runCatching {
        val res = ha.call(
            "house_control/alert_decline",
            buildJsonObject { put("call_id", callId); put("device_id", deviceId) },
        ) as? JsonObject
        (res?.get("call") as? JsonObject)?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
    }

    suspend fun hangupAlertCall(ha: HaSocket, callId: String, deviceId: String): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> = runCatching {
        val res = ha.call(
            "house_control/alert_hangup",
            buildJsonObject { put("call_id", callId); put("device_id", deviceId) },
        ) as? JsonObject
        (res?.get("call") as? JsonObject)?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
    }

    suspend fun runAlertAction(
        ha: HaSocket,
        callId: String,
        deviceId: String,
        actionId: String,
        code: String? = null,
    ): Result<CoreAlertCallsAndPairing.AlertCallSnapshot?> = runCatching {
        val payload = buildJsonObject {
            put("call_id", callId)
            put("device_id", deviceId)
            put("action_id", actionId)
            if (!code.isNullOrBlank()) put("code", code)
        }
        val res = ha.call("house_control/alert_run_action", payload) as? JsonObject
        (res?.get("call") as? JsonObject)?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
    }

    suspend fun listAlerts(ha: HaSocket, limit: Int = 20): Result<AlertListSnapshot> = runCatching {
        val res = ha.call("house_control/alert_list", buildJsonObject { put("limit", limit) }) as? JsonObject
            ?: return@runCatching AlertListSnapshot(emptyList(), false, emptyList())
        val calls = (res["calls"] as? JsonArray)?.mapNotNull { el ->
            (el as? JsonObject)?.let { CoreAlertCallsAndPairing.parseAlertCallSnapshot(it) }
        }.orEmpty()
        val traceOn = (res["trace_latency"] as? JsonPrimitive)?.booleanOrNull == true
        val traces = (res["recent_traces"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        AlertListSnapshot(calls, traceOn, traces)
    }

    suspend fun setLatencyTracing(ha: HaSocket, enabled: Boolean): Result<Boolean> = runCatching {
        val res = ha.call("house_control/alert_set_diagnostics", buildJsonObject { put("trace_latency", enabled) }) as? JsonObject
        (res?.get("trace_latency") as? JsonPrimitive)?.booleanOrNull ?: enabled
    }

    suspend fun createPairingQr(ha: HaSocket, userId: String, baseUrl: String): Result<PairingQrResponse> = runCatching {
        val res = ha.call(
            "house_control/pairing_create",
            buildJsonObject {
                put("user_id", userId)
                put("base_url", baseUrl)
            },
        ) as? JsonObject ?: error("Empty pairing response")
        PairingQrResponse(
            code = (res["code"] as? JsonPrimitive)?.content.orEmpty(),
            url = (res["url"] as? JsonPrimitive)?.content.orEmpty(),
            deepLink = (res["deep_link"] as? JsonPrimitive)?.content.orEmpty(),
            expiresAtMs = (res["expires_at_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    suspend fun listPairedDevices(ha: HaSocket): Result<List<PairedDeviceSummary>> = runCatching {
        val res = ha.call("house_control/pairing_list_devices", JsonObject(emptyMap())) as? JsonObject
            ?: return@runCatching emptyList()
        (res["devices"] as? JsonArray)?.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val did = (o["device_id"] as? JsonPrimitive)?.content.orEmpty()
            if (did.isBlank()) return@mapNotNull null
            PairedDeviceSummary(
                deviceId = did,
                name = (o["name"] as? JsonPrimitive)?.content.orEmpty().ifBlank { did },
                platform = (o["platform"] as? JsonPrimitive)?.content.orEmpty().ifBlank { "android" },
                userId = (o["user_id"] as? JsonPrimitive)?.content.orEmpty(),
                hasPush = (o["has_push"] as? JsonPrimitive)?.booleanOrNull == true,
                lastSeenMs = (o["last_seen_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        }.orEmpty()
    }

    suspend fun revokePairedDevice(ha: HaSocket, deviceId: String): Result<Boolean> = runCatching {
        val res = ha.call("house_control/pairing_revoke_device", buildJsonObject { put("device_id", deviceId) }) as? JsonObject
        (res?.get("revoked") as? JsonPrimitive)?.booleanOrNull == true
    }

    suspend fun registerPairedDevice(
        ha: HaSocket,
        deviceId: String,
        deviceName: String,
        pushEndpoint: String = "",
        pushSecret: String = "",
        pushE2eKey: String = "",
    ): Result<Unit> = runCatching {
        ha.call(
            "house_control/pairing_register_device",
            buildJsonObject {
                put("device_id", deviceId)
                put("name", deviceName)
                put("platform", "android")
                if (pushEndpoint.isNotBlank()) put("push_endpoint", pushEndpoint)
                if (pushSecret.isNotBlank()) put("push_secret", pushSecret)
                if (pushE2eKey.isNotBlank()) put("push_e2e_key", pushE2eKey)
            },
        )
    }

    suspend fun renewPairingToken(
        ha: HaSocket,
        deviceId: String,
    ): Result<String> = runCatching {
        val res = ha.call(
            "house_control/pairing_renew_token",
            buildJsonObject { put("device_id", deviceId) },
        ) as? JsonObject ?: error("Empty renewal response")
        val token = (res["access_token"] as? JsonPrimitive)?.content.orEmpty()
        require(token.isNotBlank()) { "Missing access token in renewal response" }
        token
    }

    suspend fun exchangePairingCode(
        http: OkHttpClient,
        baseUrl: String,
        code: String,
        deviceName: String,
    ): Result<PairingExchangeResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanBase = baseUrl.trim().trimEnd('/')
            require(CoreAlertCallsAndPairing.QrDevicePairingContract.isAllowedPairingBaseUrl(cleanBase)) {
                "Disallowed Home Assistant pairing address"
            }
            val body = buildJsonObject {
                put("code", code.trim())
                put("name", deviceName.trim().ifBlank { "House Control Phone" })
            }.toString().toRequestBody(jsonMedia)
            val req = Request.Builder()
                .url("$cleanBase/api/house_control/pair")
                .post(body)
                .build()
            http.newCall(req).execute().use { res ->
                val text = res.body.string()
                if (!res.isSuccessful) {
                    val errMsg = runCatching { (json.parseToJsonElement(text).jsonObject["error"] as? JsonPrimitive)?.content }.getOrNull()
                    error(errMsg ?: "Pairing failed (HTTP ${res.code})")
                }
                val obj = json.parseToJsonElement(text).jsonObject
                val token = (obj["access_token"] as? JsonPrimitive)?.content.orEmpty()
                require(token.isNotBlank()) { "Missing access token in pairing response" }
                PairingExchangeResult(
                    accessToken = token,
                    userId = (obj["user_id"] as? JsonPrimitive)?.content.orEmpty(),
                    homeName = (obj["home_name"] as? JsonPrimitive)?.content.orEmpty(),
                    baseUrl = cleanBase,
                )
            }
        }
    }
}

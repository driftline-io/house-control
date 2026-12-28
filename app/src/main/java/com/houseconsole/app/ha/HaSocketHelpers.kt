package com.houseconsole.app.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal object HaSocketHelpers {
    private val HA_IMAGE_SERVE_REGEX = Regex("""/api/image/serve/([a-fA-F0-9]{16,64})(?:/|$)""")

    fun isValidAudioBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        if (bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()) return true
        if (bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() && bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()) return true
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()) return true
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) return true
        return (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xF0) == 0xF0
    }

    suspend fun executeAuthenticatedBytes(
        noRedirectHttp: okhttp3.OkHttpClient,
        auth: Auth,
        url: String,
    ): ByteArray {
        fun attempt(tok: String): okhttp3.Response =
            noRedirectHttp.newCall(okhttp3.Request.Builder().url(url).header("Authorization", "Bearer $tok").build()).execute()
        return attempt(auth.token()).use { first ->
            if (first.code == 401 && !auth.hasLongLivedToken()) {
                auth.invalidate()
                attempt(auth.token()).use { retry ->
                    if (!retry.isSuccessful) error("HTTP ${retry.code}")
                    retry.body.bytes()
                }
            } else {
                if (!first.isSuccessful) error("HTTP ${first.code}")
                first.body.bytes()
            }
        }
    }

    fun parseRelayedFamilyMessages(
        rawNotifications: List<kotlinx.serialization.json.JsonElement>,
        entities: Map<String, Entity>,
    ): List<Pair<String, com.houseconsole.app.family.FamilyMessage>> = buildList {
        for (el in rawNotifications) {
            val o = el as? JsonObject ?: continue
            val nid = (o["notification_id"] as? JsonPrimitive)?.content?.takeIf { it != "null" } ?: continue
            val body = (o["message"] as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty()
            val msg = com.houseconsole.app.family.FamilyMessaging.parseRelayEnvelope(nid, body) ?: continue
            val senderEnt = entities[msg.senderPersonId] ?: continue
            val creatorUserId = (o["context"] as? JsonObject)?.get("user_id")?.let { (it as? JsonPrimitive)?.content?.takeIf { s -> s != "null" } }
            val senderUserId = senderEnt.str("user_id")
            if (!creatorUserId.isNullOrBlank() && !senderUserId.isNullOrBlank() && creatorUserId != senderUserId) continue
            add(nid to msg)
        }
    }

    fun extractHaImageId(urlOrId: String): String? {
        val clean = urlOrId.trim()
        if (clean.isEmpty()) return null
        HA_IMAGE_SERVE_REGEX.find(clean)?.groupValues?.getOrNull(1)?.let { return it }
        return if (clean.matches(Regex("^[a-fA-F0-9]{32}$"))) clean else null
    }

    suspend fun pushFamilyVoiceMobileNotifications(
        notifyTargets: List<String>,
        pushTitle: String,
        summaryText: String,
        threadKey: String,
        callService: suspend (String, JsonObject) -> Unit,
    ): Int {
        var pushCount = 0
        for (svc in notifyTargets) {
            if (!svc.startsWith("mobile_app_")) continue
            runCatching {
                callService(
                    "call_service",
                    buildJsonObject {
                        put("domain", "notify")
                        put("service", svc)
                        put(
                            "service_data",
                            buildJsonObject {
                                put("title", pushTitle)
                                put("message", "🎤 $summaryText")
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("tag", "hc-msg-${threadKey.take(48)}")
                                        put("group", "house-family-chat")
                                        put("channel", "Family Messages")
                                    },
                                )
                            },
                        )
                    },
                )
                pushCount++
            }
        }
        return pushCount
    }

    fun resolveEntityLabels(
        labelRegistry: List<JsonObject>,
        deviceRegistry: List<JsonObject>,
        entityRegistry: List<JsonObject>,
    ): Map<String, Set<String>> =
        com.houseconsole.core.ha.HaRegistryLabels.expandEntityLabels(labelRegistry, deviceRegistry, entityRegistry)

    suspend fun saveLovelaceDocWithCreate(
        callHa: suspend (String, JsonObject) -> Unit,
        urlPath: String,
        title: String,
        icon: String,
        doc: JsonObject,
    ) {
        val savePayload = buildJsonObject {
            put("url_path", urlPath)
            put("config", doc)
        }
        val firstTry = com.houseconsole.core.ha.suspendRunCatching {
            callHa("lovelace/config/save", savePayload)
        }
        if (firstTry.isFailure) {
            com.houseconsole.core.ha.suspendRunCatching {
                callHa(
                    "lovelace/dashboards/create",
                    buildJsonObject {
                        put("url_path", urlPath)
                        put("title", title)
                        put("icon", icon)
                        put("require_admin", false)
                        put("show_in_sidebar", false)
                        put("mode", "storage")
                    },
                )
            }
            callHa("lovelace/config/save", savePayload)
        }
    }

    fun parseIntercomEvent(ev: JsonObject): HaSocket.IntercomEvent? {
        val d = (ev["data"] as? JsonObject) ?: ev
        val msg = (d["message"] as? JsonPrimitive)?.content?.takeIf { it != "null" }?.trim().orEmpty()
        val mediaId = (d["media_content_id"] as? JsonPrimitive)?.content?.takeIf { it != "null" }?.trim()?.takeIf { it.isNotEmpty() }
        if (msg.isEmpty() && mediaId == null) return null
        val ts = (d["timestamp"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis()
        return HaSocket.IntercomEvent(
            id = (d["id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" } ?: "$ts",
            sender = (d["sender"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" } ?: "House Control",
            senderId = (d["sender_id"] as? JsonPrimitive)?.content?.takeIf { it != "null" }.orEmpty(),
            target = (d["target"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" } ?: "all",
            message = msg,
            mediaContentId = mediaId,
            timestamp = ts,
        )
    }

    suspend fun subscribeHaEvent(
        eventType: String,
        nextId: () -> Int,
        pending: MutableMap<Int, kotlinx.coroutines.CompletableDeferred<kotlinx.serialization.json.JsonElement>>,
        eventSubs: MutableMap<Int, (JsonObject) -> Unit>,
        sendText: (String) -> Boolean,
        timeoutMs: Long = 4_000L,
        onEvent: (JsonObject) -> Unit,
    ) {
        com.houseconsole.core.ha.suspendRunCatching {
            val subId = nextId()
            val subDone = kotlinx.coroutines.CompletableDeferred<kotlinx.serialization.json.JsonElement>()
            var acked = false
            pending[subId] = subDone
            eventSubs[subId] = onEvent
            try {
                if (sendText(com.houseconsole.core.ha.HouseControlProtocol.subscribeEventFrame(subId, eventType))) {
                    kotlinx.coroutines.withTimeout(timeoutMs) { subDone.await() }
                    acked = true
                }
            } finally {
                pending.remove(subId)
                if (!acked) eventSubs.remove(subId)
            }
        }
    }

    suspend fun callBrainJsonAndMergeSentinel(
        isAdmin: Boolean,
        brainActive: Boolean,
        cmd: String,
        payload: JsonObject,
        currentSnapshot: () -> com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?,
        updateSnapshot: (com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot) -> Unit,
        rpc: suspend (String, JsonObject) -> kotlinx.serialization.json.JsonElement,
    ): JsonObject? {
        if (!isAdmin || !brainActive) return null
        val el = runCatching { rpc(cmd, payload) }.getOrNull() ?: return null
        val res = runCatching { el as? JsonObject }.getOrNull() ?: return null
        updateSnapshot(mergeSentinelResultIntoSnapshot(currentSnapshot(), res))
        return res
    }

    fun mergeSentinelResultIntoSnapshot(
        cur: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot?,
        res: JsonObject,
    ): com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot {
        val base = cur ?: com.houseconsole.core.ha.HouseControlProtocol.StateSnapshot()
        val fakeDelta = com.houseconsole.core.ha.HouseControlProtocol.parseDeltaEvent(
            kotlinx.serialization.json.buildJsonObject {
                put("version", (res["version"] as? JsonPrimitive)?.content?.toLongOrNull() ?: base.version)
                put("updated_at_ms", System.currentTimeMillis())
                put("changed", JsonArray(listOf(JsonPrimitive("sentinel_incidents"))))
                res["sentinel_incidents"]?.let { put("sentinel_incidents", it) }
                res["configured"]?.let { put("sentinel_configured", it) }
            },
        )
        return com.houseconsole.core.ha.HouseControlProtocol.applyDelta(base, fakeDelta)
    }
}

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
    ): Map<String, Set<String>> {
        fun JsonObject.strVal(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun JsonObject.strArr(k: String) = (this[k] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            .orEmpty()

        val labelTokens = mutableMapOf<String, Set<String>>()
        for (l in labelRegistry) {
            val id = l.strVal("label_id")?.trim() ?: continue
            val name = l.strVal("name")?.trim().orEmpty()
            labelTokens[id] = buildSet {
                add(id.lowercase())
                if (name.isNotEmpty()) add(name.lowercase())
            }
        }
        fun expand(rawIds: List<String>): Set<String> = buildSet {
            for (id in rawIds) {
                val clean = id.trim()
                if (clean.isEmpty()) continue
                add(clean.lowercase())
                labelTokens[clean]?.let { addAll(it) }
            }
        }

        val devLabels = deviceRegistry.mapNotNull { d ->
            val did = d.strVal("id") ?: return@mapNotNull null
            val exp = expand(d.strArr("labels"))
            if (exp.isEmpty()) null else did to exp
        }.toMap()

        val out = HashMap<String, Set<String>>()
        for (e in entityRegistry) {
            val eid = e.strVal("entity_id") ?: e.strVal("ei") ?: continue
            val own = expand(e.strArr("labels").ifEmpty { e.strArr("lb") })
            val fromDev = (e.strVal("device_id") ?: e.strVal("di"))?.let { devLabels[it] }.orEmpty()
            if (own.isNotEmpty() || fromDev.isNotEmpty()) {
                out[eid] = own + fromDev
            }
        }
        return out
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
}

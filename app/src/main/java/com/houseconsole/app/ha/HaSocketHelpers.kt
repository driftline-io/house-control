package com.houseconsole.app.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal object HaSocketHelpers {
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

package com.houseconsole.app.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One HA entity as the app keeps it. */
data class Entity(val id: String, val state: String, val attrs: JsonObject, val lastChanged: Double) {
    val domain get() = id.substringBefore('.')
    val name get() = (attrs["friendly_name"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it.isNotBlank() } ?: id.substringAfter('.').replace('_', ' ')
    val on get() = state == "on"
    val available get() = state != "unavailable" && state != "unknown"
    fun int(key: String) = (attrs[key] as? JsonPrimitive)?.intOrNull
    fun double(key: String) = (attrs[key] as? JsonPrimitive)?.doubleOrNull
    fun str(key: String) = (attrs[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    fun strings(key: String) = (attrs[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content } ?: emptyList()
}

data class Area(val id: String, val name: String, val floor: String?, val icon: String? = null, val floorLevel: Int = 0)

/**
 * HA's compact entity stream (subscribe_entities): "a" adds whole entities, "c" changes ("+" set, "-" removed attributes), "r" removes.
 * Pure, so it is tested on its own.
 */
object Compressed {
    fun apply(current: Map<String, Entity>, event: JsonObject): Map<String, Entity> {
        val out = current.toMutableMap()
        (event["a"] as? JsonObject)?.forEach { (id, v) ->
            val o = v.jsonObject
            out[id] = Entity(id, o.str("s") ?: "unknown", (o["a"] as? JsonObject) ?: JsonObject(emptyMap()), o.num("lc") ?: o.num("lu") ?: 0.0)
        }
        (event["c"] as? JsonObject)?.forEach { (id, v) ->
            val old = out[id] ?: return@forEach
            val o = v.jsonObject
            var e = old
            (o["+"] as? JsonObject)?.let { plus ->
                val attrs = old.attrs.toMutableMap()
                (plus["a"] as? JsonObject)?.let { attrs.putAll(it) }
                e = e.copy(state = plus.str("s") ?: e.state, attrs = JsonObject(attrs), lastChanged = plus.num("lc") ?: if (plus.containsKey("s")) plus.num("lu") ?: e.lastChanged else e.lastChanged)
            }
            (o["-"] as? JsonObject)?.let { minus ->
                val gone = (minus["a"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
                if (gone.isNotEmpty()) e = e.copy(attrs = JsonObject(e.attrs - gone.toSet()))
            }
            out[id] = e
        }
        (event["r"] as? JsonArray)?.forEach { out.remove(it.jsonPrimitive.content) }
        return out
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
}

internal fun JsonElement?.obj() = this as? JsonObject
internal fun JsonElement?.arr() = (this as? JsonArray) ?: (this?.let { runCatching { it.jsonArray }.getOrNull() })
internal fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

package com.houseconsole.core.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Shared representation and compressed Home Assistant `subscribe_entities` delta parser (`"a"`,
 * `"r"`, `"c"` with `"+"`/`"-"`) reused across TV and Wear clients.
 */
data class RawDeltaEntity(
    val id: String,
    val state: String,
    val attrs: JsonObject = JsonObject(emptyMap()),
    val lastChangedSec: Double = 0.0,
)

object CoreHaDeltaSync {
    fun applyCompressedDelta(
        base: Map<String, RawDeltaEntity>,
        ev: JsonObject,
        replaceAll: Boolean = false,
        defaultState: String = "unknown",
    ): Map<String, RawDeltaEntity> {
        val next = if (replaceAll) HashMap() else HashMap(base)

        (ev["a"] as? JsonObject)?.forEach { (eid, value) ->
            val obj = value as? JsonObject ?: return@forEach
            val st = (obj["s"] as? JsonPrimitive)?.content?.takeIf { it != "null" } ?: defaultState
            val attrs = obj["a"] as? JsonObject ?: JsonObject(emptyMap())
            val lc = (obj["lc"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            next[eid] = RawDeltaEntity(eid, st, attrs, lc)
        }

        (ev["r"] as? JsonArray)?.forEach { el ->
            (el as? JsonPrimitive)?.content?.let { next.remove(it) }
        }

        (ev["c"] as? JsonObject)?.forEach { (eid, value) ->
            val diff = value as? JsonObject ?: return@forEach
            val cur = next[eid] ?: RawDeltaEntity(eid, defaultState)
            val plus = diff["+"] as? JsonObject
            val minus = diff["-"] as? JsonObject
            var st = cur.state
            var lc = cur.lastChangedSec
            val attrsMap = LinkedHashMap<String, JsonElement>(cur.attrs)
            if (plus != null) {
                (plus["s"] as? JsonPrimitive)?.content?.takeIf { it != "null" }?.let { st = it }
                (plus["lc"] as? JsonPrimitive)?.doubleOrNull?.let { lc = it }
                (plus["a"] as? JsonObject)?.forEach { (k, v) -> attrsMap[k] = v }
            }
            if (minus != null) {
                (minus["a"] as? JsonArray)?.forEach { kEl ->
                    (kEl as? JsonPrimitive)?.content?.let { attrsMap.remove(it) }
                }
            }
            next[eid] = RawDeltaEntity(eid, st, JsonObject(attrsMap), lc)
        }

        return next
    }
}

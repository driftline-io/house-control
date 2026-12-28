package com.houseconsole.core.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Shared representation and compressed Home Assistant `subscribe_entities` delta parser (`"a"`,
 * `"r"`, `"c"` with `"+"`/`"-"`) reused across `:app`, `:tv`, and `:wear`.
 */
data class RawDeltaEntity(
    val id: String,
    val state: String,
    val attrs: JsonObject = JsonObject(emptyMap()),
    val lastChangedSec: Double = 0.0,
)

object CoreHaDeltaSync {
    private fun JsonObject.cleanStr(k: String): String? =
        (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.takeIf { it != "null" }

    fun applyCompressedDelta(
        base: Map<String, RawDeltaEntity>,
        ev: JsonObject,
        replaceAll: Boolean = false,
        defaultState: String = "unknown",
        useLastUpdatedFallback: Boolean = false,
        keepMissingOnChange: Boolean = true,
    ): Map<String, RawDeltaEntity> {
        val next = if (replaceAll) HashMap() else HashMap(base)

        (ev["a"] as? JsonObject)?.forEach { (eid, value) ->
            val obj = value as? JsonObject ?: return@forEach
            val st = obj.cleanStr("s") ?: defaultState
            val attrs = obj["a"] as? JsonObject ?: JsonObject(emptyMap())
            val lc = (obj["lc"] as? JsonPrimitive)?.doubleOrNull
                ?: if (useLastUpdatedFallback) (obj["lu"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 else 0.0
            next[eid] = RawDeltaEntity(eid, st, attrs, lc)
        }

        (ev["r"] as? JsonArray)?.forEach { el ->
            (el as? JsonPrimitive)?.content?.let { next.remove(it) }
        }

        (ev["c"] as? JsonObject)?.forEach { (eid, value) ->
            val diff = value as? JsonObject ?: return@forEach
            val existing = next[eid]
            if (existing == null && !keepMissingOnChange) return@forEach
            val cur = existing ?: RawDeltaEntity(eid, defaultState)
            val plus = diff["+"] as? JsonObject
            val minus = diff["-"] as? JsonObject
            var st = cur.state
            var lc = cur.lastChangedSec
            val attrsMap = LinkedHashMap<String, JsonElement>(cur.attrs)
            if (plus != null) {
                val nextState = plus.cleanStr("s")
                if (nextState != null) st = nextState
                val plusLc = (plus["lc"] as? JsonPrimitive)?.doubleOrNull
                if (plusLc != null) {
                    lc = plusLc
                } else if (useLastUpdatedFallback && plus.containsKey("s")) {
                    (plus["lu"] as? JsonPrimitive)?.doubleOrNull?.let { lc = it }
                }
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

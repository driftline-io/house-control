package com.houseconsole.wear.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

internal object WearHaDeltaParser {
    fun applyCompressedDelta(base: Map<String, WearEntity>, ev: JsonObject): Map<String, WearEntity> {
        val out = base.toMutableMap()
        (ev["a"] as? JsonObject)?.forEach { (id, v) ->
            val o = v as? JsonObject ?: return@forEach
            out[id] = WearEntity(
                id = id,
                state = (o["s"] as? JsonPrimitive)?.content?.takeIf { it != "null" } ?: "",
                attrs = (o["a"] as? JsonObject) ?: JsonObject(emptyMap()),
                lastChangedSec = (o["lc"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            )
        }
        (ev["c"] as? JsonObject)?.forEach { (id, v) ->
            val cur = out[id] ?: WearEntity(id, "")
            val diff = v as? JsonObject ?: return@forEach
            val plus = diff["+"] as? JsonObject
            val minus = diff["-"] as? JsonObject
            val attrs = cur.attrs.toMutableMap()
            (minus?.get("a") as? JsonArray)?.forEach { k -> (k as? JsonPrimitive)?.content?.let { attrs.remove(it) } }
            (plus?.get("a") as? JsonObject)?.forEach { (k, av) -> attrs[k] = av }
            out[id] = cur.copy(
                state = (plus?.get("s") as? JsonPrimitive)?.content?.takeIf { it != "null" } ?: cur.state,
                attrs = JsonObject(attrs),
                lastChangedSec = (plus?.get("lc") as? JsonPrimitive)?.doubleOrNull ?: cur.lastChangedSec,
            )
        }
        (ev["r"] as? JsonArray)?.forEach { el ->
            (el as? JsonPrimitive)?.content?.let { out.remove(it) }
        }
        return out
    }
}

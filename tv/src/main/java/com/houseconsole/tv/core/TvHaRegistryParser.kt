package com.houseconsole.tv.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class TvParsedRegistries(
    val areas: List<TvArea>,
    val areaOf: Map<String, String>,
    val hidden: Set<String>,
    val labelsOf: Map<String, Set<String>>,
)

internal object TvHaRegistryParser {
    fun parseRegistries(
        areasEl: JsonElement?,
        devicesEl: JsonElement?,
        displayRegEl: JsonElement?,
        entitiesEl: JsonElement?,
        labelsEl: JsonElement?,
        excludedEntities: List<String> = emptyList(),
    ): TvParsedRegistries {
        val areas = (areasEl as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = (obj["area_id"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val name = (obj["name"] as? JsonPrimitive)?.content ?: id
            TvArea(id, name, (obj["icon"] as? JsonPrimitive)?.content)
        }
        val devObjs = (devicesEl as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val deviceArea = devObjs.mapNotNull { obj ->
            val id = (obj["id"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val aid = (obj["area_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            id to aid
        }.toMap()
        val areaOf = HashMap<String, String>()
        val hidden = HashSet<String>(excludedEntities.toSet())
        val isHiddenFlag: (JsonObject) -> Boolean = { obj ->
            val hb = (obj["hb"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            !hb.isNullOrBlank() && hb != "false" && hb != "null"
        }

        val displayObjs = ((displayRegEl as? JsonObject)?.get("entities") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        displayObjs.forEach { obj ->
            val eid = (obj["ei"] as? JsonPrimitive)?.content ?: (obj["entity_id"] as? JsonPrimitive)?.content ?: return@forEach
            if (isHiddenFlag(obj)) hidden += eid
            val directArea = ((obj["ai"] as? JsonPrimitive)?.content ?: (obj["area_id"] as? JsonPrimitive)?.content)?.takeIf { it.isNotBlank() && it != "null" }
            val devId = ((obj["di"] as? JsonPrimitive)?.content ?: (obj["device_id"] as? JsonPrimitive)?.content)?.takeIf { it.isNotBlank() && it != "null" }
            if (eid !in hidden) (directArea ?: devId?.let { deviceArea[it] })?.let { areaOf[eid] = it }
        }

        val fullObjs = (entitiesEl as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        fullObjs.forEach { obj ->
            val eid = (obj["entity_id"] as? JsonPrimitive)?.content ?: return@forEach
            val directArea = (obj["area_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
            val devId = (obj["device_id"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() && it != "null" }
            val hiddenBy = (obj["hidden_by"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
            if (!hiddenBy.isNullOrBlank() && hiddenBy != "null") hidden += eid
            if (eid !in hidden) (directArea ?: devId?.let { deviceArea[it] })?.let { areaOf[eid] = it }
        }
        val labelObjs = (labelsEl as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val labelsOf = com.houseconsole.core.ha.HaRegistryLabels.expandEntityLabels(labelObjs, devObjs, displayObjs + fullObjs)
        return TvParsedRegistries(areas = areas, areaOf = areaOf, hidden = hidden, labelsOf = labelsOf)
    }

    fun parseUser(el: JsonElement?): TvHaUser? {
        val obj = el as? JsonObject ?: return null
        val id = (obj["id"] as? JsonPrimitive)?.content ?: return null
        val name = (obj["name"] as? JsonPrimitive)?.content ?: "User"
        val isAdmin = (obj["is_admin"] as? JsonPrimitive)?.content == "true"
        val isOwner = (obj["is_owner"] as? JsonPrimitive)?.content == "true"
        return TvHaUser(id, name, isAdmin, isOwner)
    }
}

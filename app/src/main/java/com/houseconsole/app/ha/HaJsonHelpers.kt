package com.houseconsole.app.ha

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

internal fun JsonElement?.obj() = this as? JsonObject
internal fun JsonElement?.arr() = (this as? JsonArray) ?: (this?.let { runCatching { it.jsonArray }.getOrNull() })
internal fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

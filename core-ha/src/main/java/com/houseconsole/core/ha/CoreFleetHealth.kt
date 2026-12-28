package com.houseconsole.core.ha

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlin.math.roundToInt

data class FleetConsoleNode(
    val slug: String,
    val name: String,
    val screenOn: Boolean? = null,
    val motionOn: Boolean? = null,
    val faceOn: Boolean? = null,
    val batteryPct: Int? = null,
    val charging: Boolean? = null,
    val batteryTempC: Double? = null,
    val lux: Int? = null,
    val available: Boolean = false,
    val lastChangedSec: Double = 0.0,
    val primaryEntityId: String = "",
)

/**
 * Aggregates per-tablet/per-console Home Assistant sensors (`sensor.house_console_<slug>_*` &
 * `binary_sensor.house_console_<slug>_*`) into a live Fleet Health summary list.
 */
object CoreFleetHealth {
    private val trackerSuffixes = listOf(
        "_battery_temperature",
        "_battery",
        "_lux",
        "_screen",
        "_motion",
        "_face",
        "_location",
    )

    private val nameSuffixes = listOf(
        " Battery Temperature",
        " Battery",
        " Light Level",
        " Screen",
        " Motion",
        " Face Presence",
        " Location",
    )

    private data class Accum(
        var name: String = "",
        var screenOn: Boolean? = null,
        var motionOn: Boolean? = null,
        var faceOn: Boolean? = null,
        var batteryPct: Int? = null,
        var charging: Boolean? = null,
        var batteryTempC: Double? = null,
        var lux: Int? = null,
        var available: Boolean = false,
        var lastChangedSec: Double = 0.0,
        var primaryId: String = "",
    )

    fun collectNodes(entities: List<RawDeltaEntity>): List<FleetConsoleNode> {
        val grouped = LinkedHashMap<String, Accum>()
        for (e in entities) {
            if (!e.id.startsWith("sensor.house_console_") && !e.id.startsWith("binary_sensor.house_console_")) {
                continue
            }
            val objId = e.id.substringAfter('.', "")
            val rawBody = objId.removePrefix("house_console_")
            val suffix = trackerSuffixes.firstOrNull { rawBody.endsWith(it) } ?: continue
            val slug = rawBody.removeSuffix(suffix)
            if (slug.isBlank()) continue

            val acc = grouped.getOrPut(slug) { Accum() }
            if (acc.primaryId.isEmpty() || suffix == "_battery") {
                acc.primaryId = e.id
            }
            if (acc.name.isEmpty()) {
                var friendly = (e.attrs["friendly_name"] as? JsonPrimitive)?.content.orEmpty()
                for (ns in nameSuffixes) {
                    if (friendly.endsWith(ns)) {
                        friendly = friendly.removeSuffix(ns)
                        break
                    }
                }
                acc.name = friendly.trim()
            }
            val isAvail = !e.state.equals("unavailable", true) && !e.state.equals("unknown", true)
            if (isAvail) acc.available = true
            if (e.lastChangedSec > acc.lastChangedSec) acc.lastChangedSec = e.lastChangedSec

            when (suffix) {
                "_battery" -> {
                    e.state.toDoubleOrNull()?.let { acc.batteryPct = it.roundToInt().coerceIn(0, 100) }
                    (e.attrs["charging"] as? JsonPrimitive)?.booleanOrNull?.let { acc.charging = it }
                }
                "_battery_temperature" -> {
                    e.state.toDoubleOrNull()?.let { acc.batteryTempC = it }
                }
                "_lux" -> {
                    e.state.toDoubleOrNull()?.let { acc.lux = it.roundToInt() }
                }
                "_screen" -> acc.screenOn = e.state == "on"
                "_motion" -> acc.motionOn = e.state == "on"
                "_face" -> acc.faceOn = e.state == "on"
            }
        }

        return grouped.entries.map { (slug, acc) ->
            val fallbackName = slug.split('_').filter { it.isNotBlank() }
                .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            FleetConsoleNode(
                slug = slug,
                name = acc.name.ifBlank { fallbackName },
                screenOn = acc.screenOn,
                motionOn = acc.motionOn,
                faceOn = acc.faceOn,
                batteryPct = acc.batteryPct,
                charging = acc.charging,
                batteryTempC = acc.batteryTempC,
                lux = acc.lux,
                available = acc.available,
                lastChangedSec = acc.lastChangedSec,
                primaryEntityId = acc.primaryId,
            )
        }.sortedWith(
            compareByDescending<FleetConsoleNode> { it.available }
                .thenBy { it.name.lowercase() },
        )
    }
}

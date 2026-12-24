package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Pure domain helpers for fluid lighting dynamics:
 * - Transition fade presets (`Instant`, `1s`, `3s`, `10s`, `45s`) attached via HA `transition`
 * - Solar-based circadian curve (Kelvin + brightness) with optional indoor lux daylight harvesting
 * - Gesture delta math and haptic detent detection for tap/dim/Kelvin/long-press room pads
 */
object LightDynamics {
    val FADE_PRESETS_SEC: List<Int> = listOf(0, 1, 3, 10, 45)
    val DETENT_PCTS: List<Int> = listOf(10, 50, 100)

    data class CircadianTarget(
        val kelvin: Int,
        val brightnessPct: Int,
        val phaseLabel: String,
        val daylightDimDeltaPct: Int = 0,
        val sourceLux: Double? = null,
    )

    fun fadeLabel(seconds: Int): String = when {
        seconds <= 0 -> "Instant"
        seconds < 60 -> "${seconds}s"
        else -> "${seconds / 60}m"
    }

    /** Attaches HA's `transition` field when [transitionSec] > 0; leaves payload untouched for Instant (0s). */
    fun withTransition(base: Map<String, JsonPrimitive>, transitionSec: Int): JsonObject {
        val map = LinkedHashMap<String, JsonPrimitive>(base.size + 1)
        map.putAll(base)
        if (transitionSec > 0) {
            map["transition"] = JsonPrimitive(transitionSec)
        }
        return JsonObject(map)
    }

    fun withTransition(base: JsonObject, transitionSec: Int): JsonObject {
        if (transitionSec <= 0) return base
        val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>(base.size + 1)
        map.putAll(base)
        map["transition"] = JsonPrimitive(transitionSec)
        return JsonObject(map)
    }

    fun kelvinLabel(kelvin: Int): String = when {
        kelvin <= 2350 -> "Candle"
        kelvin <= 2900 -> "Warm"
        kelvin <= 3500 -> "Soft White"
        kelvin <= 4400 -> "Neutral"
        else -> "Daylight"
    }

    /** Computes new brightness % from a horizontal drag fraction (`-1f..1f` across pad width). */
    fun applyBrightnessDelta(startPct: Int, dragFraction: Float): Int =
        (startPct + (dragFraction * 100f).roundToInt()).coerceIn(1, 100)

    /** Computes new Kelvin from a vertical drag fraction (`+1f` = cooler daylight, `-1f` = warmer candle). */
    fun applyKelvinDelta(startKelvin: Int, upwardFraction: Float, minK: Int, maxK: Int): Int {
        val lo = minK.coerceIn(1800, 6500)
        val hi = maxK.coerceAtLeast(lo + 100).coerceAtMost(6500)
        val span = (hi - lo).toFloat()
        val raw = startKelvin + (upwardFraction * span).roundToInt()
        val snapped = ((raw + 25) / 50) * 50
        return snapped.coerceIn(lo, hi)
    }

    /** Returns the crossed haptic detent (`10`, `50`, or `100`) if dragging moved across it, else null. */
    fun crossedDetent(prevPct: Int, nextPct: Int): Int? {
        if (prevPct == nextPct) return null
        val lo = minOf(prevPct, nextPct)
        val hi = maxOf(prevPct, nextPct)
        return DETENT_PCTS.firstOrNull { d -> d in (lo + 1)..hi && (prevPct < d || nextPct == d) }
            ?: DETENT_PCTS.firstOrNull { d -> prevPct > d && nextPct <= d }
    }

    /**
     * Smooth circadian target along a 24h solar day (`hourFloat` in `0.0..24.0`), optionally
     * applying daylight harvesting when an indoor lux sensor is present.
     */
    fun circadianTarget(
        hourFloat: Double,
        sunriseHour: Double = 6.5,
        sunsetHour: Double = 19.5,
        indoorLux: Double? = null,
    ): CircadianTarget {
        val h = ((hourFloat % 24.0) + 24.0) % 24.0
        val solarNoon = (sunriseHour + sunsetHour) / 2.0
        val dayHalf = ((sunsetHour - sunriseHour) / 2.0).coerceAtLeast(3.0)
        val dayNorm = if (h in sunriseHour..sunsetHour) {
            val phase = ((h - solarNoon) / dayHalf).coerceIn(-1.0, 1.0)
            ((cos(phase * PI) + 1.0) / 2.0).coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        val phaseLabel = when {
            h < sunriseHour - 0.5 -> "Night"
            h < sunriseHour + 1.5 -> "Wake"
            h < solarNoon + 2.5 -> "Daylight"
            h < sunsetHour + 0.5 -> "Golden"
            h < 22.0 -> "Evening"
            else -> "Wind Down"
        }

        val nightBlend = when {
            h in sunriseHour..sunsetHour -> 1.0
            h > sunsetHour && h <= sunsetHour + 3.0 -> 1.0 - (h - sunsetHour) / 3.0
            h >= sunriseHour - 1.5 && h < sunriseHour -> (h - (sunriseHour - 1.5)) / 1.5
            else -> 0.0
        }.coerceIn(0.0, 1.0)

        val rawKelvin = (2200.0 + 700.0 * nightBlend + 2100.0 * dayNorm).roundToInt()
        val snappedKelvin = (((rawKelvin + 25) / 50) * 50).coerceIn(2200, 5000)

        val basePct = (24.0 + 36.0 * nightBlend + 40.0 * dayNorm).roundToInt().coerceIn(20, 100)

        val dimDelta = if (indoorLux != null && indoorLux >= 150.0) {
            val over = ((indoorLux - 150.0) / 450.0).coerceIn(0.0, 1.0)
            -((over * 40.0).roundToInt())
        } else {
            0
        }
        val adjustedPct = (basePct + dimDelta).coerceIn(15, 100)
        val effectiveDelta = adjustedPct - basePct

        return CircadianTarget(
            kelvin = snappedKelvin,
            brightnessPct = adjustedPct,
            phaseLabel = phaseLabel,
            daylightDimDeltaPct = effectiveDelta,
            sourceLux = indoorLux?.takeIf { it >= 0.0 && !it.isNaN() },
        )
    }

    /** Finds an available indoor illuminance (`lx`/`lux`) sensor for [areaId] (or home indoor fallback). */
    fun resolveIndoorLux(
        areaId: String?,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
    ): Double? {
        fun isLux(e: Entity): Boolean {
            if (e.domain != "sensor" || !e.available) return false
            val dc = e.str("device_class")?.lowercase().orEmpty()
            val unit = e.str("unit_of_measurement")?.lowercase().orEmpty()
            val idL = e.id.lowercase()
            if ("outdoor" in idL || "outside" in idL || "balcony" in idL || "garden" in idL || "roof" in idL) return false
            return dc == "illuminance" || unit == "lx" || unit == "lux"
        }

        if (areaId != null) {
            val roomVals = entities.values
                .filter { areaOf[it.id] == areaId && isLux(it) }
                .mapNotNull { it.state.toDoubleOrNull() }
                .filter { it >= 0.0 && !it.isNaN() }
            if (roomVals.isNotEmpty()) return roomVals.average()
        }
        val homeVals = entities.values
            .filter { isLux(it) }
            .mapNotNull { it.state.toDoubleOrNull() }
            .filter { it >= 0.0 && !it.isNaN() }
        return homeVals.takeIf { it.isNotEmpty() }?.average()
    }
}

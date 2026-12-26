package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import java.util.Locale

/**
 * PowerCalc-inspired virtual power modeling (#1–#5):
 *  - #1 Dynamic state-based estimation (lights by brightness, fans by speed %, media by volume)
 *  - #2 Standby ("vampire") load tracking
 *  - #3 Room & category rollups
 *  - #4 Unaccounted / mystery load delta vs whole-home meter
 *  - #5 Daily & monthly cost estimates using configured tariff rate
 */
@Serializable
data class VirtualPowerProfile(
    val entityId: String,
    /** "fixed" | "light_linear" | "fan_linear" | "media_player" */
    val strategy: String = STRATEGY_FIXED,
    val standbyWatts: Double = 0.0,
    val minWatts: Double = 0.0,
    val maxWatts: Double = 10.0,
    /** "lighting" | "climate" | "media" | "always_on" | "appliance" | "other" */
    val category: String = CAT_OTHER,
    val roomId: String = "",
) {
    companion object {
        const val STRATEGY_FIXED = "fixed"
        const val STRATEGY_LIGHT_LINEAR = "light_linear"
        const val STRATEGY_FAN_LINEAR = "fan_linear"
        const val STRATEGY_MEDIA_PLAYER = "media_player"

        const val CAT_LIGHTING = "lighting"
        const val CAT_CLIMATE = "climate"
        const val CAT_MEDIA = "media"
        const val CAT_ALWAYS_ON = "always_on"
        const val CAT_APPLIANCE = "appliance"
        const val CAT_OTHER = "other"
    }
}

data class VirtualPowerReading(
    val entityId: String,
    val watts: Double,
    val isStandby: Boolean,
    val category: String,
    val roomId: String,
)

data class PowerBreakdownSummary(
    val readings: List<VirtualPowerReading>,
    val totalEstimatedWatts: Double,
    val standbyWatts: Double,
    val byRoom: Map<String, Double>,
    val byCategory: Map<String, Double>,
    val unaccountedWatts: Double,
)

object VirtualPowerEngine {
    /**
     * #1 + #2 Estimates current watts from a device's state & optional normalized level (0.0..1.0),
     * e.g. brightness/255, fan percentage/100, or media volume_level.
     */
    fun estimateWatts(
        profile: VirtualPowerProfile,
        state: String,
        levelFraction: Double? = null,
    ): VirtualPowerReading {
        val st = state.trim().lowercase()
        val isOff = st == "off" || st == "standby" || st == "idle" || st == "unavailable" || st == "unknown" || st.isBlank()
        val watts = when {
            isOff -> profile.standbyWatts.coerceAtLeast(0.0)
            profile.strategy == VirtualPowerProfile.STRATEGY_LIGHT_LINEAR ||
                profile.strategy == VirtualPowerProfile.STRATEGY_FAN_LINEAR -> {
                val f = (levelFraction ?: 1.0).coerceIn(0.0, 1.0)
                val lo = profile.minWatts.coerceAtLeast(0.0)
                val hi = profile.maxWatts.coerceAtLeast(lo)
                lo + (hi - lo) * f
            }
            profile.strategy == VirtualPowerProfile.STRATEGY_MEDIA_PLAYER -> {
                if (st == "playing") {
                    val f = (levelFraction ?: 0.5).coerceIn(0.0, 1.0)
                    val lo = profile.minWatts.coerceAtLeast(profile.standbyWatts)
                    val hi = profile.maxWatts.coerceAtLeast(lo)
                    lo + (hi - lo) * f
                } else {
                    profile.minWatts.coerceAtLeast(profile.standbyWatts)
                }
            }
            else -> profile.maxWatts.coerceAtLeast(0.0)
        }
        return VirtualPowerReading(
            entityId = profile.entityId,
            watts = watts,
            isStandby = isOff && profile.standbyWatts > 0.0,
            category = profile.category,
            roomId = profile.roomId,
        )
    }

    /** #3 + #4 Rolls up estimated watts by room & category and computes mystery/unaccounted load. */
    fun summarize(
        readings: List<VirtualPowerReading>,
        wholeHomeWatts: Double? = null,
        measuredSubMeterWatts: Double = 0.0,
    ): PowerBreakdownSummary {
        val totalEst = readings.sumOf { it.watts }
        val standby = readings.filter { it.isStandby }.sumOf { it.watts }
        val byRoom = readings
            .filter { it.roomId.isNotBlank() }
            .groupBy { it.roomId }
            .mapValues { (_, list) -> list.sumOf { it.watts } }
        val byCat = readings
            .groupBy { it.category.ifBlank { VirtualPowerProfile.CAT_OTHER } }
            .mapValues { (_, list) -> list.sumOf { it.watts } }
        val unaccounted = if (wholeHomeWatts != null) {
            (wholeHomeWatts - measuredSubMeterWatts - totalEst).coerceAtLeast(0.0)
        } else {
            0.0
        }
        return PowerBreakdownSummary(
            readings = readings,
            totalEstimatedWatts = totalEst,
            standbyWatts = standby,
            byRoom = byRoom,
            byCategory = byCat,
            unaccountedWatts = unaccounted,
        )
    }

    /** #5 Formats estimated daily or monthly electricity cost for [watts] at [ratePerKwh]. */
    fun estimateCost(watts: Double, ratePerKwh: Double, hours: Double): Double =
        (watts.coerceAtLeast(0.0) / 1000.0) * hours.coerceAtLeast(0.0) * ratePerKwh.coerceAtLeast(0.0)

    fun formatCostBadge(
        watts: Double,
        ratePerKwh: Double,
        currencySymbol: String = "$",
        monthly: Boolean = false,
    ): String {
        val hours = if (monthly) 24.0 * 30.0 else 24.0
        val cost = estimateCost(watts, ratePerKwh, hours)
        val unit = if (monthly) "mo" else "day"
        return String.format(Locale.US, "%s%.2f/%s", currencySymbol, cost, unit)
    }
}

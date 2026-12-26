package com.houseconsole.app.kiosk

import kotlinx.serialization.Serializable

/**
 * #8 Hardware Battery Saver — smart-plug charge limiting for 24/7 wall-mounted tablets.
 */
@Serializable
data class BatteryLimiterConfig(
    val enabled: Boolean = false,
    /** Home Assistant `switch.*` entity powering the tablet charger. */
    val plugSwitchEntity: String = "",
    val minPercent: Int = 20,
    val maxPercent: Int = 80,
)

enum class BatteryPlugAction {
    TURN_ON,
    TURN_OFF,
    HOLD,
}

object BatteryLimiterPolicy {
    fun decide(
        batteryPct: Int,
        plugIsOn: Boolean,
        config: BatteryLimiterConfig,
    ): BatteryPlugAction {
        if (!config.enabled || config.plugSwitchEntity.isBlank()) return BatteryPlugAction.HOLD
        val low = config.minPercent.coerceIn(5, 70)
        val high = config.maxPercent.coerceIn(low + 5, 100)
        return when {
            batteryPct >= high && plugIsOn -> BatteryPlugAction.TURN_OFF
            batteryPct <= low && !plugIsOn -> BatteryPlugAction.TURN_ON
            else -> BatteryPlugAction.HOLD
        }
    }
}

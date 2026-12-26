package com.houseconsole.app.core

/**
 * Clean-room scheduled Light/Dark & Dim palette resolver.
 * Supports overnight wrap-around windows (e.g. `21..5` or `19..7`).
 */
object ThemeSchedulePolicy {
    const val MOTION_FULL = "full"
    const val MOTION_REDUCED = "reduced"
    const val MOTION_STILL = "still"

    fun hourInWindow(hour: Int, startHour: Int, endHour: Int): Boolean {
        val h = hour.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    /** Resolves whether the Dim OLED-safe night tint should be active at [hour]. */
    fun isDimHour(hour: Int, config: AppConfig): Boolean =
        if (config.dimScheduleEnabled) {
            hourInWindow(hour, config.dimStartHour, config.dimEndHour)
        } else {
            hour >= 21 || hour < 5
        }

    /** Resolves scheduled dark mode override when `theme == "auto"` and [AppConfig.themeScheduleEnabled] is true. */
    fun scheduledDark(hour: Int, config: AppConfig): Boolean? {
        if (!config.themeScheduleEnabled) return null
        return hourInWindow(hour, config.darkStartHour, config.lightStartHour)
    }
}

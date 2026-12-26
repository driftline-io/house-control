package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import java.time.ZonedDateTime

/**
 * #2 Scheduled Quiet Hours for Intercom & Doorbell.
 * Allows bedrooms or kid tablets to display incoming calls/alerts silently overnight.
 */
@Serializable
data class QuietHoursConfig(
    val enabled: Boolean = false,
    val startHour: Int = 20,
    val startMinute: Int = 0,
    val endHour: Int = 7,
    val endMinute: Int = 0,
    val muteIntercomChime: Boolean = true,
    val muteDoorbellRing: Boolean = true,
    /** When true, calls still show visually on screen without sound or TTS. */
    val silentVisualOnly: Boolean = true,
    /** ISO day-of-week values (1=Mon .. 7=Sun). Empty means every day. */
    val daysOfWeek: Set<Int> = emptySet(),
)

object QuietHoursPolicy {
    fun isQuietAt(config: QuietHoursConfig, now: ZonedDateTime = ZonedDateTime.now()): Boolean {
        if (!config.enabled) return false
        val day = now.dayOfWeek.value
        val curMin = now.hour * 60 + now.minute
        val startMin = (config.startHour.coerceIn(0, 23)) * 60 + config.startMinute.coerceIn(0, 59)
        val endMin = (config.endHour.coerceIn(0, 23)) * 60 + config.endMinute.coerceIn(0, 59)
        if (startMin == endMin) return false
        val inWindow = if (startMin < endMin) {
            curMin in startMin until endMin
        } else {
            // Overnight wrap-around (e.g. 20:00 -> 07:00)
            curMin >= startMin || curMin < endMin
        }
        if (!inWindow) return false
        if (config.daysOfWeek.isEmpty()) return true
        // For overnight windows past midnight, attribute the window to the day it started.
        val effectiveDay = if (startMin > endMin && curMin < endMin) {
            if (day == 1) 7 else day - 1
        } else {
            day
        }
        return effectiveDay in config.daysOfWeek
    }

    fun shouldMuteIntercom(config: QuietHoursConfig, now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        config.muteIntercomChime && isQuietAt(config, now)

    fun shouldMuteDoorbell(config: QuietHoursConfig, now: ZonedDateTime = ZonedDateTime.now()): Boolean =
        config.muteDoorbellRing && isQuietAt(config, now)

    fun formatWindow(config: QuietHoursConfig): String =
        "%02d:%02d – %02d:%02d".format(
            config.startHour.coerceIn(0, 23),
            config.startMinute.coerceIn(0, 59),
            config.endHour.coerceIn(0, 23),
            config.endMinute.coerceIn(0, 59),
        )
}

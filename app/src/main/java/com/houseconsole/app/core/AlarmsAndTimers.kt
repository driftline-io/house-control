package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import java.time.ZonedDateTime

/**
 * #3 Alarms & Multi-Timers (with Ambient / Screen-Off summary support).
 */
@Serializable
data class HomeAlarm(
    val id: String,
    val label: String,
    val hour: Int,
    val minute: Int,
    /** ISO day-of-week values (1=Mon .. 7=Sun). Empty means one-shot / every day. */
    val daysOfWeek: Set<Int> = emptySet(),
    val enabled: Boolean = true,
    val snoozeMinutes: Int = 9,
    val snoozedUntilMs: Long = 0L,
)

@Serializable
data class HomeTimer(
    val id: String,
    val label: String,
    val durationSec: Int,
    val startedAtMs: Long = 0L,
    val pausedRemainingSec: Int = durationSec,
    val running: Boolean = false,
)

object AlarmAndTimerPolicy {
    fun remainingSec(timer: HomeTimer, nowMs: Long = System.currentTimeMillis()): Int {
        if (!timer.running || timer.startedAtMs <= 0L) return timer.pausedRemainingSec.coerceAtLeast(0)
        val elapsedSec = ((nowMs - timer.startedAtMs) / 1_000L).toInt().coerceAtLeast(0)
        return (timer.pausedRemainingSec - elapsedSec).coerceAtLeast(0)
    }

    fun formatCountdown(totalSec: Int): String {
        val s = totalSec.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }

    fun isAlarmDue(alarm: HomeAlarm, now: ZonedDateTime): Boolean {
        if (!alarm.enabled) return false
        val nowMs = now.toInstant().toEpochMilli()
        if (alarm.snoozedUntilMs > 0L) return nowMs >= alarm.snoozedUntilMs
        val dayMatch = alarm.daysOfWeek.isEmpty() || now.dayOfWeek.value in alarm.daysOfWeek
        return dayMatch && now.hour == alarm.hour.coerceIn(0, 23) && now.minute == alarm.minute.coerceIn(0, 59)
    }

    fun snooze(alarm: HomeAlarm, nowMs: Long = System.currentTimeMillis()): HomeAlarm =
        alarm.copy(snoozedUntilMs = nowMs + alarm.snoozeMinutes.coerceIn(1, 60) * 60_000L)

    fun startTimer(timer: HomeTimer, nowMs: Long = System.currentTimeMillis()): HomeTimer =
        timer.copy(running = true, startedAtMs = nowMs)

    fun pauseTimer(timer: HomeTimer, nowMs: Long = System.currentTimeMillis()): HomeTimer =
        timer.copy(running = false, pausedRemainingSec = remainingSec(timer, nowMs), startedAtMs = 0L)

    /** Compact ambient screensaver line showing next running timer or alarm. */
    fun ambientSummary(
        alarms: List<HomeAlarm>,
        timers: List<HomeTimer>,
        nowMs: Long = System.currentTimeMillis(),
    ): String? {
        val activeTimer = timers
            .filter { it.running && remainingSec(it, nowMs) > 0 }
            .minByOrNull { remainingSec(it, nowMs) }
        if (activeTimer != null) {
            return "${activeTimer.label}: ${formatCountdown(remainingSec(activeTimer, nowMs))}"
        }
        val nextAlarm = alarms.firstOrNull { it.enabled } ?: return null
        return "Alarm %02d:%02d · %s".format(nextAlarm.hour, nextAlarm.minute, nextAlarm.label)
    }
}

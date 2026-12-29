package com.houseconsole.app.core

import kotlinx.serialization.Serializable

/**
 * Household-wide assistant settings synced to every device via SharedHomeConfig
 * (they live inside [EntityConfig] so they replicate through Home Assistant automatically).
 */

/** A recurring home maintenance job tracked by the Home Admin brain. */
@Serializable
data class MaintenanceTask(
    val id: String,
    val title: String,
    val icon: String = "wrench",
    val intervalDays: Int = 90,
    val lastDoneMs: Long = 0L,
    /** For AC filters: also due after this many hours of AC running (0 = time only). */
    val runtimeHours: Int = 0,
    /** AC run-hours counter value when last marked done. */
    val acHoursAtDone: Double = 0.0,
    val note: String = "",
)

/** Household approval of today's proposed plan (step ids are stable across devices, e.g. "precool", "bedtime"). */
@Serializable
data class DayPlanApproval(
    val dateIso: String = "",
    val approved: Boolean = false,
    val skipped: Boolean = false,
    val disabledStepIds: List<String> = emptyList(),
    val approvedBy: String = "",
)

/**
 * A visual or natural-language When → And → Then automation flow synced across the household.
 * Executed continuously by the always-on House Brain, and optionally mirrored into Home Assistant.
 */
@Serializable
data class HouseFlow(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    /** "entity_state", "time", "sunset", "sunrise", "temp_above", "temp_below", "everyone_away", "anyone_home" */
    val triggerKind: String = "entity_state",
    val triggerEntityId: String = "",
    /** State value ("on"/"off"/"open"), clock "HH:mm", or numeric threshold ("30"). */
    val triggerValue: String = "on",
    /** "none", "anyone_home", "everyone_away", "sun_down", "sun_up", "entity_state", "temp_above", "battery_above" */
    val conditionKind: String = "none",
    val conditionEntityId: String = "",
    val conditionValue: String = "",
    /** "turn_on", "turn_off", "close_cover", "open_cover", "set_climate", "notify" */
    val actionKind: String = "turn_on",
    val actionEntityId: String = "",
    val actionValue: String = "",
    val lastTriggeredMs: Long = 0L,
    val haAutomationId: String = "",
    /** Optional epoch ms expiry (used for 3-day Ghost Automation trials). 0 = permanent. */
    val expiresAtMs: Long = 0L,
)

/** Adaptive circadian lighting settings managed by the always-on House Brain. */
@Serializable
data class CircadianConfig(
    val enabled: Boolean = false,
    val areaIds: List<String> = emptyList(),
    val minKelvin: Int = 2200,
    val maxKelvin: Int = 5500,
    val adjustBrightness: Boolean = true,
    val minBrightnessPct: Int = 30,
    val maxBrightnessPct: Int = 100,
)

/** Vacation presence simulator settings (replays evening lights while everyone is away). */
@Serializable
data class VacationConfig(
    val enabled: Boolean = false,
    val autoAfterHours: Int = 24,
    val areaIds: List<String> = emptyList(),
    val activeFromHour: Int = 18,
    val activeUntilHour: Int = 23,
    /** Deterministic daily vacation jitter window in minutes (`0, 15, 30, 45, 60`). */
    val jitterMinutes: Int = 15,
)

/** An armed energy auto-scheduler job ("Run when power is free or solar has surplus"). */
@Serializable
data class EnergyAutoJob(
    val id: String,
    val label: String,
    val entityId: String,
    val domain: String = "switch",
    val service: String = "turn_on",
    /** "free_or_solar", "free_window", "solar_surplus", "battery_full", "cheapest_today" */
    val mode: String = "free_or_solar",
    val minSolarSurplusKw: Double = 1.5,
    val minBatteryPct: Int = 80,
    val armed: Boolean = true,
    val oneShot: Boolean = true,
    val createdAtMs: Long = 0L,
    val lastRunMs: Long = 0L,
)

/* -------------------------------------------------------------------------- */
/* SYNCED TIMERS, LOCAL SUNRISE ALARMS, AMBIENT, CURVES, GESTURES & PRESENCE  */
/* -------------------------------------------------------------------------- */

/** Household-wide countdown timer synced across every device via SharedHomeConfig. */
@Serializable
data class SharedTimer(
    val id: String,
    val label: String = "Timer",
    val durationSec: Int = 300,
    /** Epoch millis when timer finishes (0 when paused). */
    val endEpochMs: Long = 0L,
    /** Remaining seconds when paused (> 0 means paused). */
    val pausedRemainingSec: Int = 0,
    val createdBy: String = "",
    val dismissed: Boolean = false,
) {
    val isPaused: Boolean get() = endEpochMs <= 0L && pausedRemainingSec > 0
    fun remainingSec(nowMs: Long = System.currentTimeMillis()): Int = when {
        dismissed -> 0
        isPaused -> pausedRemainingSec
        endEpochMs <= 0L -> 0
        else -> ((endEpochMs - nowMs + 999L) / 1000L).toInt().coerceAtLeast(0)
    }
    fun isRinging(nowMs: Long = System.currentTimeMillis()): Boolean =
        !dismissed && !isPaused && endEpochMs > 0L && nowMs >= endEpochMs
}

/** Standalone device-local alarm with optional sunrise screen brightening (works offline). */
@Serializable
data class LocalAlarm(
    val id: String,
    val label: String = "Morning Alarm",
    val hour: Int = 7,
    val minute: Int = 0,
    /** 1 = Mon .. 7 = Sun (ISO DayOfWeek); empty = one-shot next occurrence. */
    val weekdays: List<Int> = listOf(1, 2, 3, 4, 5),
    val enabled: Boolean = true,
    /** Minutes before alarm to smoothly brighten screen with warm sunrise tint (0 = off). */
    val sunriseMinutes: Int = 15,
    val snoozedUntilMs: Long = 0L,
    val lastFiredKey: String = "",
)

/** Control point on a 24-hour brightness or volume curve. */
@Serializable
data class CurvePoint(
    val hour: Int, // 0..23
    val pct: Int,  // 5..100
)

@Serializable
data class KioskCurveConfig(
    val enabled: Boolean = false,
    val points: List<CurvePoint> = defaultBrightnessPoints(),
) {
    companion object {
        fun defaultBrightnessPoints(): List<CurvePoint> = listOf(
            CurvePoint(0, 12),
            CurvePoint(6, 25),
            CurvePoint(8, 75),
            CurvePoint(13, 95),
            CurvePoint(19, 65),
            CurvePoint(22, 18),
        )

        fun defaultVolumePoints(): List<CurvePoint> = listOf(
            CurvePoint(0, 20),
            CurvePoint(7, 55),
            CurvePoint(12, 75),
            CurvePoint(20, 50),
            CurvePoint(22, 25),
        )
    }
}

/** Pure wrap-around linear interpolator for 24-hour screen brightness & alert volume curves. */
object CurveInterpolator {
    fun evaluate(points: List<CurvePoint>, minuteOfDay: Int): Int {
        if (points.isEmpty()) return 50
        val sorted = points
            .map { (it.hour.coerceIn(0, 23) * 60) to it.pct.coerceIn(0, 100) }
            .distinctBy { it.first }
            .sortedBy { it.first }
        if (sorted.size == 1) return sorted.first().second
        val m = ((minuteOfDay % 1440) + 1440) % 1440

        // Find surrounding control points with wrap-around across midnight (1440 min)
        val prevIdx = sorted.indexOfLast { it.first <= m }
        val (m0, v0, m1, v1) = if (prevIdx == -1) {
            val last = sorted.last()
            val first = sorted.first()
            listOf(last.first - 1440, last.second, first.first, first.second)
        } else if (prevIdx == sorted.lastIndex) {
            val last = sorted.last()
            val first = sorted.first()
            listOf(last.first, last.second, first.first + 1440, first.second)
        } else {
            val a = sorted[prevIdx]
            val b = sorted[prevIdx + 1]
            listOf(a.first, a.second, b.first, b.second)
        }
        val span = (m1 - m0).coerceAtLeast(1)
        val frac = ((m - m0).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
        return kotlin.math.round(v0 + (v1 - v0) * frac).toInt().coerceIn(0, 100)
    }
}

@Serializable
data class AmbientSettings(
    val enabled: Boolean = true,
    /** "clock", "photos", "weather", "night_sky", "energy" */
    val mode: String = "clock",
    /** Individual screensaver modes the user wants available. */
    val enabledModes: Set<String> = DEFAULT_MODES,
    /** "digital", "analog", "minimal" */
    val clockFace: String = "digital",
    val autoNowPlaying: Boolean = true,
    val showLyrics: Boolean = true,
    val immichUrl: String = "",
    val immichApiKey: String = "",
    val immichAlbumId: String = "",
    val localPhotoTreeUri: String = "",
    val photoIntervalSec: Int = 30,
    /** Seconds of inactivity before automatically entering Ambient Mode (0 = manual only). */
    val idleTimeoutSec: Int = 180,
    /** Lux-driven darkness detection with hysteresis & bright exit hold. */
    val luxNightEnabled: Boolean = false,
    /** Optional HA `sensor.*_illuminance`; empty uses the device light sensor. */
    val luxEntityId: String = "",
    val enterDarkBelowLux: Float = 5f,
    val exitDarkAboveLux: Float = 10f,
    val exitHoldSec: Int = 15,
    /** Optional Night window hours (`0..23`); `-1` leaves the boundary unset. */
    val nightNotBeforeHour: Int = -1,
    val nightEndsByHour: Int = -1,
    /** Optional HA `input_boolean`/`binary_sensor` or `alarm_control_panel` (`armed_night`) trigger. */
    val houseNightEntityId: String = "",
    /** Standalone minutes idle before returning to Home even when Ambient is off (`0` = off). */
    val idleReturnHomeMin: Int = 0,
    /** Keep Security, Camera Wall, Settings & Setup untouched across idle timeout. */
    val leaveAloneOnSensitiveViews: Boolean = true,
    /** Keep photo frames / album art visible in Night/Dark Ambient (`false` = pure black clock). */
    val photosAtNight: Boolean = false,
    /** Play doorbell/camera chime audio in Night mode (`false` = visual alert only). */
    val knockAtNight: Boolean = false,
    /** Run one delayed stream/registry settle refresh ~60s after an HA restart. */
    val reloadAfterHaRestart: Boolean = true,
    /** Swallow the first touch that wakes a sleeping ambient screen (prevents stray clicks). */
    val swallowWakeTouch: Boolean = true,
    /** Keep the kiosk display awake while music is actively playing. */
    val stayAwakeOnMusic: Boolean = true,
    /** Automatically wake from ambient sleep when music playback starts. */
    val wakeOnMusicStart: Boolean = true,
) {
    /** Active mode restricted to enabled modes, or null if all screensaver modes are disabled. */
    fun effectiveMode(): String? = when {
        mode in enabledModes -> mode
        else -> ALL_MODES.firstOrNull { it in enabledModes }
    }

    companion object {
        val ALL_MODES = listOf("clock", "photos", "weather", "night_sky", "energy")
        val DEFAULT_MODES = ALL_MODES.toSet()
    }
}

@Serializable
data class GestureSettings(
    val enabled: Boolean = true,
    /** "none", "ambient", "security", "house_3d", "timers", "one_button", "all_lights_off", "bedtime" */
    val twoFingerDown: String = "ambient",
    val twoFingerUp: String = "security",
    val threeFingerTap: String = "all_lights_off",
    val clapEnabled: Boolean = false,
    val clapAction: String = "one_button",
)

@Serializable
data class PresenceSettings(
    val enabled: Boolean = true,
    /** "off", "motion", "face", "motion_or_face" */
    val wakeMode: String = "motion",
    val publishHaSensors: Boolean = false,
    val deviceSlug: String = "",
)

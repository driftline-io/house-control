package com.houseconsole.core.ha

/**
 * Pure wall-panel darkness hysteresis, night-window gating, idle-return safeguards,
 * night doorbell knock muting, and HA-restart settle-refresh state machine.
 */
object CoreWallPanelPolicy {
    const val MODE_DAY = "day"
    const val MODE_EVENING = "evening"
    const val MODE_NIGHT = "night"

    const val DEFAULT_DAY_START_HOUR = 7
    const val DEFAULT_EVENING_START_HOUR = 20
    const val DEFAULT_SETTLE_AFTER_START_MS = 60_000L
    const val DEFAULT_SETTLE_AFTER_CONNECT_MS = 10_000L
    const val DEFAULT_SETTLE_IDLE_MS = 5_000L

    data class LuxCalibrationResult(
        val ok: Boolean,
        val sampleCount: Int,
        val minLux: Double = 0.0,
        val medianLux: Double = 0.0,
        val p75Lux: Double = 0.0,
        val enterBelowLux: Float = 5f,
        val exitAboveLux: Float = 10f,
        val summary: String = "",
    )

    data class DarknessEvalState(
        val isDark: Boolean = false,
        val brightSinceMs: Long = 0L,
    )

    data class HaRestartSettleState(
        val haStartedAtMs: Long = 0L,
        val connectedAtMs: Long = 0L,
        val refreshedForStartAtMs: Long = 0L,
    )

    enum class IdleAction {
        NONE,
        ENTER_AMBIENT,
        RETURN_HOME_EXIT_NIGHT,
        RETURN_HOME_IDLE,
    }

    /** Resolves `"day"` vs `"evening"` band from [hour] (`0..23`). Supports day wrapping midnight. */
    fun resolveTimeBand(
        hour: Int,
        dayStartHour: Int = DEFAULT_DAY_START_HOUR,
        eveningStartHour: Int = DEFAULT_EVENING_START_HOUR,
    ): String {
        val h = hour.coerceIn(0, 23)
        val dayStart = dayStartHour.coerceIn(0, 23)
        val eveningStart = eveningStartHour.coerceIn(0, 23)
        if (dayStart == eveningStart) return MODE_DAY
        val inDay = if (dayStart < eveningStart) {
            h in dayStart until eveningStart
        } else {
            h >= dayStart || h < eveningStart
        }
        return if (inDay) MODE_DAY else MODE_EVENING
    }

    /**
     * Evaluates room darkness with asymmetric hysteresis and a bright exit-hold timer:
     * - Drops at or below [enterBelowLux] immediately into Dark.
     * - While Dark, requires [lux] >= [exitAboveLux] sustained for [exitHoldSec] seconds before exiting.
     * - Null or non-finite readings keep the previous Dark state.
     */
    fun evaluateDarkness(
        prev: DarknessEvalState,
        lux: Float?,
        enterBelowLux: Float,
        exitAboveLux: Float,
        exitHoldSec: Int,
        nowMs: Long,
    ): DarknessEvalState {
        if (lux == null || !lux.isFinite() || lux < 0f) {
            return prev.copy(brightSinceMs = 0L)
        }
        val enter = enterBelowLux.coerceAtLeast(0f)
        val exit = exitAboveLux.coerceAtLeast(enter + 0.5f)
        if (lux <= enter) {
            return DarknessEvalState(isDark = true, brightSinceMs = 0L)
        }
        if (prev.isDark && lux >= exit) {
            val since = if (prev.brightSinceMs > 0L) prev.brightSinceMs else nowMs
            val holdMs = exitHoldSec.coerceAtLeast(0) * 1_000L
            return if (nowMs - since >= holdMs) {
                DarknessEvalState(isDark = false, brightSinceMs = 0L)
            } else {
                DarknessEvalState(isDark = true, brightSinceMs = since)
            }
        }
        return DarknessEvalState(isDark = prev.isDark, brightSinceMs = 0L)
    }

    /**
     * Returns whether Night mode is allowed at [hour].
     * When both [notBeforeHour] and [endsByHour] are `< 0` (unset), Night is always allowed so dark
     * media/curtained rooms can dim at any hour. Otherwise blocks `[blockStart, blockEnd)`.
     */
    fun isNightWindowAllowed(
        hour: Int,
        notBeforeHour: Int,
        endsByHour: Int,
        dayStartHour: Int = DEFAULT_DAY_START_HOUR,
        eveningStartHour: Int = DEFAULT_EVENING_START_HOUR,
    ): Boolean {
        val h = hour.coerceIn(0, 23)
        val hasNotBefore = notBeforeHour in 0..23
        val hasEndsBy = endsByHour in 0..23
        if (!hasNotBefore && !hasEndsBy) return true
        val blockStart = if (hasEndsBy) endsByHour else dayStartHour.coerceIn(0, 23)
        val blockEnd = if (hasNotBefore) notBeforeHour else eveningStartHour.coerceIn(0, 23)
        if (blockStart == blockEnd) return false
        val inBlockedDayWindow = if (blockStart < blockEnd) {
            h in blockStart until blockEnd
        } else {
            h >= blockStart || h < blockEnd
        }
        return !inBlockedDayWindow
    }

    /** Matches Home Assistant `input_boolean`/`binary_sensor` `"on"` or `alarm_control_panel` `"armed_night"`. */
    fun isHouseNightStateActive(rawState: String?): Boolean {
        val s = rawState?.trim()?.lowercase().orEmpty()
        return s == "on" || s == "armed_night"
    }

    /**
     * Decides panel mode (`"day"` / `"evening"` / `"night"`) combining time band, night-window permission,
     * dark hysteresis, house-night entity override, and untouched dwell before entering night.
     */
    fun evaluatePanelMode(
        band: String,
        nightEnabled: Boolean,
        nightWindowAllowed: Boolean,
        wasNight: Boolean,
        isDark: Boolean,
        untouchedMs: Long,
        untouchedWaitMs: Long,
        houseNightActive: Boolean,
    ): String {
        if (!nightEnabled || !nightWindowAllowed) return band
        if (wasNight) return if (isDark || houseNightActive) MODE_NIGHT else band
        if (houseNightActive) return MODE_NIGHT
        if (isDark && untouchedMs >= untouchedWaitMs.coerceAtLeast(0L)) return MODE_NIGHT
        return band
    }

    /** Auto-Ambient is allowed on any tablet/kiosk display whenever enabled with at least one mode. */
    fun shouldAllowAutoAmbient(
        isAmbientCapableDisplay: Boolean,
        ambientEnabled: Boolean,
        hasAnyAmbientMode: Boolean,
    ): Boolean = isAmbientCapableDisplay && ambientEnabled && hasAnyAmbientMode

    /** Keeps dashboard awake on music only when explicitly opted in and Auto Now Playing is off. */
    fun shouldStayAwakeForMusic(
        stayAwakeOnMusic: Boolean,
        autoNowPlaying: Boolean,
        anyMusicPlaying: Boolean,
    ): Boolean = stayAwakeOnMusic && !autoNowPlaying && anyMusicPlaying

    /**
     * Evaluates what idle action a panel should take:
     * - Never moves the user off a `leaveAlone` view (Security, Camera Wall, Settings, Setup).
     * - When transitioning out of Night mode while in auto-Ambient, returns cleanly to Home immediately.
     * - Requires both [untouchedMs] and [viewAgeMs] to reach the timeout before entering Ambient or returning Home.
     */
    fun evaluateIdleAction(
        panelMode: String,
        wasNightMode: Boolean,
        inAutoAmbient: Boolean,
        ambientAllowedNow: Boolean,
        isHomeTab: Boolean,
        onLeaveAloneScreen: Boolean,
        untouchedMs: Long,
        viewAgeMs: Long,
        ambientTimeoutMs: Long,
        returnHomeTimeoutMs: Long,
    ): IdleAction {
        if (onLeaveAloneScreen) return IdleAction.NONE
        if (wasNightMode && panelMode != MODE_NIGHT && inAutoAmbient) {
            return IdleAction.RETURN_HOME_EXIT_NIGHT
        }
        if (inAutoAmbient) return IdleAction.NONE
        if (ambientAllowedNow && ambientTimeoutMs > 0L && untouchedMs >= ambientTimeoutMs && viewAgeMs >= ambientTimeoutMs) {
            return IdleAction.ENTER_AMBIENT
        }
        if (!isHomeTab && returnHomeTimeoutMs > 0L && untouchedMs >= returnHomeTimeoutMs && viewAgeMs >= returnHomeTimeoutMs) {
            return IdleAction.RETURN_HOME_IDLE
        }
        return IdleAction.NONE
    }

    /** Enforces global ring setting, Whisper/Nap mutes, and per-panel `knockAtNight` muting in Night mode. */
    fun shouldPlayDoorbellKnock(
        globalRingSound: Boolean,
        quietHourOrNap: Boolean,
        whisperNightMode: Boolean,
        panelInNightMode: Boolean,
        knockAtNight: Boolean,
    ): Boolean {
        if (!globalRingSound) return false
        if (whisperNightMode && quietHourOrNap) return false
        if (panelInNightMode && !knockAtNight) return false
        return true
    }

    /**
     * Returns true once per HA restart after [settleAfterStartMs] since `homeassistant_started`,
     * [settleAfterConnectMs] since WebSocket connect, and [DEFAULT_SETTLE_IDLE_MS] since last touch.
     */
    fun shouldSettleRefreshAfterHaRestart(
        enabled: Boolean,
        state: HaRestartSettleState,
        nowMs: Long,
        untouchedMs: Long,
        settleAfterStartMs: Long = DEFAULT_SETTLE_AFTER_START_MS,
        settleAfterConnectMs: Long = DEFAULT_SETTLE_AFTER_CONNECT_MS,
    ): Boolean {
        if (!enabled) return false
        if (state.haStartedAtMs <= 0L || state.connectedAtMs <= 0L) return false
        if (state.refreshedForStartAtMs == state.haStartedAtMs) return false
        if (nowMs - state.haStartedAtMs < settleAfterStartMs) return false
        if (nowMs - state.connectedAtMs < settleAfterConnectMs) return false
        return untouchedMs >= DEFAULT_SETTLE_IDLE_MS
    }

    private fun percentile(sortedVals: List<Double>, pct: Double): Double {
        if (sortedVals.isEmpty()) return 0.0
        if (sortedVals.size == 1) return sortedVals.first()
        val pos = (sortedVals.size - 1) * pct.coerceIn(0.0, 1.0)
        val lo = kotlin.math.floor(pos).toInt()
        val hi = minOf(sortedVals.size - 1, lo + 1)
        val frac = pos - lo
        return sortedVals[lo] * (1.0 - frac) + sortedVals[hi] * frac
    }

    private fun roundLuxThreshold(v: Double): Float =
        if (v <= 10.0) (kotlin.math.round(v * 2.0) / 2.0).toFloat() else kotlin.math.round(v).toFloat()

    /** Computes room dark-enter / bright-exit lux thresholds from 7-day ambient sensor history. */
    fun calibrateLuxThresholds(samples: List<Double>): LuxCalibrationResult {
        val clean = samples.filter { it.isFinite() && it in 0.0..200_000.0 }.sorted()
        if (clean.size < 6) {
            return LuxCalibrationResult(
                ok = false,
                sampleCount = clean.size,
                summary = "Need at least 6 valid lux readings in the last 7 days (found ${clean.size}).",
            )
        }
        val darkFloor = percentile(clean, 0.12)
        val med = percentile(clean, 0.50)
        val peak = percentile(clean, 0.75)
        val rawEnter = (darkFloor + maxOf(1.5, (peak - darkFloor) * 0.14)).coerceIn(1.5, 80.0)
        val enterLux = maxOf(1.5f, roundLuxThreshold(rawEnter))
        var rawExit = maxOf(enterLux * 2.0, enterLux + 3.0)
        if (peak > enterLux + 6.0) {
            rawExit = minOf(rawExit, maxOf(enterLux + 4.0, peak * 0.85))
        }
        val exitLux = maxOf(enterLux + 3.0f, roundLuxThreshold(rawExit))
        val enterTxt = if (enterLux % 1f == 0f) enterLux.toInt().toString() else "%.1f".format(java.util.Locale.US, enterLux)
        val exitTxt = if (exitLux % 1f == 0f) exitLux.toInt().toString() else "%.1f".format(java.util.Locale.US, exitLux)
        return LuxCalibrationResult(
            ok = true,
            sampleCount = clean.size,
            minLux = (clean.first() * 10.0).toInt() / 10.0,
            medianLux = (med * 10.0).toInt() / 10.0,
            p75Lux = (peak * 10.0).toInt() / 10.0,
            enterBelowLux = enterLux,
            exitAboveLux = exitLux,
            summary = "${clean.size} readings · dark <= $enterTxt lx, bright >= $exitTxt lx",
        )
    }
}

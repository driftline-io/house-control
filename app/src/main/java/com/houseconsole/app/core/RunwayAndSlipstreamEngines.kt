package com.houseconsole.app.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 3.1 House Runway:
 * Backward-calculates from the next upcoming calendar event today so EV range,
 * wet-road travel buffer, cabin pre-conditioning, and damp-laundry reminders happen
 * automatically before anyone opens the app.
 */
object HouseRunwayEngine {
    enum class Urgency { CALM, SOON, URGENT }

    data class RunwayInput(
        val eventTitle: String,
        val eventStartMs: Long,
        val baseTravelMinutes: Int = 20,
        val weatherCondition: String? = null,
        val roundTripKm: Double? = null,
        val ev: EnergyNow.EvLive? = null,
        val finishedApplianceNames: List<String> = emptyList(),
        val nowMs: Long,
        val homeZone: ZoneId = ZoneId.systemDefault(),
    )

    data class RunwayPlan(
        val eventTitle: String,
        val weatherBufferMinutes: Int,
        val totalTravelMinutes: Int,
        val leaveAtMs: Long,
        val minutesUntilLeave: Int,
        val preConditionAtMs: Long?,
        val evShortfallKm: Double,
        val recommendedChargeMinutes: Int,
        val dampApplianceWarning: String?,
        val urgency: Urgency,
        val headline: String,
        val detail: String,
    )

    fun weatherBufferMinutes(condition: String?): Int {
        val c = condition.orEmpty().lowercase()
        return when {
            "storm" in c || "thunder" in c || "snow" in c || "blizzard" in c || "ice" in c -> 12
            "rain" in c || "pouring" in c || "shower" in c || "drizzle" in c || "hail" in c -> 8
            "fog" in c || "mist" in c -> 5
            else -> 0
        }
    }

    fun evaluate(input: RunwayInput): RunwayPlan? {
        if (input.eventTitle.isBlank() || input.eventStartMs <= input.nowMs) return null
        val horizonMs = 10L * 3_600_000L
        if (input.eventStartMs - input.nowMs > horizonMs) return null

        val bufMin = weatherBufferMinutes(input.weatherCondition)
        val travel = (input.baseTravelMinutes.coerceAtLeast(5)) + bufMin
        val leaveAt = input.eventStartMs - travel * 60_000L
        val minsLeft = ((leaveAt - input.nowMs) / 60_000.0).roundToInt()
        if (minsLeft < -10) return null

        val ev = input.ev
        val rangeKm = ev?.range?.let {
            HouseUnits.distanceToKm(it, ev.rangeUnit, haDefaultIsMiles = false)
        }
        val requiredKm = input.roundTripKm?.takeIf { it > 0.0 }
        val shortfall = if (requiredKm != null && rangeKm != null && ev.atHome) {
            (requiredKm * 1.15 - rangeKm).coerceAtLeast(0.0)
        } else {
            0.0
        }
        // ~45 km/h typical 7.2 kW home AC top-up assumption.
        val chargeMin = if (shortfall > 1.0) ceil((shortfall / 45.0) * 60.0).toInt().coerceAtLeast(5) else 0
        val preCondAt = if (ev?.atHome == true) leaveAt - 10L * 60_000L else null

        val damp = input.finishedApplianceNames.firstOrNull()?.let { "$it finished — empty before leaving" }
        val urgency = when {
            minsLeft <= 15 -> Urgency.URGENT
            minsLeft <= 45 -> Urgency.SOON
            else -> Urgency.CALM
        }

        val leaveTxt = when {
            minsLeft <= 0 -> "Leave now"
            minsLeft < 60 -> "Leave in ${minsLeft}m"
            else -> "Leave in ${minsLeft / 60}h ${minsLeft % 60}m"
        }
        val parts = mutableListOf<String>()
        if (bufMin > 0) parts += "+${bufMin}m weather buffer"
        if (chargeMin > 0) parts += "EV needs ${chargeMin}m charge"
        else if (preCondAt != null) parts += "cabin warms 10m before"
        if (damp != null) parts += damp

        return RunwayPlan(
            eventTitle = input.eventTitle,
            weatherBufferMinutes = bufMin,
            totalTravelMinutes = travel,
            leaveAtMs = leaveAt,
            minutesUntilLeave = minsLeft,
            preConditionAtMs = preCondAt,
            evShortfallKm = shortfall,
            recommendedChargeMinutes = chargeMin,
            dampApplianceWarning = damp,
            urgency = urgency,
            headline = "$leaveTxt · ${input.eventTitle}",
            detail = parts.joinToString(" · ").ifBlank { "Normal road timing · all clear" },
        )
    }
}

/**
 * 3.2 Chore Slipstream:
 * Fires zero-spam cues only inside genuine human-opportunity windows
 * (movie pause + finished laundry, evening arrival + overdue baton, passing shop + open groceries).
 */
object ChoreSlipstreamEngine {
    enum class CueKind { MOVIE_PAUSE_LAUNDRY, EVENING_ARRIVAL_BATON, PASSING_SHOP_GROCERIES }

    data class SlipstreamInput(
        val movieJustPaused: Boolean = false,
        val finishedLaundryName: String? = null,
        val laundryAreaId: String? = null,
        val justArrivedHome: Boolean = false,
        val overdueEveningBatonLabel: String? = null,
        val entryAreaId: String? = null,
        val nearShopName: String? = null,
        val openShoppingCount: Int = 0,
        val mutedAreaIds: Set<String> = emptySet(),
        val nowMs: Long = System.currentTimeMillis(),
        val homeZone: ZoneId = ZoneId.systemDefault(),
    )

    data class SlipstreamCue(
        val id: String,
        val kind: CueKind,
        val title: String,
        val detail: String,
        val targetAreaId: String? = null,
        val whisperOnly: Boolean = false,
        val cueGlowPct: Int = 30,
        val cueKelvin: Int = 2700,
    )

    fun evaluate(input: SlipstreamInput): List<SlipstreamCue> {
        val out = mutableListOf<SlipstreamCue>()
        val hour = Instant.ofEpochMilli(input.nowMs).atZone(input.homeZone).hour

        // 1. Movie paused/stopped while laundry is finished.
        if (input.movieJustPaused && !input.finishedLaundryName.isNullOrBlank()) {
            val muted = input.laundryAreaId != null && input.laundryAreaId in input.mutedAreaIds
            out += SlipstreamCue(
                id = "slip_laundry",
                kind = CueKind.MOVIE_PAUSE_LAUNDRY,
                title = "${input.finishedLaundryName} is ready",
                detail = if (muted) "Quiet cue while room is muted" else "Movie paused — soft hallway path ready",
                targetAreaId = input.laundryAreaId,
                whisperOnly = muted,
                cueGlowPct = 30,
                cueKelvin = 2700,
            )
        }

        // 2. Arriving home between 17:00–22:00 with an overdue evening baton.
        if (input.justArrivedHome && hour in 17..22 && !input.overdueEveningBatonLabel.isNullOrBlank()) {
            val muted = input.entryAreaId != null && input.entryAreaId in input.mutedAreaIds
            out += SlipstreamCue(
                id = "slip_baton_${input.overdueEveningBatonLabel.lowercase().replace(' ', '_')}",
                kind = CueKind.EVENING_ARRIVAL_BATON,
                title = input.overdueEveningBatonLabel,
                detail = "Welcome home — quick evening check before settling in",
                targetAreaId = input.entryAreaId,
                whisperOnly = muted || hour >= 21,
                cueGlowPct = 25,
                cueKelvin = 2400,
            )
        }

        // 3. Driving past a saved shop while shopping list has unchecked items.
        if (!input.nearShopName.isNullOrBlank() && input.openShoppingCount > 0) {
            out += SlipstreamCue(
                id = "slip_shop",
                kind = CueKind.PASSING_SHOP_GROCERIES,
                title = "${input.openShoppingCount} item${if (input.openShoppingCount == 1) "" else "s"} on the list",
                detail = "Passing ${input.nearShopName} — clears automatically when checked off",
                whisperOnly = true,
            )
        }

        return out
    }
}

/**
 * 3.3 Empathy Pulse:
 * Responds softly to exhausting late commutes or unexpected rest days at home —
 * dimming entry pathways with a slow fade, muting bedroom chimes, and snoozing non-urgent nudges.
 */
object EmpathyPulseEngine {
    enum class Kind { LATE_TOUGH_COMMUTE, REST_DAY_AT_HOME }

    data class EmpathyInput(
        val justArrivedHome: Boolean = false,
        val typicalArrivalHour: Int = 18,
        val driveDurationMinutes: Int = 0,
        val harshDrivingEventCount: Int = 0,
        val isRaining: Boolean = false,
        val sickOrRestDayActive: Boolean = false,
        val isAtHomeWeekdayMorning: Boolean = false,
        val nowMs: Long = System.currentTimeMillis(),
        val homeZone: ZoneId = ZoneId.systemDefault(),
    )

    data class EmpathyPlan(
        val kind: Kind,
        val headline: String,
        val detail: String,
        val pathwayDimPct: Int,
        val pathwayKelvin: Int,
        val fadeSec: Int,
        val muteBedrooms: Boolean,
        val snoozeBatonsUntilMorning: Boolean,
    )

    fun evaluate(input: EmpathyInput): EmpathyPlan? {
        val zdt = Instant.ofEpochMilli(input.nowMs).atZone(input.homeZone)
        val hour = zdt.hour
        val minute = zdt.minute
        val isLate = hour >= (input.typicalArrivalHour + 2).coerceAtMost(21) || (hour == 21 && minute >= 30) || hour >= 22 || hour < 4
        val isTough = input.harshDrivingEventCount >= 2 || (input.isRaining && input.driveDurationMinutes >= 35) || input.driveDurationMinutes >= 60

        if (input.justArrivedHome && isLate && isTough) {
            val reasons = buildList {
                if (input.isRaining) add("wet drive")
                if (input.harshDrivingEventCount >= 2) add("${input.harshDrivingEventCount} sharp driving events")
                if (input.driveDurationMinutes >= 35) add("${input.driveDurationMinutes}m commute")
            }.joinToString(" · ")
            return EmpathyPlan(
                kind = Kind.LATE_TOUGH_COMMUTE,
                headline = "Home safe · Rested mode ready",
                detail = "Detected late return ($reasons). Dim entry to 10% warm amber, mute bedrooms, and pause nudges until morning.",
                pathwayDimPct = 10,
                pathwayKelvin = 2200,
                fadeSec = 10,
                muteBedrooms = true,
                snoozeBatonsUntilMorning = true,
            )
        }

        val isWeekday = zdt.dayOfWeek != DayOfWeek.SATURDAY && zdt.dayOfWeek != DayOfWeek.SUNDAY
        if (input.sickOrRestDayActive || (isWeekday && input.isAtHomeWeekdayMorning && hour in 9..11 && input.isRaining)) {
            return EmpathyPlan(
                kind = Kind.REST_DAY_AT_HOME,
                headline = "Quiet Rest Mode",
                detail = "Soft low-warmth lighting and silenced chimes so recovery stays undisturbed.",
                pathwayDimPct = 22,
                pathwayKelvin = 2400,
                fadeSec = 10,
                muteBedrooms = true,
                snoozeBatonsUntilMorning = false,
            )
        }

        return null
    }
}

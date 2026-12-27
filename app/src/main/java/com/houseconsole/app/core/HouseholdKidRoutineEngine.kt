package com.houseconsole.app.core

import com.houseconsole.app.ha.Entity
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

internal object HouseholdKidRoutineEngine {
    fun starterKidMorningRoutine(): KidRoutine = KidRoutine(
        id = "kid_morning",
        name = "Morning Launch",
        kind = "morning",
        windowStartHhMm = "06:30",
        targetTimeHhMm = "08:15",
        weekdays = listOf(1, 2, 3, 4, 5),
        steps = listOf(
            KidRoutineStep("ks_dress", "Get dressed", "human-male-child"),
            KidRoutineStep("ks_teeth", "Brush teeth", "check-circle"),
            KidRoutineStep("ks_bag", "Pack school bag", "school"),
            KidRoutineStep("ks_lights", "Bedroom light off", "lightbulb-off-outline"),
        ),
        rewardTitle = "Ready on time!",
    )

    fun starterKidBedtimeRoutine(): KidRoutine = KidRoutine(
        id = "kid_bedtime",
        name = "Bedtime Wind-Down",
        kind = "bedtime",
        windowStartHhMm = "19:00",
        targetTimeHhMm = "20:30",
        weekdays = listOf(1, 2, 3, 4, 5, 6, 7),
        steps = listOf(
            KidRoutineStep("kb_pjs", "Pyjamas on", "weather-night"),
            KidRoutineStep("kb_teeth", "Brush teeth", "check-circle"),
            KidRoutineStep("kb_tidy", "Tidy floor", "auto-fix"),
            KidRoutineStep("kb_read", "Reading time", "text-box-outline"),
        ),
        rewardTitle = "Bedtime star!",
    )

    private fun parseHhMmMinutes(raw: String, fallbackMin: Int): Int {
        val parts = raw.trim().split(":")
        if (parts.size != 2) return fallbackMin
        val h = parts[0].toIntOrNull()?.coerceIn(0, 23) ?: return fallbackMin
        val m = parts[1].toIntOrNull()?.coerceIn(0, 59) ?: return fallbackMin
        return h * 60 + m
    }

    fun evaluateKidRoutines(
        routines: List<KidRoutine>,
        entities: Map<String, Entity>,
        rainSoon: Boolean = false,
        outsideTempC: Double? = null,
        currentUserId: String? = null,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<HouseholdLivingEngine.KidRoutineStatus> {
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zone)
        val todayIso = "%04d-%02d-%02d".format(zdt.year, zdt.monthValue, zdt.dayOfMonth)
        val nowMin = zdt.hour * 60 + zdt.minute
        val dow = zdt.dayOfWeek.value

        return routines.filter { it.enabled }.mapNotNull { r ->
            if (r.assignedUserIds.isNotEmpty() && !currentUserId.isNullOrBlank() && currentUserId !in r.assignedUserIds) {
                return@mapNotNull null
            }
            val startMin = parseHhMmMinutes(r.windowStartHhMm, 7 * 60)
            val targetMin = parseHhMmMinutes(r.targetTimeHhMm, 8 * 60 + 15)
            val endMin = (targetMin + 30).coerceAtMost(24 * 60 - 1)
            val inDay = r.weekdays.isEmpty() || dow in r.weekdays
            val inWindow = inDay && nowMin in startMin..endMin

            val stepStatuses = r.steps.map { step ->
                val autoHit = step.autoEntityId.isNotBlank() &&
                    entities[step.autoEntityId]?.let { e ->
                        e.available && e.state.equals(step.autoTargetState, ignoreCase = true)
                    } == true
                val manualDone = step.doneDateIso == todayIso
                HouseholdLivingEngine.KidStepStatus(step = step, isDone = manualDone || autoHit, autoTicked = autoHit && !manualDone)
            }
            val doneCount = stepStatuses.count { it.isDone }
            val weatherHint = if (r.kind == "morning") {
                when {
                    rainSoon -> "Pack a rain jacket"
                    outsideTempC != null && outsideTempC <= 16.0 -> "Grab a warm jumper (${outsideTempC.roundToInt()}°)"
                    outsideTempC != null && outsideTempC >= 29.0 -> "Pack a hat & water (${outsideTempC.roundToInt()}°)"
                    else -> null
                }
            } else null

            HouseholdLivingEngine.KidRoutineStatus(
                routine = r,
                steps = stepStatuses,
                doneCount = doneCount,
                totalCount = stepStatuses.size,
                minutesToTarget = (targetMin - nowMin).coerceAtLeast(0),
                isActiveWindow = inWindow,
                allDone = stepStatuses.isNotEmpty() && doneCount == stepStatuses.size,
                weatherHint = weatherHint,
                todayIso = todayIso,
            )
        }
    }

    fun toggleKidStep(
        routine: KidRoutine,
        stepId: String,
        todayIso: String,
    ): KidRoutine {
        val updatedSteps = routine.steps.map { s ->
            if (s.id == stepId) s.copy(doneDateIso = if (s.doneDateIso == todayIso) "" else todayIso) else s
        }
        val allDoneNow = updatedSteps.isNotEmpty() && updatedSteps.all { it.doneDateIso == todayIso }
        val nextStreak = if (allDoneNow && routine.lastCompletedDateIso != todayIso) {
            routine.streakDays + 1
        } else routine.streakDays
        return routine.copy(
            steps = updatedSteps,
            streakDays = nextStreak,
            lastCompletedDateIso = if (allDoneNow) todayIso else routine.lastCompletedDateIso,
        )
    }
}

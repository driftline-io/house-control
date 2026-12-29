package com.houseconsole.app.core

import android.content.SharedPreferences
import com.houseconsole.app.assistant.HabitEvent
import com.houseconsole.app.assistant.HabitState
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.core.content.edit

/* ========================================================================== */
/* 1. HABIT-OBSERVATION "GHOST AUTOMATIONS"                                   */
/* ========================================================================== */

object GhostAutomationEngine {

    data class GhostSuggestion(
        val id: String,
        val patternKey: String,
        val title: String,
        val subtitle: String,
        val timeLabel: String,
        val daysObserved: Int,
        val draftFlow: HouseFlow,
    )

    private val ELIGIBLE_SERVICES = setOf("turn_on", "turn_off", "open_cover", "close_cover", "lock")

    fun suggestGhosts(
        habitState: HabitState,
        entities: Map<String, Entity>,
        existingFlows: List<HouseFlow>,
        dismissedIds: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        areas: List<Area> = emptyList(),
        areaOf: Map<String, String> = emptyMap(),
    ): List<GhostSuggestion> {
        if (habitState.events.isEmpty()) return emptyList()
        val existingSignatures = existingFlows
            .filter { it.enabled && (it.expiresAtMs == 0L || it.expiresAtMs > nowMs) }
            .map { "${it.actionKind}|${it.actionEntityId}" }
            .toSet()

        val grouped = habitState.events
            .filter { it.service in ELIGIBLE_SERVICES && it.entityId in entities }
            .groupBy { "${it.domain}.${it.service}|${it.entityId}" }

        val areaNames = areas.associate { it.id to it.name }
        val results = mutableListOf<GhostSuggestion>()

        for ((patternKey, evs) in grouped) {
            if (evs.size < 3) continue
            val sample = evs.last()
            val ent = entities[sample.entityId] ?: continue
            val days = evs.map {
                Instant.ofEpochMilli(it.ts).atZone(zoneId).toLocalDate().toString()
            }.distinct()
            if (days.size < 3) continue

            val avgMin = evs.sumOf { it.minuteOfDay }.let { (it.toDouble() / evs.size).roundToInt() }.coerceIn(0, 1439)
            val varianceMin = evs.sumOf { m ->
                val d = abs(m.minuteOfDay - avgMin)
                if (d <= 1440 - d) d else 1440 - d
            }.toDouble() / evs.size
            // Only propose a ghost automation when the habit consistently occurs within ~60 min window
            if (varianceMin > 60.0) continue

            val actionKind = when (sample.service) {
                "turn_off" -> "turn_off"
                "open_cover" -> "open_cover"
                "close_cover" -> "close_cover"
                else -> "turn_on"
            }
            if ("$actionKind|${sample.entityId}" in existingSignatures) continue

            val ghostId = "ghost_${patternKey.replace(Regex("[^a-zA-Z0-9_]"), "_")}"
            if (ghostId in dismissedIds) continue

            val hh = avgMin / 60
            val mm = (avgMin % 60 / 5) * 5
            val timeStr = String.format(Locale.US, "%02d:%02d", hh, mm)
            val verb = when (actionKind) {
                "turn_off" -> "Turn off"
                "open_cover" -> "Open"
                "close_cover" -> "Close"
                else -> if (sample.domain == "lock") "Lock" else "Turn on"
            }
            val roomLabel = areaOf[ent.id]?.let { areaNames[it] }
            val title = "$verb ${ent.name} at $timeStr"
            val subtitle = buildString {
                append("Seen ${days.size} days around $timeStr")
                if (!roomLabel.isNullOrBlank()) append(" · $roomLabel")
            }

            val draft = HouseFlow(
                id = "flow_${ghostId}_${timeStr.replace(":", "")}",
                name = title,
                enabled = true,
                triggerKind = "time",
                triggerValue = timeStr,
                conditionKind = "anyone_home",
                actionKind = actionKind,
                actionEntityId = ent.id,
            )
            results += GhostSuggestion(
                id = ghostId,
                patternKey = patternKey,
                title = title,
                subtitle = subtitle,
                timeLabel = timeStr,
                daysObserved = days.size,
                draftFlow = draft,
            )
        }
        return results.sortedByDescending { it.daysObserved }.take(4)
    }

    fun buildTrialFlow(suggestion: GhostSuggestion, nowMs: Long = System.currentTimeMillis(), trialDays: Int = 3): HouseFlow =
        suggestion.draftFlow.copy(
            id = "trial_${suggestion.id}_${nowMs}",
            name = "${suggestion.title} (3-day trial)",
            expiresAtMs = nowMs + trialDays.coerceIn(1, 14) * 86_400_000L,
        )

    fun buildPermanentFlow(suggestion: GhostSuggestion): HouseFlow =
        suggestion.draftFlow.copy(
            id = "perm_${suggestion.id}",
            expiresAtMs = 0L,
        )
}

/* ========================================================================== */
/* 2. MORNING WHISPER DAILY BRIEF                                             */
/* ========================================================================== */

object MorningWhisperEngine {

    data class MorningBrief(
        val headline: String,
        val bullets: List<String>,
        val spokenSummary: String,
    )

    fun evaluate(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        calendarSummaries: List<String> = emptyList(),
        now: ZonedDateTime = ZonedDateTime.now(),
        ignoreWindowForPreview: Boolean = false,
        unitPrefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
        settledStreakNights: Int = 0,
    ): MorningBrief? {
        val minute = now.hour * 60 + now.minute
        if (!ignoreWindowForPreview && minute !in (5 * 60 + 30)..(10 * 60 + 30)) return null
        val x = EnergyNow(entities, config)
        val bullets = mutableListOf<String>()
        com.houseconsole.core.ha.SettledStreakEngine.morningGreeting(
            com.houseconsole.core.ha.SettledStreakEngine.StreakState(streakNights = settledStreakNights),
        )?.let { (lead, sub) -> bullets += "$lead — $sub" }

        x.soc?.let { soc ->
            val fc = x.forecastToday?.let { " · ${String.format(Locale.US, "%.1f", it)} kWh solar forecast" }.orEmpty()
            bullets += "Battery at ${soc.roundToInt()}%$fc"
        }

        val wTempC = EntityResolver.currentWeatherTempC(config, entities, haIsFahrenheit = unitPrefs.haIsFahrenheit)
        val wCond = EntityResolver.formatWeatherCondition(EntityResolver.currentWeatherCondition(config, entities))
        if (wTempC != null || !wCond.isNullOrBlank()) {
            val wt = listOfNotNull(
                wTempC?.let { HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = false) },
                wCond,
            ).joinToString(" · ")
            bullets += "Outside $wt"
        }

        val bedroomIds = areas.filter { a ->
            val n = a.name.lowercase()
            listOf("bed", "master", "suite", "kids", "nursery").any { it in n }
        }.associate { it.id to it.name }
        val warmestBed = entities.values
            .filter { areaOf[it.id] in bedroomIds && it.available }
            .mapNotNull { e ->
                val tempC = when (e.domain) {
                    "sensor" -> if (e.str("device_class") == "temperature") {
                        e.state.toDoubleOrNull()?.let { HouseUnits.entityTempToC(it, e, unitPrefs.haIsFahrenheit) }
                    } else null
                    "climate" -> e.double("current_temperature")?.let { HouseUnits.entityTempToC(it, e, unitPrefs.haIsFahrenheit) }
                    else -> null
                } ?: return@mapNotNull null
                bedroomIds[areaOf[e.id]]!! to tempC
            }
            .maxByOrNull { it.second }
        if (warmestBed != null && warmestBed.second >= 23.0) {
            val tStr = HouseUnits.formatCanonicalTempC(
                warmestBed.second,
                unitPrefs,
                decimals = if (unitPrefs.isFahrenheit) 0 else 1,
                includeUnit = false,
            )
            bullets += "${warmestBed.first} is warm ($tStr)"
        }

        if (calendarSummaries.isNotEmpty()) {
            bullets += calendarSummaries.take(2).joinToString(", ")
        }

        x.vehicles.firstOrNull()?.let { ev ->
            val pct = ev.battery?.roundToInt()?.let { "$it%" } ?: ""
            val rng = ev.range?.let { raw ->
                val rangeEnt = config.entities.resolvedEvs().firstOrNull { it.name == ev.name }?.range?.let { entities[it] }
                val km = HouseUnits.distanceToKm(raw, rangeEnt?.str("unit_of_measurement"), haDefaultIsMiles = unitPrefs.isImperialDistance)
                HouseUnits.formatDistanceKm(km, imperial = unitPrefs.isImperialDistance)
            }.orEmpty()
            val combined = listOf(pct, rng).filter { it.isNotBlank() }.joinToString(" · ")
            if (combined.isNotBlank()) bullets += "${ev.name}: $combined"
        }

        if (bullets.isEmpty()) return null
        val homeName = EntityResolver.homeName(config, entities)
        val headline = "Good morning · $homeName"
        val spoken = "$headline. ${bullets.take(3).joinToString(". ")}."
        return MorningBrief(headline = headline, bullets = bullets.take(5), spokenSummary = spoken)
    }
}

/* ========================================================================== */
/* 3. "LET HOUSE OPTIMIZE TONIGHT" 24H AUTOPILOT & SAVINGS TICKER             */
/* ========================================================================== */

object EnergyAutopilotEngine {

    data class AutopilotSlot(
        val windowLabel: String,
        val title: String,
        val detail: String,
        val estSavings: Double,
        val actionBadge: String,
        val calls: List<ServiceCallSpec>,
    )

    data class AutopilotPlan(
        val headline: String,
        val currencySymbol: String,
        val projectedSessionSavings: Double,
        val slots: List<AutopilotSlot>,
        val applyCalls: List<ServiceCallSpec>,
        val climateOverrides: List<ClimateOverride> = emptyList(),
        val restoreAfterMinutes: Int = 0,
    )

    fun buildNightPlan(
        config: AppConfig,
        entities: Map<String, Entity>,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): AutopilotPlan {
        val ec = config.entities
        val tariff = ec.tariff
        val cur = tariff.currencySymbol.ifBlank { "$" }
        val x = EnergyNow(entities, config)
        val slots = mutableListOf<AutopilotSlot>()
        val applyCalls = mutableListOf<ServiceCallSpec>()

        val peakRate = tariff.importWindows.maxOfOrNull { it.ratePerKwh } ?: tariff.peakRate
        val offPeakRate = tariff.importWindows.minOfOrNull { it.ratePerKwh } ?: tariff.offPeakRate
        val spread = (peakRate - offPeakRate).coerceAtLeast(0.08)

        // 1. HVAC thermal drift / struggling compressor shift across active air-conditioning zones
        val climates = entities.values.filter {
            it.domain == "climate" && it.available &&
                !EntityResolver.isEvEntity(config, it.id) &&
                !ClimateIntelligence.isWaterOrPoolClimate(it, config) &&
                "underfloor" !in "${it.id} ${it.name}".lowercase() &&
                "slab" !in "${it.id} ${it.name}".lowercase()
        }
        val activeClimates = climates.filter { !it.state.equals("off", ignoreCase = true) }
        val period = TariffCalculator.currentPeriod(tariff, now.hour)
        val climateOverrides = mutableListOf<ClimateOverride>()
        var restoreAfterMinutes = 0
        if (activeClimates.isNotEmpty()) {
            val nowMs = now.toInstant().toEpochMilli()
            restoreAfterMinutes = if (period.isPeak) {
                val endHour = tariff.peakEndHour % 24
                val curMin = now.hour * 60 + now.minute
                val endMin = endHour * 60
                val diff = if (endMin > curMin) endMin - curMin else (24 * 60 - curMin) + endMin
                diff.coerceIn(30, 240)
            } else {
                120
            }
            val anyF = activeClimates.any { HouseUnits.isEntityFahrenheit(it) }
            val ecoCalls = activeClimates.map { c ->
                val isF = HouseUnits.isEntityFahrenheit(c)
                val target = c.double("temperature") ?: if (isF) 72.0 else 22.0
                val delta = if (isF) 3.0 else 1.5
                val rawAdj = if (c.state.equals("heat", ignoreCase = true)) target - delta else target + delta
                val roundedAdj = if (isF) rawAdj.roundToInt().toDouble() else (rawAdj * 2).roundToInt() / 2.0
                climateOverrides += ClimateOverride(
                    entityId = c.id,
                    zoneName = c.name,
                    kind = "peak_shift",
                    label = "Peak trim (auto-restores)",
                    targetTemp = roundedAdj,
                    targetMode = c.state,
                    restoreMode = c.state,
                    restoreTemp = target,
                    startedAtMs = nowMs,
                    untilMs = nowMs + restoreAfterMinutes * 60_000L,
                )
                ServiceCallSpec(
                    "climate",
                    "set_temperature",
                    c.id,
                    buildJsonObject { put("temperature", roundedAdj) },
                )
            }
            val sav = activeClimates.size * 1.15 * spread.coerceAtLeast(0.15)
            slots += AutopilotSlot(
                windowLabel = if (period.isPeak) "Active now · Peak trim" else "Apply tonight ${String.format(Locale.US, "%02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24)}",
                title = "Shift ${activeClimates.size} HVAC zone${if (activeClimates.size == 1) "" else "s"} by ${if (anyF) "3°F" else "1.5°C"}",
                detail = "Temporary ${if (anyF) "3°F" else "1.5°C"} trim · auto-restores in ${restoreAfterMinutes}m",
                estSavings = sav,
                actionBadge = "CLIMATE",
                calls = ecoCalls,
            )
            applyCalls += ecoCalls
        }

        // 2. Battery arbitrage readiness (informational — no automated switch, $0 fake clickbait)
        val soc = x.soc
        val cap = x.capacity ?: 13.5
        if (soc != null) {
            val usableKwh = (soc / 100.0) * cap * 0.75
            val estAvoided = usableKwh * spread
            slots += AutopilotSlot(
                windowLabel = String.format(Locale.US, "%02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24),
                title = "Battery reserve at ${soc.roundToInt()}% for evening peak",
                detail = "Covers ~${String.format(Locale.US, "%.1f", usableKwh)} kWh (~${cur}${String.format(Locale.US, "%.2f", estAvoided)} peak offset)",
                estSavings = 0.0,
                actionBadge = "BATTERY",
                calls = emptyList(),
            )
        }

        // 3. EV off-peak delay only when plugged in / charging at home
        val evCfg = ec.resolvedEvs().firstOrNull()
        val evLive = x.vehicles.firstOrNull()
        if (evCfg != null && evLive != null && evLive.atHome) {
            val isPluggedIn = evLive.cable.equals("on", ignoreCase = true) ||
                evLive.charging.equals("charging", ignoreCase = true)
            if (isPluggedIn) {
                val bat = evLive.battery?.roundToInt() ?: 60
                val needsCharge = bat < 85
                val chargeSwitchId = evCfg.charging.takeIf { it.startsWith("switch.") }
                if (needsCharge && period.isPeak && chargeSwitchId != null && entities[chargeSwitchId]?.on == true) {
                    val pauseCall = ServiceCallSpec("switch", "turn_off", chargeSwitchId)
                    slots += AutopilotSlot(
                        windowLabel = "Until ${TariffCalculator.currentPeriod(tariff, tariff.offPeakStartHour).label}",
                        title = "Pause ${evLive.name} during Peak tariff",
                        detail = "Avoid ${cur}${String.format(Locale.US, "%.2f", peakRate)}/kWh charging until off-peak (${tariff.offPeakStartHour}:00)",
                        estSavings = 7.0 * spread,
                        actionBadge = "EV SHIFT",
                        calls = listOf(pauseCall),
                    )
                    applyCalls += pauseCall
                } else if (needsCharge) {
                    slots += AutopilotSlot(
                        windowLabel = "${tariff.offPeakStartHour}:00–06:00",
                        title = "${evLive.name} plugged in ($bat%) for off-peak",
                        detail = "Ready to charge at ${cur}${String.format(Locale.US, "%.2f", offPeakRate)}/kWh overnight",
                        estSavings = 0.0,
                        actionBadge = "EV READY",
                        calls = emptyList(),
                    )
                }
            }
        }

        // 4. Armed smart appliances on cheap power
        val standbyJobs = ec.energyAutoJobs.filter { it.armed }
        if (standbyJobs.isNotEmpty()) {
            slots += AutopilotSlot(
                windowLabel = "Next Free/Off-Peak",
                title = "${standbyJobs.size} appliance job${if (standbyJobs.size == 1) "" else "s"} queued",
                detail = standbyJobs.joinToString(", ") { it.label },
                estSavings = standbyJobs.size * 0.65,
                actionBadge = "AUTO-RUN",
                calls = emptyList(),
            )
        }

        val actionableTotal = slots.filter { it.calls.isNotEmpty() }.sumOf { it.estSavings }
        val headline = when {
            slots.isEmpty() -> "Add solar, battery, EV, or climate zones to view evening tariff tips"
            actionableTotal > 0.01 -> "Save ~${cur}${String.format(Locale.US, "%.2f", actionableTotal)} with ${applyCalls.size} quick action${if (applyCalls.size == 1) "" else "s"}"
            else -> "Evening energy readiness · Peak ${String.format(Locale.US, "%02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24)}"
        }
        return AutopilotPlan(
            headline = headline,
            currencySymbol = cur,
            projectedSessionSavings = actionableTotal,
            slots = slots,
            applyCalls = applyCalls,
            climateOverrides = climateOverrides,
            restoreAfterMinutes = restoreAfterMinutes,
        )
    }
}

object MonthlySavingsTracker {
    private fun monthKey(zoneId: ZoneId = ZoneId.systemDefault()): String {
        val d = LocalDate.now(zoneId)
        return "savings_${d.year}_${String.format(Locale.US, "%02d", d.monthValue)}"
    }

    fun getMonthlyTotal(prefs: SharedPreferences, zoneId: ZoneId = ZoneId.systemDefault()): Double =
        prefs.getFloat(monthKey(zoneId), 0f).toDouble().coerceAtLeast(0.0)

    fun record(prefs: SharedPreferences, amount: Double, zoneId: ZoneId = ZoneId.systemDefault()): Double {
        val key = monthKey(zoneId)
        val next = (prefs.getFloat(key, 0f).toDouble() + amount.coerceAtLeast(0.0)).toFloat()
        prefs.edit { putFloat(key, next) }
        return next.toDouble()
    }
}

/* ========================================================================== */
/* 4. SILENT APPLIANCE & HVAC HEALTH ANOMALY DETECTOR                         */
/* ========================================================================== */


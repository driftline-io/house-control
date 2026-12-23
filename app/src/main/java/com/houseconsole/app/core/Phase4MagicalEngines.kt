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
    ): MorningBrief? {
        val minute = now.hour * 60 + now.minute
        if (!ignoreWindowForPreview && minute !in (5 * 60 + 30)..(10 * 60 + 30)) return null
        val x = EnergyNow(entities, config)
        val bullets = mutableListOf<String>()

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
        if (activeClimates.isNotEmpty()) {
            val ecoCalls = activeClimates.map { c ->
                val target = c.double("temperature") ?: 22.0
                val adj = if (c.state.equals("heat", ignoreCase = true)) target - 1.5 else target + 1.5
                ServiceCallSpec(
                    "climate",
                    "set_temperature",
                    c.id,
                    buildJsonObject { put("temperature", (adj * 2).roundToInt() / 2.0) },
                )
            }
            val sav = activeClimates.size * 1.15 * spread.coerceAtLeast(0.15)
            slots += AutopilotSlot(
                windowLabel = if (period.isPeak) "Active now · Peak trim" else "Apply tonight ${String.format(Locale.US, "%02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24)}",
                title = "Shift ${activeClimates.size} HVAC zone${if (activeClimates.size == 1) "" else "s"} by 1.5°",
                detail = "Saves ~1.2 kWh per zone during high-tariff peak hours",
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
        prefs.edit().putFloat(key, next).apply()
        return next.toDouble()
    }
}

/* ========================================================================== */
/* 4. SILENT APPLIANCE & HVAC HEALTH ANOMALY DETECTOR                         */
/* ========================================================================== */

object ApplianceAnomalyEngine {

    data class HealthAnomaly(
        val id: String,
        val entityId: String,
        val title: String,
        val detail: String,
        val severity: String, // "warn" | "info"
        val category: String, // "hvac" | "appliance" | "standby"
    )

    private val CONTINUOUS_OK = listOf("fridge", "freezer", "server", "nas", "router", "modem", "rack", "aquarium", "fish", "ups")
    private val INFRA_TOKENS = setOf(
        "solar", "pv", "pv1", "pv2", "inverter", "string", "array", "battery", "grid",
        "export", "import", "ev", "charger", "poe", "circuit", "phase", "mains",
        // Solar/ESS brands, gateways & static nameplate spec sensors (e.g. Sigenergy / Sigen Plant ESS rated charging power)
        "sigen", "sigenergy", "plant", "ess", "bms", "pcs", "hybrid", "mppt",
        "enphase", "fronius", "solaredge", "sungrow", "goodwe", "huawei", "powerwall", "byd",
        "growatt", "foxess", "victron", "rated", "max", "maximum", "min", "minimum",
        "nominal", "limit", "capacity", "apparent", "reactive", "backup", "gateway", "ct",
    )
    private val INFRA_PHRASES = listOf(
        "house_load", "house load", "home_load", "home load", "total_load",
        "wall_connector", "room_power", "room power",
        "active power", "active_power", "charging power", "discharging power",
        "rated power", "maximum power", "max power", "power factor",
    )
    private val HIGH_DRAW_APPLIANCE_HINTS = listOf(
        "heater", "oven", "cooktop", "induction", "dryer", "pool", "spa", "water_heater", "kiln", "sauna",
    )

    private fun isNonAppliancePower(config: AppConfig, e: Entity, areaOf: Map<String, String> = emptyMap()): Boolean {
        val ec = config.entities
        val infraIds = buildSet {
            add(ec.pvPower); add(ec.pv1Power); add(ec.pv2Power)
            add(ec.loadPower); add(ec.batteryPower); add(ec.gridImportPower)
            add(ec.gridExportPower); add(ec.evPower)
            ec.resolvedEvs().forEach { add(it.power) }
        }
        if (e.id in infraIds) return true
        val aid = areaOf[e.id]
        if (!aid.isNullOrBlank() && e.id == "sensor.${aid}_power") return true
        val lowId = "${e.id} ${e.name}".lowercase()
        if (CONTINUOUS_OK.any { it in lowId } || INFRA_PHRASES.any { it in lowId }) return true
        val tokens = lowId.split(Regex("[^a-z0-9]+"))
        if (tokens.any { it in INFRA_TOKENS }) return true
        // Skip bare whole-room aggregate sensors (e.g. sensor.kitchen_power / "Patio Power") without an appliance noun
        val roomAggregate = Regex("^sensor\\.(living|living_room|kitchen|study|office|bedroom|main_bedroom|master_bedroom|kids_room|nursery|patio|garage|dining|hallway|lounge|bathroom|ensuite|laundry)(_room)?_power$")
        return roomAggregate.matches(e.id.lowercase())
    }

    fun detect(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<HealthAnomaly> {
        val out = mutableListOf<HealthAnomaly>()
        val nowSec = nowMs / 1000.0

        // 1. HVAC thermal drift / struggling compressor check
        for (e in entities.values) {
            if (e.domain != "climate" || !e.available) continue
            if (EntityResolver.isEvEntity(config, e.id) || e.id == config.entities.poolHeater) continue
            val action = e.str("hvac_action")?.lowercase().orEmpty()
            val cur = e.double("current_temperature") ?: continue
            val tgt = e.double("temperature") ?: continue
            val runtimeSec = if (e.lastChanged > 1_000_000.0) (nowSec - e.lastChanged).coerceAtLeast(0.0) else 0.0
            val strugglingCool = action == "cooling" && (cur - tgt) >= 2.2 && runtimeSec >= 5400.0
            val strugglingHeat = action == "heating" && (tgt - cur) >= 2.2 && runtimeSec >= 5400.0
            if (strugglingCool || strugglingHeat) {
                val mins = (runtimeSec / 60.0).roundToInt()
                out += HealthAnomaly(
                    id = "anom_hvac_${e.id}",
                    entityId = e.id,
                    title = "${e.name} ${if (strugglingCool) "cooling slowly" else "heating slowly"}",
                    detail = "${String.format(Locale.US, "%.1f", cur)}° vs ${String.format(Locale.US, "%.1f", tgt)}° target after ${mins}m — check filters or open doors",
                    severity = "warn",
                    category = "hvac",
                )
            }
        }

        // 2. Runaway continuous high-watt smart plug detection (> 100W for > 4h on non-always-on gear)
        for (e in entities.values) {
            if (e.domain != "sensor" || !e.available) continue
            val dc = e.str("device_class")?.lowercase()
            val unit = e.str("unit_of_measurement")?.lowercase().orEmpty()
            if (dc != "power" && unit != "w") continue
            if (isNonAppliancePower(config, e)) continue
            val watts = e.state.toDoubleOrNull()?.let { if (unit == "kw") it * 1000.0 else it } ?: continue
            val lowId = "${e.id} ${e.name}".lowercase()
            if (watts > 9500.0 && HIGH_DRAW_APPLIANCE_HINTS.none { it in lowId }) continue
            val runSec = if (e.lastChanged > 1_000_000.0) (nowSec - e.lastChanged).coerceAtLeast(0.0) else 0.0
            if (watts >= 120.0 && runSec >= 4 * 3600.0) {
                out += HealthAnomaly(
                    id = "anom_plug_${e.id}",
                    entityId = e.id,
                    title = "${e.name} drawing ${watts.roundToInt()}W continuously",
                    detail = "Active for ${(runSec / 3600.0).roundToInt()}h — verify heater/pump isn't stuck on",
                    severity = "warn",
                    category = "appliance",
                )
            }
        }

        // 3. Overnight phantom load spike (01:00..05:00 > 900W with lights off)
        val hour = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zoneId).hour
        val totalKw = EnergyNow(entities, config).loadKw
        val lightsOn = entities.values.count { it.domain == "light" && it.on }
        if (hour in 1..4 && totalKw != null && totalKw >= 1.1 && lightsOn == 0) {
            out += HealthAnomaly(
                id = "anom_overnight_base",
                entityId = config.entities.loadPower.ifBlank { "sensor.house_load" },
                title = "High overnight baseload (${String.format(Locale.US, "%.2f", totalKw)} kW)",
                detail = "Unusual night draw with all lights off — check pool, EV, or standby heaters",
                severity = "info",
                category = "standby",
            )
        }

        return out.take(5)
    }
}

/* ========================================================================== */
/* 5. ZERO-YAML CIRCADIAN SUN-MIRROR + "HOUSE TUCK-IN" BEDTIME SWEEP          */
/* ========================================================================== */

object CircadianTuckInEngine {

    data class TuckInPlan(
        val summary: String,
        val steps: List<String>,
        val calls: List<ServiceCallSpec>,
    )

    private val BEDROOM_HINTS = listOf("bed", "master", "suite", "kids", "nursery", "guest", "sleep")

    fun buildTuckInPlan(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): TuckInPlan {
        val areaNames = areas.associate { it.id to it.name }
        val calls = mutableListOf<ServiceCallSpec>()
        val steps = mutableListOf<String>()

        // 1. Close open blinds/shades
        val openCovers = entities.values.filter { e ->
            e.domain == "cover" && e.available && !EntityResolver.isEvEntity(config, e.id) &&
                e.state in setOf("open", "opening")
        }
        if (openCovers.isNotEmpty()) {
            openCovers.forEach { calls += ServiceCallSpec("cover", "close_cover", it.id) }
            steps += "Close ${openCovers.size} blind${if (openCovers.size == 1) "" else "s"}"
        }

        // 2. Bedroom lights -> warm 2200K 20% nightglow if on; common lights -> turn off
        val lit = entities.values.filter { it.domain == "light" && it.available && it.on && it.attrs["entity_id"] == null }
        val bedLights = lit.filter { l ->
            val roomName = areaOf[l.id]?.let { areaNames[it] }.orEmpty()
            val hay = "${l.name} ${l.id} $roomName".lowercase()
            BEDROOM_HINTS.any { it in hay }
        }
        val commonLights = lit.filterNot { it in bedLights }
        if (bedLights.isNotEmpty()) {
            bedLights.forEach { l ->
                calls += ServiceCallSpec(
                    "light",
                    "turn_on",
                    l.id,
                    buildJsonObject {
                        put("brightness_pct", 20)
                        put("color_temp_kelvin", 2200)
                    },
                )
            }
            steps += "Soften ${bedLights.size} bedroom light${if (bedLights.size == 1) "" else "s"} to 2200K amber"
        }
        if (commonLights.isNotEmpty()) {
            commonLights.forEach { calls += ServiceCallSpec("light", "turn_off", it.id) }
            steps += "Turn off ${commonLights.size} living/common light${if (commonLights.size == 1) "" else "s"}"
        }

        // 3. Lock unlocked exterior doors
        val unlocked = entities.values.filter {
            it.domain == "lock" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.state != "locked"
        }
        if (unlocked.isNotEmpty()) {
            unlocked.forEach { calls += ServiceCallSpec("lock", "lock", it.id) }
            steps += "Lock ${unlocked.joinToString(", ") { it.name }}"
        }

        val summary = if (steps.isEmpty()) "Everything is already tucked in for night" else steps.joinToString(" → ")
        return TuckInPlan(summary = summary, steps = steps, calls = calls)
    }
}

/* ========================================================================== */
/* 6. EPHEMERAL SCOPED GUEST PASS                                            */
/* ========================================================================== */

object GuestPassEngine {

    private val SENSITIVE_GUEST_DOMAINS = setOf("lock", "alarm_control_panel", "siren", "camera")

    fun createScopedGuestPolicy(
        userId: String,
        displayName: String,
        allowedAreaIds: List<String>,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        allowLights: Boolean = true,
        allowClimate: Boolean = true,
        allowCovers: Boolean = false,
        durationHours: Int = 24,
        nowMs: Long = System.currentTimeMillis(),
    ): UserAccessPolicy {
        val allowedDomains = buildSet {
            if (allowLights) add("light")
            if (allowClimate) { add("climate"); add("fan") }
            if (allowCovers) add("cover")
            add("media_player")
        }
        val allowMap = linkedMapOf<String, List<String>>()
        for (aid in allowedAreaIds) {
            val ids = entities.values
                .filter { areaOf[it.id] == aid && it.domain in allowedDomains && it.domain !in SENSITIVE_GUEST_DOMAINS }
                .map { it.id }
            allowMap[aid] = ids
        }
        val tabs = buildList {
            add("Areas")
            if (allowLights) add("Lights")
            if (allowClimate) add("Climate")
        }
        val hrs = durationHours.coerceIn(1, 336)
        return UserAccessPolicy(
            userId = userId.ifBlank { "guest_${UUID.randomUUID().toString().take(8)}" },
            displayName = displayName.ifBlank { "Guest Pass" },
            enabled = true,
            allowedTabs = tabs,
            allowedAreaIds = allowedAreaIds.distinct(),
            allowedEntitiesByArea = allowMap,
            uiMode = AppConfig.UI_MODE_SIMPLE,
            hideExactGps = true,
            expiresAtMs = nowMs + hrs * 3_600_000L,
        )
    }

    fun buildPassQrPayload(homeName: String, haUrl: String, policy: UserAccessPolicy, pin: String): String {
        val expSec = policy.expiresAtMs / 1000L
        return "HOUSEPASS://guest?home=${urlEnc(homeName)}&url=${urlEnc(haUrl)}&name=${urlEnc(policy.displayName)}&areas=${urlEnc(policy.allowedAreaIds.joinToString(","))}&pin=$pin&exp=$expSec"
    }

    private fun urlEnc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
}

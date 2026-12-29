package com.houseconsole.app.assistant

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseUnits
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.core.TariffCalculator
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.WeatherFacts
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.roundToInt

/** One thing the house intends to do today. [dynamic] steps compute their calls at execution time ("sweep"). */
data class PlanStep(
    val id: String,
    val timeMinute: Int,
    val title: String,
    val note: String,
    val icon: String,
    val calls: List<ServiceCallSpec> = emptyList(),
    val autonomyKey: String? = null,
    val savingDollars: Double = 0.0,
    val dynamic: String? = null,
    val reminderOnly: Boolean = false,
)

data class DayPlan(
    val dateIso: String,
    val headline: String,
    val steps: List<PlanStep>,
)

/**
 * "The house proposes its day": combines the weather forecast, solar forecast, tariff windows,
 * learned family routines and bedtime into a short schedule the household approves in one tap.
 */
object DayPlanner {

    private val ENTRY_KEYWORDS = listOf("porch", "entry", "front", "hall", "path", "driveway", "foyer")

    fun mainClimate(entities: Map<String, Entity>, config: AppConfig): Entity? {
        val ec = config.entities
        val candidates = entities.values.filter {
            it.domain == "climate" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.id != ec.poolHeater
        }
        ec.preconditionClimates.firstNotNullOfOrNull { id -> candidates.firstOrNull { it.id == id } }?.let { return it }
        return candidates.firstOrNull { c ->
            listOf("living", "lounge", "family", "main", "kitchen", "downstairs").any { kw -> c.id.lowercase().contains(kw) || c.name.lowercase().contains(kw) }
        } ?: candidates.firstOrNull()
    }

    private fun sunsetMinute(entities: Map<String, Entity>, now: ZonedDateTime): Int? {
        val iso = entities["sun.sun"]?.str("next_setting") ?: return null
        val t = runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(now.zone) }.getOrNull() ?: return null
        return if (t.toLocalDate() == now.toLocalDate()) t.hour * 60 + t.minute else null
    }

    fun build(
        now: ZonedDateTime,
        entities: Map<String, Entity>,
        config: AppConfig,
        weather: WeatherFacts?,
        todayMaxTemp: Double?,
        memory: RoutineMemory,
        labelsOf: Map<String, Set<String>> = emptyMap(),
        haIsFahrenheit: Boolean = false,
    ): DayPlan? {
        if (entities.isEmpty()) return null
        if (EntityResolver.vacationStatus(config, entities).active) return null
        val ec = config.entities
        val zone = now.zone
        val today = now.toLocalDate()
        val weekend = isWeekend(today)
        val nowMin = now.hour * 60 + now.minute
        val rawMaxT = todayMaxTemp ?: weather?.maxTempNext8h
        val weatherUnit = if (todayMaxTemp != null) null else EntityResolver.weather(config, entities)?.str("temperature_unit")
        val maxT = rawMaxT?.let { HouseUnits.tempToC(it, weatherUnit, haDefaultIsF = haIsFahrenheit) }
        val people = EntityResolver.people(entities)
        val arrivals = people.mapNotNull { p -> memory.typicalArrival(p.id, weekend, zone, today)?.let { p to it } }
        val earliestArrival = arrivals.minByOrNull { it.second.minuteOfDay }
        val solarForecast = entities[ec.forecastToday.ifBlank { "sensor.energy_production_today" }]?.state?.toDoubleOrNull()
        val strongSolar = (solarForecast ?: 0.0) >= 12.0
        val tariff = ec.tariff
        val peakRate = TariffCalculator.currentPeriod(tariff, 18).ratePerKwh
        val climate = mainClimate(entities, config)
        val steps = mutableListOf<PlanStep>()

        val climateUnit = climate?.let { it.str("temperature_unit") ?: it.str("unit_of_measurement") }
        val coolSetpoint = HouseUnits.cToEntityUnit(23.0, climateUnit, haDefaultIsF = haIsFahrenheit)
        val heatSetpoint = HouseUnits.cToEntityUnit(21.0, climateUnit, haDefaultIsF = haIsFahrenheit)
        val dispMax = maxT?.let { if (haIsFahrenheit) "${HouseUnits.cToF(it).roundToInt()}°F" else "${it.roundToInt()}°" }.orEmpty()

        // 1. Pre-cool on hot days (on free solar when the sun is strong; otherwise ~2.5h before the first person home)
        val hotThreshold = ec.preCoolHotTempC.coerceIn(22.0, 45.0)
        if (maxT != null && maxT >= hotThreshold && climate != null) {
            val fallback = earliestArrival?.second?.minuteOfDay?.minus(150) ?: (13 * 60)
            val at = if (strongSolar) 11 * 60 else fallback.coerceIn(10 * 60 + 30, 15 * 60)
            val midRate = if (strongSolar) 0.0 else TariffCalculator.currentPeriod(tariff, at / 60).ratePerKwh
            val saving = ((peakRate - midRate) * 2.5 * 10).roundToInt() / 10.0
            steps += PlanStep(
                id = "precool",
                timeMinute = at,
                title = "Pre-cool ${climate.name}",
                note = if (strongSolar) "On free solar · ready before the $dispMax peak" else "Ahead of the $dispMax peak & evening tariff",
                icon = "snowflake",
                calls = listOf(
                    ServiceCallSpec(
                        "climate", "set_temperature", climate.id,
                        JsonObject(mapOf("hvac_mode" to JsonPrimitive("cool"), "temperature" to JsonPrimitive(coolSetpoint))),
                    ),
                ),
                autonomyKey = "plan_precool",
                savingDollars = saving.coerceAtLeast(0.0),
            )
        }

        // 2. Pre-heat on cold days, 30 min before the first person is home (or 4:30pm)
        if (maxT != null && maxT <= 14.0 && climate != null) {
            val at = (earliestArrival?.second?.minuteOfDay?.minus(30) ?: (16 * 60 + 30)).coerceIn(6 * 60, 21 * 60)
            steps += PlanStep(
                id = "preheat",
                timeMinute = at,
                title = "Warm ${climate.name}",
                note = "Cold day (max $dispMax) · cosy before ${earliestArrival?.first?.name?.substringBefore(' ') ?: "everyone"} gets home",
                icon = "fire",
                calls = listOf(
                    ServiceCallSpec(
                        "climate", "set_temperature", climate.id,
                        JsonObject(mapOf("hvac_mode" to JsonPrimitive("heat"), "temperature" to JsonPrimitive(heatSetpoint))),
                    ),
                ),
                autonomyKey = "plan_preheat",
            )
        }

        // 3. Shade before the afternoon heat (prefers blinds tagged "shade"/"west" in HA or named "west")
        if (maxT != null && maxT >= 28.0) {
            val allOpenBlinds = entities.values.filter {
                it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) && it.id !in ec.rainCovers &&
                    it.str("device_class") !in setOf("garage", "gate", "door") && !it.id.contains("garage") &&
                    (it.int("current_position") ?: if (it.state == "open") 100 else 0) >= 50
            }
            val labeledShade = allOpenBlinds.filter { b ->
                val lbls = labelsOf[b.id].orEmpty()
                "shade" in lbls || "west" in lbls || "sun" in lbls
            }
            val westNamed = allOpenBlinds.filter { b ->
                val txt = "${b.id} ${b.name}".lowercase()
                Regex("""\bwest\b""").containsMatchIn(txt)
            }
            val blinds = when {
                labeledShade.isNotEmpty() -> labeledShade
                westNamed.isNotEmpty() -> westNamed
                else -> allOpenBlinds
            }
            if (blinds.isNotEmpty()) {
                val desc = when {
                    labeledShade.isNotEmpty() -> "shade blind"
                    westNamed.isNotEmpty() -> "west blind"
                    else -> "blind"
                }
                steps += PlanStep(
                    id = "shade",
                    timeMinute = 14 * 60 + 30,
                    title = "Lower ${blinds.size} $desc${if (blinds.size == 1) "" else "s"} to 20%",
                    note = "Blocks afternoon heat gain before the hottest hours",
                    icon = "blinds",
                    calls = blinds.map { ServiceCallSpec("cover", "set_cover_position", it.id, JsonObject(mapOf("position" to JsonPrimitive(20)))) },
                    autonomyKey = "plan_shade",
                    savingDollars = 0.4,
                )
            }
        }

        // 4. Arrival lights when someone usually gets home after dark
        val sunset = sunsetMinute(entities, now)
        val darkArrival = arrivals.filter { sunset != null && it.second.minuteOfDay >= sunset - 10 }.minByOrNull { it.second.minuteOfDay }
        if (darkArrival != null) {
            val lights = entities.values.filter { e ->
                e.domain == "light" && e.available && !e.attrs.containsKey("entity_id") &&
                    ENTRY_KEYWORDS.any { kw -> e.id.substringAfter('.').lowercase().contains(kw) || e.name.lowercase().contains(kw) }
            }.take(3)
            if (lights.isNotEmpty()) {
                steps += PlanStep(
                    id = "arrive_lights",
                    timeMinute = darkArrival.second.minuteOfDay - 10,
                    title = "Entry lights for ${darkArrival.first.name.substringBefore(' ')}",
                    note = "Usually home ~${formatMinute(darkArrival.second.minuteOfDay)}, after sunset",
                    icon = "outdoor-lamp",
                    calls = lights.map { ServiceCallSpec("light", "turn_on", it.id) },
                    autonomyKey = "plan_arrival_lights",
                )
            }
        }

        // 5. Free / solar power window reminder
        val freeWindow = tariff.importWindows.firstOrNull { it.ratePerKwh <= 0.02 }
        if (freeWindow != null) {
            steps += PlanStep(
                id = "free_window",
                timeMinute = freeWindow.startHour * 60,
                title = "Free power ${formatMinute(freeWindow.startHour * 60)}–${formatMinute(freeWindow.endHour * 60)}",
                note = "Good time for the dishwasher, laundry and pool pump",
                icon = "lightning-bolt",
                reminderOnly = true,
            )
        } else if ((solarForecast ?: 0.0) >= 20.0) {
            steps += PlanStep(
                id = "solar_window",
                timeMinute = 11 * 60,
                title = "Solar peak 11am–2pm",
                note = "Run laundry & the dishwasher on sunshine (${String.format(Locale.US, "%.0f", solarForecast)} kWh forecast)",
                icon = "solar-power",
                reminderOnly = true,
            )
        }

        // 6. Bedtime sweep at the household's usual bedtime
        val bed = memory.typicalBedtime(zone)?.minuteOfDay ?: (22 * 60 + 30)
        val bedAt = (if (bed < 12 * 60) bed + 1440 else bed) - 10
        steps += PlanStep(
            id = "bedtime",
            timeMinute = bedAt.coerceAtMost(23 * 60 + 50),
            title = "Bedtime sweep",
            note = "Lock up, lights off, blinds closed${memory.typicalBedtime(zone)?.let { " · usual bedtime ${formatMinute(it.minuteOfDay)}" } ?: ""}",
            icon = "weather-night",
            dynamic = "sweep",
            autonomyKey = "plan_bedtime",
        )

        val visible = steps.filter { it.timeMinute >= nowMin - 30 || it.id == "bedtime" }.sortedBy { it.timeMinute }
        if (visible.isEmpty()) return null
        val cond = EntityResolver.formatWeatherCondition(EntityResolver.currentWeatherCondition(config, entities))
        val headline = listOfNotNull(
            maxT?.let { "${it.roundToInt()}°" },
            cond,
            if (earliestArrival != null && !weekend) "first home ~${formatMinute(earliestArrival.second.minuteOfDay)}" else null,
        ).joinToString(" · ").ifBlank { "Today" }
        return DayPlan(today.toString(), headline, visible)
    }
}

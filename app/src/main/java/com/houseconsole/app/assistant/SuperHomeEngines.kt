package com.houseconsole.app.assistant

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.CircadianConfig
import com.houseconsole.app.core.EnergyAutoJob
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.PowerBreakdown
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.core.TariffCalculator
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.core.EnergyNow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/* -------------------------------------------------------------------------- */
/* 1.2 & 1.3 — VISUAL + NATURAL-LANGUAGE FLOW ENGINE                          */
/* -------------------------------------------------------------------------- */

object NaturalFlowParser {

    /**
     * Parses a plain-English automation sentence into a structured [HouseFlow].
     * Examples:
     *  - "Close the west blinds when it's over 30° and sunny"
     *  - "Turn on porch light at sunset if nobody is home"
     *  - "Turn off all lights at 11pm"
     *  - "Notify me when front door opens if everyone is away"
     */
    fun parse(
        prompt: String,
        entities: Map<String, Entity>,
        areas: List<Area> = emptyList(),
        config: AppConfig = runCatching { com.houseconsole.app.core.Endpoints.currentConfig() }.getOrElse { AppConfig() },
    ): HouseFlow? {
        val raw = prompt.trim()
        if (raw.length < 6) return null
        val low = raw.lowercase()

        // Split clauses softly around "when"/"at"/"if" so action matching prefers the action phrase
        val actionPart = low.split(Regex("\\b(?:when|if)\\b"), limit = 2).firstOrNull()?.trim().orEmpty()
        val triggerPart = low

        // 1. Action kind
        val actionKind = when {
            Regex("\\b(?:notify|alert|tell me|ping|message)\\b").containsMatchIn(actionPart) -> "notify"
            Regex("\\b(?:close|shut|lower)\\b").containsMatchIn(actionPart) -> "close_cover"
            Regex("\\b(?:open|raise)\\b").containsMatchIn(actionPart) -> "open_cover"
            Regex("\\b(?:cool|heat|set .* to \\d+°?|ac to)\\b").containsMatchIn(actionPart) -> "set_climate"
            Regex("\\b(?:turn off|switch off|shut off|off)\\b").containsMatchIn(actionPart) -> "turn_off"
            else -> "turn_on"
        }

        // 2. Action entity matching
        val wantedActionDomains = when (actionKind) {
            "close_cover", "open_cover" -> setOf("cover")
            "set_climate" -> setOf("climate")
            "notify" -> emptySet()
            else -> setOf("light", "switch", "fan", "climate", "media_player", "cover", "scene")
        }
        val actionEntity = if (wantedActionDomains.isEmpty()) null
        else findBestEntity(actionPart, entities, areas, wantedActionDomains, config = config)

        val climateTemp = Regex("(\\d{2})\\s*°?\\s*c?\\b").find(actionPart)?.groupValues?.getOrNull(1)

        // 3. Trigger kind & value
        val timeMatch = Regex("\\bat\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b").find(triggerPart)
        val tempAboveMatch = Regex("(?:over|above|>=?|reaches|exceeds)\\s*(\\d{2})\\s*°?").find(triggerPart)
        val tempBelowMatch = Regex("(?:under|below|<=?|drops below)\\s*(\\d{1,2})\\s*°?").find(triggerPart)

        var triggerKind = "entity_state"
        var triggerEntityId = ""
        var triggerValue = "on"

        when {
            "sunset" in triggerPart || "dusk" in triggerPart -> {
                triggerKind = "sunset"; triggerValue = ""
            }
            "sunrise" in triggerPart || "dawn" in triggerPart -> {
                triggerKind = "sunrise"; triggerValue = ""
            }
            timeMatch != null -> {
                val hRaw = timeMatch.groupValues[1].toIntOrNull() ?: 22
                val min = timeMatch.groupValues[2].toIntOrNull() ?: 0
                val ampm = timeMatch.groupValues[3]
                val h24 = when {
                    ampm == "pm" && hRaw in 1..11 -> hRaw + 12
                    ampm == "am" && hRaw == 12 -> 0
                    else -> hRaw.coerceIn(0, 23)
                }
                triggerKind = "time"
                triggerValue = String.format(Locale.US, "%02d:%02d", h24, min.coerceIn(0, 59))
            }
            tempAboveMatch != null -> {
                triggerKind = "temp_above"
                triggerValue = tempAboveMatch.groupValues[1]
            }
            tempBelowMatch != null -> {
                triggerKind = "temp_below"
                triggerValue = tempBelowMatch.groupValues[1]
            }
            Regex("\\b(?:when|once)\\s+(?:everyone leaves|nobody is home|everyone is away)\\b").containsMatchIn(triggerPart) -> {
                triggerKind = "everyone_away"; triggerValue = ""
            }
            Regex("\\b(?:when|once)\\s+(?:anyone arrives|someone arrives|someone gets home|i get home)\\b").containsMatchIn(triggerPart) -> {
                triggerKind = "anyone_home"; triggerValue = ""
            }
            else -> {
                val whenClause = triggerPart.substringAfter("when ", "").substringBefore(" if ").trim()
                val trigEnt = if (whenClause.isNotEmpty()) {
                    findBestEntity(
                        whenClause,
                        entities,
                        areas,
                        setOf("binary_sensor", "sensor", "switch", "light", "cover", "lock", "climate", "person"),
                        excludeId = actionEntity?.id,
                        config = config,
                    )
                } else null
                triggerKind = "entity_state"
                triggerEntityId = trigEnt?.id.orEmpty()
                triggerValue = when {
                    "closes" in whenClause || "closed" in whenClause -> when (trigEnt?.domain) {
                        "cover" -> "closed"
                        "lock" -> "locked"
                        else -> "off"
                    }
                    "turns off" in whenClause || "stops" in whenClause -> "off"
                    "unlocks" in whenClause || "unlocked" in whenClause -> "unlocked"
                    "locks" in whenClause || "locked" in whenClause -> "locked"
                    "opens" in whenClause || "open" in whenClause -> when (trigEnt?.domain) {
                        "cover" -> "open"
                        "lock" -> "unlocked"
                        else -> "on"
                    }
                    else -> "on"
                }
            }
        }

        // 4. Optional condition ("if ..." / "and sunny" / "while away")
        var conditionKind = "none"
        var conditionEntityId = ""
        var conditionValue = ""
        when {
            Regex("\\b(?:if|while)\\s+(?:nobody is home|everyone is away|no one is home|away)\\b").containsMatchIn(triggerPart) -> {
                conditionKind = "everyone_away"
            }
            Regex("\\b(?:if|while)\\s+(?:someone is home|anyone is home|at home)\\b").containsMatchIn(triggerPart) -> {
                conditionKind = "anyone_home"
            }
            Regex("\\b(?:and|if|while)\\s+(?:sunny|sun is up|daytime)\\b").containsMatchIn(triggerPart) -> {
                conditionKind = "sun_up"
            }
            Regex("\\b(?:and|if|while)\\s+(?:dark|night|after sunset|sun is down)\\b").containsMatchIn(triggerPart) -> {
                conditionKind = "sun_down"
            }
            Regex("\\bbattery\\s*(?:over|above|>=?)\\s*(\\d{2})").containsMatchIn(triggerPart) -> {
                conditionKind = "battery_above"
                conditionValue = Regex("\\bbattery\\s*(?:over|above|>=?)\\s*(\\d{2})").find(triggerPart)?.groupValues?.getOrNull(1) ?: "80"
            }
        }

        val actionValue = when (actionKind) {
            "set_climate" -> climateTemp ?: "22"
            "notify" -> {
                val trigName = entities[triggerEntityId]?.name
                if (trigName != null && triggerKind == "entity_state") {
                    val verb = when (triggerValue) {
                        "open", "unlocked", "on" -> if ("door" in trigName.lowercase() || "window" in trigName.lowercase()) "opened" else "activated"
                        "closed", "locked", "off" -> if ("door" in trigName.lowercase() || "window" in trigName.lowercase()) "closed" else "turned off"
                        else -> "is $triggerValue"
                    }
                    "$trigName $verb"
                } else {
                    raw.replace(Regex("^(?:notify|alert|tell|ping|message)\\s+(?:me|us)?\\s*(?:when|if)?\\s*", RegexOption.IGNORE_CASE), "")
                        .ifBlank { raw }
                        .replaceFirstChar { it.uppercase() }
                }
            }
            else -> ""
        }

        val cleanName = raw.replaceFirstChar { it.uppercase() }.take(56)
        return HouseFlow(
            id = "flow_${System.currentTimeMillis()}",
            name = cleanName,
            enabled = true,
            triggerKind = triggerKind,
            triggerEntityId = triggerEntityId,
            triggerValue = triggerValue,
            conditionKind = conditionKind,
            conditionEntityId = conditionEntityId,
            conditionValue = conditionValue,
            actionKind = actionKind,
            actionEntityId = actionEntity?.id.orEmpty(),
            actionValue = actionValue,
        )
    }

    private fun isVehicleEntity(e: Entity, config: AppConfig, evPrefixes: Set<String>): Boolean {
        if (EntityResolver.isEvEntity(config, e.id)) return true
        val lowName = e.name.lowercase()
        val lowObj = e.id.substringAfter('.').lowercase()
        if (evPrefixes.any { p -> lowObj.startsWith("${p}_") || lowName.startsWith("$p ") || lowName == p }) return true
        val vehiclePart = Regex("\\b(?:driver|passenger|frunk|trunk|tailgate|bonnet|boot|charge[_ ]?port|odometer|tyre|tire|sentry|defrost|car[_ ]door)\\b")
        return vehiclePart.containsMatchIn("$lowName ${lowObj.replace('_', ' ')}")
    }

    private fun findBestEntity(
        clause: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        allowedDomains: Set<String>,
        excludeId: String? = null,
        config: AppConfig = AppConfig(),
    ): Entity? {
        val stop = setOf(
            "the", "all", "turn", "switch", "open", "opens", "opened", "close", "closes", "closed",
            "shut", "set", "on", "off", "when", "if", "and", "at", "to", "for", "my", "our",
            "is", "are", "its", "it", "left", "stays", "over", "under", "above", "below",
            "notify", "me", "please", "home", "house",
        )
        val rawLow = clause.lowercase()
        val tokens = rawLow.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 && it !in stop }
        if (tokens.isEmpty()) return null
        val phrase = tokens.joinToString(" ")

        // Gather configured EV name/id prefixes so generic house prompts ("front door") never match a car door.
        val evPrefixes = buildSet {
            for (ev in config.entities.resolvedEvs()) {
                val nm = ev.name.trim().lowercase()
                if (nm.length >= 2) add(nm)
                listOf(ev.batteryLevel, ev.range, ev.charging, ev.lock, ev.location, ev.power).forEach { eid ->
                    val prefix = eid.substringAfter('.', "").substringBefore('_').lowercase()
                    if (prefix.length >= 3 && prefix !in setOf("battery", "sensor", "charge", "range", "speed", "front", "back")) add(prefix)
                }
            }
        }
        val promptMentionsVehicle = Regex("\\b(?:car|vehicle|ev|tesla|driver|passenger|trunk|frunk|charger|charging)\\b").containsMatchIn(rawLow) ||
            evPrefixes.any { it in rawLow }

        val diagRegex = Regex("\\b(?:battery|tamper|linkquality|signal|rssi|lqi|illuminance|update|firmware|voltage|current|uptime|diagnostic|identify|restart|reboot)\\b")
        val promptMentionsDiag = diagRegex.containsMatchIn(rawLow)

        val areaHits = areas.filter { a -> tokens.any { it in a.name.lowercase() } }.map { it.name.lowercase() }
        return entities.values
            .asSequence()
            .filter { it.domain in allowedDomains && it.id != excludeId }
            .filter { e -> promptMentionsVehicle || !isVehicleEntity(e, config, evPrefixes) }
            .map { e ->
                val cleanName = e.name.lowercase().trim()
                val hay = "$cleanName ${e.id.lowercase().replace('_', ' ')}"
                var score = 0
                var matchedTokens = 0
                for (tok in tokens) {
                    if (tok in hay) {
                        matchedTokens++
                        score += if (tok.length >= 4) 4 else 2
                    }
                }
                if (matchedTokens == 0) return@map e to -100
                // Strong boost for matching ALL requested words and contiguous phrase
                if (matchedTokens == tokens.size && tokens.size >= 2) score += 5
                if (phrase.length >= 4 && phrase in cleanName) score += 8
                if (cleanName == phrase) score += 6
                if (areaHits.any { it in hay }) score += 2
                // Prefer live, available entities over unavailable ones
                if (e.available) score += 6 else score -= 6
                // Domain & device_class hints
                val dc = e.str("device_class")?.lowercase().orEmpty()
                if (("blind" in tokens || "blinds" in tokens || "shade" in tokens || "curtain" in tokens || "skylight" in tokens) && e.domain == "cover") score += 4
                if (("light" in tokens || "lights" in tokens || "lamp" in tokens) && e.domain == "light") score += 4
                if ("door" in tokens) {
                    when {
                        e.domain == "binary_sensor" && dc in setOf("door", "garage_door", "opening") -> score += 7
                        e.domain == "lock" -> score += 6
                        e.domain == "cover" && dc in setOf("garage", "door", "gate") -> score += 5
                        e.domain == "binary_sensor" -> score += 2
                    }
                }
                if ("window" in tokens && e.domain == "binary_sensor" && dc == "window") score += 7
                if (("motion" in tokens || "movement" in tokens) && e.domain == "binary_sensor" && dc in setOf("motion", "occupancy", "presence")) score += 6
                if (("ac" in tokens || "aircon" in tokens || "heater" in tokens) && e.domain == "climate") score += 4
                // Penalize diagnostic/auxiliary entities unless explicitly asked for
                if (!promptMentionsDiag && diagRegex.containsMatchIn(hay)) score -= 12
                // Subtle tiebreaker favoring concise canonical entity names ("Front Door" > "Front Door Chime Volume")
                score -= (cleanName.length / 15)
                e to score
            }
            .filter { it.second >= 4 }
            .maxByOrNull { it.second }
            ?.first
    }

    fun describe(flow: HouseFlow, entities: Map<String, Entity>): String {
        val whenTxt = when (flow.triggerKind) {
            "time" -> "At ${flow.triggerValue.ifBlank { "22:00" }}"
            "sunset" -> "At sunset"
            "sunrise" -> "At sunrise"
            "temp_above" -> "When outdoor temp ≥ ${flow.triggerValue.ifBlank { "30" }}°"
            "temp_below" -> "When outdoor temp ≤ ${flow.triggerValue.ifBlank { "14" }}°"
            "everyone_away" -> "When everyone leaves home"
            "anyone_home" -> "When anyone arrives home"
            else -> {
                val n = entities[flow.triggerEntityId]?.name ?: flow.triggerEntityId.ifBlank { "entity" }
                "When $n becomes ${flow.triggerValue.ifBlank { "on" }}"
            }
        }
        val andTxt = when (flow.conditionKind) {
            "everyone_away" -> " · if everyone is away"
            "anyone_home" -> " · if someone is home"
            "sun_up" -> " · while sun is up"
            "sun_down" -> " · after sunset"
            "temp_above" -> " · if ≥ ${flow.conditionValue.ifBlank { "28" }}°"
            "battery_above" -> " · if battery ≥ ${flow.conditionValue.ifBlank { "80" }}%"
            "entity_state" -> {
                val n = entities[flow.conditionEntityId]?.name ?: flow.conditionEntityId.ifBlank { "entity" }
                " · if $n is ${flow.conditionValue.ifBlank { "on" }}"
            }
            else -> ""
        }
        val target = entities[flow.actionEntityId]?.name ?: flow.actionEntityId.ifBlank { "device" }
        val thenTxt = when (flow.actionKind) {
            "turn_off" -> "turn off $target"
            "close_cover" -> "close $target"
            "open_cover" -> "open $target"
            "set_climate" -> "set $target to ${flow.actionValue.ifBlank { "22" }}°"
            "notify" -> "notify \"${flow.actionValue.ifBlank { flow.name }}\""
            else -> "turn on $target"
        }
        return "$whenTxt$andTxt → $thenTxt"
    }

    /** Builds a Home Assistant `/api/config/automation/config/<id>` JSON payload for native HA persistence. */
    fun toHaAutomationJson(flow: HouseFlow, config: AppConfig, entities: Map<String, Entity>): JsonObject {
        val weatherId = EntityResolver.weatherId(config, entities) ?: "weather.forecast_home"
        val triggerObj = when (flow.triggerKind) {
            "time" -> buildJsonObject {
                put("platform", "time")
                put("at", "${flow.triggerValue.ifBlank { "22:00" }}:00")
            }
            "sunset" -> buildJsonObject { put("platform", "sun"); put("event", "sunset") }
            "sunrise" -> buildJsonObject { put("platform", "sun"); put("event", "sunrise") }
            "temp_above" -> buildJsonObject {
                put("platform", "numeric_state"); put("entity_id", weatherId); put("attribute", "temperature")
                put("above", flow.triggerValue.toDoubleOrNull() ?: 30.0)
            }
            "temp_below" -> buildJsonObject {
                put("platform", "numeric_state"); put("entity_id", weatherId); put("attribute", "temperature")
                put("below", flow.triggerValue.toDoubleOrNull() ?: 14.0)
            }
            "everyone_away" -> buildJsonObject {
                put("platform", "numeric_state"); put("entity_id", "zone.home"); put("below", 1)
            }
            "anyone_home" -> buildJsonObject {
                put("platform", "numeric_state"); put("entity_id", "zone.home"); put("above", 0)
            }
            else -> buildJsonObject {
                put("platform", "state")
                put("entity_id", flow.triggerEntityId)
                put("to", flow.triggerValue.ifBlank { "on" })
            }
        }
        val conditions = buildList<JsonObject> {
            when (flow.conditionKind) {
                "everyone_away" -> add(buildJsonObject { put("condition", "numeric_state"); put("entity_id", "zone.home"); put("below", 1) })
                "anyone_home" -> add(buildJsonObject { put("condition", "numeric_state"); put("entity_id", "zone.home"); put("above", 0) })
                "sun_up" -> add(buildJsonObject { put("condition", "state"); put("entity_id", "sun.sun"); put("state", "above_horizon") })
                "sun_down" -> add(buildJsonObject { put("condition", "state"); put("entity_id", "sun.sun"); put("state", "below_horizon") })
                "entity_state" -> if (flow.conditionEntityId.isNotBlank()) add(buildJsonObject {
                    put("condition", "state"); put("entity_id", flow.conditionEntityId); put("state", flow.conditionValue.ifBlank { "on" })
                })
            }
        }
        val dom = flow.actionEntityId.substringBefore('.').ifBlank { "homeassistant" }
        val actionObj = when (flow.actionKind) {
            "turn_off" -> buildJsonObject { put("service", "$dom.turn_off"); put("target", buildJsonObject { put("entity_id", flow.actionEntityId) }) }
            "close_cover" -> buildJsonObject { put("service", "cover.close_cover"); put("target", buildJsonObject { put("entity_id", flow.actionEntityId) }) }
            "open_cover" -> buildJsonObject { put("service", "cover.open_cover"); put("target", buildJsonObject { put("entity_id", flow.actionEntityId) }) }
            "set_climate" -> buildJsonObject {
                put("service", "climate.set_temperature")
                put("target", buildJsonObject { put("entity_id", flow.actionEntityId) })
                put("data", buildJsonObject { put("temperature", flow.actionValue.toDoubleOrNull() ?: 22.0) })
            }
            "notify" -> buildJsonObject {
                put("service", "persistent_notification.create")
                put("data", buildJsonObject { put("title", flow.name); put("message", flow.actionValue.ifBlank { flow.name }) })
            }
            else -> buildJsonObject { put("service", "$dom.turn_on"); put("target", buildJsonObject { put("entity_id", flow.actionEntityId) }) }
        }
        return buildJsonObject {
            put("alias", flow.name)
            put("description", "Created by House Console")
            put("mode", "single")
            put("trigger", JsonArray(listOf(triggerObj)))
            put("condition", JsonArray(conditions))
            put("action", JsonArray(listOf(actionObj)))
        }
    }
}

/** Evaluates [HouseFlow] rising-edge triggers and conditions on every House Brain tick. */
class FlowEngine {
    data class FiredFlow(val flow: HouseFlow, val calls: List<ServiceCallSpec>, val notifyMessage: String? = null)

    private val prevStates = mutableMapOf<String, Boolean>()
    private val lastFiredMs = mutableMapOf<String, Long>()

    fun buildCalls(flow: HouseFlow): Pair<List<ServiceCallSpec>, String?> {
        if (flow.actionKind == "notify") return emptyList<ServiceCallSpec>() to flow.actionValue.ifBlank { flow.name }
        val target = flow.actionEntityId.trim()
        if (target.isEmpty()) return emptyList<ServiceCallSpec>() to null
        val dom = target.substringBefore('.')
        val call = when (flow.actionKind) {
            "turn_off" -> ServiceCallSpec(dom, "turn_off", target)
            "close_cover" -> ServiceCallSpec("cover", "close_cover", target)
            "open_cover" -> ServiceCallSpec("cover", "open_cover", target)
            "set_climate" -> ServiceCallSpec(
                "climate",
                "set_temperature",
                target,
                buildJsonObject { put("temperature", flow.actionValue.toDoubleOrNull() ?: 22.0) },
            )
            else -> ServiceCallSpec(dom, "turn_on", target)
        }
        return listOf(call) to null
    }

    fun evaluate(
        flows: List<HouseFlow>,
        entities: Map<String, Entity>,
        config: AppConfig,
        now: ZonedDateTime,
    ): List<FiredFlow> {
        val nowMs = now.toInstant().toEpochMilli()
        val outTemp = EntityResolver.currentWeatherTemp(config, entities)
        val sunState = entities["sun.sun"]?.state?.lowercase()
        val people = EntityResolver.people(entities)
        val anyoneHome = people.any { it.state.equals("home", ignoreCase = true) }
        val everyoneAway = people.isNotEmpty() && people.none { it.state.equals("home", ignoreCase = true) }
        val nowHHmm = String.format(Locale.US, "%02d:%02d", now.hour, now.minute)
        val soc = config.entities.batterySoc.takeIf { it.isNotBlank() }?.let { entities[it]?.state?.toDoubleOrNull() }

        val fired = mutableListOf<FiredFlow>()
        for (flow in flows) {
            if (!flow.enabled) continue
            if (flow.expiresAtMs > 0L && nowMs >= flow.expiresAtMs) continue
            // If mirrored natively into HA and that HA automation is enabled, let HA run it to avoid double-firing
            if (flow.haAutomationId.isNotBlank() && entities[flow.haAutomationId]?.on == true) continue

            val active = when (flow.triggerKind) {
                "time" -> flow.triggerValue.trim() == nowHHmm
                "sunset" -> sunState == "below_horizon"
                "sunrise" -> sunState == "above_horizon"
                "temp_above" -> outTemp != null && outTemp >= (flow.triggerValue.toDoubleOrNull() ?: 30.0)
                "temp_below" -> outTemp != null && outTemp <= (flow.triggerValue.toDoubleOrNull() ?: 14.0)
                "everyone_away" -> everyoneAway
                "anyone_home" -> anyoneHome
                else -> {
                    val e = entities[flow.triggerEntityId]
                    val target = flow.triggerValue.trim().lowercase().ifEmpty { "on" }
                    e != null && e.available && e.state.lowercase() == target
                }
            }
            val wasActive = prevStates.put(flow.id, active)
            if (wasActive == null) continue // prime baseline on first tick so flows don't fire on app boot
            if (!active || wasActive) continue // rising edge only

            val last = lastFiredMs[flow.id] ?: 0L
            if (nowMs - last < 120_000L) continue

            val condOk = when (flow.conditionKind) {
                "none", "" -> true
                "anyone_home" -> anyoneHome
                "everyone_away" -> everyoneAway
                "sun_up" -> sunState == "above_horizon"
                "sun_down" -> sunState == "below_horizon"
                "temp_above" -> outTemp != null && outTemp >= (flow.conditionValue.toDoubleOrNull() ?: 28.0)
                "battery_above" -> soc != null && soc >= (flow.conditionValue.toDoubleOrNull() ?: 80.0)
                "entity_state" -> {
                    val ce = entities[flow.conditionEntityId]
                    ce != null && ce.available && ce.state.equals(flow.conditionValue.ifBlank { "on" }, ignoreCase = true)
                }
                else -> true
            }
            if (!condOk) continue

            val (calls, msg) = buildCalls(flow)
            if (calls.isNotEmpty() || msg != null) {
                lastFiredMs[flow.id] = nowMs
                fired += FiredFlow(flow, calls, msg)
            }
        }
        return fired
    }
}

/* -------------------------------------------------------------------------- */
/* 2.1 — ADAPTIVE CIRCADIAN LIGHTING ENGINE                                   */
/* -------------------------------------------------------------------------- */

class CircadianEngine {
    private data class Applied(val kelvin: Int, val bri: Int, val atMs: Long)

    data class BatchResult(
        val calls: List<ServiceCallSpec>,
        val targetKelvin: Int,
        val targetBriPct: Int,
        val sunElevation: Double,
    )

    private val applied = mutableMapOf<String, Applied>()
    private val manuallyOverridden = mutableSetOf<String>()

    companion object {
        /** Computes target (kelvin, brightness 1..255) for a given solar elevation in degrees. */
        fun targetForSun(elevationDeg: Double, cfg: CircadianConfig): Pair<Int, Int> {
            val minK = cfg.minKelvin.coerceIn(1800, 4000)
            val maxK = cfg.maxKelvin.coerceIn(minK + 300, 6500)
            // Smooth 0..1 curve from -6° (civil twilight) to +45° (high sun)
            val frac = ((elevationDeg + 6.0) / 51.0).coerceIn(0.0, 1.0)
            val smooth = frac * frac * (3.0 - 2.0 * frac)
            val kelvin = (minK + (maxK - minK) * smooth).roundToInt()
            val minB = cfg.minBrightnessPct.coerceIn(10, 100)
            val maxB = cfg.maxBrightnessPct.coerceIn(minB, 100)
            val briPct = (minB + (maxB - minB) * smooth).roundToInt()
            val bri255 = ((briPct / 100.0) * 255.0).roundToInt().coerceIn(1, 255)
            return kelvin to bri255
        }
    }

    /**
     * Produces service calls for opted-in rooms' active lights.
     * Automatically yields to manual adjustments until a light turns off and back on.
     */
    fun computeCalls(
        cfg: CircadianConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        nowMs: Long,
    ): List<ServiceCallSpec> = computeCallsDetailed(cfg, entities, areaOf, nowMs).calls

    fun computeCallsDetailed(
        cfg: CircadianConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        nowMs: Long,
    ): BatchResult {
        val sunEl = entities["sun.sun"]?.double("elevation") ?: 0.0
        val (targetK, targetBri) = targetForSun(sunEl, cfg)
        val targetBriPct = ((targetBri / 255.0) * 100.0).roundToInt().coerceIn(1, 100)
        if (!cfg.enabled || cfg.areaIds.isEmpty()) return BatchResult(emptyList(), targetK, targetBriPct, sunEl)
        val areaSet = cfg.areaIds.toSet()
        val calls = mutableListOf<ServiceCallSpec>()

        for (e in entities.values) {
            if (e.domain != "light" || !e.available) continue
            if (e.attrs["entity_id"] != null) continue // skip aggregate light groups
            val areaId = areaOf[e.id] ?: continue
            if (areaId !in areaSet) continue

            if (!e.on) {
                // Turning the light off clears any manual override so circadian resumes cleanly next time
                manuallyOverridden.remove(e.id)
                applied.remove(e.id)
                continue
            }
            if (e.id in manuallyOverridden) continue

            val colorModes = e.strings("supported_color_modes").map { it.lowercase() }
            val supportsCt = "color_temp" in colorModes || e.int("min_color_temp_kelvin") != null || e.int("color_temp_kelvin") != null
            val supportsBri = supportsCt || "brightness" in colorModes || "rgb" in colorModes || "hs" in colorModes || "xy" in colorModes || e.int("brightness") != null
            if (!supportsCt && !(cfg.adjustBrightness && supportsBri)) continue

            val curK = e.int("color_temp_kelvin")
            val curBri = e.int("brightness")
            val curMode = e.str("color_mode")?.lowercase()

            // Detect manual user override since our last applied values
            val prev = applied[e.id]
            if (prev != null && nowMs - prev.atMs > 8_000L) {
                val colorChangedToRgb = supportsCt && curMode != null && curMode in setOf("rgb", "hs", "xy", "rgbw", "rgbww")
                val kDrifted = supportsCt && curK != null && abs(curK - prev.kelvin) > 450
                val bDrifted = cfg.adjustBrightness && curBri != null && abs(curBri - prev.bri) > 38
                if (colorChangedToRgb || kDrifted || bDrifted) {
                    manuallyOverridden += e.id
                    continue
                }
            }

            // Clamp Kelvin to this bulb's supported hardware bounds
            val bulbMin = e.int("min_color_temp_kelvin") ?: 2000
            val bulbMax = e.int("max_color_temp_kelvin") ?: 6500
            val clampedK = targetK.coerceIn(bulbMin, bulbMax)

            val needsK = supportsCt && (curK == null || abs(curK - clampedK) >= 150)
            val needsB = cfg.adjustBrightness && supportsBri && (curBri == null || abs(curBri - targetBri) >= 15)
            if (!needsK && !needsB) continue
            if (prev != null && nowMs - prev.atMs < 90_000L) continue

            val data = buildJsonObject {
                if (supportsCt) put("color_temp_kelvin", clampedK)
                if (cfg.adjustBrightness && supportsBri) put("brightness", targetBri)
                put("transition", 3)
            }
            calls += ServiceCallSpec("light", "turn_on", e.id, data)
            applied[e.id] = Applied(clampedK, targetBri, nowMs)
        }
        return BatchResult(calls, targetK, targetBriPct, sunEl)
    }

    fun overriddenIds(): Set<String> = manuallyOverridden.toSet()
}

/* -------------------------------------------------------------------------- */
/* 2.2 — VACATION PRESENCE SIMULATOR                                          */
/* -------------------------------------------------------------------------- */

/**
 * One completed calendar day of real occupied-home lighting intervals, stored as
 * 30-minute slots (`0..47`) -> light entity IDs that were ON for >= 5 minutes.
 */
@Serializable
data class VacationLightDay(
    val dateIso: String,
    /** ISO day-of-week: 1 = Monday .. 7 = Sunday. */
    val dayOfWeek: Int,
    /** 30-minute slot index (0..47) -> light entity IDs on >= 5 min in that slot. */
    val slots: Map<Int, List<String>> = emptyMap(),
)

/**
 * Rolling multi-week memory of real household lighting habits learned from Home Assistant
 * Recorder history (up to 30 days per pull) and cached locally for up to 42 days (6 weeks).
 * Evenings where everyone was away or Vacation Mode was active are excluded so the simulator
 * never learns from empty-house or self-simulated nights.
 */
@Serializable
data class VacationLightHistoryState(
    val days: Map<String, VacationLightDay> = emptyMap(),
    /** Lights detected as continuously ON (>= 65% of 24h) — excluded from simulation. */
    val alwaysOnIds: Set<String> = emptySet(),
    val refreshedAtMs: Long = 0L,
    /** Home timezone ID (`ZoneId.id`) used to bucket 30-min slots; mismatch triggers clean re-ingest. */
    val zoneId: String = "",
)

class VacationSimulator {
    private var awaySinceMs: Long? = null
    private val simulatedOn = mutableSetOf<String>()

    enum class ScheduleBasis {
        /** Learned strictly from matching days of the week (3+ past samples of that weekday). */
        SAME_DAY_OF_WEEK,
        /** Learned from matching day-of-week blended with same day-type (weekday/weekend). */
        DAY_AND_WEEK_PATTERN,
        /** Learned from recent occupied evenings across all days. */
        RECENT_EVENINGS,
        /** Deterministic fallback rotation used before history is available. */
        FALLBACK_ROTATION,
    }

    data class ScheduleEntry(
        val entityId: String,
        val lightName: String,
        val areaId: String,
        val areaName: String,
        val startMinute: Int,
        val endMinute: Int,
        val activeNow: Boolean = false,
        /** Learned historical likelihood (0..100%) across matching evenings, or null for fallback. */
        val confidencePct: Int? = null,
    )

    data class SchedulePreview(
        val dateIso: String,
        val fromHour: Int,
        val untilHour: Int,
        val entries: List<ScheduleEntry>,
        val eligibleAreas: List<Pair<String, String>>,
        val basis: ScheduleBasis = ScheduleBasis.FALLBACK_ROTATION,
        val basisSummary: String = "",
        val totalHistoryDays: Int = 0,
        val sameDaySamples: Int = 0,
    )

    companion object {
        private const val MIN_SLOT_ON_MS = 5L * 60_000L
        private const val ALWAYS_ON_ADD_FRACTION = 0.65
        private const val ALWAYS_ON_CLEAR_FRACTION = 0.50
        private const val CORE_PROB_THRESHOLD = 0.40
        private const val OCCASIONAL_PROB_THRESHOLD = 0.25
        private const val JITTER_MAX_MIN = 6

        private val EXCLUDED_LIGHT_TOKENS = listOf(
            "segment_", "status_led", "indicator", "backlight",
            "cooker_hood", "range_hood", "hood_ambient", "hood_light",
            "u7_", "unifi_", "wled",
        )
        private val SECONDARY_LIGHT_TOKENS = listOf(
            "led", "strip", "kickboard", "splashback", "balcony",
            "outside", "outdoor", "entry", "garden", "pool", "porch", "stair",
        )
        private val PRIMARY_LIGHT_TOKENS = listOf(
            "dimmer", "ceiling", "downlight", "spot", "pendant", "main", "lamp", "lights",
        )

        /** Non-negative deterministic 31-bit hash immune to Int.MIN_VALUE modulo traps. */
        private fun stableHash(vararg parts: Any): Int {
            var h = -2128831035 // FNV-1a 32-bit offset basis
            for (p in parts) {
                val s = p.toString()
                for (ch in s) {
                    h = (h xor ch.code) * 16777619
                }
                h = (h xor 0xFF) * 16777619
            }
            // Final avalanche mix
            h = h xor (h ushr 16)
            h *= -2048144789
            h = h xor (h ushr 13)
            return h and 0x7FFFFFFF
        }

        /** True if a light is a real room light suitable for presence simulation. */
        internal fun isEligibleLight(
            e: Entity,
            areaId: String?,
            alwaysOnIds: Set<String> = emptySet(),
        ): Boolean {
            if (e.domain != "light" || !e.available) return false
            if (e.id in alwaysOnIds) return false
            if (e.attrs["entity_id"] != null) return false // skip HA light groups
            if (areaId.isNullOrBlank()) return false // skip unassigned device/AP LEDs
            val lowId = e.id.lowercase()
            val lowName = e.name.lowercase()
            if (EXCLUDED_LIGHT_TOKENS.any { it in lowId || it in lowName }) return false
            return true
        }

        private fun lightPriority(e: Entity): Int {
            val low = "${e.id.lowercase()} ${e.name.lowercase()}"
            val secondary = SECONDARY_LIGHT_TOKENS.any { it in low }
            val primary = PRIMARY_LIGHT_TOKENS.any { it in low }
            return when {
                primary && !secondary -> 0
                !secondary -> 1
                primary -> 2
                else -> 3
            }
        }

        /** Groups eligible candidate lights by area, sorted deterministically with main room lights first. */
        internal fun candidateLightsByArea(
            cfg: VacationConfig,
            entities: Map<String, Entity>,
            areaOf: Map<String, String>,
            ignoreAreaFilter: Boolean = false,
            alwaysOnIds: Set<String> = emptySet(),
        ): List<Pair<String, List<Entity>>> {
            val areaSet = if (ignoreAreaFilter) emptySet() else cfg.areaIds.toSet()
            return entities.values
                .filter { e ->
                    val aid = areaOf[e.id]
                    isEligibleLight(e, aid, alwaysOnIds) && (areaSet.isEmpty() || aid in areaSet)
                }
                .groupBy { areaOf[it.id]!! }
                .entries
                .sortedBy { it.key }
                .map { (aid, list) ->
                    aid to list.sortedWith(compareBy<Entity> { lightPriority(it) }.thenBy { it.id.lowercase() })
                }
        }

        private fun parseBinaryEvents(
            entries: List<JsonObject>,
            isActive: (String) -> Boolean,
        ): List<Pair<Long, Boolean>> {
            val out = ArrayList<Pair<Long, Boolean>>(entries.size)
            for (o in entries) {
                val st = (o["s"] as? JsonPrimitive)?.content ?: continue
                if (st.equals("unknown", true) || st.equals("unavailable", true)) continue
                val sec = (o["lu"] as? JsonPrimitive)?.doubleOrNull
                    ?: (o["lc"] as? JsonPrimitive)?.doubleOrNull
                    ?: continue
                out += (sec * 1000.0).toLong() to isActive(st)
            }
            if (out.size > 1) out.sortBy { it.first }
            return out
        }

        /** Exact milliseconds an entity spent in the active state during [winStartMs, winEndMs). */
        private fun activeMsInWindow(
            events: List<Pair<Long, Boolean>>,
            winStartMs: Long,
            winEndMs: Long,
        ): Long {
            if (events.isEmpty() || winEndMs <= winStartMs) return 0L
            var state = false
            var curT = winStartMs
            var onMs = 0L
            for ((ts, active) in events) {
                if (ts <= winStartMs) {
                    state = active
                } else if (ts < winEndMs) {
                    if (state) onMs += ts - curT
                    curT = ts
                    state = active
                } else {
                    break
                }
            }
            if (state) onMs += winEndMs - curT
            return onMs
        }

        /**
         * Ingests Home Assistant `history/history_during_period` payloads into a rolling multi-week
         * [VacationLightHistoryState], excluding days where Vacation Mode was on or everyone was away
         * for the evening, and auto-detecting always-on lights (>= 65% of 24h).
         */
        fun ingestHistory(
            existing: VacationLightHistoryState,
            lightHistory: Map<String, List<JsonObject>>,
            personHistory: Map<String, List<JsonObject>> = emptyMap(),
            vacationModeHistory: List<JsonObject> = emptyList(),
            nowMs: Long,
            zone: ZoneId = ZoneId.systemDefault(),
            maxKeepDays: Int = 42,
        ): VacationLightHistoryState {
            val baseExisting = if (existing.zoneId == zone.id) existing else VacationLightHistoryState(zoneId = zone.id)
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val lightEvents = lightHistory.mapValues { (_, raw) ->
                parseBinaryEvents(raw) { it.equals("on", ignoreCase = true) }
            }.filterValues { it.isNotEmpty() }

            if (lightEvents.isEmpty()) {
                return baseExisting.copy(refreshedAtMs = nowMs, zoneId = zone.id)
            }

            val earliestLightMs = lightEvents.values.minOf { it.first().first }
            val earliestDate = Instant.ofEpochMilli(earliestLightMs).atZone(zone).toLocalDate()
            val cutoffDate = today.minusDays(maxKeepDays.toLong())
            val firstDate = if (earliestDate.isAfter(cutoffDate)) earliestDate else cutoffDate

            val personEvents = personHistory.mapValues { (_, raw) ->
                parseBinaryEvents(raw) { it.equals("home", ignoreCase = true) }
            }.filterValues { it.isNotEmpty() }

            val vacEvents = parseBinaryEvents(vacationModeHistory) { s ->
                val low = s.trim().lowercase()
                low in setOf("on", "true", "vacation", "holiday", "away", "travel")
            }

            // Collect complete past days (skip partial first day if recording began after 17:00, and skip away/vacation days)
            val occupiedDates = mutableListOf<LocalDate>()
            var d = firstDate
            while (d.isBefore(today)) {
                val cutoff17Ms = d.atTime(17, 0).atZone(zone).toInstant().toEpochMilli()
                if (earliestLightMs <= cutoff17Ms) {
                    val eveStartMs = d.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
                    val eveEndMs = d.atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
                    val eveSpan = (eveEndMs - eveStartMs).coerceAtLeast(1L).toDouble()

                    val vacActive = vacEvents.isNotEmpty() &&
                        (activeMsInWindow(vacEvents, eveStartMs, eveEndMs) / eveSpan) >= 0.50

                    val coveringPeople = personEvents.values.filter { it.first().first <= eveEndMs }
                    val everyoneAwayEve = coveringPeople.isNotEmpty() && coveringPeople.all { evs ->
                        (activeMsInWindow(evs, eveStartMs, eveEndMs) / eveSpan) < 0.15
                    }

                    if (!vacActive && !everyoneAwayEve) {
                        occupiedDates += d
                    }
                }
                d = d.plusDays(1)
            }

            if (occupiedDates.isEmpty()) {
                return baseExisting.copy(refreshedAtMs = nowMs, zoneId = zone.id)
            }

            // Detect always-on lights (>= 65% of 24h across complete occupied days)
            val nextAlwaysOn = baseExisting.alwaysOnIds.toMutableSet()
            if (occupiedDates.size >= 2) {
                val sampleDates = occupiedDates.takeLast(14)
                val dayBounds = sampleDates.map { day ->
                    val s = day.atStartOfDay(zone).toInstant().toEpochMilli()
                    val e = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    s to e
                }
                val totalSpan = dayBounds.sumOf { (s, e) -> (e - s).coerceAtLeast(1L) }.toDouble()
                for ((eid, evs) in lightEvents) {
                    val onTotal = dayBounds.sumOf { (s, e) -> activeMsInWindow(evs, s, e) }
                    val frac = onTotal / totalSpan
                    if (frac >= ALWAYS_ON_ADD_FRACTION) nextAlwaysOn += eid
                    else if (frac < ALWAYS_ON_CLEAR_FRACTION) nextAlwaysOn -= eid
                }
            }

            // Build 30-minute slot maps per occupied day
            val mergedDays = baseExisting.days.toMutableMap()
            for (day in occupiedDates) {
                val dayStart = day.atStartOfDay(zone)
                val slotMap = LinkedHashMap<Int, MutableList<String>>()
                val slotBounds = Array(48) { slot ->
                    val s = dayStart.plusMinutes(slot * 30L).toInstant().toEpochMilli()
                    val e = dayStart.plusMinutes((slot + 1) * 30L).toInstant().toEpochMilli()
                    s to e
                }
                for ((eid, evs) in lightEvents) {
                    if (eid in nextAlwaysOn) continue
                    for (slot in 0 until 48) {
                        val (s, e) = slotBounds[slot]
                        if (activeMsInWindow(evs, s, e) >= MIN_SLOT_ON_MS) {
                            slotMap.getOrPut(slot) { mutableListOf() }.add(eid)
                        }
                    }
                }
                val cleanSlots = slotMap.mapValues { (_, list) -> list.sorted() }
                mergedDays[day.toString()] = VacationLightDay(
                    dateIso = day.toString(),
                    dayOfWeek = day.dayOfWeek.value,
                    slots = cleanSlots,
                )
            }

            val cutoffIso = cutoffDate.toString()
            val prunedDays = mergedDays.entries
                .filter { it.key >= cutoffIso }
                .sortedBy { it.key }
                .takeLast(maxKeepDays)
                .associate { it.key to it.value }

            return VacationLightHistoryState(
                days = prunedDays,
                alwaysOnIds = nextAlwaysOn,
                refreshedAtMs = nowMs,
                zoneId = zone.id,
            )
        }

        /** Deterministic fallback 30-min slot selection (used only when no history exists). */
        internal fun chosenLightsForSlot(
            byArea: List<Pair<String, List<Entity>>>,
            dayOfYear: Int,
            slot: Int,
        ): List<Pair<String, Entity>> {
            if (byArea.isEmpty()) return emptyList()
            val h0 = stableHash(dayOfYear, slot, 0)
            val pickCount = if (byArea.size == 1) 1 else 1 + (h0 % 2)
            val firstIdx = h0 % byArea.size
            val indices = if (pickCount == 1) {
                listOf(firstIdx)
            } else {
                val step = 1 + (stableHash(dayOfYear, slot, 1) % (byArea.size - 1))
                listOf(firstIdx, (firstIdx + step) % byArea.size)
            }
            val out = mutableListOf<Pair<String, Entity>>()
            for (idx in indices) {
                val (aid, areaLights) = byArea[idx]
                val light = areaLights.firstOrNull() ?: continue
                out += aid to light
            }
            return out
        }

        private fun jitteredBounds(
            date: LocalDate,
            entityId: String,
            rawStartMin: Int,
            rawEndMin: Int,
            winStartMin: Int,
            winEndMin: Int,
            applyJitter: Boolean,
        ): Pair<Int, Int> {
            if (!applyJitter) return rawStartMin.coerceIn(winStartMin, winEndMin) to rawEndMin.coerceIn(winStartMin, winEndMin)
            val span = (JITTER_MAX_MIN * 2) + 1
            val startDelta = (stableHash(date.toEpochDay(), entityId, "start") % span) - JITTER_MAX_MIN
            val endDelta = (stableHash(date.toEpochDay(), entityId, "end") % span) - JITTER_MAX_MIN
            val minDur = minOf(15, (rawEndMin - rawStartMin).coerceAtLeast(1))
            val s = (rawStartMin + startDelta).coerceIn(winStartMin, (winEndMin - minDur).coerceAtLeast(winStartMin))
            val e = (rawEndMin + endDelta).coerceIn((s + minDur).coerceAtMost(winEndMin), winEndMin)
            return s to e
        }

        /**
         * Builds the exact evening ON/OFF lighting schedule for [date], shared identically by
         * runtime evaluation and the Vacation Schedule UI. Uses real historical day-of-week &
         * time-slot usage from [history] whenever available, falling back to deterministic rotation.
         */
        fun previewSchedule(
            cfg: VacationConfig,
            entities: Map<String, Entity>,
            areaOf: Map<String, String>,
            areas: List<Area>,
            date: LocalDate,
            now: ZonedDateTime? = null,
            simulatingNow: Boolean = false,
            history: VacationLightHistoryState = VacationLightHistoryState(),
            applyJitter: Boolean = true,
        ): SchedulePreview {
            val areaNames = areas.associate { it.id to it.name }
            val allEligibleAreas = candidateLightsByArea(
                cfg, entities, areaOf, ignoreAreaFilter = true, alwaysOnIds = history.alwaysOnIds,
            ).map { (aid, _) ->
                aid to (areaNames[aid] ?: aid.replace('_', ' ').replaceFirstChar { it.uppercase() })
            }.sortedBy { it.second.lowercase() }

            val fromH = cfg.activeFromHour.coerceIn(0, 23)
            val untilH = cfg.activeUntilHour.coerceIn(fromH + 1, 24)
            val byArea = candidateLightsByArea(
                cfg, entities, areaOf, ignoreAreaFilter = false, alwaysOnIds = history.alwaysOnIds,
            )
            if (byArea.isEmpty()) {
                return SchedulePreview(
                    dateIso = date.toString(),
                    fromHour = fromH,
                    untilHour = untilH,
                    entries = emptyList(),
                    eligibleAreas = allEligibleAreas,
                    basis = ScheduleBasis.FALLBACK_ROTATION,
                    basisSummary = "No eligible room lights selected",
                    totalHistoryDays = history.days.size,
                )
            }

            val winStartMin = fromH * 60
            val winEndMin = untilH * 60
            val nowMinute = if (simulatingNow && now != null && now.toLocalDate() == date) {
                now.hour * 60 + now.minute
            } else -1

            // Partition historical days strictly before target date
            val targetIso = date.toString()
            val pastDays = history.days.values.filter { it.dateIso < targetIso }
            val targetDow = date.dayOfWeek.value
            val targetWeekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
            val sameDow = pastDays.filter { it.dayOfWeek == targetDow }
            val otherSameType = pastDays.filter {
                it.dayOfWeek != targetDow && ((it.dayOfWeek >= 6) == targetWeekend)
            }
            val otherDays = pastDays.filter {
                it.dayOfWeek != targetDow && ((it.dayOfWeek >= 6) != targetWeekend)
            }
            val dayName = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())

            // Determine history weighting tier
            val useHistory = pastDays.size >= 2
            if (useHistory) {
                val basis: ScheduleBasis
                val wDow: Double
                val wSameType: Double
                val wOther: Double
                val summary: String
                when {
                    sameDow.size >= 3 -> {
                        basis = ScheduleBasis.SAME_DAY_OF_WEEK
                        wDow = 1.0; wSameType = 0.0; wOther = 0.0
                        summary = "Based on ${sameDow.size} past ${dayName}s"
                    }
                    sameDow.isNotEmpty() && (sameDow.size + otherSameType.size) >= 4 -> {
                        basis = ScheduleBasis.DAY_AND_WEEK_PATTERN
                        wDow = 2.0; wSameType = 1.0; wOther = 0.0
                        val kind = if (targetWeekend) "weekend evenings" else "weekdays"
                        summary = "Based on ${sameDow.size + otherSameType.size} past $kind (weighted to ${dayName}s)"
                    }
                    pastDays.size >= 3 -> {
                        basis = if (sameDow.isNotEmpty()) ScheduleBasis.DAY_AND_WEEK_PATTERN else ScheduleBasis.RECENT_EVENINGS
                        wDow = 2.0; wSameType = 1.0; wOther = 0.35
                        summary = if (sameDow.isNotEmpty()) {
                            "Based on ${pastDays.size} past evenings (weighted to ${dayName}s)"
                        } else {
                            "Based on ${pastDays.size} past evenings"
                        }
                    }
                    else -> {
                        basis = ScheduleBasis.RECENT_EVENINGS
                        wDow = 1.5; wSameType = 1.0; wOther = 1.0
                        summary = "Based on ${pastDays.size} past evenings"
                    }
                }
                val denom = wDow * sameDow.size + wSameType * otherSameType.size + wOther * otherDays.size

                if (denom > 0.0) {
                    // Pre-index slot membership sets for fast lookup
                    val sameDowSets = sameDow.map { day -> day.slots.mapValues { it.value.toHashSet() } }
                    val sameTypeSets = otherSameType.map { day -> day.slots.mapValues { it.value.toHashSet() } }
                    val otherSets = otherDays.map { day -> day.slots.mapValues { it.value.toHashSet() } }

                    fun probFor(entityId: String, slot: Int): Double {
                        var num = 0.0
                        if (wDow > 0.0) num += wDow * sameDowSets.count { it[slot]?.contains(entityId) == true }
                        if (wSameType > 0.0) num += wSameType * sameTypeSets.count { it[slot]?.contains(entityId) == true }
                        if (wOther > 0.0) num += wOther * otherSets.count { it[slot]?.contains(entityId) == true }
                        return num / denom
                    }

                    // Per-(date, areaId) deterministic roll in [0, 1) so occasional rooms turn on as a full natural block
                    val areaRoll = byArea.associate { (aid, _) ->
                        aid to ((stableHash(date.toEpochDay(), aid, "occasional") % 1000) / 1000.0)
                    }

                    data class OpenRun(
                        val entity: Entity,
                        val areaId: String,
                        val startSlot: Int,
                        var endSlot: Int,
                        var probSum: Double,
                        var slotCount: Int,
                    )

                    val open = LinkedHashMap<String, OpenRun>()
                    val finished = mutableListOf<ScheduleEntry>()
                    var prevInArea = emptyMap<String, String>()

                    fun flushHistoryRun(run: OpenRun) {
                        val (sMin, eMin) = jitteredBounds(
                            date = date,
                            entityId = run.entity.id,
                            rawStartMin = run.startSlot * 30,
                            rawEndMin = run.endSlot * 30,
                            winStartMin = winStartMin,
                            winEndMin = winEndMin,
                            applyJitter = applyJitter,
                        )
                        val avgPct = ((run.probSum / run.slotCount.coerceAtLeast(1)) * 100.0).roundToInt().coerceIn(1, 100)
                        finished += ScheduleEntry(
                            entityId = run.entity.id,
                            lightName = run.entity.name,
                            areaId = run.areaId,
                            areaName = areaNames[run.areaId] ?: run.areaId.replace('_', ' ').replaceFirstChar { it.uppercase() },
                            startMinute = sMin,
                            endMinute = eMin,
                            activeNow = nowMinute in sMin until eMin,
                            confidencePct = avgPct,
                        )
                    }

                    for (slot in (fromH * 2) until (untilH * 2)) {
                        val picked = mutableListOf<Triple<String, Entity, Double>>()
                        val nextPrev = HashMap<String, String>()
                        for ((aid, areaLights) in byArea) {
                            val scored = areaLights.map { e -> e to probFor(e.id, slot) }
                            val topP = scored.maxOfOrNull { it.second } ?: 0.0
                            if (topP < OCCASIONAL_PROB_THRESHOLD) continue

                            val prevId = prevInArea[aid]
                            val chosenPair = prevId?.let { pid ->
                                scored.firstOrNull { (e, p) ->
                                    e.id == pid && p >= OCCASIONAL_PROB_THRESHOLD && (topP - p) <= 0.08
                                }
                            } ?: scored
                                .filter { (_, p) -> (topP - p) <= 0.05 }
                                .minWithOrNull(compareBy<Pair<Entity, Double>> { lightPriority(it.first) }.thenByDescending { it.second }.thenBy { it.first.id.lowercase() })

                            val (light, p) = chosenPair ?: continue
                            val roll = areaRoll[aid] ?: 1.0
                            val include = p >= CORE_PROB_THRESHOLD || (p >= OCCASIONAL_PROB_THRESHOLD && roll < p)
                            if (include) {
                                picked += Triple(aid, light, p)
                                nextPrev[aid] = light.id
                            }
                        }
                        prevInArea = nextPrev

                        val pickedIds = picked.map { it.second.id }.toSet()
                        val closing = open.keys.filter { it !in pickedIds }
                        for (id in closing) open.remove(id)?.let(::flushHistoryRun)
                        for ((aid, light, p) in picked) {
                            val existingRun = open[light.id]
                            if (existingRun != null) {
                                existingRun.endSlot = slot + 1
                                existingRun.probSum += p
                                existingRun.slotCount += 1
                            } else {
                                open[light.id] = OpenRun(light, aid, slot, slot + 1, p, 1)
                            }
                        }
                    }
                    for (run in open.values) flushHistoryRun(run)

                    if (finished.isNotEmpty()) {
                        return SchedulePreview(
                            dateIso = targetIso,
                            fromHour = fromH,
                            untilHour = untilH,
                            entries = finished.sortedWith(
                                compareBy<ScheduleEntry> { it.startMinute }
                                    .thenBy { it.areaName.lowercase() }
                                    .thenBy { it.lightName.lowercase() },
                            ),
                            eligibleAreas = allEligibleAreas,
                            basis = basis,
                            basisSummary = summary,
                            totalHistoryDays = pastDays.size,
                            sameDaySamples = sameDow.size,
                        )
                    }
                }
            }

            // Fallback: deterministic 30-min rotation (used before history accumulates or if selected rooms have no history)
            val dayOfYear = date.dayOfYear
            data class FallbackRun(val entity: Entity, val areaId: String, val startSlot: Int, var endSlot: Int)
            val open = LinkedHashMap<String, FallbackRun>()
            val finished = mutableListOf<ScheduleEntry>()

            fun flushFallback(run: FallbackRun) {
                val sMin = run.startSlot * 30
                val eMin = run.endSlot * 30
                finished += ScheduleEntry(
                    entityId = run.entity.id,
                    lightName = run.entity.name,
                    areaId = run.areaId,
                    areaName = areaNames[run.areaId] ?: run.areaId.replace('_', ' ').replaceFirstChar { it.uppercase() },
                    startMinute = sMin,
                    endMinute = eMin,
                    activeNow = nowMinute in sMin until eMin,
                    confidencePct = null,
                )
            }

            for (slot in (fromH * 2) until (untilH * 2)) {
                val picks = chosenLightsForSlot(byArea, dayOfYear, slot)
                val pickedIds = picks.map { it.second.id }.toSet()
                val closing = open.keys.filter { it !in pickedIds }
                for (id in closing) open.remove(id)?.let(::flushFallback)
                for ((aid, light) in picks) {
                    val existingRun = open[light.id]
                    if (existingRun != null) {
                        existingRun.endSlot = slot + 1
                    } else {
                        open[light.id] = FallbackRun(light, aid, slot, slot + 1)
                    }
                }
            }
            for (run in open.values) flushFallback(run)

            val fallbackSummary = if (pastDays.size >= 2) {
                "Default rotation — no recent evening usage in selected rooms"
            } else {
                "Default rotation — learning your evening light history"
            }
            return SchedulePreview(
                dateIso = targetIso,
                fromHour = fromH,
                untilHour = untilH,
                entries = finished.sortedWith(
                    compareBy<ScheduleEntry> { it.startMinute }
                        .thenBy { it.areaName.lowercase() }
                        .thenBy { it.lightName.lowercase() },
                ),
                eligibleAreas = allEligibleAreas,
                basis = ScheduleBasis.FALLBACK_ROTATION,
                basisSummary = fallbackSummary,
                totalHistoryDays = pastDays.size,
                sameDaySamples = sameDow.size,
            )
        }
    }

    fun restoreSimulatedOn(ids: Set<String>) {
        simulatedOn.clear()
        simulatedOn.addAll(ids)
    }

    fun currentSimulatedOn(): Set<String> = simulatedOn.toSet()

    fun isSimulating(
        cfg: VacationConfig,
        entities: Map<String, Entity>,
        nowMs: Long,
        haVacationActive: Boolean = false,
    ): Boolean {
        val people = EntityResolver.people(entities)
        val everyoneAway = people.isNotEmpty() && people.none { it.state.equals("home", ignoreCase = true) }
        if (!everyoneAway) {
            awaySinceMs = null
            return false
        }
        if (awaySinceMs == null) awaySinceMs = nowMs
        if (cfg.enabled || haVacationActive) return true
        if (cfg.autoAfterHours > 0) {
            val awayHours = (nowMs - (awaySinceMs ?: nowMs)) / 3_600_000.0
            return awayHours >= cfg.autoAfterHours
        }
        return false
    }

    data class EvalResult(
        val calls: List<ServiceCallSpec>,
        val reason: String,
    )

    fun evaluate(
        cfg: VacationConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        now: ZonedDateTime,
        history: VacationLightHistoryState = VacationLightHistoryState(),
        haVacationActive: Boolean = false,
    ): List<ServiceCallSpec> = evaluateDetailed(cfg, entities, areaOf, now, history, haVacationActive).calls

    fun evaluateDetailed(
        cfg: VacationConfig,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        now: ZonedDateTime,
        history: VacationLightHistoryState = VacationLightHistoryState(),
        haVacationActive: Boolean = false,
    ): EvalResult {
        val nowMs = now.toInstant().toEpochMilli()
        val active = isSimulating(cfg, entities, nowMs, haVacationActive)
        val inEvening = now.hour in cfg.activeFromHour until cfg.activeUntilHour

        // If someone came home or evening ended, cleanly turn off only the lights we simulated on
        if (!active || !inEvening) {
            if (simulatedOn.isEmpty()) return EvalResult(emptyList(), "")
            val toOff = simulatedOn.filter { entities[it]?.on == true }
            simulatedOn.clear()
            val why = if (!active) {
                "Vacation simulation ended (someone returned home or simulator turned off) — turned off simulated lights."
            } else {
                "Evening window (${formatMinute(cfg.activeFromHour * 60)}–${formatMinute(cfg.activeUntilHour * 60)}) ended — turned off simulated lights."
            }
            return EvalResult(toOff.map { ServiceCallSpec("light", "turn_off", it) }, why)
        }

        val preview = previewSchedule(
            cfg = cfg,
            entities = entities,
            areaOf = areaOf,
            areas = emptyList(),
            date = now.toLocalDate(),
            now = now,
            simulatingNow = true,
            history = history,
        )
        val nowMinute = now.hour * 60 + now.minute
        val chosenLights = preview.entries
            .filter { nowMinute in it.startMinute until it.endMinute }
            .map { it.entityId }
            .toSet()

        val calls = mutableListOf<ServiceCallSpec>()
        // Turn on newly chosen lights (skip any already ON so we never hijack other automations)
        for (id in chosenLights) {
            if (entities[id]?.on != true) {
                calls += ServiceCallSpec("light", "turn_on", id)
                simulatedOn += id
            }
        }
        // Turn off previously simulated lights no longer active at this minute
        val release = simulatedOn.filter { it !in chosenLights }
        for (id in release) {
            if (entities[id]?.on == true) calls += ServiceCallSpec("light", "turn_off", id)
            simulatedOn.remove(id)
        }
        val why = if (calls.isEmpty()) {
            ""
        } else {
            val modeText = if (cfg.enabled || haVacationActive) "Vacation Mode enabled" else "Everyone away ≥${cfg.autoAfterHours}h (auto-armed)"
            "$modeText · Evening window ${formatMinute(cfg.activeFromHour * 60)}–${formatMinute(cfg.activeUntilHour * 60)} · ${preview.basisSummary}."
        }
        return EvalResult(calls, why)
    }
}

/**
 * Compiles a day's learned [VacationSimulator.SchedulePreview] into a single self-contained native
 * Home Assistant automation (`automation.house_console_vacation_lights`).
 *
 * Why this exists:
 *  - Home Assistant runs every `time` trigger directly in the home's own timezone (immune to phone
 *    sleep, travel timezones, or an offline Wall Tablet Brain).
 *  - House Brain refreshes the automation daily before the evening window (and right after the window
 *    ends to pre-stage tomorrow's day-of-week schedule).
 *  - If House Brain is offline for one or more days, Home Assistant's daily `time` triggers keep
 *    replaying the most recently synced schedule seamlessly until Brain returns or someone arrives home.
 */
object VacationAutomationSync {
    const val AUTOMATION_ID = "house_console_vacation_lights"
    const val AUTOMATION_ENTITY_ID = "automation.house_console_vacation_lights"
    const val ALIAS = "House Console: Vacation Lights Replay"

    data class SyncPlan(
        val targetDateIso: String,
        val signature: String,
        val payload: JsonObject,
        val activeNowTurnOnIds: List<String>,
        val scheduledLightIds: List<String>,
        val summary: String,
    )

    /**
     * Picks the date to sync into Home Assistant:
     *  - Before or during tonight's evening window (`hour < untilHour`): today's schedule.
     *  - Once tonight's evening window has ended (`hour >= untilHour`): pre-stage tomorrow's schedule.
     */
    fun targetScheduleDate(cfg: VacationConfig, now: ZonedDateTime): LocalDate {
        val untilH = cfg.activeUntilHour.coerceIn(1, 24)
        return if (now.hour >= untilH) now.toLocalDate().plusDays(1) else now.toLocalDate()
    }

    internal fun formatHms(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return "%02d:%02d:00".format(Locale.US, clamped / 60, clamped % 60)
    }

    internal fun triggerIdForMinute(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return "slot_%02d%02d".format(Locale.US, clamped / 60, clamped % 60)
    }

    private fun jsonStringList(values: Collection<String>): JsonArray =
        JsonArray(values.map { JsonPrimitive(it) })

    private fun awayCondition(): JsonObject = buildJsonObject {
        put("condition", "numeric_state")
        put("entity_id", "zone.home")
        put("below", 1)
    }

    private fun vacationModeCondition(vacEntity: Entity?): JsonObject? {
        if (vacEntity == null) return null
        return when (vacEntity.domain) {
            "input_boolean", "switch", "binary_sensor" -> buildJsonObject {
                put("condition", "state")
                put("entity_id", vacEntity.id)
                put("state", "on")
            }
            "input_select", "select" -> {
                val activeState = vacEntity.state.trim().takeIf { EntityResolver.isVacationModeEntityActive(vacEntity) } ?: return null
                buildJsonObject {
                    put("condition", "state")
                    put("entity_id", vacEntity.id)
                    put("state", activeState)
                }
            }
            else -> null
        }
    }

    private fun lightCallAction(service: String, entityIds: List<String>): JsonObject = buildJsonObject {
        put("action", "light.$service")
        put("target", buildJsonObject { put("entity_id", jsonStringList(entityIds)) })
    }

    /**
     * Builds the native HA automation payload + deterministic change signature for [preview].
     * Returns null when [preview] has no scheduled light entries.
     */
    fun buildSyncPlan(
        preview: VacationSimulator.SchedulePreview,
        vacationModeEntity: Entity?,
        now: ZonedDateTime,
    ): SyncPlan? {
        if (preview.entries.isEmpty()) return null

        val turnOnByMinute = linkedMapOf<Int, MutableSet<String>>()
        val turnOffByMinute = linkedMapOf<Int, MutableSet<String>>()
        val allLightIds = linkedSetOf<String>()

        for (e in preview.entries) {
            val sMin = e.startMinute.coerceIn(0, 1438)
            val eMin = e.endMinute.coerceIn(sMin + 1, 1439)
            turnOnByMinute.getOrPut(sMin) { linkedSetOf() }.add(e.entityId)
            turnOffByMinute.getOrPut(eMin) { linkedSetOf() }.add(e.entityId)
            allLightIds += e.entityId
        }

        val windowEndMinute = (preview.untilHour * 60).coerceIn(1, 1439)
        val allMinutes = (turnOnByMinute.keys + turnOffByMinute.keys)
            .filterNot { it == windowEndMinute && turnOnByMinute[it].isNullOrEmpty() }
            .toSortedSet()
        val sortedAllLights = allLightIds.sorted()

        val triggers = mutableListOf<JsonObject>()
        for (m in allMinutes) {
            triggers += buildJsonObject {
                put("trigger", "time")
                put("at", formatHms(m))
                put("id", triggerIdForMinute(m))
            }
        }
        triggers += buildJsonObject {
            put("trigger", "time")
            put("at", formatHms(windowEndMinute))
            put("id", "window_end")
        }

        val toggleableVac = vacationModeEntity?.takeIf { it.domain in setOf("input_boolean", "switch") }
        if (toggleableVac != null) {
            triggers += buildJsonObject {
                put("trigger", "state")
                put("entity_id", toggleableVac.id)
                put("to", "off")
                put("id", "vacation_off")
            }
            triggers += buildJsonObject {
                put("trigger", "numeric_state")
                put("entity_id", "zone.home")
                put("above", 0)
                put("id", "returned_home")
            }
        }

        val vacCond = vacationModeCondition(vacationModeEntity)
        val choices = mutableListOf<JsonObject>()

        for (m in allMinutes) {
            val onIds = turnOnByMinute[m].orEmpty().sorted()
            val offIds = turnOffByMinute[m].orEmpty().filterNot { it in onIds }.sorted()
            if (onIds.isEmpty() && offIds.isEmpty()) continue

            val conds = buildList<JsonObject> {
                add(buildJsonObject { put("condition", "trigger"); put("id", triggerIdForMinute(m)) })
                add(awayCondition())
                if (vacCond != null && onIds.isNotEmpty()) add(vacCond)
            }
            val seq = buildList<JsonObject> {
                if (onIds.isNotEmpty()) add(lightCallAction("turn_on", onIds))
                if (offIds.isNotEmpty()) add(lightCallAction("turn_off", offIds))
            }
            choices += buildJsonObject {
                put("conditions", JsonArray(conds))
                put("sequence", JsonArray(seq))
            }
        }

        // Safety-net end-of-window shutdown when nobody is home
        choices += buildJsonObject {
            put("conditions", JsonArray(listOf(
                buildJsonObject { put("condition", "trigger"); put("id", "window_end") },
                awayCondition(),
            )))
            put("sequence", JsonArray(listOf(lightCallAction("turn_off", sortedAllLights))))
        }

        if (toggleableVac != null) {
            // Turning off Vacation Mode while away cleanly turns off simulated lights
            choices += buildJsonObject {
                put("conditions", JsonArray(listOf(
                    buildJsonObject { put("condition", "trigger"); put("id", "vacation_off") },
                    awayCondition(),
                )))
                put("sequence", JsonArray(listOf(lightCallAction("turn_off", sortedAllLights))))
            }
            // Arriving back home natively disarms Vacation Mode in HA even if House Brain is offline
            choices += buildJsonObject {
                put("conditions", JsonArray(listOf(
                    buildJsonObject { put("condition", "trigger"); put("id", "returned_home") },
                    buildJsonObject {
                        put("condition", "state")
                        put("entity_id", toggleableVac.id)
                        put("state", "on")
                    },
                )))
                put("sequence", JsonArray(listOf(
                    buildJsonObject {
                        put("action", "${toggleableVac.domain}.turn_off")
                        put("target", buildJsonObject { put("entity_id", toggleableVac.id) })
                    },
                )))
            }
        }

        val targetDate = runCatching { LocalDate.parse(preview.dateIso) }.getOrNull()
        val dowLabel = targetDate?.dayOfWeek?.getDisplayName(TextStyle.SHORT, Locale.US) ?: ""
        val windowStr = "${formatMinute(preview.fromHour * 60)}–${formatMinute(preview.untilHour * 60)}"
        val summary = buildString {
            append(preview.dateIso)
            if (dowLabel.isNotEmpty()) append(" ($dowLabel)")
            append(" · ${sortedAllLights.size} light${if (sortedAllLights.size == 1) "" else "s"} ($windowStr)")
            if (preview.basisSummary.isNotBlank()) append(" · ${preview.basisSummary}")
        }
        val description = "Synced by House Console for $summary. Runs natively in Home Assistant and repeats daily if House Brain is offline."

        val payload = buildJsonObject {
            put("alias", ALIAS)
            put("description", description)
            put("triggers", JsonArray(triggers))
            put("conditions", JsonArray(emptyList()))
            put("actions", JsonArray(listOf(buildJsonObject { put("choose", JsonArray(choices)) })))
            put("mode", "parallel")
            put("max", 10)
        }

        val nowMinute = now.hour * 60 + now.minute
        val activeNowIds = if (now.toLocalDate().toString() == preview.dateIso && now.hour in preview.fromHour until preview.untilHour) {
            preview.entries
                .filter { nowMinute in it.startMinute until it.endMinute }
                .map { it.entityId }
                .distinct()
                .sorted()
        } else {
            emptyList()
        }

        val sigParts = buildList {
            add(preview.dateIso)
            add("${preview.fromHour}-${preview.untilHour}")
            add(vacationModeEntity?.id.orEmpty())
            preview.entries.forEach { add("${it.entityId}@${it.startMinute}-${it.endMinute}") }
        }
        val signature = sigParts.joinToString("|")

        return SyncPlan(
            targetDateIso = preview.dateIso,
            signature = signature,
            payload = payload,
            activeNowTurnOnIds = activeNowIds,
            scheduledLightIds = sortedAllLights,
            summary = summary,
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 5.1 — HOME HEALTH & SILENT-FAILURE WATCHDOG                                */
/* -------------------------------------------------------------------------- */

object HomeHealthScanner {
    data class HealthIssue(
        val entityId: String,
        val name: String,
        val areaName: String?,
        val detail: String,
    )

    data class PendingUpdate(
        val entityId: String,
        val name: String,
        val installed: String,
        val latest: String,
        val summary: String,
    )

    data class LowBatteryItem(
        val entityId: String,
        val name: String,
        val pct: Int,
        val batteryType: String,
    )

    data class HealthReport(
        val score: Int = 100,
        val unavailable: List<HealthIssue> = emptyList(),
        val staleSensors: List<HealthIssue> = emptyList(),
        val weakSignal: List<HealthIssue> = emptyList(),
        val pendingUpdates: List<PendingUpdate> = emptyList(),
        val lowBatteries: List<LowBatteryItem> = emptyList(),
    ) {
        val totalIssues: Int get() = unavailable.size + staleSensors.size + weakSignal.size + pendingUpdates.size + lowBatteries.size
    }

    private val WATCHED_DOMAINS = setOf("light", "switch", "climate", "cover", "lock", "fan", "sensor", "binary_sensor", "camera")
    private val ACTIVE_SENSOR_CLASSES = setOf("temperature", "humidity", "power", "energy", "illuminance", "co2", "motion", "occupancy")

    fun scan(
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        batteryTypes: Map<String, String>,
        nowMs: Long,
    ): HealthReport {
        val areaNameById = areas.associate { it.id to it.name }
        val unavailable = mutableListOf<HealthIssue>()
        val stale = mutableListOf<HealthIssue>()
        val weak = mutableListOf<HealthIssue>()
        val updates = mutableListOf<PendingUpdate>()
        val nowSec = nowMs / 1000.0

        for (e in entities.values) {
            val aName = areaOf[e.id]?.let { areaNameById[it] }
            if (e.domain == "update" && e.state == "on") {
                updates += PendingUpdate(
                    entityId = e.id,
                    name = e.name.removeSuffix(" Update").removeSuffix(" Firmware").trim(),
                    installed = e.str("installed_version") ?: "?",
                    latest = e.str("latest_version") ?: "new",
                    summary = e.str("release_summary")?.take(140).orEmpty(),
                )
                continue
            }
            if (e.domain !in WATCHED_DOMAINS) continue
            val lowId = e.id.lowercase()
            if ("house_console" in lowId || "browser" in lowId || "mobile_app" in lowId) continue

            if (e.state == "unavailable") {
                unavailable += HealthIssue(e.id, e.name, aName, "Unavailable")
                continue
            }
            if (!e.available) continue

            // Weak Zigbee LQI (< 40) or Wi-Fi RSSI (< -82 dBm)
            if (e.domain == "sensor") {
                val num = e.state.toDoubleOrNull()
                val unit = e.str("unit_of_measurement")?.lowercase().orEmpty()
                if (num != null) {
                    if (("linkquality" in lowId || "lqi" in lowId) && num in 1.0..39.0) {
                        weak += HealthIssue(e.id, e.name, aName, "Weak Zigbee signal (${num.roundToInt()} LQI)")
                    } else if (("rssi" in lowId || "signal_strength" in lowId || e.str("device_class") == "signal_strength") && unit == "dbm" && num < -82.0) {
                        weak += HealthIssue(e.id, e.name, aName, "Weak Wi-Fi (${num.roundToInt()} dBm)")
                    }
                }
            }

            // Stale active sensors (> 48h without a single reading change)
            val dc = e.str("device_class")?.lowercase()
            if (dc in ACTIVE_SENSOR_CLASSES && e.lastChanged > 1_000_000_000.0) {
                val ageH = (nowSec - e.lastChanged) / 3600.0
                if (ageH >= 48.0) {
                    val days = (ageH / 24.0).toInt()
                    stale += HealthIssue(e.id, e.name, aName, "No update in ${days}d (${e.state})")
                }
            }
        }

        val lowBats = HomeAdmin.lowBatteries(entities).map { e ->
            LowBatteryItem(
                entityId = e.id,
                name = e.name,
                pct = e.state.toDoubleOrNull()?.roundToInt() ?: 0,
                batteryType = batteryTypes[e.id].orEmpty(),
            )
        }

        val penalty = unavailable.size * 6 + stale.size * 5 + weak.size * 3 + lowBats.size * 4 + updates.size * 2
        val score = (100 - penalty).coerceIn(15, 100)
        return HealthReport(
            score = score,
            unavailable = unavailable.sortedBy { it.name.lowercase() },
            staleSensors = stale.sortedBy { it.name.lowercase() },
            weakSignal = weak.sortedBy { it.name.lowercase() },
            pendingUpdates = updates.sortedBy { it.name.lowercase() },
            lowBatteries = lowBats,
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 5.3 — AUTO-RUN ENERGY SCHEDULER ("RUN WHEN FREE / SOLAR SURPLUS")          */
/* -------------------------------------------------------------------------- */

object EnergyScheduler {
    data class JobEvaluation(
        val job: EnergyAutoJob,
        val readyNow: Boolean,
        val statusText: String,
        val whyReady: String = "",
    )

    fun evaluate(
        jobs: List<EnergyAutoJob>,
        entities: Map<String, Entity>,
        config: AppConfig,
        now: ZonedDateTime,
    ): List<JobEvaluation> {
        val ec = config.entities
        val tariff = ec.tariff
        val hour = now.hour
        val nowMs = now.toInstant().toEpochMilli()
        val energy = EnergyNow(entities, config)
        val solarKw = (energy.solarKw ?: 0.0).coerceAtLeast(0.0)
        val loadKw = (energy.loadKw ?: 0.0).coerceAtLeast(0.0)
        val exportKw = (energy.exportKw ?: 0.0).coerceAtLeast(0.0)
        val surplusKw = maxOf(solarKw - loadKw, exportKw)
        val soc = energy.soc ?: 0.0
        val sunUp = entities["sun.sun"]?.state != "below_horizon"
        val curPeriod = TariffCalculator.currentPeriod(tariff, hour)
        val isFreeNow = curPeriod.ratePerKwh <= 0.001
        val minRateToday = (0..23).minOf { TariffCalculator.currentPeriod(tariff, it).ratePerKwh }
        val isCheapestNow = curPeriod.ratePerKwh <= minRateToday + 0.005

        // Find next free hour for helpful status hints
        val nextFreeHour = (1..23).firstOrNull { offset ->
            TariffCalculator.currentPeriod(tariff, (hour + offset) % 24).ratePerKwh <= 0.001
        }?.let { (hour + it) % 24 }

        fun fmtHour(h: Int): String = when {
            h == 0 -> "12am"; h < 12 -> "${h}am"; h == 12 -> "12pm"; else -> "${h - 12}pm"
        }

        return jobs.map { job ->
            val entity = entities[job.entityId]
            val alreadyOn = entity != null && PowerBreakdown.isEntityActive(entity)
            val recentlyRan = nowMs - job.lastRunMs < 3 * 3_600_000L
            if (!job.armed) {
                JobEvaluation(job, false, "Paused")
            } else if (alreadyOn) {
                JobEvaluation(job, false, "Already running")
            } else if (recentlyRan) {
                JobEvaluation(job, false, "Ran recently")
            } else {
                val hasSurplus = sunUp && (surplusKw >= job.minSolarSurplusKw || (soc >= 95.0 && solarKw >= job.minSolarSurplusKw))
                val ready = when (job.mode) {
                    "free_window" -> isFreeNow
                    "solar_surplus" -> hasSurplus
                    "battery_full" -> sunUp && soc >= job.minBatteryPct
                    "cheapest_today" -> isCheapestNow
                    else -> isFreeNow || hasSurplus // "free_or_solar"
                }
                val whyReady = if (!ready) {
                    ""
                } else {
                    when (job.mode) {
                        "free_window" -> "Free tariff window active (${tariff.currencySymbol}${"%.2f".format(Locale.US, curPeriod.ratePerKwh)}/kWh)."
                        "solar_surplus" -> "Solar surplus ${"%.1f".format(Locale.US, surplusKw)} kW ≥ ${"%.1f".format(Locale.US, job.minSolarSurplusKw)} kW threshold (solar ${"%.1f".format(Locale.US, solarKw)} kW, battery ${soc.roundToInt()}%)."
                        "battery_full" -> "Battery at ${soc.roundToInt()}% (≥ ${job.minBatteryPct}%) with sun up."
                        "cheapest_today" -> "Cheapest tariff window today (${tariff.currencySymbol}${"%.2f".format(Locale.US, curPeriod.ratePerKwh)}/kWh)."
                        else -> if (isFreeNow) {
                            "Free tariff window active (${tariff.currencySymbol}${"%.2f".format(Locale.US, curPeriod.ratePerKwh)}/kWh)."
                        } else {
                            "Solar surplus ${"%.1f".format(Locale.US, surplusKw)} kW ≥ ${"%.1f".format(Locale.US, job.minSolarSurplusKw)} kW threshold (solar ${"%.1f".format(Locale.US, solarKw)} kW, battery ${soc.roundToInt()}%)."
                        }
                    }
                }
                val status = when {
                    ready -> "Conditions met — ready to start"
                    job.mode == "free_window" -> nextFreeHour?.let { "Waiting for free window at ${fmtHour(it)}" } ?: "Waiting for free tariff window"
                    job.mode == "solar_surplus" -> "Waiting for ≥${"%.1f".format(Locale.US, job.minSolarSurplusKw)} kW solar surplus (now ${"%.1f".format(Locale.US, surplusKw)} kW)"
                    job.mode == "battery_full" -> "Waiting for battery ≥${job.minBatteryPct}% (now ${soc.roundToInt()}%)"
                    job.mode == "cheapest_today" -> "Waiting for cheapest tariff (${tariff.currencySymbol}${"%.2f".format(Locale.US, minRateToday)}/kWh)"
                    else -> nextFreeHour?.let { "Waiting for free window (${fmtHour(it)}) or ≥${"%.1f".format(Locale.US, job.minSolarSurplusKw)} kW solar" }
                        ?: "Waiting for ≥${"%.1f".format(Locale.US, job.minSolarSurplusKw)} kW solar surplus"
                }
                JobEvaluation(job, ready, status, whyReady)
            }
        }
    }
}

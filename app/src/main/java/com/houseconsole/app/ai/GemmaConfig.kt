package com.houseconsole.app.ai

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.AiPromptMode
import com.houseconsole.core.ha.PromptInjectionFirewall
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure Kotlin configuration, model catalog, prompt builders, and strict response validators
 * for opt-in on-device Gemma AI (LiteRT-LM). Zero Android dependencies for full unit testing.
 */

@Serializable
data class GemmaModelSpec(
    val id: String,
    val name: String,
    val subtitle: String,
    val fileName: String,
    val downloadUrl: String,
    val approxBytes: Long,
    val sizeLabel: String,
    val supportsVision: Boolean,
    val recommendedRamGb: Int,
    /** Optional pinned lowercase hex SHA-256 digest for strict verification when present. */
    val sha256: String = "",
)

object GemmaModelCatalog {
    const val MODEL_GEMMA_4_E2B = "gemma-4-e2b"
    const val MODEL_GEMMA_4_E4B = "gemma-4-e4b"
    const val MODEL_CUSTOM = "custom"

    val MODELS: List<GemmaModelSpec> = listOf(
        GemmaModelSpec(
            id = MODEL_GEMMA_4_E2B,
            name = "Gemma 4 E2B (Text + Vision)",
            subtitle = "Recommended · Fast flows, house Q&A & camera vision · 8 GB+ RAM",
            fileName = "gemma-4-E2B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            approxBytes = 2_588_147_712L,
            sizeLabel = "2.6 GB",
            supportsVision = true,
            recommendedRamGb = 8,
        ),
        GemmaModelSpec(
            id = MODEL_GEMMA_4_E4B,
            name = "Gemma 4 E4B (High Quality)",
            subtitle = "Higher reasoning & sharper camera vision · 12 GB+ RAM phones",
            fileName = "gemma-4-E4B-it.litertlm",
            downloadUrl = "https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm",
            approxBytes = 3_660_000_000L,
            sizeLabel = "3.7 GB",
            supportsVision = true,
            recommendedRamGb = 12,
        ),
    )

    fun byId(id: String): GemmaModelSpec? = MODELS.firstOrNull { it.id == id }
}

@Serializable
data class GemmaSettings(
    /** Default OFF so users pay zero RAM or storage cost unless they opt in. */
    val enabled: Boolean = false,
    val selectedModelId: String = GemmaModelCatalog.MODEL_GEMMA_4_E2B,
    val customModelPath: String = "",
    val customModelName: String = "",
    val customSupportsVision: Boolean = true,
    /** "auto" (GPU with CPU fallback), "gpu", or "cpu" */
    val backend: String = "auto",
    /** Unload model from RAM automatically after N minutes of inactivity (protects 8 GB tablets + 3D). */
    val idleUnloadMinutes: Int = 2,
    val enableFlowBuilder: Boolean = true,
    val enableSmartSearch: Boolean = true,
    val enableCameraVision: Boolean = true,
    val autoDescribeDoorbell: Boolean = true,
)

data class AiProposedAction(
    val label: String,
    val call: ServiceCallSpec,
)

data class AiHouseAnswer(
    val answer: String,
    val actions: List<AiProposedAction> = emptyList(),
)

object GemmaPrompts {

    private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Domains and services an on-device LLM is allowed to propose as 1-tap actions (never unlock or disarm). */
    private val SAFE_DOMAIN_SERVICES: Map<String, Set<String>> = mapOf(
        "light" to setOf("turn_on", "turn_off", "toggle"),
        "switch" to setOf("turn_on", "turn_off", "toggle"),
        "fan" to setOf("turn_on", "turn_off", "toggle"),
        "cover" to setOf("open_cover", "close_cover", "set_cover_position"),
        "climate" to setOf("set_temperature", "set_hvac_mode", "turn_off"),
        "scene" to setOf("turn_on"),
        "script" to setOf("turn_on"),
        "media_player" to setOf("media_play", "media_pause", "media_stop", "turn_off"),
        "lock" to setOf("lock"), // strictly lock only — NEVER unlock
    )

    private val FLOW_DOMAINS = setOf(
        "light", "switch", "cover", "climate", "fan", "scene", "script",
        "lock", "binary_sensor", "sensor", "media_player", "vacuum",
    )

    val FLOW_JSON_SCHEMA: String = """
        {
          "type": "object",
          "properties": {
            "name": { "type": "string" },
            "triggerKind": { "type": "string", "enum": ["entity_state", "time", "sunset", "sunrise", "temp_above", "temp_below", "everyone_away", "anyone_home"] },
            "triggerEntityId": { "type": "string" },
            "triggerValue": { "type": "string" },
            "conditionKind": { "type": "string", "enum": ["none", "anyone_home", "everyone_away", "sun_down", "sun_up", "entity_state", "temp_above", "battery_above"] },
            "conditionEntityId": { "type": "string" },
            "conditionValue": { "type": "string" },
            "actionKind": { "type": "string", "enum": ["turn_on", "turn_off", "close_cover", "open_cover", "set_climate", "notify"] },
            "actionEntityId": { "type": "string" },
            "actionValue": { "type": "string" }
          },
          "required": ["name", "triggerKind", "conditionKind", "actionKind"]
        }
    """.trimIndent()

    val HOUSE_QUERY_SCHEMA: String = """
        {
          "type": "object",
          "properties": {
            "answer": { "type": "string" },
            "actions": {
              "type": "array",
              "items": {
                "type": "object",
                "properties": {
                  "label": { "type": "string" },
                  "domain": { "type": "string" },
                  "service": { "type": "string" },
                  "entityId": { "type": "string" },
                  "brightnessPct": { "type": "integer" },
                  "position": { "type": "integer" },
                  "temperature": { "type": "number" }
                },
                "required": ["label", "domain", "service", "entityId"]
              }
            }
          },
          "required": ["answer", "actions"]
        }
    """.trimIndent()

    const val FLOW_SYSTEM_INSTRUCTION =
        "You convert plain-English smart-home automation requests into strict JSON for Home Assistant. " +
            "Use ONLY entity IDs explicitly listed in the provided catalog. Never confuse car/EV sensors with house doors or blinds. " +
            "Return ONLY valid JSON with no extra text."

    const val QUERY_SYSTEM_INSTRUCTION =
        "You are a concise, private on-device smart-home assistant. Answer the user's question directly in 1-3 short sentences using ONLY the live Home Assistant facts provided. " +
            "If the user asks to control devices, include safe proposed actions using ONLY exact entity IDs from the provided list (never unlock doors or disarm alarms). " +
            "Return ONLY valid JSON."

    const val VISION_SYSTEM_INSTRUCTION =
        "You are a private on-device home camera assistant. Describe what is clearly visible in 1-2 concise, factual sentences (people, visitors, packages, vehicles, pets, open doors/gates, or if quiet/empty). Never invent details you cannot see."

    fun cameraVisionPrompt(cameraName: String, isDoorbell: Boolean, question: String? = null): String {
        val safeCam = PromptInjectionFirewall.sanitizeUntrustedHaText(cameraName, 64)
        val q = question?.trim()?.let { PromptInjectionFirewall.sanitizeUntrustedHaText(it, 140) }.orEmpty()
        if (q.isNotEmpty()) {
            return "Answer this specific question about the '$safeCam' snapshot in 1-2 short, factual sentences based strictly on what is visible: $q"
        }
        return if (isDoorbell) {
            "This is a live snapshot from the '$safeCam' doorbell camera. In 1-2 short sentences, describe who or what is at the door (visitor, delivery/package, vehicle, pet, or no one visible)."
        } else {
            "This is a live snapshot from the '$safeCam' security camera. In 1-2 short sentences, describe any people, vehicles, animals, packages, or notable activity, or say if the scene looks quiet."
        }
    }

    /** Builds a compact prompt with the most relevant Home Assistant rooms & entities for flow creation. */
    fun buildFlowPrompt(
        userRequest: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        config: AppConfig = AppConfig(),
    ): String {
        val safeReq = PromptInjectionFirewall.sanitizeUntrustedHaText(userRequest, 240)
        val tokens = tokenize(safeReq)
        val candidates = entities.values
            .asSequence()
            .filter { e ->
                e.domain in FLOW_DOMAINS &&
                    e.available &&
                    !EntityResolver.isEvEntity(config, e.id) &&
                    !e.id.contains("linkquality") &&
                    !e.id.contains("last_seen") &&
                    !e.id.contains("battery")
            }
            .map { e -> e to scoreEntityForPrompt(e, tokens) }
            .sortedWith(compareByDescending<Pair<Entity, Int>> { it.second }.thenBy { it.first.domain }.thenBy { it.first.name })
            .take(75)
            .map { it.first }
            .toList()

        val sb = StringBuilder()
        sb.appendLine("USER REQUEST: $safeReq")
        if (areas.isNotEmpty()) {
            sb.appendLine("ROOMS: ${areas.joinToString(", ") { PromptInjectionFirewall.sanitizeUntrustedHaText(it.name, 48) }}")
        }
        sb.appendLine("AVAILABLE ENTITIES (entity_id | name | state | class):")
        for (e in candidates) {
            val dc = e.str("device_class")?.let { " | ${PromptInjectionFirewall.sanitizeUntrustedHaText(it, 32)}" }.orEmpty()
            val cleanName = PromptInjectionFirewall.sanitizeUntrustedHaText(e.name, 64)
            sb.appendLine("- ${e.id} | $cleanName | ${PromptInjectionFirewall.sanitizeUntrustedHaText(e.state, 32)}$dc")
        }
        sb.appendLine()
        sb.appendLine("Rules:")
        sb.appendLine("- For door/window opening triggers use triggerKind='entity_state', triggerValue='on' (for binary_sensor) or 'open' (for cover).")
        sb.appendLine("- For clock triggers use triggerKind='time', triggerValue='HH:mm' (24-hour, e.g. '23:00').")
        sb.appendLine("- For temperature triggers use triggerKind='temp_above' or 'temp_below', triggerValue='30'.")
        sb.appendLine("- For blinds use actionKind='close_cover' or 'open_cover' (optional numeric percent in actionValue).")
        sb.appendLine("- For climate use actionKind='set_climate' and numeric target temp in actionValue (e.g. '22').")
        sb.appendLine("- For notifications use actionKind='notify' and a clear short message in actionValue.")
        sb.appendLine("- Pick ONLY exact entity_id values from AVAILABLE ENTITIES above.")
        return sb.toString()
    }

    /**
     * Parses Gemma's JSON response into a strictly validated [HouseFlow].
     * Any unknown/hallucinated entity IDs are discarded; returns null if the JSON cannot produce a valid flow.
     */
    fun parseFlowJson(
        rawOutput: String,
        fallbackPrompt: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
    ): HouseFlow? {
        val obj = extractJsonObject(rawOutput) ?: return null
        fun str(k: String) = (obj[k] as? JsonPrimitive)?.content?.trim().orEmpty()

        val rawTrigKind = str("triggerKind").ifBlank { str("triggerType") }
        val trigKind = when (rawTrigKind) {
            "entity_state", "state" -> "entity_state"
            "time" -> "time"
            "sunset" -> "sunset"
            "sunrise" -> "sunrise"
            "temp_above" -> "temp_above"
            "temp_below" -> "temp_below"
            "everyone_away" -> "everyone_away"
            "anyone_home", "someone_home" -> "anyone_home"
            else -> return null
        }

        val trigEntity = str("triggerEntityId").takeIf { it in entities }.orEmpty()
        if (trigKind == "entity_state" && trigEntity.isBlank()) return null

        val rawTrigVal = str("triggerValue").ifBlank { str("triggerToState") }
        val trigValue = when (trigKind) {
            "time" -> normalizeHhMm(rawTrigVal.ifBlank { "22:00" })
            "temp_above", "temp_below" -> (rawTrigVal.toDoubleOrNull()?.roundToInt() ?: 30).toString()
            "entity_state" -> rawTrigVal.ifBlank { "on" }
            else -> ""
        }

        val rawCondKind = str("conditionKind").ifBlank { str("conditionType") }.ifBlank { "none" }
        val condEntity = str("conditionEntityId").takeIf { it in entities }.orEmpty()
        val condKind = when (rawCondKind) {
            "anyone_home", "someone_home" -> "anyone_home"
            "everyone_away", "nobody_home" -> "everyone_away"
            "sun_down", "after_sunset" -> "sun_down"
            "sun_up", "sunny" -> "sun_up"
            "temp_above" -> "temp_above"
            "battery_above" -> "battery_above"
            "entity_state" -> if (condEntity.isNotBlank()) "entity_state" else "none"
            else -> "none"
        }
        val condValue = str("conditionValue").ifBlank { str("conditionState") }

        val rawActKind = str("actionKind").ifBlank { str("actionType") }
        val actKind = when (rawActKind) {
            "turn_on" -> "turn_on"
            "turn_off" -> "turn_off"
            "close_cover", "set_cover" -> "close_cover"
            "open_cover" -> "open_cover"
            "set_climate" -> "set_climate"
            "notify" -> "notify"
            else -> return null
        }

        val rawActEntity = str("actionEntityId").ifBlank {
            (obj["actionEntityIds"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content?.trim() }.orEmpty()
        }
        val actEntity = rawActEntity.takeIf { it in entities }.orEmpty()
        val actValue = str("actionValue").ifBlank { str("actionMessage") }

        val validActionEntity = when (actKind) {
            "notify" -> ""
            "close_cover", "open_cover" -> actEntity.takeIf { entities[it]?.domain == "cover" } ?: return null
            "set_climate" -> actEntity.takeIf { entities[it]?.domain == "climate" } ?: return null
            "turn_on" -> actEntity.takeIf { entities[it]?.domain in setOf("light", "switch", "fan", "climate", "scene", "script", "media_player") } ?: return null
            "turn_off" -> actEntity.takeIf { entities[it]?.domain in setOf("light", "switch", "fan", "climate", "media_player") } ?: return null
            else -> return null
        }
        val finalActValue = when (actKind) {
            "notify" -> actValue.ifBlank { fallbackPrompt.trim().take(120) }
            "set_climate" -> (actValue.toDoubleOrNull()?.roundToInt()?.coerceIn(16, 30) ?: 22).toString()
            else -> actValue
        }

        val flowName = str("name").takeIf { it.isNotBlank() }?.take(64)
            ?: fallbackPrompt.trim().replaceFirstChar { it.uppercase() }.take(56)

        return HouseFlow(
            id = "flow_${System.currentTimeMillis()}",
            name = flowName,
            triggerKind = trigKind,
            triggerEntityId = if (trigKind == "entity_state") trigEntity else "",
            triggerValue = trigValue,
            conditionKind = condKind,
            conditionEntityId = if (condKind == "entity_state") condEntity else "",
            conditionValue = condValue,
            actionKind = actKind,
            actionEntityId = validActionEntity,
            actionValue = finalActValue,
        )
    }

    /** Builds a compact live snapshot of the house for private on-device Q&A and command resolution. */
    fun buildHouseQueryPrompt(
        query: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        config: AppConfig = AppConfig(),
    ): String {
        val areaNameById = areas.associate { it.id to it.name }
        val homeName = EntityResolver.homeName(config, entities)
        val temp = EntityResolver.currentWeatherTemp(config, entities)
        val cond = EntityResolver.currentWeatherCondition(config, entities)
        val people = EntityResolver.people(entities)
        val lightsOn = entities.values.filter { it.domain == "light" && it.on && !it.attrs.containsKey("entity_id") }
        val openDoors = entities.values.filter {
            it.domain == "binary_sensor" && it.state == "on" &&
                it.str("device_class") in setOf("door", "window", "garage_door", "opening") &&
                !EntityResolver.isEvEntity(config, it.id)
        }
        val locks = entities.values.filter { it.domain == "lock" && it.available && !EntityResolver.isEvEntity(config, it.id) }
        val climates = entities.values.filter { it.domain == "climate" && it.available && !EntityResolver.isEvEntity(config, it.id) }

        val sb = StringBuilder()
        sb.appendLine("HOME: ${PromptInjectionFirewall.sanitizeUntrustedHaText(homeName, 64)}")
        if (temp != null || cond != null) {
            val wUnit = EntityResolver.currentWeatherTempUnit(config, entities) ?: "°"
            val cleanCond = cond?.let { PromptInjectionFirewall.sanitizeUntrustedHaText(it, 32) }.orEmpty()
            sb.appendLine("WEATHER: ${temp?.let { "${it.roundToInt()}$wUnit" } ?: ""} $cleanCond".trim())
        }
        if (people.isNotEmpty()) {
            sb.appendLine("PEOPLE: ${people.joinToString(", ") { "${PromptInjectionFirewall.sanitizeUntrustedHaText(it.name, 48)}=${PromptInjectionFirewall.sanitizeUntrustedHaText(it.state, 32)}" }}")
        }
        if (locks.isNotEmpty()) {
            sb.appendLine("LOCKS: ${locks.joinToString(", ") { "${PromptInjectionFirewall.sanitizeUntrustedHaText(it.name, 48)}=${PromptInjectionFirewall.sanitizeUntrustedHaText(it.state, 24)}" }}")
        }
        sb.appendLine(
            "OPEN DOORS/WINDOWS: " + if (openDoors.isEmpty()) "none" else openDoors.take(12).joinToString(", ") { e ->
                val rm = areaOf[e.id]?.let { areaNameById[it] }?.let { " (${PromptInjectionFirewall.sanitizeUntrustedHaText(it, 48)})" }.orEmpty()
                "${PromptInjectionFirewall.sanitizeUntrustedHaText(e.name, 64)}$rm"
            },
        )
        sb.appendLine(
            "LIGHTS ON (${lightsOn.size}): " + if (lightsOn.isEmpty()) "none" else lightsOn.take(15).joinToString(", ") { e ->
                val rm = areaOf[e.id]?.let { areaNameById[it] }?.let { " [${PromptInjectionFirewall.sanitizeUntrustedHaText(it, 48)}]" }.orEmpty()
                "${PromptInjectionFirewall.sanitizeUntrustedHaText(e.name, 64)}$rm"
            },
        )
        if (climates.isNotEmpty()) {
            sb.appendLine(
                "CLIMATE: " + climates.take(8).joinToString(", ") { c ->
                    val cur = c.double("current_temperature")?.let { " ${it.roundToInt()}°" }.orEmpty()
                    val tgt = c.double("temperature")?.let { "->${it.roundToInt()}°" }.orEmpty()
                    "${PromptInjectionFirewall.sanitizeUntrustedHaText(c.name, 48)}=${PromptInjectionFirewall.sanitizeUntrustedHaText(c.state, 24)}$cur$tgt"
                },
            )
        }

        val tokens = tokenize(query)
        val relevant = entities.values
            .asSequence()
            .filter { e ->
                e.available && e.domain in setOf("light", "switch", "fan", "cover", "climate", "scene", "script", "lock", "sensor", "binary_sensor", "media_player")
            }
            .map { e -> e to scoreEntityForPrompt(e, tokens, areaOf[e.id]?.let { areaNameById[it] }) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(40)
            .map { it.first }
            .toList()

        if (relevant.isNotEmpty()) {
            sb.appendLine("RELEVANT ENTITIES (entity_id | name | state | room):")
            for (e in relevant) {
                val rm = areaOf[e.id]?.let { areaNameById[it] }?.let { PromptInjectionFirewall.sanitizeUntrustedHaText(it, 48) }.orEmpty()
                val unit = e.str("unit_of_measurement")?.let { PromptInjectionFirewall.sanitizeUntrustedHaText(it, 16) }.orEmpty()
                val cleanName = PromptInjectionFirewall.sanitizeUntrustedHaText(e.name, 64)
                val cleanState = PromptInjectionFirewall.sanitizeUntrustedHaText(e.state, 32)
                sb.appendLine("- ${e.id} | $cleanName | $cleanState$unit${if (rm.isNotEmpty()) " | $rm" else ""}")
            }
        }
        sb.appendLine()
        sb.appendLine("USER QUESTION OR COMMAND: ${PromptInjectionFirewall.sanitizeUntrustedHaText(query, 240)}")
        sb.appendLine("Return JSON {answer, actions}. Leave actions=[] for pure questions. Only propose safe actions with exact entity_id from RELEVANT ENTITIES.")
        return sb.toString()
    }

    /**
     * Parses Gemma's house Q&A JSON response and strictly filters proposed actions through
     * [SAFE_DOMAIN_SERVICES] and [PromptInjectionFirewall] (tool-less background modes return zero actions).
     */
    fun parseHouseQueryJson(
        rawOutput: String,
        entities: Map<String, Entity>,
        mode: AiPromptMode = AiPromptMode.INTERACTIVE_USER_QUERY,
    ): AiHouseAnswer {
        val obj = extractJsonObject(rawOutput)
        if (obj == null) {
            val cleaned = rawOutput.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            return AiHouseAnswer(answer = cleaned.ifBlank { "I couldn't interpret that response." })
        }
        val answer = (obj["answer"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()
            .ifBlank { "Done." }
        if (!PromptInjectionFirewall.isToolExecutionAllowed(mode)) {
            return AiHouseAnswer(answer = answer, actions = emptyList())
        }
        val actions = (obj["actions"] as? JsonArray).orEmpty().mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val domain = (a["domain"] as? JsonPrimitive)?.content?.trim()?.lowercase().orEmpty()
            val service = (a["service"] as? JsonPrimitive)?.content?.trim()?.lowercase().orEmpty()
            val entityId = (a["entityId"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (entityId !in entities) return@mapNotNull null
            val entity = entities[entityId] ?: return@mapNotNull null
            val actualDomain = entity.domain
            val effDomain = if (domain == actualDomain) domain else actualDomain
            val allowed = SAFE_DOMAIN_SERVICES[effDomain] ?: return@mapNotNull null
            if (service !in allowed) return@mapNotNull null

            val label = (a["label"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }
                ?: "${service.replace('_', ' ').replaceFirstChar { it.uppercase() }} ${entity.name}"

            val extra = buildJsonObject {
                (a["brightnessPct"] as? JsonPrimitive)?.intOrNull?.takeIf { effDomain == "light" && service == "turn_on" }
                    ?.let { put("brightness_pct", it.coerceIn(1, 100)) }
                (a["position"] as? JsonPrimitive)?.intOrNull?.takeIf { effDomain == "cover" && service == "set_cover_position" }
                    ?.let { put("position", it.coerceIn(0, 100)) }
                (a["temperature"] as? JsonPrimitive)?.doubleOrNull?.takeIf { effDomain == "climate" && service == "set_temperature" }
                    ?.let { put("temperature", it.coerceIn(16.0, 30.0)) }
            }
            AiProposedAction(
                label = label.take(54),
                call = ServiceCallSpec(effDomain, service, entityId, extra),
            )
        }.take(6)

        return AiHouseAnswer(answer = answer, actions = actions)
    }

    internal fun extractJsonObject(raw: String): JsonObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val direct = runCatching { lenientJson.parseToJsonElement(cleaned).jsonObject }.getOrNull()
        if (direct != null) return direct
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            return runCatching { lenientJson.parseToJsonElement(cleaned.substring(start, end + 1)).jsonObject }.getOrNull()
        }
        return null
    }

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")

    private fun tokenize(text: String): Set<String> =
        text.lowercase(Locale.US)
            .split(TOKEN_SPLIT_REGEX)
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()

    private fun scoreEntityForPrompt(e: Entity, tokens: Set<String>, roomName: String? = null): Int {
        val hay = "${e.id} ${e.name} ${roomName.orEmpty()} ${e.str("device_class").orEmpty()}".lowercase(Locale.US)
        val hayTokens = hay.split(TOKEN_SPLIT_REGEX).toHashSet()
        var score = 0
        for (tok in tokens) {
            if (tok in hayTokens) score += 10
            else if (tok in hay) score += 4
        }
        if (e.domain in setOf("light", "cover", "climate", "lock")) score += 2
        if (e.domain == "binary_sensor" && e.str("device_class") in setOf("door", "window", "garage_door", "motion", "occupancy")) score += 3
        return score
    }

    private fun normalizeHhMm(raw: String): String {
        val parts = raw.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 22
        val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        return "%02d:%02d".format(Locale.US, h, m)
    }

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "when", "if", "is", "are", "was", "my", "me", "to", "in", "on", "of",
        "at", "by", "or", "all", "any", "what", "how", "can", "you", "please", "tell", "check", "turn",
    )

    internal fun sha256HexFile(file: java.io.File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/* ========================================================================== */
/* #8A PHOTO-TO-ROOM MOOD PAINTER ENGINE                                      */
/* ========================================================================== */

object MoodPainterEngine {

    data class MoodPalette(
        val id: String,
        val name: String,
        val subtitle: String,
        val primaryRgb: List<Int>,
        val accentRgb: List<Int>,
        val kelvin: Int,
        val brightnessPct: Int,
        val coverPosition: Int? = null, // null = leave covers unchanged
    )

    val PRESETS: List<MoodPalette> = listOf(
        MoodPalette("cozy_fireplace", "Cozy Fireplace", "Warm ember glow", listOf(255, 138, 72), listOf(224, 92, 54), 2200, 38, coverPosition = 0),
        MoodPalette("golden_hour", "Golden Hour", "Late afternoon sun", listOf(255, 184, 108), listOf(245, 132, 118), 2700, 62, coverPosition = 45),
        MoodPalette("rainy_reading", "Rainy Reading", "Calm amber + slate", listOf(244, 198, 138), listOf(116, 152, 196), 3000, 54),
        MoodPalette("focus_daylight", "Focus Daylight", "Crisp 4600K clarity", listOf(238, 246, 255), listOf(186, 224, 255), 4600, 88, coverPosition = 100),
        MoodPalette("ocean_calm", "Ocean Calm", "Deep coastal teal", listOf(72, 196, 212), listOf(58, 128, 224), 3400, 46),
        MoodPalette("wind_down", "Wind Down", "Melatonin-friendly night", listOf(255, 122, 68), listOf(168, 92, 148), 2100, 22, coverPosition = 0),
    )

    /**
     * Pure JVM-safe palette extractor from sampled ARGB pixels of any chosen photo.
     * Buckets pixels into hue sectors, picks the strongest warm/vibrant primary and a complementary
     * secondary accent, and estimates natural Kelvin warmth & brightness.
     */
    fun extractPaletteFromArgbPixels(
        argbPixels: IntArray,
        name: String = "Photo Mood",
    ): MoodPalette {
        if (argbPixels.isEmpty()) return PRESETS.first()
        val bucketCount = 12
        val sumR = DoubleArray(bucketCount)
        val sumG = DoubleArray(bucketCount)
        val sumB = DoubleArray(bucketCount)
        val weight = DoubleArray(bucketCount)
        var totalLum = 0.0
        var totalWarmth = 0.0
        var sampleCount = 0

        val stride = max(1, argbPixels.size / 4096)
        var i = 0
        while (i < argbPixels.size) {
            val px = argbPixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val rf = r / 255.0
            val gf = g / 255.0
            val bf = b / 255.0
            val cMax = max(rf, max(gf, bf))
            val cMin = min(rf, min(gf, bf))
            val delta = cMax - cMin
            val sat = if (cMax > 0.001) delta / cMax else 0.0
            val lum = 0.2126 * rf + 0.7152 * gf + 0.0722 * bf
            totalLum += lum
            totalWarmth += (rf - bf)
            sampleCount++

            if (sat >= 0.14 && cMax >= 0.16 && lum <= 0.94) {
                val hueDeg = when {
                    delta < 0.001 -> 0.0
                    cMax == rf -> 60.0 * (((gf - bf) / delta) % 6.0)
                    cMax == gf -> 60.0 * (((bf - rf) / delta) + 2.0)
                    else -> 60.0 * (((rf - gf) / delta) + 4.0)
                }.let { if (it < 0) it + 360.0 else it }
                val bucket = ((hueDeg / 30.0).toInt()).coerceIn(0, bucketCount - 1)
                val w = sat * (0.4 + 0.6 * cMax)
                sumR[bucket] += r * w
                sumG[bucket] += g * w
                sumB[bucket] += b * w
                weight[bucket] += w
            }
            i += stride
        }

        val ranked = (0 until bucketCount)
            .filter { weight[it] > 0.01 }
            .sortedByDescending { weight[it] }

        fun bucketRgb(bIdx: Int): List<Int> {
            val w = weight[bIdx].coerceAtLeast(0.001)
            return listOf(
                (sumR[bIdx] / w).roundToInt().coerceIn(0, 255),
                (sumG[bIdx] / w).roundToInt().coerceIn(0, 255),
                (sumB[bIdx] / w).roundToInt().coerceIn(0, 255),
            )
        }

        val primary = ranked.firstOrNull()?.let(::bucketRgb) ?: listOf(245, 198, 138)
        // Prefer a secondary bucket separated by at least 2 hue sectors (~60°) for rich room contrast
        val secondaryIdx = ranked.drop(1).firstOrNull { cand ->
            val top = ranked.first()
            val dist = min(kotlin.math.abs(cand - top), bucketCount - kotlin.math.abs(cand - top))
            dist >= 2
        } ?: ranked.drop(1).firstOrNull()
        val accent = secondaryIdx?.let(::bucketRgb) ?: primary

        val avgLum = if (sampleCount > 0) totalLum / sampleCount else 0.5
        val avgWarmth = if (sampleCount > 0) totalWarmth / sampleCount else 0.1
        val kelvin = (3400 - (avgWarmth * 2200.0).roundToInt()).coerceIn(2100, 5500)
        val brightnessPct = (26 + (avgLum * 62.0).roundToInt()).coerceIn(24, 90)

        return MoodPalette(
            id = "photo_${System.currentTimeMillis() % 100_000L}",
            name = name,
            subtitle = "${kelvin}K · ${brightnessPct}% from photo",
            primaryRgb = primary,
            accentRgb = accent,
            kelvin = kelvin,
            brightnessPct = brightnessPct,
        )
    }

    /**
     * Maps a [MoodPalette] across every light (and optional covers) in a room according to
     * each device's real Home Assistant hardware capabilities (RGB vs Color Temp vs Dimmer vs On/Off).
     */
    fun buildRoomPaintCalls(
        palette: MoodPalette,
        lights: List<Entity>,
        covers: List<Entity> = emptyList(),
        includeCovers: Boolean = false,
    ): List<ServiceCallSpec> {
        val availLights = lights.filter { it.available && it.attrs["entity_id"] == null }
        val calls = mutableListOf<ServiceCallSpec>()
        var rgbIdx = 0
        for (l in availLights) {
            val modes = l.strings("supported_color_modes").map { it.lowercase() }.toSet()
            val supportsRgb = modes.any { it in setOf("rgb", "rgbw", "rgbww", "hs", "xy") }
            val supportsKelvin = "color_temp" in modes || l.int("min_color_temp_kelvin") != null || l.int("color_temp_kelvin") != null
            val supportsDim = supportsRgb || supportsKelvin || "brightness" in modes || l.attrs["brightness"] != null

            val payload = buildJsonObject {
                if (supportsDim) {
                    put("brightness_pct", palette.brightnessPct.coerceIn(5, 100))
                }
                if (supportsRgb) {
                    val rgb = if (rgbIdx % 2 == 0) palette.primaryRgb else palette.accentRgb
                    rgbIdx++
                    put("rgb_color", JsonArray(rgb.map { JsonPrimitive(it.coerceIn(0, 255)) }))
                } else if (supportsKelvin) {
                    val minK = l.int("min_color_temp_kelvin") ?: 2000
                    val maxK = (l.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
                    put("color_temp_kelvin", palette.kelvin.coerceIn(minK, maxK))
                }
                if (supportsDim) put("transition", 2)
            }
            calls += ServiceCallSpec("light", "turn_on", l.id, payload)
        }
        if (includeCovers && palette.coverPosition != null) {
            covers.filter { it.available }.forEach { c ->
                calls += ServiceCallSpec(
                    "cover",
                    "set_cover_position",
                    c.id,
                    buildJsonObject { put("position", palette.coverPosition.coerceIn(0, 100)) },
                )
            }
        }
        return calls
    }
}

/* ========================================================================== */
/* #8B COMPOUND NATURAL CONCIERGE & WHISPER-AWARE NIGHT MODE                  */
/* ========================================================================== */

object CompoundConciergeEngine {

    sealed interface ConciergeStep {
        val id: String
        val title: String
        val detail: String
        val kindBadge: String

        data class ClimateOverrideStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val entityId: String,
            val overrideKind: String,
            val durationMinutes: Int,
        ) : ConciergeStep {
            override val kindBadge: String = "CLIMATE"
        }

        data class TimedPromiseStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val promise: HousePromise,
        ) : ConciergeStep {
            override val kindBadge: String = "PROMISE"
        }

        data class ShoppingAddStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val todoEntityId: String,
            val itemText: String,
        ) : ConciergeStep {
            override val kindBadge: String = "SHOPPING"
        }

        data class TimerStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val label: String,
            val durationSec: Int,
        ) : ConciergeStep {
            override val kindBadge: String = "TIMER"
        }

        data class MoodPaintStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val areaName: String,
            val palette: MoodPainterEngine.MoodPalette,
            val calls: List<ServiceCallSpec>,
        ) : ConciergeStep {
            override val kindBadge: String = "MOOD"
        }

        data class DirectServiceStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val calls: List<ServiceCallSpec>,
        ) : ConciergeStep {
            override val kindBadge: String = "CONTROL"
        }

        data class TvVoiceStep(
            override val id: String,
            override val title: String,
            override val detail: String,
            val roomId: String,
            val action: String,
            val param: String,
            val speech: String,
        ) : ConciergeStep {
            override val kindBadge: String = "TV"
        }
    }

    data class CompoundPlan(
        val rawQuery: String,
        val steps: List<ConciergeStep>,
        val whisperRecommended: Boolean,
    )

    private val CLAUSE_SPLIT = Regex("\\s*(?:,|;|\\band\\b|\\bthen\\b)\\s*", RegexOption.IGNORE_CASE)
    private val IN_DURATION_RE = Regex("\\bin\\s+(\\d+)\\s*(m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\\b", RegexOption.IGNORE_CASE)
    private val FOR_DURATION_RE = Regex("\\bfor\\s+(\\d+)\\s*(m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\\b", RegexOption.IGNORE_CASE)
    private val TIMER_DURATION_RE = Regex("\\b(\\d+)\\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours)\\b", RegexOption.IGNORE_CASE)
    private val SHOPPING_RE = Regex("\\badd\\s+(.+?)\\s+(?:to\\s+(?:the\\s+)?)?(?:shopping|grocer(?:y|ies)|todo|to-do|list)\\b", RegexOption.IGNORE_CASE)

    /** True when responses & broadcasts should use whisper volume / silent screen confirmation. */
    fun shouldWhisperNow(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!config.entities.whisperNightMode) return false
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val quietClock = zdt.hour >= 22 || zdt.hour < 7
        val napOrSick = LifeEventModesEngine.isNapOrQuietModeActive(config, nowMs)
        val etiquette = HouseIntelligence.audioEtiquette(entities, zdt)
        return quietClock || napOrSick || etiquette.quietHours || etiquette.activeSleepHolds > 0
    }

    /** Parses a single or multi-clause natural request into an executable visual Action Plan. */
    fun parse(
        query: String,
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        detectedAreaId: String? = null,
    ): CompoundPlan {
        val trimmed = query.trim()
        val whisper = shouldWhisperNow(config, entities, nowMs, zoneId)
        if (trimmed.isBlank()) return CompoundPlan(trimmed, emptyList(), whisper)

        val clauses = trimmed.split(CLAUSE_SPLIT).map { it.trim() }.filter { it.length >= 3 }
        val steps = mutableListOf<ConciergeStep>()

        clauses.forEachIndexed { idx, clause ->
            parseClause(idx, clause, config, entities, areas, areaOf, nowMs, detectedAreaId)?.let { steps += it }
        }
        return CompoundPlan(rawQuery = trimmed, steps = steps, whisperRecommended = whisper)
    }

    private fun parseClause(
        idx: Int,
        clause: String,
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        nowMs: Long,
        detectedAreaId: String? = null,
    ): ConciergeStep? {
        val low = clause.lowercase()

        // 1. Shopping list add ("add oat milk to shopping list")
        SHOPPING_RE.find(clause)?.let { m ->
            val itemText = m.groupValues[1].trim().replaceFirstChar { it.uppercase() }
            val todoEnt = config.entities.fridgeBoard.todoEntityId.takeIf { it.isNotBlank() }?.let { entities[it] }
                ?: entities.values.firstOrNull {
                    it.domain == "todo" && it.available &&
                        ("shop" in it.id.lowercase() || "grocer" in it.id.lowercase())
                }
                ?: entities.values.firstOrNull { it.domain == "todo" && it.available }
            if (itemText.isNotBlank() && todoEnt != null) {
                return ConciergeStep.ShoppingAddStep(
                    id = "cc_shop_$idx",
                    title = "Add \"$itemText\"",
                    detail = "To ${todoEnt.name}",
                    todoEntityId = todoEnt.id,
                    itemText = itemText,
                )
            }
        }

        // 2. Timer / reminder ("set a 20 minute pasta timer" or "remind me to check oven in 25 minutes")
        if ("timer" in low || "remind me" in low) {
            val dm = TIMER_DURATION_RE.find(clause)
            if (dm != null) {
                val qty = dm.groupValues[1].toIntOrNull() ?: 0
                val unit = dm.groupValues[2].lowercase()
                val secs = when {
                    unit.startsWith("h") -> qty * 3600
                    unit.startsWith("m") -> qty * 60
                    else -> qty
                }
                if (secs in 10..(12 * 3600)) {
                    val label = clause
                        .replace(Regex("\\b(set|start|a|an|for|in|remind me to|timer)\\b", RegexOption.IGNORE_CASE), "")
                        .replace(TIMER_DURATION_RE, "")
                        .replace(Regex("\\s+"), " ")
                        .trim()
                        .replaceFirstChar { it.uppercase() }
                        .ifBlank { "Timer" }
                    val durText = if (secs >= 3600) "${secs / 3600}h ${(secs % 3600) / 60}m" else "${secs / 60}m"
                    return ConciergeStep.TimerStep(
                        id = "cc_timer_$idx",
                        title = "$label ($durText)",
                        detail = "Shared household timer",
                        label = label,
                        durationSec = secs,
                    )
                }
            }
        }

        // 3. Timed Promise ("turn off porch light in 15 minutes")
        IN_DURATION_RE.find(clause)?.let { m ->
            val mins = toMinutes(m.groupValues[1].toIntOrNull() ?: 0, m.groupValues[2])
            if (mins in 1..(12 * 60)) {
                val targetEnt = findBestEntity(clause, entities, areas, areaOf)
                if (targetEnt != null) {
                    val turnOff = "off" in low || "close" in low || "lock" in low
                    val svc = when (targetEnt.domain) {
                        "cover" -> if (turnOff) "close_cover" else "open_cover"
                        "lock" -> if (turnOff) "lock" else "unlock"
                        else -> if (turnOff) "turn_off" else "turn_on"
                    }
                    val actionVerb = svc.replace('_', ' ').replaceFirstChar { it.uppercase() }
                    val promise = HousePromise(
                        id = "pr_${nowMs}_$idx",
                        label = "$actionVerb ${targetEnt.name}",
                        entityId = targetEnt.id,
                        domain = targetEnt.domain,
                        service = svc,
                        triggerKind = "at_time",
                        triggerAtMs = nowMs + mins * 60_000L,
                        createdAt = nowMs,
                    )
                    return ConciergeStep.TimedPromiseStep(
                        id = "cc_prom_$idx",
                        title = "$actionVerb ${targetEnt.name}",
                        detail = "Scheduled in ${mins}m",
                        promise = promise,
                    )
                }
            }
        }

        // 4. Timed Climate Override ("cool/warm/heat/boost/eco/dry <room> for 2 hours")
        val isClimateVerb = listOf("cool", "warm", "heat", "boost", "eco", "dry", "ac ", "aircon", "thermostat").any { it in low }
        if (isClimateVerb) {
            val durMins = FOR_DURATION_RE.find(clause)?.let { m ->
                toMinutes(m.groupValues[1].toIntOrNull() ?: 60, m.groupValues[2])
            }?.coerceIn(15, 720) ?: 60
            val climateEnt = findBestEntity(clause, entities, areas, areaOf, domainFilter = setOf("climate"))
            if (climateEnt != null) {
                val ovKind = when {
                    "eco" in low -> ClimateIntelligence.KIND_ECO
                    "dry" in low || "dehumid" in low -> ClimateIntelligence.KIND_DRY
                    "off" in low -> ClimateIntelligence.KIND_AUTO_OFF
                    else -> ClimateIntelligence.KIND_BOOST
                }
                val durLabel = if (durMins >= 60 && durMins % 60 == 0) "${durMins / 60}h" else "${durMins}m"
                return ConciergeStep.ClimateOverrideStep(
                    id = "cc_clim_$idx",
                    title = "${ovKind.replace('_', ' ').replaceFirstChar { it.uppercase() }} ${climateEnt.name}",
                    detail = "Auto-reverts after $durLabel",
                    entityId = climateEnt.id,
                    overrideKind = ovKind,
                    durationMinutes = durMins,
                )
            }
        }

        // 5. Mood Painter ("make living room cozy", "paint bedroom golden hour")
        val matchedPalette = MoodPainterEngine.PRESETS.firstOrNull { p ->
            p.name.lowercase() in low || p.id.substringBefore('_') in low
        }
        if (matchedPalette != null) {
            val matchedArea = areas.firstOrNull { it.name.lowercase() in low }
            val roomLights = if (matchedArea != null) {
                entities.values.filter { it.domain == "light" && it.available && it.attrs["entity_id"] == null && areaOf[it.id] == matchedArea.id }
            } else {
                entities.values.filter { it.domain == "light" && it.available && it.attrs["entity_id"] == null }.take(6)
            }
            if (roomLights.isNotEmpty()) {
                val calls = MoodPainterEngine.buildRoomPaintCalls(matchedPalette, roomLights)
                val areaLabel = matchedArea?.name ?: "Home"
                return ConciergeStep.MoodPaintStep(
                    id = "cc_mood_$idx",
                    title = "${matchedPalette.name} · $areaLabel",
                    detail = "${calls.size} light${if (calls.size == 1) "" else "s"} · ${matchedPalette.kelvin}K",
                    areaName = areaLabel,
                    palette = matchedPalette,
                    calls = calls,
                )
            }
        }

        // 5b. Presence-routed Room TV voice control ("turn off TV", "pause", "watch YouTube in living room")
        com.houseconsole.core.ha.CoreTvAndMediaControl.resolveTvVoiceCommand(
            utterance = clause,
            tvRooms = config.entities.tvRooms,
            detectedAreaId = detectedAreaId,
        )?.let { tvRes ->
            return ConciergeStep.TvVoiceStep(
                id = "cc_tv_$idx",
                title = tvRes.speech.ifBlank { "TV ${tvRes.action}" },
                detail = if (tvRes.ok) tvRes.roomId else "Say the room name to clarify",
                roomId = tvRes.roomId,
                action = tvRes.action,
                param = tvRes.param,
                speech = tvRes.speech,
            )
        }

        // 6. Direct device control ("turn on/off X", "close X", "open X", "lock X")
        val turnOff = "turn off" in low || "switch off" in low || "close " in low || "lock " in low
        val turnOn = "turn on" in low || "switch on" in low || "open " in low || "unlock " in low
        if (turnOff || turnOn) {
            val targetEnt = findBestEntity(clause, entities, areas, areaOf)
            if (targetEnt != null) {
                val svc = when (targetEnt.domain) {
                    "cover" -> if (turnOff) "close_cover" else "open_cover"
                    "lock" -> if ("unlock" in low) "unlock" else "lock"
                    "climate" -> if (turnOff) "set_hvac_mode" else "turn_on"
                    else -> if (turnOff) "turn_off" else "turn_on"
                }
                val payload = if (targetEnt.domain == "climate" && turnOff) buildJsonObject { put("hvac_mode", "off") } else kotlinx.serialization.json.JsonObject(emptyMap())
                return ConciergeStep.DirectServiceStep(
                    id = "cc_ctrl_$idx",
                    title = "${svc.replace('_', ' ').replaceFirstChar { it.uppercase() }} ${targetEnt.name}",
                    detail = targetEnt.id,
                    calls = listOf(ServiceCallSpec(targetEnt.domain, svc, targetEnt.id, payload)),
                )
            }
        }

        return null
    }

    private fun toMinutes(qty: Int, unit: String): Int =
        if (unit.lowercase().startsWith("h")) qty * 60 else qty

    private fun findBestEntity(
        clause: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        domainFilter: Set<String> = setOf("light", "switch", "climate", "cover", "lock", "fan", "scene", "script"),
    ): Entity? {
        val low = clause.lowercase()
        val areaById = areas.associateBy { it.id }
        val words = low.split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in setOf("turn", "off", "the", "for", "and", "then", "minutes", "minute", "hours", "hour", "switch", "open", "close", "make", "cool", "warm", "heat", "boost", "room") }
        if (words.isEmpty()) return null
        return entities.values
            .filter { it.available && it.domain in domainFilter && it.attrs["entity_id"] == null }
            .mapNotNull { e ->
                val aName = areaOf[e.id]?.let { areaById[it]?.name?.lowercase() }.orEmpty()
                val blob = "${e.name.lowercase()} ${e.id.lowercase()} $aName"
                val hits = words.count { it in blob }
                if (hits == 0) null else e to (hits * 10 + if (e.name.lowercase() in low) 15 else 0)
            }
            .maxByOrNull { it.second }
            ?.first
    }
}

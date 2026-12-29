package com.houseconsole.app.core

import android.content.Context
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import androidx.core.content.edit

/**
 * #1 Predictive "Right Now" Action Bar (Zero-Menu Context Strip).
 *
 * Scores 1–3 ultra-relevant actions from:
 *  - Time of day & day of week (morning coffee/kitchen, dusk/movie dim, bedtime sweep)
 *  - Current physical room context (from Wi-Fi positioning or active room)
 *  - Live events (just arrived home after dark, TV playing after dusk, battery/solar surplus, open covers at dusk)
 *  - Learned per-device tap vs dismiss reinforcement (`PredictiveActionPrefs`)
 */
object PredictiveActionEngine {

    @Serializable
    data class ActionLearningEntry(
        val id: String,
        val tapCount: Int = 0,
        val dismissCount: Int = 0,
        val lastDismissMs: Long = 0L,
        val lastTapHourMask: Int = 0, // bitmask over 0..23 hours
    )

    data class PredictedAction(
        val id: String,
        val title: String,
        val subtitle: String,
        val icon: String,
        val accentHex: Long,
        val confidence: Double,
        val calls: List<ServiceCallSpec>,
        val undoLabel: String = title,
        val affectedEntityIds: List<String> = calls.map { it.entityId }.distinct(),
    )

    fun evaluate(
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        currentAreaId: String? = null,
        recencyTouches: Map<String, Long> = emptyMap(),
        learning: Map<String, ActionLearningEntry> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        maxCount: Int = 3,
    ): List<PredictedAction> {
        if (entities.isEmpty()) return emptyList()
        if (EntityResolver.vacationStatus(config, entities).active) return emptyList()
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val hour = zdt.hour
        val sun = entities["sun.sun"]
        val isDark = sun?.state == "below_horizon" || (sun?.double("elevation") ?: 5.0) < 2.0 || hour >= 19 || hour < 6
        val areaById = areas.associateBy { it.id }

        val candidates = mutableListOf<PredictedAction>()

        fun scoreWithLearning(id: String, baseScore: Double): Double? {
            val learned = learning[id] ?: return baseScore
            // Dismiss cooldown: 3 hours for 1st dismiss, 8 hours for repeated dismisses
            val cooldownMs = if (learned.dismissCount >= 2) 8 * 3_600_000L else 3 * 3_600_000L
            if (learned.lastDismissMs > 0L && nowMs - learned.lastDismissMs < cooldownMs) return null
            val tapBoost = (learned.tapCount.coerceAtMost(12)) * 0.04
            val hourMatchBoost = if ((learned.lastTapHourMask and (1 shl hour)) != 0) 0.14 else 0.0
            val dismissPenalty = (learned.dismissCount.coerceAtMost(8)) * 0.08
            return (baseScore + tapBoost + hourMatchBoost - dismissPenalty).coerceIn(0.05, 1.5)
        }

        // 1. Morning Coffee / Espresso ritual (5:30–11:00)
        if (hour in 5..10) {
            val coffeeId = config.entities.coffeeSwitch.takeIf { it.isNotBlank() }
                ?: entities.values.firstOrNull {
                    it.domain == "switch" && it.available &&
                        ("coffee" in it.id.lowercase() || "espresso" in it.id.lowercase() || "kettle" in it.id.lowercase())
                }?.id
            val coffee = coffeeId?.let { entities[it] }
            if (coffee != null && coffee.available && !coffee.on) {
                val kitchenLights = findAreaLights(entities, areas, areaOf, listOf("kitchen", "pantry"))
                    .filter { !it.on }
                val calls = buildList {
                    add(ServiceCallSpec(coffee.domain, "turn_on", coffee.id))
                    if (isDark && kitchenLights.isNotEmpty()) {
                        kitchenLights.take(2).forEach { l ->
                            add(ServiceCallSpec("light", "turn_on", l.id, buildJsonObject { put("brightness_pct", 75) }))
                        }
                    }
                }
                val inKitchen = currentAreaId != null && (areaById[currentAreaId]?.name?.lowercase()?.contains("kitchen") == true)
                val base = if (inKitchen) 0.96 else 0.78
                scoreWithLearning("pred_morning_coffee", base)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_morning_coffee",
                        title = if (calls.size > 1) "${coffee.name} + Kitchen" else "${coffee.name} On",
                        subtitle = if (inKitchen) "You're in the kitchen" else "Morning ritual",
                        icon = "coffee",
                        accentHex = 0xFFF59E0BL,
                        confidence = sc,
                        calls = calls,
                    )
                }
            }
        }

        // 2. Movie Night Dim (TV / media player playing in living/media area after dusk with lights still bright)
        if (isDark || hour >= 18) {
            val playingTv = entities.values.firstOrNull { e ->
                e.domain == "media_player" && e.state == "playing" &&
                    (isTvLike(e) || areaOf[e.id]?.let { aid ->
                        val n = areaById[aid]?.name?.lowercase().orEmpty()
                        "living" in n || "lounge" in n || "theatre" in n || "theater" in n || "media" in n || "family" in n
                    } == true)
            }
            if (playingTv != null) {
                val tvAreaId = areaOf[playingTv.id]
                val roomLights = if (tvAreaId != null) {
                    entities.values.filter {
                        it.domain == "light" && it.available && it.on &&
                            areaOf[it.id] == tvAreaId && it.attrs["entity_id"] == null &&
                            ((it.int("brightness") ?: 255) > 75)
                    }
                } else emptyList()
                val openCovers = if (tvAreaId != null) {
                    entities.values.filter {
                        it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) &&
                            areaOf[it.id] == tvAreaId && (it.state == "open" || (it.int("current_position") ?: 0) > 20)
                    }
                } else emptyList()
                if (roomLights.isNotEmpty() || openCovers.isNotEmpty()) {
                    val calls = buildList {
                        roomLights.forEach { l ->
                            add(ServiceCallSpec("light", "turn_on", l.id, buildJsonObject { put("brightness_pct", 20) }))
                        }
                        openCovers.forEach { c -> add(ServiceCallSpec("cover", "close_cover", c.id)) }
                    }
                    val roomName = tvAreaId?.let { areaById[it]?.name } ?: "Living"
                    scoreWithLearning("pred_movie_dim", 0.94)?.let { sc ->
                        candidates += PredictedAction(
                            id = "pred_movie_dim",
                            title = if (openCovers.isNotEmpty()) "Dim $roomName · Blinds" else "Dim $roomName 20%",
                            subtitle = "${playingTv.name} playing",
                            icon = "television",
                            accentHex = 0xFF8B5CF6L,
                            confidence = sc,
                            calls = calls,
                        )
                    }
                }
            }
        }

        // 3. Just-Arrived Home Welcome (someone arrived in last 10m after dark, entry/hallway dark or lock still locked)
        val recentArrival = EntityResolver.people(entities).firstOrNull { p ->
            p.state.equals("home", true) && p.lastChanged > 0.0 &&
                (nowMs - (p.lastChanged * 1000.0).toLong()) in 0L..600_000L
        }
        if (recentArrival != null && isDark) {
            val entryLights = findAreaLights(entities, areas, areaOf, listOf("entry", "hall", "foyer", "porch", "living"))
                .filter { !it.on }
                .take(3)
            if (entryLights.isNotEmpty()) {
                val calls = entryLights.map { l ->
                    ServiceCallSpec("light", "turn_on", l.id, buildJsonObject { put("brightness_pct", if (hour >= 22 || hour < 5) 20 else 65) })
                }
                val first = recentArrival.name.substringBefore(' ').ifBlank { "Welcome" }
                scoreWithLearning("pred_arrival_welcome", 0.92)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_arrival_welcome",
                        title = if (hour >= 22 || hour < 5) "Quiet Pathway Glow" else "Welcome Lights On",
                        subtitle = "$first just arrived",
                        icon = "home",
                        accentHex = 0xFF10B981L,
                        confidence = sc,
                        calls = calls,
                    )
                }
            }
        }

        // 4. Current Room Quick Control (from Wi-Fi room positioning!)
        if (!currentAreaId.isNullOrBlank()) {
            val area = areaById[currentAreaId]
            val roomLights = entities.values.filter {
                it.domain == "light" && it.available && it.attrs["entity_id"] == null && areaOf[it.id] == currentAreaId
            }
            if (area != null && roomLights.isNotEmpty()) {
                val onLights = roomLights.filter { it.on }
                if (isDark && onLights.isEmpty()) {
                    val calls = roomLights.map { ServiceCallSpec("light", "turn_on", it.id, buildJsonObject { put("brightness_pct", 70) }) }
                    scoreWithLearning("pred_room_on_$currentAreaId", 0.86)?.let { sc ->
                        candidates += PredictedAction(
                            id = "pred_room_on_$currentAreaId",
                            title = "${area.name} Lights On",
                            subtitle = "Detected in ${area.name}",
                            icon = "lightbulb",
                            accentHex = 0xFFF59E0BL,
                            confidence = sc,
                            calls = calls,
                        )
                    }
                } else if (!isDark && hour in 9..16 && onLights.isNotEmpty()) {
                    val calls = onLights.map { ServiceCallSpec("light", "turn_off", it.id) }
                    scoreWithLearning("pred_room_off_$currentAreaId", 0.70)?.let { sc ->
                        candidates += PredictedAction(
                            id = "pred_room_off_$currentAreaId",
                            title = "${area.name} Lights Off",
                            subtitle = "${onLights.size} on in daytime",
                            icon = "lightbulb",
                            accentHex = 0xFF64748BL,
                            confidence = sc,
                            calls = calls,
                        )
                    }
                }
            }
        }

        // 5. Bedtime / Goodnight Sweep (21:00–02:00 when lights/covers/locks are still open)
        if (hour >= 21 || hour <= 2) {
            val allLightIds = entities.values
                .filter { it.domain == "light" && it.available && it.attrs["entity_id"] == null }
                .map { it.id }
            val (_, sweepCalls) = HouseIntelligence.buildHouseSweepCalls(entities, config, allLightIds)
            if (sweepCalls.isNotEmpty()) {
                val base = if (hour >= 22 || hour <= 1) 0.90 else 0.74
                scoreWithLearning("pred_bedtime_sweep", base)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_bedtime_sweep",
                        title = "Goodnight Sweep",
                        subtitle = "${sweepCalls.size} item${if (sweepCalls.size == 1) "" else "s"} to close/off",
                        icon = "weather-night",
                        accentHex = 0xFF6366F1L,
                        confidence = sc,
                        calls = sweepCalls,
                    )
                }
            }
        }

        // 6. Dusk Blinds Close (sunset window 17:00–21:00 when blinds are still open)
        if (isDark && hour in 17..21) {
            val openBlinds = entities.values.filter {
                it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) &&
                    it.str("device_class") !in setOf("garage", "gate") &&
                    (it.state == "open" || (it.int("current_position") ?: 0) > 25)
            }
            if (openBlinds.isNotEmpty()) {
                val calls = openBlinds.map { ServiceCallSpec("cover", "close_cover", it.id) }
                scoreWithLearning("pred_dusk_blinds", 0.80)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_dusk_blinds",
                        title = "Close ${openBlinds.size} Blind${if (openBlinds.size == 1) "" else "s"}",
                        subtitle = "After sunset privacy",
                        icon = "blinds",
                        accentHex = 0xFF0EA5E9L,
                        confidence = sc,
                        calls = calls,
                    )
                }
            }
        }

        // 7. Morning Blinds Open (6:30–10:00 when blinds are still closed after sunrise)
        if (!isDark && hour in 6..10) {
            val closedBlinds = entities.values.filter {
                it.domain == "cover" && it.available && !EntityResolver.isEvEntity(config, it.id) &&
                    it.str("device_class") !in setOf("garage", "gate") &&
                    (it.state == "closed" || (it.int("current_position") ?: 100) < 15)
            }
            if (closedBlinds.isNotEmpty()) {
                val calls = closedBlinds.map { ServiceCallSpec("cover", "open_cover", it.id) }
                scoreWithLearning("pred_morning_blinds", 0.76)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_morning_blinds",
                        title = "Open ${closedBlinds.size} Blind${if (closedBlinds.size == 1) "" else "s"}",
                        subtitle = "Morning daylight",
                        icon = "weather-sunny",
                        accentHex = 0xFFF59E0BL,
                        confidence = sc,
                        calls = calls,
                    )
                }
            }
        }

        // 8. Learned Frequent Switch / Scene fallback from recencyTouches when fewer than maxCount
        if (candidates.size < maxCount && recencyTouches.isNotEmpty()) {
            val recentEntity = recencyTouches.entries
                .sortedByDescending { it.value }
                .mapNotNull { entities[it.key] }
                .firstOrNull { e ->
                    e.available && e.domain in setOf("light", "switch", "fan", "climate") &&
                        candidates.none { c -> e.id in c.affectedEntityIds }
                }
            if (recentEntity != null) {
                val turnOn = !recentEntity.on && recentEntity.state != "heat" && recentEntity.state != "cool"
                val call = when (recentEntity.domain) {
                    "climate" -> ServiceCallSpec("climate", "set_hvac_mode", recentEntity.id, buildJsonObject { put("hvac_mode", if (turnOn) "auto" else "off") })
                    else -> ServiceCallSpec(recentEntity.domain, if (turnOn) "turn_on" else "turn_off", recentEntity.id)
                }
                scoreWithLearning("pred_recent_${recentEntity.id}", 0.52)?.let { sc ->
                    candidates += PredictedAction(
                        id = "pred_recent_${recentEntity.id}",
                        title = "${recentEntity.name} ${if (turnOn) "On" else "Off"}",
                        subtitle = "Recently used",
                        icon = "lightning-bolt",
                        accentHex = 0xFF38BDF8L,
                        confidence = sc,
                        calls = listOf(call),
                    )
                }
            }
        }

        return candidates
            .sortedByDescending { it.confidence }
            .distinctBy { it.id }
            .take(maxCount)
    }

    private fun isTvLike(e: Entity): Boolean {
        val dc = e.str("device_class")?.lowercase().orEmpty()
        if (dc == "tv" || dc == "receiver") return true
        val blob = "${e.id.lowercase()} ${e.name.lowercase()}"
        return listOf("tv", "apple_tv", "shield", "chromecast", "plex", "kodi", "roku", "fire_tv", "google_tv", "bravia", "lg_webos", "samsung").any { it in blob }
    }

    private fun findAreaLights(
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        keywords: List<String>,
    ): List<Entity> {
        val areaIds = areas.filter { a ->
            val low = a.name.lowercase()
            keywords.any { it in low }
        }.map { it.id }.toSet()
        return entities.values.filter { e ->
            e.domain == "light" && e.available && e.attrs["entity_id"] == null &&
                (areaOf[e.id] in areaIds || keywords.any { it in e.id.lowercase() || it in e.name.lowercase() })
        }.sortedBy { it.name.lowercase() }
    }
}

/** Per-device persistent reinforcement store for PredictiveActionEngine (taps boost, dismisses cool down). */
class PredictiveActionStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("predictive_actions", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): Map<String, PredictiveActionEngine.ActionLearningEntry> {
        val raw = prefs.getString("entries", null) ?: return emptyMap()
        return runCatching {
            json.decodeFromString<List<PredictiveActionEngine.ActionLearningEntry>>(raw).associateBy { it.id }
        }.getOrDefault(emptyMap())
    }

    fun recordTap(id: String, nowMs: Long = System.currentTimeMillis(), zoneId: ZoneId = ZoneId.systemDefault()): Map<String, PredictiveActionEngine.ActionLearningEntry> {
        val hourBit = 1 shl Instant.ofEpochMilli(nowMs).atZone(zoneId).hour
        val cur = load().toMutableMap()
        val prev = cur[id] ?: PredictiveActionEngine.ActionLearningEntry(id = id)
        cur[id] = prev.copy(
            tapCount = prev.tapCount + 1,
            dismissCount = (prev.dismissCount - 1).coerceAtLeast(0),
            lastTapHourMask = prev.lastTapHourMask or hourBit,
        )
        save(cur)
        return cur
    }

    fun recordDismiss(id: String, nowMs: Long = System.currentTimeMillis()): Map<String, PredictiveActionEngine.ActionLearningEntry> {
        val cur = load().toMutableMap()
        val prev = cur[id] ?: PredictiveActionEngine.ActionLearningEntry(id = id)
        cur[id] = prev.copy(
            dismissCount = prev.dismissCount + 1,
            lastDismissMs = nowMs,
        )
        save(cur)
        return cur
    }

    private fun save(map: Map<String, PredictiveActionEngine.ActionLearningEntry>) {
        val trimmed = map.values.sortedByDescending { it.tapCount - it.dismissCount }.take(40)
        prefs.edit { putString("entries", json.encodeToString(trimmed)) }
    }
}

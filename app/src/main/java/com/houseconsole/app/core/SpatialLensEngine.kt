package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import java.util.Locale
import kotlin.math.roundToInt

/**
 * #9 Live Data Lenses for the Areas floorplan and room grid:
 * switchable analytical overlays without cluttering the everyday Standard view.
 */
enum class SpatialLens(
    val id: String,
    val label: String,
    val shortLabel: String,
) {
    STANDARD("standard", "Standard", "Standard"),
    THERMAL_MOULD("thermal", "Thermal & Mould", "Thermal"),
    POWER("power", "Live Power", "Power"),
    PRESENCE("presence", "Presence & Perimeter", "Presence"),
    AUDIO("audio", "Spatial Audio", "Audio"),
}

data class AreaLensSnapshot(
    val areaId: String,
    val areaName: String,
    val lens: SpatialLens,
    val badgeText: String,
    val subText: String,
    val intensity: Float,
    /** 0 = neutral, 1 = cool/info, 2 = warm/amber, 3 = alert/hot, 4 = audio/violet, 5 = active/green. */
    val tone: Int,
    val temperatureC: Double? = null,
    val humidityPct: Double? = null,
    val mouldRiskLabel: String? = null,
    val watts: Double = 0.0,
    val topConsumerName: String? = null,
    val topConsumerWatts: Double = 0.0,
    val motionActive: Boolean = false,
    val recentMotionMinutes: Int? = null,
    val openPerimeterCount: Int = 0,
    val playingMediaId: String? = null,
    val playingMediaTitle: String? = null,
    val roomSpeakerId: String? = null,
    val activeSourceSpeakerId: String? = null,
    val canReceiveAudioHandoff: Boolean = false,
)

object SpatialLensEngine {

    private val MOTION_CLASSES = setOf("motion", "occupancy", "presence")
    private val PERIMETER_CLASSES = setOf("door", "window", "opening", "garage_door")

    fun evaluateAreas(
        lens: SpatialLens,
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        nowMs: Long = System.currentTimeMillis(),
        fusedPresence: com.houseconsole.core.ha.HouseControlLatterProtocol.PresenceStateSnapshot? = null,
    ): Map<String, AreaLensSnapshot> {
        val byArea = HashMap<String, MutableList<Entity>>(areas.size * 2)
        for ((eid, aid) in areaOf) {
            val e = entities[eid] ?: continue
            if (!e.available) continue
            byArea.getOrPut(aid) { ArrayList() }.add(e)
        }

        val mouldByArea = if (lens == SpatialLens.THERMAL_MOULD) {
            ClimateIntelligence.assessRoomMouldRisks(config, entities, areas, areaOf)
                .associateBy { it.areaId }
        } else {
            emptyMap()
        }

        val activeGlobalPlayer = if (lens == SpatialLens.AUDIO) {
            entities.values.firstOrNull {
                it.domain == "media_player" &&
                    it.available &&
                    it.state.equals("playing", ignoreCase = true)
            }
        } else {
            null
        }
        val activeGlobalAreaId = activeGlobalPlayer?.let { areaOf[it.id] }
        val nowSec = nowMs / 1000.0

        val out = LinkedHashMap<String, AreaLensSnapshot>(areas.size)
        for (area in areas) {
            val ents = byArea[area.id].orEmpty()
            out[area.id] = when (lens) {
                SpatialLens.STANDARD -> evaluateStandard(area, ents)
                SpatialLens.THERMAL_MOULD -> evaluateThermal(area, ents, mouldByArea[area.id])
                SpatialLens.POWER -> evaluatePower(area, ents)
                SpatialLens.PRESENCE -> evaluatePresence(area, ents, nowSec, fusedPresence?.areas?.get(area.id))
                SpatialLens.AUDIO -> evaluateAudio(area, ents, activeGlobalPlayer, activeGlobalAreaId)
            }
        }
        return out
    }

    private fun evaluateStandard(area: Area, ents: List<Entity>): AreaLensSnapshot {
        val lights = ents.filter { it.domain == "light" }
        val onCount = lights.count { it.on }
        val temp = extractRoomTemp(ents)
        return AreaLensSnapshot(
            areaId = area.id,
            areaName = area.name,
            lens = SpatialLens.STANDARD,
            badgeText = temp?.let { formatTemp(it) } ?: if (lights.isNotEmpty()) "$onCount/${lights.size}" else "",
            subText = if (lights.isNotEmpty()) {
                if (onCount == 0) "Lights off" else "$onCount of ${lights.size} on"
            } else {
                "Ready"
            },
            intensity = if (lights.isNotEmpty()) (onCount.toFloat() / lights.size.toFloat()).coerceIn(0f, 1f) else 0f,
            tone = if (onCount > 0) 2 else 0,
            temperatureC = temp,
        )
    }

    private fun evaluateThermal(
        area: Area,
        ents: List<Entity>,
        mould: ClimateIntelligence.RoomMouldRisk?,
    ): AreaLensSnapshot {
        val temp = mould?.tempC ?: extractRoomTemp(ents)
        val humidity = mould?.humidityPct ?: extractRoomHumidity(ents)
        val riskLabel = when (mould?.severity) {
            ClimateIntelligence.MouldSeverity.HIGH -> "Mould Risk"
            ClimateIntelligence.MouldSeverity.WATCH -> "Humid"
            else -> null
        }
        val tone = when {
            mould?.severity == ClimateIntelligence.MouldSeverity.HIGH -> 3
            mould?.severity == ClimateIntelligence.MouldSeverity.WATCH -> 2
            temp == null -> 0
            temp >= 27.0 -> 3
            temp >= 24.5 -> 2
            temp <= 18.5 -> 1
            else -> 5
        }
        val intensity = when {
            mould?.severity == ClimateIntelligence.MouldSeverity.HIGH -> 0.95f
            temp != null -> ((temp - 15.0) / 16.0).toFloat().coerceIn(0.12f, 1f)
            humidity != null -> (humidity / 100.0).toFloat().coerceIn(0.15f, 1f)
            else -> 0f
        }
        val badge = buildString {
            if (temp != null) append(formatTemp(temp))
            if (riskLabel != null) {
                if (isNotEmpty()) append(" · ")
                append(riskLabel)
            } else if (humidity != null) {
                if (isNotEmpty()) append(" · ")
                append("${humidity.roundToInt()}%")
            }
        }.ifBlank { "No sensor" }

        val sub = when {
            mould?.severity == ClimateIntelligence.MouldSeverity.HIGH ->
                "${mould.humidityPct.roundToInt()}% RH · Dew ${formatTemp(mould.dewPointC)} — ${mould.reason.take(42)}"
            mould?.severity == ClimateIntelligence.MouldSeverity.WATCH ->
                "${mould.humidityPct.roundToInt()}% RH · Watch condensation"
            temp != null && humidity != null ->
                "${comfortWord(temp)} · ${humidity.roundToInt()}% humidity"
            temp != null -> comfortWord(temp)
            humidity != null -> "${humidity.roundToInt()}% humidity"
            else -> "No climate sensor in room"
        }

        return AreaLensSnapshot(
            areaId = area.id,
            areaName = area.name,
            lens = SpatialLens.THERMAL_MOULD,
            badgeText = badge,
            subText = sub,
            intensity = intensity,
            tone = tone,
            temperatureC = temp,
            humidityPct = humidity,
            mouldRiskLabel = riskLabel,
        )
    }

    private fun evaluatePower(area: Area, ents: List<Entity>): AreaLensSnapshot {
        var totalWatts = 0.0
        var topName: String? = null
        var topWatts = 0.0
        for (e in ents) {
            if (e.domain != "sensor") continue
            val dc = e.str("device_class")?.lowercase()
            val unit = e.str("unit_of_measurement")?.trim()?.lowercase()
            val isPower = dc == "power" || unit == "w" || unit == "kw"
            if (!isPower) continue
            val raw = e.state.toDoubleOrNull() ?: continue
            val w = if (unit == "kw") raw * 1000.0 else raw
            if (w <= 0.5) continue
            totalWatts += w
            if (w > topWatts) {
                topWatts = w
                topName = e.name.replace(" Power", "", ignoreCase = true)
                    .replace(" Wattage", "", ignoreCase = true)
                    .trim()
            }
        }
        val badge = when {
            totalWatts >= 1000.0 -> "${"%.1f".format(Locale.US, totalWatts / 1000.0)} kW"
            totalWatts >= 5.0 -> "${totalWatts.roundToInt()} W"
            else -> "Idle"
        }
        val sub = when {
            topName != null && topWatts >= 10.0 ->
                "Top: $topName (${if (topWatts >= 1000.0) "${"%.1f".format(Locale.US, topWatts / 1000.0)}kW" else "${topWatts.roundToInt()}W"})"
            totalWatts >= 5.0 -> "Active room load"
            else -> "No metered load"
        }
        val tone = when {
            totalWatts >= 1200.0 -> 3
            totalWatts >= 250.0 -> 2
            totalWatts >= 10.0 -> 5
            else -> 0
        }
        return AreaLensSnapshot(
            areaId = area.id,
            areaName = area.name,
            lens = SpatialLens.POWER,
            badgeText = badge,
            subText = sub,
            intensity = (totalWatts / 2000.0).toFloat().coerceIn(0f, 1f),
            tone = tone,
            watts = totalWatts,
            topConsumerName = topName,
            topConsumerWatts = topWatts,
        )
    }

    private fun evaluatePresence(
        area: Area,
        ents: List<Entity>,
        nowSec: Double,
        fusedArea: com.houseconsole.core.ha.HouseControlLatterProtocol.PresenceAreaSnapshot? = null,
    ): AreaLensSnapshot {
        val motionSensors = ents.filter {
            it.domain == "binary_sensor" && it.str("device_class")?.lowercase() in MOTION_CLASSES
        }
        val activeNow = motionSensors.any { it.on } || (fusedArea?.occupied == true)
        val recentMin = motionSensors.minOfOrNull { s ->
            if (s.on) 0
            else if (s.lastChanged > 0.0) ((nowSec - s.lastChanged) / 60.0).toInt().coerceAtLeast(1)
            else 999
        }?.takeIf { it <= 60 }

        val openPerimeter = ents.count { e ->
            (e.domain == "binary_sensor" && e.str("device_class")?.lowercase() in PERIMETER_CLASSES && e.on) ||
                (e.domain == "cover" && (e.state == "open" || e.state == "opening"))
        }
        val unlockedLocks = ents.count { it.domain == "lock" && it.state != "locked" }
        val totalOpen = openPerimeter + unlockedLocks

        val badge = when {
            unlockedLocks > 0 -> "$unlockedLocks unlocked"
            fusedArea?.occupied == true -> "Occupied ${fusedArea.confidencePct}%"
            activeNow -> "Occupied"
            totalOpen > 0 -> "$totalOpen open"
            recentMin != null -> "${recentMin}m ago"
            else -> "Quiet"
        }
        val sub = buildList {
            if (fusedArea?.occupied == true && fusedArea.occupants.isNotEmpty()) {
                add("Here: ${fusedArea.occupants.joinToString(", ")}")
            } else if (activeNow) {
                add("Motion & presence active")
            } else if (recentMin != null) {
                add("Last activity ${recentMin}m ago")
            }
            if (unlockedLocks > 0) add("$unlockedLocks lock${if (unlockedLocks == 1) "" else "s"} unlocked")
            if (openPerimeter > 0) add("$openPerimeter door/blind open")
        }.joinToString(" · ").ifEmpty {
            if (motionSensors.isEmpty() && fusedArea == null) "No presence sensor" else "Clear & quiet"
        }
        val tone = when {
            unlockedLocks > 0 -> 3
            activeNow -> 5
            totalOpen > 0 -> 2
            recentMin != null && recentMin <= 10 -> 1
            else -> 0
        }
        val intensity = when {
            activeNow || unlockedLocks > 0 -> 1f
            totalOpen > 0 -> 0.65f
            recentMin != null -> (1f - recentMin / 60f).coerceIn(0.15f, 0.85f)
            else -> 0f
        }
        return AreaLensSnapshot(
            areaId = area.id,
            areaName = area.name,
            lens = SpatialLens.PRESENCE,
            badgeText = badge,
            subText = sub,
            intensity = intensity,
            tone = tone,
            motionActive = activeNow,
            recentMotionMinutes = recentMin,
            openPerimeterCount = totalOpen,
        )
    }

    private fun evaluateAudio(
        area: Area,
        ents: List<Entity>,
        activeGlobalPlayer: Entity?,
        activeGlobalAreaId: String?,
    ): AreaLensSnapshot {
        val players = ents.filter { it.domain == "media_player" }
        val playingHere = players.firstOrNull { it.state.equals("playing", ignoreCase = true) }
        val primarySpeaker = playingHere ?: players.firstOrNull {
            val dc = it.str("device_class")?.lowercase()
            dc != "tv" && "tv" !in it.id.lowercase()
        } ?: players.firstOrNull()

        val canReceive = playingHere == null &&
            primarySpeaker != null &&
            activeGlobalPlayer != null &&
            primarySpeaker.id != activeGlobalPlayer.id &&
            area.id != activeGlobalAreaId

        val playingTitle = playingHere?.str("media_title")?.takeIf { it.isNotBlank() }
        val badge = when {
            playingHere != null -> "Playing"
            canReceive -> "Throw Here"
            primarySpeaker != null -> primarySpeaker.state.replaceFirstChar { it.uppercase() }
            else -> "No speaker"
        }
        val sub = when {
            playingHere != null -> playingTitle ?: playingHere.name
            canReceive -> "Tap to hand off from ${activeGlobalPlayer?.name ?: "active room"}"
            primarySpeaker != null -> primarySpeaker.name
            else -> "No speaker in room"
        }
        return AreaLensSnapshot(
            areaId = area.id,
            areaName = area.name,
            lens = SpatialLens.AUDIO,
            badgeText = badge,
            subText = sub,
            intensity = when {
                playingHere != null -> 1f
                canReceive -> 0.55f
                primarySpeaker != null -> 0.2f
                else -> 0f
            },
            tone = when {
                playingHere != null -> 4
                canReceive -> 1
                else -> 0
            },
            playingMediaId = playingHere?.id,
            playingMediaTitle = playingTitle,
            roomSpeakerId = primarySpeaker?.id,
            activeSourceSpeakerId = activeGlobalPlayer?.id,
            canReceiveAudioHandoff = canReceive,
        )
    }

    private fun extractRoomTemp(ents: List<Entity>): Double? {
        ents.firstOrNull { it.domain == "climate" }?.double("current_temperature")?.let { return it }
        return ents.firstOrNull {
            it.domain == "sensor" && it.str("device_class")?.lowercase() == "temperature"
        }?.state?.toDoubleOrNull()
    }

    private fun extractRoomHumidity(ents: List<Entity>): Double? {
        ents.firstOrNull { it.domain == "climate" }?.double("current_humidity")?.let { return it }
        return ents.firstOrNull {
            it.domain == "sensor" && it.str("device_class")?.lowercase() == "humidity"
        }?.state?.toDoubleOrNull()
    }

    private fun formatTemp(v: Double): String =
        if (v % 1.0 == 0.0) "${v.toInt()}°" else "${(v * 10.0).roundToInt() / 10.0}°"

    private fun comfortWord(c: Double): String = when {
        c < 18.5 -> "Cool"
        c <= 24.5 -> "Comfortable"
        c < 27.0 -> "Warm"
        else -> "Hot"
    }
}

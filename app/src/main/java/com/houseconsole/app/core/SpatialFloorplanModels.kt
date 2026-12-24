package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.positioning.CalibrationProfile
import com.houseconsole.app.ui.AreaSummary
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure 2D Architectural Spatial Floorplan Engine:
 *  - Auto-generates normalized room rectangles per floor from Home Assistant areas + heuristics.
 *  - Computes Wi-Fi RSSI signal heatmap scores from [CalibrationProfile] and 24-hour time-scrubber replay frames.
 */
object FloorplanLayoutEngine {

    enum class FloorplanOverlay(val id: String, val label: String) {
        STANDARD("standard", "Rooms"),
        THERMAL("thermal", "Thermal"),
        POWER("power", "Power"),
        PRESENCE("presence", "Presence"),
        WIFI_RSSI("wifi_rssi", "Wi-Fi Signal"),
    }

    enum class RoomArchetype {
        LIVING, KITCHEN, BEDROOM, STUDY, BATHROOM, GARAGE, OUTDOORS, HALLWAY, UTILITY
    }

    enum class WallEdge { TOP, BOTTOM, LEFT, RIGHT }

    data class DoorOpening(
        val edge: WallEdge,
        val pos: Float,
        val swingInward: Boolean = true,
    )

    data class WindowOpening(
        val edge: WallEdge,
        val pos: Float,
        val span: Float = 0.42f,
    )

    data class FloorplanPin(
        val areaId: String,
        val x: Float,
        val y: Float,
    )

    fun classifyRoomArchetype(name: String): RoomArchetype {
        val low = name.lowercase()
        return when {
            listOf("patio", "pool", "garden", "yard", "deck", "balcony", "courtyard", "alfresco", "outdoor").any { it in low } -> RoomArchetype.OUTDOORS
            listOf("garage", "carport", "shed", "workshop").any { it in low } -> RoomArchetype.GARAGE
            listOf("kitchen", "pantry", "scullery", "dining").any { it in low } -> RoomArchetype.KITCHEN
            listOf("living", "lounge", "family", "rumpus", "media", "theatre", "great").any { it in low } -> RoomArchetype.LIVING
            listOf("bed", "master", "primary", "nursery", "kids", "guest", "suite").any { it in low } -> RoomArchetype.BEDROOM
            listOf("study", "office", "desk", "library").any { it in low } -> RoomArchetype.STUDY
            listOf("bath", "ensuite", "toilet", "wc", "powder", "shower").any { it in low } -> RoomArchetype.BATHROOM
            listOf("hall", "entry", "foyer", "corridor", "landing", "stairs").any { it in low } -> RoomArchetype.HALLWAY
            listOf("laundry", "utility", "mud").any { it in low } -> RoomArchetype.UTILITY
            else -> RoomArchetype.LIVING
        }
    }

    data class RoomBlock(
        val areaId: String,
        val name: String,
        val floorName: String,
        val floorLevel: Int,
        /** Normalized coordinates in [0f..1f] within that floor's canvas. */
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
        val lightsOn: Int,
        val lightsTotal: Int,
        val tempC: Double?,
        val humidityPct: Double?,
        val watts: Double,
        val occupied: Boolean,
        val wifiMeanRssiDbm: Double?,
        val badgeText: String,
        val heatFraction: Float, // 0f..1f intensity for overlay coloring
        val archetype: RoomArchetype = classifyRoomArchetype(name),
        val doors: List<DoorOpening> = emptyList(),
        val windows: List<WindowOpening> = emptyList(),
    )

    data class FloorLayout(
        val floorName: String,
        val floorLevel: Int,
        val blocks: List<RoomBlock>,
    )

    private fun roomWeight(name: String): Double {
        val low = name.lowercase()
        return when {
            listOf("living", "lounge", "kitchen", "family", "great", "open", "dining", "patio", "alfresco").any { it in low } -> 2.1
            listOf("master", "primary", "bedroom", "garage", "media", "theatre").any { it in low } -> 1.5
            listOf("office", "study", "rumpus", "play").any { it in low } -> 1.25
            listOf("bath", "ensuite", "wc", "toilet", "laundry", "hall", "entry", "foyer", "pantry").any { it in low } -> 0.85
            else -> 1.15
        }
    }

    /**
     * Builds a responsive 2D floorplan layout for all visible floors/areas.
     * [hoursAgo] in 0..24 shifts the state snapshot backward along a diurnal curve / recorded timestamps
     * so users can scrub the last 24 hours across their spatial floorplan.
     */
    fun buildFloorplans(
        summaries: List<AreaSummary>,
        config: AppConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        overlay: FloorplanOverlay = FloorplanOverlay.STANDARD,
        calibration: CalibrationProfile = CalibrationProfile(),
        hoursAgo: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
    ): List<FloorLayout> {
        if (summaries.isEmpty()) return emptyList()

        val powerSnaps = SpatialLensEngine.evaluateAreas(SpatialLens.POWER, config, entities, areas, areaOf, nowMs)
        val thermalSnaps = SpatialLensEngine.evaluateAreas(SpatialLens.THERMAL_MOULD, config, entities, areas, areaOf, nowMs)
        val presenceSnaps = SpatialLensEngine.evaluateAreas(SpatialLens.PRESENCE, config, entities, areas, areaOf, nowMs)
        val rssiByArea: Map<String, Double> = calibration.rooms.mapNotNull { rp ->
            val aid = rp.areaId ?: areas.firstOrNull { it.name.equals(rp.roomName, ignoreCase = true) }?.id ?: return@mapNotNull null
            val strongest = rp.aps.values.maxOfOrNull { it.meanRssi } ?: return@mapNotNull null
            aid to strongest
        }.toMap()

        val grouped = summaries.groupBy { it.area.floor ?: "Main Floor" }
        val sortedFloors = grouped.entries.sortedWith(
            compareBy<Map.Entry<String, List<AreaSummary>>> { entry ->
                val lvl = entry.value.minOfOrNull { it.area.floorLevel } ?: 99
                if (lvl < 0) 10_000 - lvl else lvl
            }.thenBy { it.key.lowercase() },
        )

        val replayPhaseShiftRad = (hoursAgo.coerceIn(0, 24) / 24.0) * 2.0 * Math.PI
        val replayTempOffset = if (hoursAgo == 0) 0.0 else -1.8 * cos(replayPhaseShiftRad)
        val replayActivityScale = if (hoursAgo == 0) 1f else (0.5f + 0.5f * sin(replayPhaseShiftRad + 0.8).toFloat()).coerceIn(0.15f, 1f)

        return sortedFloors.map { (floorName, roomSummaries) ->
            val level = roomSummaries.minOfOrNull { it.area.floorLevel } ?: 99
            val sortedRooms = roomSummaries.sortedWith(
                compareByDescending<AreaSummary> { roomWeight(it.area.name) }.thenBy { it.area.name.lowercase() },
            )
            val placed = treemapPack(sortedRooms, floorName, level) { summary ->
                val aid = summary.area.id
                val ps = powerSnaps[aid]
                val ts = thermalSnaps[aid]
                val prs = presenceSnaps[aid]
                val liveTemp = ts?.temperatureC ?: summary.temp
                val simTemp = liveTemp?.plus(replayTempOffset)
                val baseWatts = ps?.watts ?: 0.0
                val simWatts = if (hoursAgo == 0) baseWatts else baseWatts * replayActivityScale
                val rssi = rssiByArea[aid]
                val liveOcc = prs?.motionActive == true || summary.lightsOn > 0
                val simOcc = if (hoursAgo == 0) liveOcc else (summary.lights > 0 && replayActivityScale > 0.62f && (aid.hashCode() + hoursAgo) % 3 == 0)

                val devCount = areaOf.values.count { it == aid }
                val (badge, heat) = when (overlay) {
                    FloorplanOverlay.STANDARD -> {
                        val parts = buildList {
                            if (summary.lightsOn > 0) add("${summary.lightsOn} on")
                            simTemp?.let { add("${it.roundToInt()}°") }
                        }.joinToString(" · ").ifBlank { "$devCount dev" }
                        val frac = if (summary.lights > 0) (summary.lightsOn.toFloat() / summary.lights.toFloat()).coerceIn(0f, 1f) else 0f
                        parts to frac
                    }
                    FloorplanOverlay.THERMAL -> {
                        val tVal = simTemp
                        val frac = tVal?.let { ((it - 16.0) / 16.0).toFloat().coerceIn(0f, 1f) } ?: 0.15f
                        val txt = tVal?.let { "${String.format(java.util.Locale.US, "%.1f", it)}°" } ?: "—"
                        txt to frac
                    }
                    FloorplanOverlay.POWER -> {
                        val frac = (simWatts / 1500.0).toFloat().coerceIn(0f, 1f)
                        val txt = if (simWatts >= 1000.0) "${String.format(java.util.Locale.US, "%.1f", simWatts / 1000.0)} kW" else "${simWatts.roundToInt()} W"
                        txt to frac
                    }
                    FloorplanOverlay.PRESENCE -> {
                        val txt = if (simOcc) "Active" else prs?.badgeText ?: "Quiet"
                        val frac = if (simOcc) 0.9f else (prs?.intensity ?: 0.08f)
                        txt to frac
                    }
                    FloorplanOverlay.WIFI_RSSI -> {
                        val txt = rssi?.let { "${it.roundToInt()} dBm" } ?: "Uncalibrated"
                        val frac = rssi?.let { ((it + 90.0) / 55.0).toFloat().coerceIn(0.05f, 1f) } ?: 0.05f
                        txt to frac
                    }
                }
                Triple(Pair(simTemp, ts?.humidityPct), simWatts, rssi) to (simOcc to (badge to heat))
            }
            FloorLayout(floorName = floorName, floorLevel = level, blocks = withArchitecturalOpenings(placed))
        }
    }

    private fun withArchitecturalOpenings(blocks: List<RoomBlock>): List<RoomBlock> {
        if (blocks.isEmpty()) return blocks
        val eps = 0.02f
        return blocks.mapIndexed { idx, r ->
            val doors = mutableListOf<DoorOpening>()
            val windows = mutableListOf<WindowOpening>()
            if (r.archetype != RoomArchetype.GARAGE && r.archetype != RoomArchetype.OUTDOORS) {
                if (r.y <= eps) windows += WindowOpening(WallEdge.TOP, 0.5f, 0.42f)
                else if (r.y + r.h >= 1f - eps) windows += WindowOpening(WallEdge.BOTTOM, 0.5f, 0.42f)
                else if (r.x <= eps) windows += WindowOpening(WallEdge.LEFT, 0.5f, 0.42f)
                else if (r.x + r.w >= 1f - eps) windows += WindowOpening(WallEdge.RIGHT, 0.5f, 0.42f)
            }
            // Add interior doorway on shared edge with neighbor (only once per shared edge, on the first room)
            for (j in blocks.indices) {
                if (j == idx) continue
                val n = blocks[j]
                if (r.archetype == RoomArchetype.OUTDOORS || n.archetype == RoomArchetype.OUTDOORS) continue
                // Shared bottom edge of r with top edge of n
                if (abs((r.y + r.h) - n.y) < eps) {
                    val ox0 = maxOf(r.x, n.x)
                    val ox1 = minOf(r.x + r.w, n.x + n.w)
                    if (ox1 - ox0 > 0.14f) {
                        val mid = ((ox0 + ox1) * 0.5f - r.x) / r.w
                        doors += DoorOpening(WallEdge.BOTTOM, mid.coerceIn(0.2f, 0.8f), swingInward = true)
                    }
                }
                // Shared right edge of r with left edge of n
                if (abs((r.x + r.w) - n.x) < eps) {
                    val oy0 = maxOf(r.y, n.y)
                    val oy1 = minOf(r.y + r.h, n.y + n.h)
                    if (oy1 - oy0 > 0.14f) {
                        val mid = ((oy0 + oy1) * 0.5f - r.y) / r.h
                        doors += DoorOpening(WallEdge.RIGHT, mid.coerceIn(0.2f, 0.8f), swingInward = true)
                    }
                }
            }
            r.copy(doors = doors.take(2), windows = windows.take(1))
        }
    }

    private fun treemapPack(
        rooms: List<AreaSummary>,
        floorName: String,
        floorLevel: Int,
        metrics: (AreaSummary) -> Pair<Triple<Pair<Double?, Double?>, Double, Double?>, Pair<Boolean, Pair<String, Float>>>,
    ): List<RoomBlock> {
        if (rooms.isEmpty()) return emptyList()
        val rowCount = when {
            rooms.size <= 2 -> 1
            rooms.size <= 6 -> 2
            else -> 3
        }
        val chunks = rooms.chunked(max(1, (rooms.size + rowCount - 1) / rowCount))
        val totalRowsWeight = chunks.sumOf { row -> row.sumOf { roomWeight(it.area.name) } }.coerceAtLeast(0.1)
        val out = mutableListOf<RoomBlock>()
        var curY = 0f
        chunks.forEachIndexed { rowIdx, row ->
            val rowWeight = row.sumOf { roomWeight(it.area.name) }.coerceAtLeast(0.1)
            val rowH = if (rowIdx == chunks.lastIndex) (1f - curY).coerceAtLeast(0.15f) else (rowWeight / totalRowsWeight).toFloat().coerceIn(0.22f, 0.72f)
            var curX = 0f
            row.forEachIndexed { colIdx, summary ->
                val wRatio = (roomWeight(summary.area.name) / rowWeight).toFloat()
                val rw = if (colIdx == row.lastIndex) (1f - curX).coerceAtLeast(0.1f) else wRatio.coerceIn(0.14f, 0.86f)
                val (triple, statePair) = metrics(summary)
                val (tempHum, simWatts, rssi) = triple
                val (simTemp, simHum) = tempHum
                val (simOcc, badgeHeat) = statePair
                out += RoomBlock(
                    areaId = summary.area.id,
                    name = summary.area.name,
                    floorName = floorName,
                    floorLevel = floorLevel,
                    x = curX,
                    y = curY,
                    w = rw,
                    h = rowH,
                    lightsOn = summary.lightsOn,
                    lightsTotal = summary.lights,
                    tempC = simTemp,
                    humidityPct = simHum,
                    watts = simWatts,
                    occupied = simOcc,
                    wifiMeanRssiDbm = rssi,
                    badgeText = badgeHeat.first,
                    heatFraction = badgeHeat.second,
                )
                curX += rw
            }
            curY += rowH
        }
        return out
    }
}

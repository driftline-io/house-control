package com.houseconsole.app.core

import android.content.SharedPreferences
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 4.2 Wattage Stethoscope:
 * Zero-plug appliance discovery using whole-home residual power (`load − known EV/battery`)
 * fused with recent room motion sensors, plus compressor short-cycle anomaly detection.
 */
object WattageStethoscopeEngine {
    const val WINDOW_MS = 15L * 60_000L
    const val STEP_THRESHOLD_KW = 0.40
    private const val PREFS_KEY_LABELS = "stethoscope_labels_v1"

    data class Sample(
        val epochMs: Long,
        val residualKw: Double,
        val activeRoomId: String? = null,
        val activeRoomName: String? = null,
    )

    data class DetectedSignature(
        val id: String,
        val startMs: Long,
        val endMs: Long?,
        val deltaKw: Double,
        val roomId: String?,
        val roomName: String?,
        val displayLabel: String,
        val userNamed: Boolean,
        val confidenceNote: String,
    )

    data class ShortCycleAlert(
        val title: String,
        val detail: String,
        val cyclesPerHour: Double,
        val baselinePerHour: Double,
    )

    fun residualLoadKw(energy: EnergyNow): Double? {
        val load = energy.loadKw ?: return null
        val evAtHomeKw = energy.vehicles
            .filter { it.atHome && it.charging.equals("charging", true) }
            .mapNotNull { it.kw }
            .sum()
            .coerceAtLeast(0.0)
        // Subtract EV charging when included inside loadKw so appliance spikes stand out cleanly.
        return (load - evAtHomeKw).coerceAtLeast(0.0)
    }

    fun signatureKey(deltaKw: Double, roomId: String?): String {
        val bucketW = ((deltaKw * 1000.0) / 200.0).roundToInt() * 200
        return "${roomId.orEmpty().ifBlank { "home" }}_${bucketW}w"
    }

    fun heuristicLabel(deltaKw: Double, durationMin: Double, roomName: String?): String {
        val room = roomName.orEmpty().lowercase()
        val watts = deltaKw * 1000.0
        return when {
            watts in 1750.0..2600.0 && durationMin <= 7.0 && ("kitchen" in room || "pantry" in room || room.isBlank()) -> "Kettle?"
            watts in 1200.0..2400.0 && durationMin in 8.0..90.0 && ("laundry" in room || "utility" in room) -> "Dryer / Washer?"
            watts in 1100.0..2200.0 && durationMin in 8.0..75.0 && "kitchen" in room -> "Dishwasher / Oven?"
            watts in 900.0..1800.0 && durationMin <= 5.0 && "bath" in room -> "Hair dryer / Heater?"
            watts >= 2500.0 -> "High-load appliance?"
            else -> "Unplugged load (~${(watts / 100.0).roundToInt() * 100} W)"
        }
    }

    fun detectSignatures(
        samples: List<Sample>,
        savedLabels: Map<String, String> = emptyMap(),
    ): List<DetectedSignature> {
        if (samples.size < 2) return emptyList()
        val ordered = samples.sortedBy { it.epochMs }
        val events = mutableListOf<DetectedSignature>()

        var openStart: Sample? = null
        var openDelta = 0.0
        for (i in 1 until ordered.size) {
            val prev = ordered[i - 1]
            val cur = ordered[i]
            val diff = cur.residualKw - prev.residualKw
            if (openStart == null && diff >= STEP_THRESHOLD_KW) {
                openStart = cur
                openDelta = diff
            } else if (openStart != null && diff <= -STEP_THRESHOLD_KW * 0.7) {
                val durMin = ((cur.epochMs - openStart.epochMs) / 60_000.0).coerceAtLeast(0.5)
                val key = signatureKey(openDelta, openStart.activeRoomId)
                val custom = savedLabels[key]
                events += DetectedSignature(
                    id = key,
                    startMs = openStart.epochMs,
                    endMs = cur.epochMs,
                    deltaKw = openDelta,
                    roomId = openStart.activeRoomId,
                    roomName = openStart.activeRoomName,
                    displayLabel = custom ?: heuristicLabel(openDelta, durMin, openStart.activeRoomName),
                    userNamed = custom != null,
                    confidenceNote = "${String.format(java.util.Locale.US, "%.1f", openDelta)} kW · ${durMin.roundToInt()}m${openStart.activeRoomName?.let { " · $it" }.orEmpty()}",
                )
                openStart = null
                openDelta = 0.0
            }
        }
        // Keep a still-running load visible.
        if (openStart != null) {
            val last = ordered.last()
            val durMin = ((last.epochMs - openStart.epochMs) / 60_000.0).coerceAtLeast(0.5)
            val key = signatureKey(openDelta, openStart.activeRoomId)
            val custom = savedLabels[key]
            events += DetectedSignature(
                id = key,
                startMs = openStart.epochMs,
                endMs = null,
                deltaKw = openDelta,
                roomId = openStart.activeRoomId,
                roomName = openStart.activeRoomName,
                displayLabel = custom ?: heuristicLabel(openDelta, durMin, openStart.activeRoomName),
                userNamed = custom != null,
                confidenceNote = "${String.format(java.util.Locale.US, "%.1f", openDelta)} kW · running${openStart.activeRoomName?.let { " · $it" }.orEmpty()}",
            )
        }
        return events.sortedByDescending { it.startMs }.take(6)
    }

    /** Flags compressor short-cycling when observed periodic 100–450W edges exceed baseline by >=25%. */
    fun detectShortCycling(
        samples: List<Sample>,
        baselineCyclesPerHour: Double = 3.0,
    ): ShortCycleAlert? {
        if (samples.size < 6 || baselineCyclesPerHour <= 0.5) return null
        val ordered = samples.sortedBy { it.epochMs }
        val spanHours = ((ordered.last().epochMs - ordered.first().epochMs) / 3_600_000.0)
        if (spanHours < 0.25) return null
        var rising = 0
        for (i in 1 until ordered.size) {
            val diff = ordered[i].residualKw - ordered[i - 1].residualKw
            if (diff in 0.10..0.45) rising += 1
        }
        val rate = rising / spanHours
        if (rate < baselineCyclesPerHour * 1.25 || rising < 4) return null
        val pctOver = (((rate / baselineCyclesPerHour) - 1.0) * 100.0).roundToInt()
        return ShortCycleAlert(
            title = "Possible compressor short-cycling (+$pctOver%)",
            detail = "Detected ${String.format(java.util.Locale.US, "%.1f", rate)} cycles/hr vs ${String.format(java.util.Locale.US, "%.1f", baselineCyclesPerHour)} baseline — check fridge coils or HVAC filter.",
            cyclesPerHour = rate,
            baselinePerHour = baselineCyclesPerHour,
        )
    }

    fun loadLabels(prefs: SharedPreferences): Map<String, String> {
        val raw = prefs.getString(PREFS_KEY_LABELS, null).orEmpty()
        if (raw.isBlank()) return emptyMap()
        return raw.lineSequence()
            .mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx <= 0) null else line.substring(0, idx) to line.substring(idx + 1)
            }
            .toMap()
    }

    fun saveLabel(prefs: SharedPreferences, key: String, label: String): Map<String, String> {
        val clean = label.replace('\n', ' ').replace('=', ' ').trim().take(40)
        if (clean.isBlank()) return loadLabels(prefs)
        val next = loadLabels(prefs).toMutableMap()
        next[key] = clean
        prefs.edit().putString(PREFS_KEY_LABELS, next.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply()
        return next
    }
}

/**
 * 4.3 HelioTwin:
 * Uses live dual-string rooftop PV (`pv1Kw`, `pv2Kw`) as a free cloud-shadow pyranometer
 * paired with analytical window sun-shaft projection across the 2D floorplan.
 */
object HelioTwinEngine {
    data class SolarVector(
        val elevationDeg: Double,
        val azimuthDeg: Double, // 0 = N, 90 = E, 180 = S, 270 = W
    )

    data class SunShaft(
        val areaId: String,
        val roomName: String,
        val edge: FloorplanLayoutEngine.WallEdge,
        /** Normalized 4-vertex polygon quad in floorplan canvas space `[0..1]`. */
        val quad: List<Pair<Float, Float>>,
        val intensity: Float,
        val isGlareGuarded: Boolean,
        val recommendedShadePct: Int,
    )

    data class SkyTelemetry(
        val transmittance: Double, // 0.12 (heavy cloud) .. 1.0 (clear sky)
        val isCloudyDip: Boolean,
        val cloudCompensationBoostPct: Int,
        val eastWestBias: Double?, // -1.0 (string 1 dominant) .. +1.0 (string 2 dominant)
        val elevationDeg: Double,
        val azimuthDeg: Double,
    )

    /** Fast simplified solar position (accurate to ~2° for UI rays & clear-sky normalization). */
    fun solarVector(dayOfYear: Int, hourFloat: Double, latDeg: Double = -33.87): SolarVector {
        val decl = 23.44 * sin(2.0 * PI * (dayOfYear - 81) / 365.0)
        val declRad = Math.toRadians(decl)
        val latRad = Math.toRadians(latDeg.coerceIn(-66.0, 66.0))
        val haRad = Math.toRadians((hourFloat - 12.0) * 15.0)

        val sinElev = (sin(latRad) * sin(declRad) + cos(latRad) * cos(declRad) * cos(haRad)).coerceIn(-1.0, 1.0)
        val elevDeg = Math.toDegrees(kotlin.math.asin(sinElev))
        val cosElev = cos(Math.toRadians(elevDeg)).coerceAtLeast(1e-4)
        val cosAz = ((sin(declRad) - sin(latRad) * sinElev) / (cos(latRad) * cosElev)).coerceIn(-1.0, 1.0)
        var azDeg = Math.toDegrees(kotlin.math.acos(cosAz))
        if (sin(haRad) > 0.0) azDeg = 360.0 - azDeg
        return SolarVector(elevationDeg = elevDeg, azimuthDeg = azDeg)
    }

    /** Estimates live sky transmittance from rooftop PV output vs clear-sky geometry. */
    fun skyTelemetry(
        solarKw: Double?,
        pv1Kw: Double?,
        pv2Kw: Double?,
        calibratedPeakKw: Double,
        dayOfYear: Int,
        hourFloat: Double,
        latDeg: Double = -33.87,
    ): SkyTelemetry {
        val vec = solarVector(dayOfYear, hourFloat, latDeg)
        val sinElev = sin(Math.toRadians(vec.elevationDeg.coerceAtLeast(0.0)))
        val clearSkyKw = if (sinElev <= 0.03) 0.0 else calibratedPeakKw.coerceAtLeast(1.0) * sinElev
        val tau = if (solarKw != null && clearSkyKw > 0.15) {
            (solarKw / clearSkyKw).coerceIn(0.12, 1.0)
        } else if (vec.elevationDeg > 0.0) {
            0.75
        } else {
            0.0
        }
        val cloudy = vec.elevationDeg > 8.0 && tau < 0.55
        val boost = if (cloudy) (((0.60 - tau) / 0.48) * 28.0).roundToInt().coerceIn(0, 28) else 0
        val ewBias = if (pv1Kw != null && pv2Kw != null && (pv1Kw + pv2Kw) > 0.25) {
            ((pv2Kw - pv1Kw) / (pv1Kw + pv2Kw)).coerceIn(-1.0, 1.0)
        } else null
        return SkyTelemetry(
            transmittance = tau,
            isCloudyDip = cloudy,
            cloudCompensationBoostPct = boost,
            eastWestBias = ewBias,
            elevationDeg = vec.elevationDeg,
            azimuthDeg = vec.azimuthDeg,
        )
    }

    /** Casts normalized parallelogram sun-shafts inward from every sun-struck `WindowOpening`. */
    fun computeWindowSunShafts(
        blocks: List<FloorplanLayoutEngine.RoomBlock>,
        sky: SkyTelemetry,
        glareGuardedRoomIds: Set<String> = emptySet(),
    ): List<SunShaft> {
        if (sky.elevationDeg <= 2.0 || sky.transmittance <= 0.05) return emptyList()
        val azRad = Math.toRadians(sky.azimuthDeg)
        // Incoming ray vector into floorplan space (TOP=North, RIGHT=East).
        val rayX = (-sin(azRad)).toFloat()
        val rayY = (cos(azRad)).toFloat()
        // Lower sun = longer indoor shaft depth.
        val depthScale = ((1.0 - (sky.elevationDeg / 85.0)).coerceIn(0.18, 0.92)).toFloat()

        val out = mutableListOf<SunShaft>()
        for (b in blocks) {
            for (win in b.windows) {
                // Outward wall normal in screen coords (North=0,-1; South=0,+1; East=+1,0; West=-1,0).
                val (nx, ny) = when (win.edge) {
                    FloorplanLayoutEngine.WallEdge.TOP -> 0f to -1f
                    FloorplanLayoutEngine.WallEdge.BOTTOM -> 0f to 1f
                    FloorplanLayoutEngine.WallEdge.LEFT -> -1f to 0f
                    FloorplanLayoutEngine.WallEdge.RIGHT -> 1f to 0f
                }
                // Dot product of sun direction toward wall (`-ray`) with outward normal (`n`).
                val dot = (-rayX * nx) + (-rayY * ny)
                if (dot <= 0.12f) continue

                val halfSpan = (win.span * 0.5f).coerceIn(0.08f, 0.36f)
                val (p1, p2) = when (win.edge) {
                    FloorplanLayoutEngine.WallEdge.TOP -> Pair(
                        (b.x + b.w * (win.pos - halfSpan).coerceIn(0.05f, 0.95f)) to b.y,
                        (b.x + b.w * (win.pos + halfSpan).coerceIn(0.05f, 0.95f)) to b.y,
                    )
                    FloorplanLayoutEngine.WallEdge.BOTTOM -> Pair(
                        (b.x + b.w * (win.pos - halfSpan).coerceIn(0.05f, 0.95f)) to (b.y + b.h),
                        (b.x + b.w * (win.pos + halfSpan).coerceIn(0.05f, 0.95f)) to (b.y + b.h),
                    )
                    FloorplanLayoutEngine.WallEdge.LEFT -> Pair(
                        b.x to (b.y + b.h * (win.pos - halfSpan).coerceIn(0.05f, 0.95f)),
                        b.x to (b.y + b.h * (win.pos + halfSpan).coerceIn(0.05f, 0.95f)),
                    )
                    FloorplanLayoutEngine.WallEdge.RIGHT -> Pair(
                        (b.x + b.w) to (b.y + b.h * (win.pos - halfSpan).coerceIn(0.05f, 0.95f)),
                        (b.x + b.w) to (b.y + b.h * (win.pos + halfSpan).coerceIn(0.05f, 0.95f)),
                    )
                }

                val roomScale = min(b.w, b.h) * 0.78f * depthScale * dot
                val dx = rayX * roomScale
                val dy = rayY * roomScale
                fun clampPt(x: Float, y: Float) = x.coerceIn(b.x + 0.005f, b.x + b.w - 0.005f) to y.coerceIn(b.y + 0.005f, b.y + b.h - 0.005f)
                val p3 = clampPt(p2.first + dx, p2.second + dy)
                val p4 = clampPt(p1.first + dx, p1.second + dy)

                val guarded = b.areaId in glareGuardedRoomIds
                val intensity = (dot * sky.transmittance.toFloat()).coerceIn(0.05f, 1.0f)
                val shadePct = if (guarded) {
                    (20 + (intensity * 65f).roundToInt()).coerceIn(20, 85)
                } else {
                    0
                }
                out += SunShaft(
                    areaId = b.areaId,
                    roomName = b.name,
                    edge = win.edge,
                    quad = listOf(p1, p2, p3, p4),
                    intensity = intensity,
                    isGlareGuarded = guarded,
                    recommendedShadePct = shadePct,
                )
            }
        }
        return out
    }
}

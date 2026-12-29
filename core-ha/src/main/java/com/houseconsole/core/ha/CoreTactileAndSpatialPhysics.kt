package com.houseconsole.core.ha

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure cross-platform physics, optics, approach-tier, and spatial wave planners
 * for Wave 2 (Tactile Atelier, Approach & Bloom, Living Ripple Canvas).
 */
object CoreTactileAndSpatialPhysics {

    /** Weighted rotary thermostat dial math with bottom dead-gap clamping and detent detection. */
    object RotaryDialPhysics {
        fun angleDegToValue(
            dx: Float,
            dy: Float,
            min: Double,
            max: Double,
            step: Double,
            startAngleDeg: Double = 135.0,
            sweepDeg: Double = 270.0,
            deadzoneRadiusPx: Float = 18f,
        ): Double? {
            if (!dx.isFinite() || !dy.isFinite()) return null
            if (hypot(dx, dy) < deadzoneRadiusPx) return null
            val lo = minOf(min, max)
            val hi = maxOf(min, max)
            val span = hi - lo
            if (!span.isFinite() || span <= 1e-6) return lo
            val safeStep = if (step.isFinite() && step > 0.0) step else 0.5
            val rawDeg = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0
            val rel = (rawDeg - startAngleDeg + 360.0) % 360.0
            val frac = if (rel <= sweepDeg) {
                (rel / sweepDeg).coerceIn(0.0, 1.0)
            } else {
                val gapHalf = (360.0 - sweepDeg) / 2.0
                if (rel < sweepDeg + gapHalf) 1.0 else 0.0
            }
            val rawVal = lo + frac * span
            val quantized = lo + round((rawVal - lo) / safeStep) * safeStep
            return quantized.coerceIn(lo, hi)
        }

        fun crossedDetent(prevVal: Double, nextVal: Double, step: Double): Boolean {
            if (!prevVal.isFinite() || !nextVal.isFinite() || !step.isFinite() || step <= 0.0) return false
            return round(prevVal / step) != round(nextVal / step)
        }
    }

    /** Subtle sun-azimuth + room-Kelvin surface rim highlight spec (whisper-subtle, static in STILL). */
    object AmbientOpticsEngine {
        data class SurfaceRimSpec(
            val tintRgbHex: Long = 0xFFFFFFFFL,
            val alpha: Float = 0f,
            val lightAngleDeg: Float = 315f,
        )

        private fun blendRgb(a: Long, b: Long, t: Float): Long {
            val f = t.coerceIn(0f, 1f)
            val ar = ((a shr 16) and 0xFF).toInt()
            val ag = ((a shr 8) and 0xFF).toInt()
            val ab = (a and 0xFF).toInt()
            val br = ((b shr 16) and 0xFF).toInt()
            val bg = ((b shr 8) and 0xFF).toInt()
            val bb = (b and 0xFF).toInt()
            val r = (ar + (br - ar) * f).roundToInt().coerceIn(0, 255)
            val g = (ag + (bg - ag) * f).roundToInt().coerceIn(0, 255)
            val bl = (ab + (bb - ab) * f).roundToInt().coerceIn(0, 255)
            return 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or bl.toLong()
        }

        fun computeSurfaceRimTint(
            sunElevationDeg: Double,
            sunAzimuthDeg: Double,
            avgRoomKelvin: Int?,
            isDark: Boolean,
            enabled: Boolean,
            isStill: Boolean,
        ): SurfaceRimSpec {
            if (!enabled) return SurfaceRimSpec(alpha = 0f)
            val safeElev = if (sunElevationDeg.isFinite()) sunElevationDeg else 18.0
            val safeAz = if (sunAzimuthDeg.isFinite()) ((sunAzimuthDeg % 360.0) + 360.0) % 360.0 else 315.0
            val sunTint = when {
                safeElev < -2.0 -> 0xFF6B84C4L
                safeElev <= 14.0 -> 0xFFF5B971L
                else -> 0xFFDAE8FFL
            }
            val finalTint = if (avgRoomKelvin != null) {
                val roomTint = when {
                    avgRoomKelvin <= 3000 -> 0xFFF2BE7EL
                    avgRoomKelvin >= 4500 -> 0xFFE4EEFFL
                    else -> 0xFFF5DFC0L
                }
                blendRgb(sunTint, roomTint, 0.45f)
            } else {
                0xFF000000L or (sunTint and 0x00FFFFFFL)
            }
            val alpha = when {
                isDark && isStill -> 0.08f
                isDark -> 0.11f
                isStill -> 0.07f
                else -> 0.09f
            }
            return SurfaceRimSpec(
                tintRgbHex = finalTint,
                alpha = alpha,
                lightAngleDeg = safeAz.toFloat(),
            )
        }
    }

    /** 3-distance wall-panel choreography: Far Gallery -> Near 3-Control Bloom -> Full Console. */
    object ApproachBloomEngine {
        enum class ApproachTier { FAR_GALLERY, NEAR_BLOOM, FULL_CONSOLE }

        data class BloomQuickAction(
            val id: String,
            val icon: String,
            val label: String,
            val detail: String = "",
        )

        fun evaluateTier(
            hasMotion: Boolean,
            hasFace: Boolean,
            faceConfidence: Float,
            bleNearestRssiDbm: Int?,
            lastApproachAgoMs: Long,
            ambientActive: Boolean,
            holdDurationMs: Long = 18_000L,
        ): ApproachTier {
            if (!ambientActive) return ApproachTier.FULL_CONSOLE
            val withinHold = lastApproachAgoMs in 0L..holdDurationMs
            val strongFace = hasFace && faceConfidence >= 0.45f
            val nearBle = bleNearestRssiDbm != null && bleNearestRssiDbm >= -68
            return if (withinHold && (strongFace || nearBle || hasMotion)) {
                ApproachTier.NEAR_BLOOM
            } else {
                ApproachTier.FAR_GALLERY
            }
        }

        fun selectPersonalControls(
            personName: String?,
            areaName: String?,
            lightsOnInRoom: Int,
            tempC: Double?,
            playingMediaTitle: String?,
            frontDoorLocked: Boolean?,
        ): List<BloomQuickAction> {
            val out = mutableListOf<BloomQuickAction>()
            val roomLabel = areaName?.trim()?.takeIf { it.isNotEmpty() } ?: "Room"
            out += BloomQuickAction(
                id = "lights",
                icon = if (lightsOnInRoom > 0) "lightbulb-on" else "lightbulb-outline",
                label = if (lightsOnInRoom > 0) "$roomLabel Off" else "$roomLabel On",
                detail = if (lightsOnInRoom > 0) "$lightsOnInRoom on" else "All off",
            )
            when {
                !playingMediaTitle.isNullOrBlank() -> {
                    out += BloomQuickAction(
                        id = "media",
                        icon = "pause",
                        label = "Pause Media",
                        detail = playingMediaTitle.trim().take(20),
                    )
                }
                tempC != null && tempC.isFinite() -> {
                    out += BloomQuickAction(
                        id = "climate",
                        icon = "thermometer",
                        label = "${tempC.roundToInt()}°C",
                        detail = roomLabel,
                    )
                }
                frontDoorLocked != null -> {
                    out += BloomQuickAction(
                        id = "lock",
                        icon = if (frontDoorLocked) "lock" else "lock-open-variant",
                        label = if (frontDoorLocked) "Locked" else "Unlocked",
                        detail = "Front door",
                    )
                }
            }
            out += BloomQuickAction(
                id = "open_console",
                icon = "view-dashboard-outline",
                label = "Full Console",
                detail = personName?.trim()?.takeIf { it.isNotEmpty() } ?: "",
            )
            return out.take(3)
        }
    }

    /** Physical Domino Light Wave scheduler (`delay = dist_m * 140ms`, instant `0ms` in STILL). */
    object DominoLightWavePlanner {
        data class RoomNode(
            val areaId: String,
            val centerX: Float,
            val centerY: Float,
            val lightEntityIds: List<String>,
        )

        data class WaveStep(
            val areaId: String,
            val entityIds: List<String>,
            val delayMs: Long,
            val distanceMeters: Float,
        )

        fun planDominoWave(
            originX: Float,
            originY: Float,
            rooms: List<RoomNode>,
            floorSpanMeters: Float = 14f,
            msPerMeter: Long = 140L,
            maxDelayMs: Long = 1_600L,
            isStill: Boolean = false,
        ): List<WaveStep> {
            val span = floorSpanMeters.coerceIn(4f, 40f)
            return rooms
                .filter { it.lightEntityIds.isNotEmpty() }
                .map { room ->
                    val distM = hypot(room.centerX - originX, room.centerY - originY) * span
                    val delay = if (isStill) 0L else (distM * msPerMeter).roundToLong().coerceIn(0L, maxDelayMs)
                    WaveStep(
                        areaId = room.areaId,
                        entityIds = room.lightEntityIds,
                        delayMs = delay,
                        distanceMeters = distM,
                    )
                }
                .sortedWith(compareBy<WaveStep> { it.delayMs }.thenBy { it.areaId })
        }
    }

    /** Direct vertical pull physics for slatted blinds (`down` closes to 0%, `up` opens to 100%). */
    object DirectBlindPullPhysics {
        fun verticalDragToPositionPct(
            startPct: Int,
            deltaYPx: Float,
            trackHeightPx: Float,
        ): Int {
            val safeTrack = if (trackHeightPx.isFinite() && trackHeightPx > 1f) trackHeightPx else 120f
            val deltaPct = (-deltaYPx / safeTrack) * 100f
            return (startPct.coerceIn(0, 100) + deltaPct).roundToInt().coerceIn(0, 100)
        }
    }

    /** Magnetic deadbolt throw physics: swipe right to unlock (when locked), swipe left to lock (when unlocked). */
    object DeadboltThrowPhysics {
        fun throwProgress(
            dragPx: Float,
            trackWidthPx: Float,
            currentlyLocked: Boolean,
        ): Float {
            if (!dragPx.isFinite() || !trackWidthPx.isFinite() || trackWidthPx <= 1f) return 0f
            val directional = if (currentlyLocked) dragPx else -dragPx
            return (directional / trackWidthPx).coerceIn(0f, 1f)
        }

        fun didCompleteThrow(progress: Float, threshold: Float = 0.82f): Boolean =
            progress.isFinite() && progress >= threshold
    }
}

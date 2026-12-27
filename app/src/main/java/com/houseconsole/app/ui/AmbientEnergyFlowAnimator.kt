package com.houseconsole.app.ui

import androidx.compose.ui.geometry.Offset
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Directed power conduits rendered on the Energy ambient screensaver. */
enum class EnergyConduitId {
    SOLAR_HOME,
    SOLAR_BATTERY,
    SOLAR_GRID,
    BATTERY_HOME,
    BATTERY_GRID,
    GRID_HOME,
    GRID_BATTERY,
    HOME_EV,
}

/**
 * Visual flow kinematics derived from live conduit power (kW).
 * Both photon travel speed and concurrent dot density scale monotonically across
 * real-world household flows (~0.06 kW trickle up to 10+ kW solar/EV surges).
 */
data class ConduitFlowKinematics(
    /** Normalized visual intensity in `[0.12f .. 1f]` (stroke thickness, glow, photon size). */
    val intensity: Float,
    /** Travel speed along the normalized conduit `[0..1]` in curve-lengths per second (`0.13f .. 1.00f`). */
    val speed: Float,
    /** Continuous target concurrent dots visible on a full conduit (`1.0f .. 8.0f`). */
    val effectiveDots: Float,
    /** Rounded concurrent dot target (`1 .. 8`). */
    val dotCount: Int,
    /** Normalized gap along `[0..1]` between consecutive dot launches at the source. */
    val emitSpacing: Float,
)

/**
 * One contiguous glowing section `[tailT .. headT]` along a directed conduit (`0f` = source,
 * `1f` = destination). While [active] is true, [tailT] stays anchored at `0f` and [headT] grows
 * outward from `0f` to `1f`. Once power stops ([active] becomes false), [headT] finishes reaching
 * `1f` while [tailT] chases behind the last in-flight photon until resolving cleanly at `1f`.
 */
data class ConduitSegment(
    var tailT: Float,
    var headT: Float,
    var active: Boolean,
    var intensity: Float,
    var speed: Float,
    var emitSpacing: Float = 1f / 3f,
)

/** One in-flight luminous energy photon gliding along a directed conduit from `t = 0f` to `t = 1f`. */
data class ConduitParticle(
    var t: Float,
    var speed: Float,
    var intensity: Float,
)

/** Exact cubic Bezier control points for a subdivided sub-curve `[t0 .. t1]`. */
data class SubCubicBezier(
    val p0: Offset,
    val c1: Offset,
    val c2: Offset,
    val p3: Offset,
)

private fun lerpOffset(a: Offset, b: Offset, t: Float): Offset =
    Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

/**
 * Exact de Casteljau subdivision of cubic Bezier `(p0, c1, c2, p3)` onto sub-interval `[t0 .. t1]`.
 * Preserves exact curve geometry and tangents with zero polygon approximation.
 */
fun sliceCubicBezier(
    p0: Offset,
    c1: Offset,
    c2: Offset,
    p3: Offset,
    t0: Float,
    t1: Float,
): SubCubicBezier {
    val a = t0.coerceIn(0f, 1f)
    val b = t1.coerceIn(a, 1f)
    if (b <= a + 1e-5f) {
        val pt = evalCubicBezier(p0, c1, c2, p3, a)
        return SubCubicBezier(pt, pt, pt, pt)
    }

    // Step 1: Left split onto [0 .. b]
    val p01 = lerpOffset(p0, c1, b)
    val p12 = lerpOffset(c1, c2, b)
    val p23 = lerpOffset(c2, p3, b)
    val p012 = lerpOffset(p01, p12, b)
    val p123 = lerpOffset(p12, p23, b)
    val endPt = lerpOffset(p012, p123, b)

    if (a <= 1e-5f) {
        return SubCubicBezier(p0, p01, p012, endPt)
    }

    // Step 2: Right split of [0 .. b] at u = a / b onto [a .. b]
    val u = (a / b).coerceIn(0f, 1f)
    val q01 = lerpOffset(p0, p01, u)
    val q12 = lerpOffset(p01, p012, u)
    val q23 = lerpOffset(p012, endPt, u)
    val q012 = lerpOffset(q01, q12, u)
    val q123 = lerpOffset(q12, q23, u)
    val startPt = lerpOffset(q012, q123, u)
    return SubCubicBezier(startPt, q123, q23, endPt)
}

internal fun evalCubicBezier(p0: Offset, c1: Offset, c2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t
    return Offset(
        x = uuu * p0.x + 3f * uu * t * c1.x + 3f * u * tt * c2.x + ttt * p3.x,
        y = uuu * p0.y + 3f * uu * t * c1.y + 3f * u * tt * c2.y + ttt * p3.y,
    )
}

/**
 * Stateful frame-driven animator for all 8 directed Energy ambient conduits.
 *
 * - When a conduit starts flowing (`kw > 0.05`), a glowing line segment and leading photon grow
 *   smoothly outward from the source (`t = 0`) toward the destination (`t = 1`), emitting subsequent
 *   photons only at the source.
 * - When flow stops (`kw <= 0.05`), no new photons spawn; all in-flight photons continue forward to
 *   the destination while the glowing line's tail detaches from the source and resolves cleanly into
 *   the destination right behind the final photon.
 */
class EnergyConduitAnimator(
    private val activeThresholdKw: Double = 0.05,
) {
    companion object {
        /**
         * Maps live power on a conduit (kW) to visually distinct travel speed and dot density.
         *
         * Sublinear curves keep low/medium/high household flows (0.1 kW trickle, 1–3 kW normal load,
         * 5–10+ kW solar/EV surges) clearly distinguishable from across the room, while making
         * overall photon throughput (`speed * effectiveDots`) scale closely with actual kW.
         */
        fun flowKinematics(kw: Double): ConduitFlowKinematics {
            val safeKw = kw.coerceAtLeast(0.0)
            val norm = (safeKw / 10.0).coerceIn(0.0, 1.0).pow(0.58).toFloat()
            val intensity = 0.12f + 0.88f * norm
            val speed = 0.13f + 0.87f * norm
            val densityNorm = ((safeKw - 0.15) / 9.85).coerceIn(0.0, 1.0).pow(0.68).toFloat()
            val effectiveDots = 1.0f + 7.0f * densityNorm
            val dotCount = effectiveDots.roundToInt().coerceIn(1, 8)
            val emitSpacing = 1f / effectiveDots
            return ConduitFlowKinematics(
                intensity = intensity,
                speed = speed,
                effectiveDots = effectiveDots,
                dotCount = dotCount,
                emitSpacing = emitSpacing,
            )
        }
    }

    class ConduitChannel {
        val segments: MutableList<ConduitSegment> = ArrayList(2)
        val particles: MutableList<ConduitParticle> = ArrayList(10)

        val hasVisibleState: Boolean
            get() = segments.isNotEmpty() || particles.isNotEmpty()

        /** Smooth 0..1 glow strength for the source terminal contact pin at `t = 0`. */
        fun sourcePinAlpha(): Float {
            if (segments.isEmpty()) return 0f
            val minTail = segments.minOf { it.tailT }
            return ((0.10f - minTail) / 0.10f).coerceIn(0f, 1f)
        }

        /** Smooth 0..1 glow strength for the destination terminal contact pin at `t = 1`. */
        fun destPinAlpha(): Float {
            var best = 0f
            for (seg in segments) {
                val arrival = ((seg.headT - 0.90f) / 0.10f).coerceIn(0f, 1f)
                val drain = ((1f - seg.tailT) / 0.10f).coerceIn(0f, 1f)
                val a = min(arrival, drain)
                if (a > best) best = a
            }
            return best
        }
    }

    private val channels = EnergyConduitId.entries.associateWith { ConduitChannel() }

    fun channel(id: EnergyConduitId): ConduitChannel = channels.getValue(id)

    fun hasVisibleState(id: EnergyConduitId): Boolean = channel(id).hasVisibleState

    /** Immediately populates steady-state static conduits with no motion/particles (for Reduced/Still mode). */
    fun snapToSteady(flows: AmbientEnergyFlows) {
        val pairs = listOf(
            EnergyConduitId.SOLAR_HOME to flows.solarToHome,
            EnergyConduitId.SOLAR_BATTERY to flows.solarToBattery,
            EnergyConduitId.SOLAR_GRID to flows.solarToGrid,
            EnergyConduitId.BATTERY_HOME to flows.batteryToHome,
            EnergyConduitId.BATTERY_GRID to flows.batteryToGrid,
            EnergyConduitId.GRID_HOME to flows.gridToHome,
            EnergyConduitId.GRID_BATTERY to flows.gridToBattery,
            EnergyConduitId.HOME_EV to flows.homeToEv,
        )
        for ((id, kw) in pairs) {
            val ch = channel(id)
            ch.particles.clear()
            ch.segments.clear()
            if (kw > activeThresholdKw) {
                val kin = flowKinematics(kw)
                ch.segments.add(ConduitSegment(0f, 1f, active = true, intensity = kin.intensity, speed = kin.speed, emitSpacing = kin.emitSpacing))
            }
        }
    }

    fun step(dtSec: Float, flows: AmbientEnergyFlows) {
        val dt = dtSec.coerceIn(0f, 0.05f)
        if (dt <= 0f) return
        stepChannel(EnergyConduitId.SOLAR_HOME, flows.solarToHome, dt)
        stepChannel(EnergyConduitId.SOLAR_BATTERY, flows.solarToBattery, dt)
        stepChannel(EnergyConduitId.SOLAR_GRID, flows.solarToGrid, dt)
        stepChannel(EnergyConduitId.BATTERY_HOME, flows.batteryToHome, dt)
        stepChannel(EnergyConduitId.BATTERY_GRID, flows.batteryToGrid, dt)
        stepChannel(EnergyConduitId.GRID_HOME, flows.gridToHome, dt)
        stepChannel(EnergyConduitId.GRID_BATTERY, flows.gridToBattery, dt)
        stepChannel(EnergyConduitId.HOME_EV, flows.homeToEv, dt)
    }

    internal fun stepChannel(id: EnergyConduitId, kw: Double, dt: Float) {
        val ch = channel(id)
        val flowing = kw > activeThresholdKw
        val kin = flowKinematics(kw)
        val targetIntensity = kin.intensity
        val targetSpeed = kin.speed
        val targetSpacing = kin.emitSpacing

        // 1. Handle active / stopped segment transition
        var activeSeg = ch.segments.firstOrNull { it.active }
        if (flowing) {
            if (activeSeg == null) {
                activeSeg = ConduitSegment(
                    tailT = 0f,
                    headT = 0f,
                    active = true,
                    intensity = targetIntensity,
                    speed = targetSpeed,
                    emitSpacing = targetSpacing,
                )
                ch.segments.add(0, activeSeg)
                // Launch the leading photon immediately at the source pin so it rides the growing beam
                ch.particles.add(ConduitParticle(t = 0f, speed = targetSpeed, intensity = targetIntensity))
            } else {
                val blend = (dt * 3.5f).coerceAtMost(1f)
                activeSeg.intensity += (targetIntensity - activeSeg.intensity) * blend
                activeSeg.speed += (targetSpeed - activeSeg.speed) * blend
                activeSeg.emitSpacing += (targetSpacing - activeSeg.emitSpacing) * blend
            }
        } else if (activeSeg != null) {
            activeSeg.active = false
            activeSeg = null
        }

        // 2. Advance every in-flight photon smoothly toward t = 1f (never kill mid-flight!)
        val pIter = ch.particles.iterator()
        while (pIter.hasNext()) {
            val p = pIter.next()
            if (flowing && activeSeg != null && p.t >= activeSeg.tailT && p.t <= activeSeg.headT + 0.03f) {
                val blend = (dt * 3.0f).coerceAtMost(1f)
                p.speed += (activeSeg.speed - p.speed) * blend
                p.intensity += (activeSeg.intensity - p.intensity) * blend
            }
            p.t += p.speed * dt
            if (p.t >= 1f) {
                pIter.remove()
            }
        }

        // 3. Emit fresh photons strictly at the source (t = 0f) ONLY while power is actively flowing
        if (flowing && activeSeg != null) {
            var youngestActiveT = Float.POSITIVE_INFINITY
            for (p in ch.particles) {
                if (p.t <= activeSeg.headT + 0.04f && p.t < youngestActiveT) {
                    youngestActiveT = p.t
                }
            }
            if (youngestActiveT >= activeSeg.emitSpacing) {
                ch.particles.add(
                    ConduitParticle(
                        t = 0f,
                        speed = activeSeg.speed,
                        intensity = activeSeg.intensity,
                    ),
                )
            }
        }

        // 4. Advance segment heads (grow to 1f) and draining segment tails (resolve cleanly to 1f)
        for (seg in ch.segments) {
            val prevTail = seg.tailT
            val prevHead = seg.headT
            seg.headT = (seg.headT + seg.speed * dt).coerceAtMost(1f)
            if (!seg.active) {
                var trailingParticleT = Float.POSITIVE_INFINITY
                for (p in ch.particles) {
                    if (p.t >= prevTail - 0.02f && p.t <= max(prevHead, seg.headT) + 0.03f && p.t < trailingParticleT) {
                        trailingParticleT = p.t
                    }
                }
                if (trailingParticleT.isFinite()) {
                    // Gently catch up behind the last in-flight dot, never overtaking it
                    val gap = trailingParticleT - seg.tailT
                    val tailSpeed = if (gap > 0.06f) seg.speed * 1.35f else seg.speed
                    val maxAllowedTail = min(seg.headT, (trailingParticleT - 0.025f).coerceAtLeast(seg.tailT))
                    seg.tailT = (seg.tailT + tailSpeed * dt).coerceAtMost(maxAllowedTail)
                } else {
                    // All in-flight dots have arrived at destination; smoothly resolve the remaining tail into 1f
                    seg.tailT = (seg.tailT + seg.speed * 1.35f * dt).coerceAtMost(seg.headT)
                }
            }
        }

        // 5. Merge overlapping segments (e.g., if power stops and restarts before an old pulse finishes draining)
        if (ch.segments.size > 1) {
            ch.segments.sortBy { it.tailT }
            var idx = 0
            while (idx < ch.segments.size - 1) {
                val cur = ch.segments[idx]
                val next = ch.segments[idx + 1]
                if (next.tailT <= cur.headT + 0.005f) {
                    cur.headT = max(cur.headT, next.headT)
                    cur.active = cur.active || next.active
                    cur.intensity = max(cur.intensity, next.intensity)
                    cur.emitSpacing = min(cur.emitSpacing, next.emitSpacing)
                    ch.segments.removeAt(idx + 1)
                } else {
                    idx++
                }
            }
        }

        // 6. Remove segments that have fully resolved into the destination
        val sIter = ch.segments.iterator()
        while (sIter.hasNext()) {
            val seg = sIter.next()
            if (!seg.active && seg.tailT >= 0.999f) {
                sIter.remove()
            }
        }
    }
}

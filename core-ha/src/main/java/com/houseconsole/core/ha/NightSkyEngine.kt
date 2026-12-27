package com.houseconsole.core.ha

import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Astronomical projection engine + anti-clumping, anti-overlap rotating star label scheduler
 * for the Live Night Sky ambient screensaver across phone, tablet, and TV.
 */
object NightSkyEngine {

    val BRIGHT_STARS: List<NightSkyCatalog.CatalogStar> = NightSkyCatalog.BRIGHT_STARS
    val CONSTELLATION_EDGES: List<Pair<String, String>> = NightSkyCatalog.CONSTELLATION_EDGES
    val BACKGROUND_SPHERE_STARS: List<NightSkyCatalog.SphereDot> = NightSkyCatalog.BACKGROUND_SPHERE_STARS
    val MILKY_WAY_EQUATOR: List<NightSkyCatalog.GalacticPatch> = NightSkyCatalog.MILKY_WAY_EQUATOR

    data class HorizontalPos(val altDeg: Double, val azDeg: Double)
    data class SkyPoint(val x: Float, val y: Float)

    data class SkyRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        fun intersects(other: SkyRect, pad: Float = 0f): Boolean =
            left - pad < other.right && right + pad > other.left &&
                top - pad < other.bottom && bottom + pad > other.top

        fun containsPoint(x: Float, y: Float, pad: Float = 0f): Boolean =
            x >= left - pad && x <= right + pad && y >= top - pad && y <= bottom + pad

        fun insideBounds(w: Float, h: Float, margin: Float = 0f): Boolean =
            left >= margin && top >= margin && right <= w - margin && bottom <= h - margin
    }

    data class ProjectedBody(
        val id: String,
        val name: String,
        val subtitle: String,
        val x: Float,
        val y: Float,
        val altDeg: Double,
        val azDeg: Double,
        val mag: Float,
        val tintArgb: Long,
        val isPlanet: Boolean = false,
        val isMoon: Boolean = false,
    )

    data class PlanetEphemeris(
        val name: String,
        val raHours: Double,
        val decDeg: Double,
        val mag: Float,
        val tintArgb: Long,
    )

    data class MoonEphemeris(
        val raHours: Double,
        val decDeg: Double,
        val phase: Double,
        val phaseName: String,
    )

    fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
    fun julianDate(epochSec: Double): Double = epochSec / 86400.0 + 2440587.5
    fun gmstDegrees(jd: Double): Double = norm360(280.46061837 + 360.98564736629 * (jd - 2451545.0))
    fun localSiderealDegrees(jd: Double, lonDeg: Double): Double = norm360(gmstDegrees(jd) + lonDeg)

    fun equatorialToHorizontal(raHours: Double, decDeg: Double, lstDeg: Double, latDeg: Double): HorizontalPos {
        val haRad = Math.toRadians(lstDeg - raHours * 15.0)
        val decRad = Math.toRadians(decDeg)
        val latRad = Math.toRadians(latDeg)
        val sinAlt = sin(decRad) * sin(latRad) + cos(decRad) * cos(latRad) * cos(haRad)
        val altRad = asin(sinAlt.coerceIn(-1.0, 1.0))
        val azRad = atan2(
            -sin(haRad) * cos(decRad),
            sin(decRad) * cos(latRad) - cos(decRad) * sin(latRad) * cos(haRad),
        )
        return HorizontalPos(altDeg = Math.toDegrees(altRad), azDeg = norm360(Math.toDegrees(azRad)))
    }

    fun projectLookingUp(altDeg: Double, azDeg: Double, cx: Float, cy: Float, skyR: Float): SkyPoint {
        val r = skyR * ((90.0 - altDeg) / 90.0).toFloat()
        val azRad = Math.toRadians(azDeg)
        return SkyPoint(x = cx - sin(azRad).toFloat() * r, y = cy - cos(azRad).toFloat() * r)
    }

    fun moonPosition(jd: Double): MoonEphemeris {
        val d = jd - 2451545.0
        val l = norm360(218.316 + 13.176396 * d)
        val m = norm360(134.963 + 13.064993 * d)
        val f = norm360(93.272 + 13.229350 * d)
        val lon = l + 6.289 * sin(Math.toRadians(m))
        val lat = 5.128 * sin(Math.toRadians(f))
        val eps = Math.toRadians(23.439 - 0.0000004 * d)
        val lr = Math.toRadians(lon)
        val br = Math.toRadians(lat)
        val ra = norm360(Math.toDegrees(atan2(sin(lr) * cos(eps) - tan(br) * sin(eps), cos(lr)))) / 15.0
        val dec = Math.toDegrees(asin((sin(br) * cos(eps) + cos(br) * sin(eps) * sin(lr)).coerceIn(-1.0, 1.0)))
        val synodic = 29.53058867
        val phase = (((jd - 2451550.1) % synodic) + synodic) % synodic / synodic
        return MoonEphemeris(ra, dec, phase, moonPhaseName(phase))
    }

    fun moonPhaseName(dt: ZonedDateTime): String =
        moonPosition(julianDate(dt.toInstant().epochSecond.toDouble())).phaseName

    fun moonPhaseName(phase: Double): String = when {
        phase < 0.04 || phase >= 0.96 -> "New Moon"
        phase < 0.21 -> "Waxing Crescent"
        phase < 0.29 -> "First Quarter"
        phase < 0.46 -> "Waxing Gibbous"
        phase < 0.54 -> "Full Moon"
        phase < 0.71 -> "Waning Gibbous"
        phase < 0.79 -> "Last Quarter"
        else -> "Waning Crescent"
    }

    private data class OrbitalElements(
        val name: String,
        val mag: Float,
        val tintArgb: Long,
        val a0: Double, val ad: Double,
        val e0: Double, val ed: Double,
        val i0: Double, val idot: Double,
        val l0: Double, val ld: Double,
        val w0: Double, val wd: Double,
        val o0: Double, val od: Double,
    )

    private val EARTH_ORBIT = OrbitalElements(
        "Earth", 0f, 0L,
        1.00000261, 0.00000562, 0.01671123, -0.00004392,
        -0.00001531, -0.01294668, 100.46457166, 35999.37244981,
        102.93768193, 0.32327364, 0.0, 0.0,
    )

    private val PLANET_ORBITS = listOf(
        OrbitalElements(
            "Mercury", -0.2f, 0xFFE2E8F0L,
            0.38709927, 0.00000037, 0.20563593, 0.00001906,
            7.00497902, -0.00594749, 252.25032350, 149472.67411175,
            77.45779628, 0.16047689, 48.33076593, -0.12534081,
        ),
        OrbitalElements(
            "Venus", -3.9f, 0xFFFFFAE0L,
            0.72333566, 0.00000390, 0.00677672, -0.00004107,
            3.39467605, -0.00078890, 181.97909950, 58517.81538729,
            131.60246718, 0.00268329, 76.67984255, -0.27769418,
        ),
        OrbitalElements(
            "Mars", 0.4f, 0xFFFF9A6CL,
            1.52371034, 0.00001847, 0.09339410, 0.00007882,
            1.84969142, -0.00813131, -4.55343205, 19140.30268499,
            -23.94362959, 0.44441088, 49.55953891, -0.29257343,
        ),
        OrbitalElements(
            "Jupiter", -2.3f, 0xFFFFE4B5L,
            5.20288700, -0.00011607, 0.04838624, -0.00013253,
            1.30439695, -0.00183714, 34.39644051, 3034.74612775,
            14.72847983, 0.21252668, 100.47390909, 0.20469106,
        ),
        OrbitalElements(
            "Saturn", 0.5f, 0xFFFDE68AL,
            9.53667594, -0.00125060, 0.05386179, -0.00050991,
            2.48599187, 0.00193609, 49.95424423, 1222.49362201,
            92.59887831, -0.41897216, 113.66242448, -0.28867794,
        ),
    )

    private fun helioXyz(el: OrbitalElements, tCenturies: Double): Triple<Double, Double, Double> {
        val a = el.a0 + el.ad * tCenturies
        val e = el.e0 + el.ed * tCenturies
        val inc = Math.toRadians(el.i0 + el.idot * tCenturies)
        val l = el.l0 + el.ld * tCenturies
        val wBar = el.w0 + el.wd * tCenturies
        val omegaDeg = el.o0 + el.od * tCenturies
        val omega = Math.toRadians(omegaDeg)
        val w = Math.toRadians(wBar - omegaDeg)
        val m = Math.toRadians(norm360(l - wBar))
        var ecc = m
        repeat(6) { ecc -= (ecc - e * sin(ecc) - m) / (1.0 - e * cos(ecc)) }
        val xp = a * (cos(ecc) - e)
        val yp = a * sqrt((1.0 - e * e).coerceAtLeast(0.0)) * sin(ecc)
        val cw = cos(w); val sw = sin(w)
        val cO = cos(omega); val sO = sin(omega)
        val cI = cos(inc); val sI = sin(inc)
        return Triple(
            (cw * cO - sw * sO * cI) * xp + (-sw * cO - cw * sO * cI) * yp,
            (cw * sO + sw * cO * cI) * xp + (-sw * sO + cw * cO * cI) * yp,
            (sw * sI) * xp + (cw * sI) * yp,
        )
    }

    fun planetPositions(jd: Double): List<PlanetEphemeris> {
        val t = (jd - 2451545.0) / 36525.0
        val eps = Math.toRadians(23.43928 - 0.0130125 * t)
        val (ex, ey, ez) = helioXyz(EARTH_ORBIT, t)
        val cEps = cos(eps)
        val sEps = sin(eps)
        return PLANET_ORBITS.map { el ->
            val (px, py, pz) = helioXyz(el, t)
            val dx = px - ex; val dy = py - ey; val dz = pz - ez
            val xEq = dx
            val yEq = dy * cEps - dz * sEps
            val zEq = dy * sEps + dz * cEps
            val ra = norm360(Math.toDegrees(atan2(yEq, xEq))) / 15.0
            val dec = Math.toDegrees(atan2(zEq, hypot(xEq, yEq)))
            PlanetEphemeris(el.name, ra, dec, el.mag, el.tintArgb)
        }
    }

    data class ActiveSkyLabel(
        val bodyId: String,
        val name: String,
        val subtitle: String,
        val starX: Float,
        val starY: Float,
        val rect: SkyRect,
        val startedAtMs: Long,
        val expiresAtMs: Long,
        val tintArgb: Long,
    ) {
        fun alphaAt(nowMs: Long, fadeMs: Long): Float {
            if (nowMs <= startedAtMs || nowMs >= expiresAtMs) return 0f
            val inFrac = ((nowMs - startedAtMs).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
            val outFrac = ((expiresAtMs - nowMs).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
            val raw = min(inFrac, outFrac)
            return raw * raw * (3f - 2f * raw)
        }
    }

    class SkyLabelScheduler(
        val lifetimeMs: Long = 17_000L,
        val fadeMs: Long = 2_600L,
        val staggerMs: Long = 3_400L,
    ) {
        private val active = mutableListOf<ActiveSkyLabel>()
        private val lastShownMs = mutableMapOf<String, Long>()
        private var lastSpawnMs: Long = Long.MIN_VALUE

        fun currentLabels(): List<ActiveSkyLabel> = active.toList()

        fun reset() {
            active.clear()
            lastShownMs.clear()
            lastSpawnMs = Long.MIN_VALUE
        }

        fun update(
            nowMs: Long,
            bodies: List<ProjectedBody>,
            cx: Float,
            cy: Float,
            skyR: Float,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            maxVisible: Int,
            excludedRects: List<SkyRect>,
        ): List<ActiveSkyLabel> {
            if (canvasW <= 1f || canvasH <= 1f || skyR <= 1f) return emptyList()
            val byId = bodies.associateBy { it.id }

            val iter = active.listIterator()
            while (iter.hasNext()) {
                val lbl = iter.next()
                val live = byId[lbl.bodyId]
                if (nowMs >= lbl.expiresAtMs || live == null || live.altDeg < 3.0) {
                    iter.remove()
                } else {
                    val dx = live.x - lbl.starX
                    val dy = live.y - lbl.starY
                    if (abs(dx) > 0.25f || abs(dy) > 0.25f) {
                        val shifted = SkyRect(lbl.rect.left + dx, lbl.rect.top + dy, lbl.rect.right + dx, lbl.rect.bottom + dy)
                        iter.set(lbl.copy(starX = live.x, starY = live.y, rect = shifted))
                    }
                }
            }

            val edgeMargin = 16f * density
            val boxPad = 14f * density
            val minStarSeparation = max(skyR * 0.44f, 118f * density)

            val allowSpawn = active.size < maxVisible && (
                active.isEmpty() ||
                    lastSpawnMs == Long.MIN_VALUE ||
                    (nowMs - lastSpawnMs) >= staggerMs
                )

            if (allowSpawn) {
                val toSpawn = if (active.isEmpty() && lastSpawnMs == Long.MIN_VALUE) min(3, maxVisible) else 1
                val activeIds = active.map { it.bodyId }.toMutableSet()
                repeat(toSpawn) { stepIdx ->
                    val chosen = pickNextLabel(
                        bodies = bodies,
                        activeIds = activeIds,
                        cx = cx,
                        cy = cy,
                        skyR = skyR,
                        canvasW = canvasW,
                        canvasH = canvasH,
                        density = density,
                        edgeMargin = edgeMargin,
                        boxPad = boxPad,
                        minStarSeparation = minStarSeparation,
                        excludedRects = excludedRects,
                    )
                    if (chosen != null) {
                        val staggerOffset = if (toSpawn > 1) stepIdx * staggerMs else 0L
                        val startAt = nowMs - (if (toSpawn > 1) (toSpawn - 1 - stepIdx) * 600L else 0L)
                        val expireAt = nowMs + lifetimeMs - staggerOffset
                        active += chosen.copy(startedAtMs = startAt, expiresAtMs = expireAt)
                        activeIds += chosen.bodyId
                        lastShownMs[chosen.bodyId] = nowMs
                        lastSpawnMs = nowMs
                    }
                }
            }
            return active.toList()
        }

        private fun pickNextLabel(
            bodies: List<ProjectedBody>,
            activeIds: Set<String>,
            cx: Float,
            cy: Float,
            skyR: Float,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            edgeMargin: Float,
            boxPad: Float,
            minStarSeparation: Float,
            excludedRects: List<SkyRect>,
        ): ActiveSkyLabel? {
            val eligible = bodies.filter { b ->
                b.id !in activeIds &&
                    b.altDeg >= 6.5 &&
                    b.x in edgeMargin..(canvasW - edgeMargin) &&
                    b.y in edgeMargin..(canvasH - edgeMargin) &&
                    excludedRects.none { it.containsPoint(b.x, b.y, pad = 10f * density) }
            }
            if (eligible.isEmpty()) return null

            val occupiedQuadrants = active.map { quadrantOf(it.starX, it.starY, cx, cy) }.toSet()
            val minRecency = eligible.minOf { lastShownMs[it.id] ?: 0L }
            val recencyBucketMs = 30_000L

            val ranked = eligible.mapNotNull { b ->
                val minDistToActive = if (active.isEmpty()) {
                    skyR
                } else {
                    active.minOf { hypot((b.x - it.starX).toDouble(), (b.y - it.starY).toDouble()).toFloat() }
                }
                if (active.isNotEmpty() && minDistToActive < minStarSeparation) return@mapNotNull null

                val recency = lastShownMs[b.id] ?: 0L
                val isFreshTurn = recency <= minRecency + recencyBucketMs
                val quad = quadrantOf(b.x, b.y, cx, cy)
                val quadBonus = if (quad !in occupiedQuadrants) 120f else 0f
                val brightBonus = ((3.0f - b.mag).coerceIn(0f, 5f)) * 16f + if (b.isPlanet || b.isMoon) 25f else 0f
                val spreadScore = (minDistToActive / skyR.coerceAtLeast(1f)) * 180f
                b to ((if (isFreshTurn) 1000f else 0f) + spreadScore + quadBonus + brightBonus)
            }.sortedByDescending { it.second }

            val brightObstacles = bodies.filter { it.mag < 1.8f }
            for ((body, _) in ranked) {
                val rect = findBestLabelRect(
                    body = body,
                    brightObstacles = brightObstacles,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    density = density,
                    edgeMargin = edgeMargin,
                    boxPad = boxPad,
                    excludedRects = excludedRects,
                )
                if (rect != null) {
                    return ActiveSkyLabel(
                        bodyId = body.id,
                        name = body.name,
                        subtitle = body.subtitle,
                        starX = body.x,
                        starY = body.y,
                        rect = rect,
                        startedAtMs = 0L,
                        expiresAtMs = 0L,
                        tintArgb = body.tintArgb,
                    )
                }
            }
            return null
        }

        private fun findBestLabelRect(
            body: ProjectedBody,
            brightObstacles: List<ProjectedBody>,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            edgeMargin: Float,
            boxPad: Float,
            excludedRects: List<SkyRect>,
        ): SkyRect? {
            val nameW = body.name.length * 7.8f * density
            val subW = body.subtitle.length * 5.8f * density
            val boxW = max(nameW, subW).coerceAtLeast(52f * density) + 14f * density
            val boxH = 30f * density
            val gap = 12f * density

            val candidates = listOf(
                SkyRect(body.x + gap, body.y - boxH - gap * 0.45f, body.x + gap + boxW, body.y - gap * 0.45f),
                SkyRect(body.x + gap, body.y + gap * 0.45f, body.x + gap + boxW, body.y + gap * 0.45f + boxH),
                SkyRect(body.x - gap - boxW, body.y - boxH - gap * 0.45f, body.x - gap, body.y - gap * 0.45f),
                SkyRect(body.x - gap - boxW, body.y + gap * 0.45f, body.x - gap, body.y + gap * 0.45f + boxH),
                SkyRect(body.x - boxW / 2f, body.y - boxH - gap, body.x + boxW / 2f, body.y - gap),
                SkyRect(body.x - boxW / 2f, body.y + gap, body.x + boxW / 2f, body.y + gap + boxH),
                SkyRect(body.x + gap * 1.15f, body.y - boxH / 2f, body.x + gap * 1.15f + boxW, body.y + boxH / 2f),
                SkyRect(body.x - gap * 1.15f - boxW, body.y - boxH / 2f, body.x - gap * 1.15f, body.y + boxH / 2f),
            )

            return candidates.firstOrNull { cand ->
                cand.insideBounds(canvasW, canvasH, edgeMargin) &&
                    excludedRects.none { cand.intersects(it, pad = 8f * density) } &&
                    active.none { cand.intersects(it.rect, pad = boxPad) } &&
                    brightObstacles.none { other ->
                        other.id != body.id && cand.containsPoint(other.x, other.y, pad = 6f * density)
                    }
            }
        }

        private fun quadrantOf(x: Float, y: Float, cx: Float, cy: Float): Int =
            (if (x >= cx) 1 else 0) + (if (y >= cy) 2 else 0)
    }
}

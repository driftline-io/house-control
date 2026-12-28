package com.houseconsole.app.ui

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.houseconsole.core.ha.NightSkyEngine
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin


@Composable
internal fun AmbientNightSkyView(
    now: ZonedDateTime,
    metrics: AmbientHeroMetrics,
    latDeg: Double,
    lonDeg: Double,
    temp: String?,
    rawCond: String?,
    cond: String?,
    pillBg: Color,
    pillBorder: Color,
    driftX: Dp,
    driftY: Dp,
    wide: Boolean,
) {
    val skyStill = LocalMotionLevel.current == MotionLevel.STILL
    val skyReduced = LocalReducedMotion.current || skyStill
    val phase = if (!skyReduced) rememberInfiniteTransition(label = "sky_twinkle").animateFloat(0f, 1f, infiniteRepeatable(tween(7500, easing = LinearEasing), RepeatMode.Restart), label = "twinkle").value else 0.5f

    // Smooth ~15fps wall clock for gentle 2.6s label fade-in / fade-out and slow rolling star-name rotation
    var animNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeLabels by remember { mutableStateOf<List<NightSkyEngine.ActiveSkyLabel>>(emptyList()) }
    val scheduler = remember { NightSkyEngine.SkyLabelScheduler() }
    val density = LocalDensity.current.density

    // Exact Local Sidereal Time, Moon & Planet ephemeris for the current second above the house
    val epochSec = now.toInstant().epochSecond.toDouble()
    val jd = NightSkyEngine.julianDate(epochSec)
    val lstDeg = NightSkyEngine.localSiderealDegrees(jd, lonDeg)
    val moonEph = remember(epochSec.toLong() / 60L) { NightSkyEngine.moonPosition(jd) }
    val planetsEph = remember(epochSec.toLong() / 300L) { NightSkyEngine.planetPositions(jd) }

    // Summary for the shared hero eyebrow (depends only on sky ephemeris, independent of dome pixel bounds)
    val skySummary = remember(epochSec.toLong() / 60L, latDeg, lonDeg, moonEph, planetsEph) {
        val visibleStars = NightSkyEngine.BRIGHT_STARS.count { s ->
            NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg).altDeg > 0.5
        }
        val visiblePlanetNames = planetsEph.mapNotNull { p ->
            val hz = NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg)
            if (hz.altDeg > 1.0) p.name else null
        }
        val moonUp = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg).altDeg > 0.5
        val extras = buildList {
            add("$visibleStars stars overhead")
            if (visiblePlanetNames.isNotEmpty()) add(visiblePlanetNames.joinToString(", "))
            add(if (moonUp) "${moonEph.phaseName} up" else moonEph.phaseName)
        }
        "LIVE SKY · ${extras.joinToString(" · ")}"
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), Color(0xFF061024), Color(0xFF0A162E)))),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(top = metrics.topPaddingDp.dp, bottom = metrics.bottomReserveDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AmbientHeroHeader(
                now = now,
                metrics = metrics,
                primaryInk = Color(0xFFE6EEFF),
                mutedInk = Color(0xFF9D9B95),
                pillBg = pillBg,
                pillBorder = pillBorder,
                driftX = driftX,
                driftY = driftY,
                eyebrow = skySummary,
                eyebrowColor = Color(0xFF9D9B95).copy(alpha = 0.72f),
                temp = temp,
                rawCond = rawCond,
                cond = cond,
                showWeatherPill = temp != null,
                wide = wide,
            )

            Spacer(Modifier.height(if (metrics.timeFontSp <= 56f) 4.dp else if (wide) 8.dp else 10.dp))

            BoxWithConstraints(
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                val canvasW = constraints.maxWidth.toFloat()
                val canvasH = constraints.maxHeight.toFloat()
                val cx = canvasW / 2f
                val cy = canvasH / 2f
                val skyR = (minOf(canvasW, canvasH) * 0.5f - 24f * density).coerceAtLeast(64f * density)

        // Project all real J2000 bright stars, planets, and Moon overhead (looking UP: N top, E left, S bottom, W right)
        val projectedStars = remember(epochSec.toLong() / 15L, latDeg, lonDeg, cx, cy, skyR) {
            buildList {
                for (s in NightSkyEngine.BRIGHT_STARS) {
                    val hz = NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg)
                    if (hz.altDeg <= 0.5) continue
                    val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                    add(
                        NightSkyEngine.ProjectedBody(
                            id = "star:${s.name}",
                            name = s.name,
                            subtitle = s.constellation,
                            x = pt.x,
                            y = pt.y,
                            altDeg = hz.altDeg,
                            azDeg = hz.azDeg,
                            mag = s.mag,
                            tintArgb = s.tintArgb,
                        ),
                    )
                }
            }
        }

        val projectedPlanets = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            planetsEph.mapNotNull { p ->
                val hz = NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= 1.0) return@mapNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                NightSkyEngine.ProjectedBody(
                    id = "planet:${p.name}",
                    name = p.name,
                    subtitle = "Planet",
                    x = pt.x,
                    y = pt.y,
                    altDeg = hz.altDeg,
                    azDeg = hz.azDeg,
                    mag = p.mag,
                    tintArgb = p.tintArgb,
                    isPlanet = true,
                )
            }
        }

        val projectedMoon = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            val hz = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg)
            if (hz.altDeg <= 0.5) null else {
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                NightSkyEngine.ProjectedBody(
                    id = "moon",
                    name = "Moon",
                    subtitle = moonEph.phaseName,
                    x = pt.x,
                    y = pt.y,
                    altDeg = hz.altDeg,
                    azDeg = hz.azDeg,
                    mag = -12.0f,
                    tintArgb = 0xFFFFF4CCL,
                    isMoon = true,
                )
            }
        }

        val allLabelable = remember(projectedStars, projectedPlanets, projectedMoon) {
            buildList {
                addAll(projectedStars)
                addAll(projectedPlanets)
                projectedMoon?.let { add(it) }
            }
        }

        // BoxWithConstraints is already bounded below the hero header and above the bottom switcher bar
        val excludedRects = emptyList<NightSkyEngine.SkyRect>()

        LaunchedEffect(allLabelable, cx, cy, skyR, canvasW, canvasH, density, wide, skyStill) {
            val maxVis = if (wide) 5 else 4
            var prevNames: Set<String> = emptySet()
            var steadyUntilMs = 0L
            while (true) {
                val tNow = System.currentTimeMillis()
                animNowMs = tNow
                val next = scheduler.update(
                    nowMs = tNow,
                    bodies = allLabelable,
                    cx = cx,
                    cy = cy,
                    skyR = skyR,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    density = density,
                    maxVisible = maxVis,
                    excludedRects = excludedRects,
                )
                val nextNames = next.map { it.name }.toSet()
                if (nextNames != prevNames) {
                    prevNames = nextNames
                    steadyUntilMs = tNow + 1_200L
                }
                activeLabels = next
                if (skyStill) break
                // Recompose fast only while labels are actively crossfading; drop to 1 Hz when steady!
                delay(if (tNow < steadyUntilMs) 66L else 1_000L)
            }
        }

        val highlightedNames = remember(activeLabels) { activeLabels.map { it.name }.toSet() }
        val starByName = remember(projectedStars) { projectedStars.associateBy { it.name } }

        val milkyWayPts = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
            NightSkyEngine.MILKY_WAY_EQUATOR.mapNotNull { g ->
                val hz = NightSkyEngine.equatorialToHorizontal(g.raHours, g.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= -4.0) return@mapNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg.coerceAtLeast(0.0), hz.azDeg, cx, cy, skyR)
                Triple(pt.x, pt.y, g.intensity * (hz.altDeg.coerceIn(0.0, 22.0) / 22.0).toFloat())
            }
        }

        val bgFieldPts = remember(epochSec.toLong() / 30L, latDeg, lonDeg, cx, cy, skyR) {
            NightSkyEngine.BACKGROUND_SPHERE_STARS.mapIndexedNotNull { idx, d ->
                val hz = NightSkyEngine.equatorialToHorizontal(d.raHours, d.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= 1.0) return@mapIndexedNotNull null
                val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                Triple(Offset(pt.x, pt.y), d.mag, idx)
            }
        }

        Canvas(Modifier.fillMaxSize()) {
            // Subtle dome ambient depth
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF0E1D3A).copy(alpha = 0.55f), Color(0xFF050B18).copy(alpha = 0.35f), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = skyR * 1.04f,
                ),
                radius = skyR * 1.04f,
                center = Offset(cx, cy),
            )

            // Live Milky Way band projected from the real IAU J2000 Galactic Equator
            val mwRadius = skyR * 0.24f
            for ((mx, my, intensity) in milkyWayPts) {
                if (intensity <= 0.02f) continue
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF6B8DD6).copy(alpha = 0.095f * intensity), Color.Transparent),
                        center = Offset(mx, my),
                        radius = mwRadius,
                    ),
                    radius = mwRadius,
                    center = Offset(mx, my),
                )
            }

            // Horizon ring (0° alt), subtle 45° altitude guide, and tiny zenith dot (directly overhead)
            drawCircle(Color.White.copy(alpha = 0.10f), skyR, Offset(cx, cy), style = Stroke(1.dp.toPx()))
            drawCircle(
                color = Color.White.copy(alpha = 0.045f),
                radius = skyR * 0.5f,
                center = Offset(cx, cy),
                style = Stroke(0.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))),
            )
            drawCircle(Color.White.copy(alpha = 0.16f), 1.6.dp.toPx(), Offset(cx, cy))

            // Real J2000 faint background sphere stars (rotating authentically with Earth's sidereal time)
            for ((pt, mag, idx) in bgFieldPts) {
                val tw = 0.18f + 0.38f * absSin((phase * 2f + idx * 0.19f) * PI)
                val r = if (mag < 3.7f) 1.35f else 0.9f
                drawCircle(Color(0xFFD6E4FF).copy(alpha = tw), radius = r, center = pt)
            }

            // Constellation lines (subtly brightened when one of their stars is spotlighted)
            for ((a, b) in NightSkyEngine.CONSTELLATION_EDGES) {
                val pa = starByName[a] ?: continue
                val pb = starByName[b] ?: continue
                val lit = a in highlightedNames || b in highlightedNames
                drawLine(
                    color = Color(0xFF93C5FD).copy(alpha = if (lit) 0.34f else 0.16f),
                    start = Offset(pa.x, pa.y),
                    end = Offset(pb.x, pb.y),
                    strokeWidth = (if (lit) 1.15f else 0.85f).dp.toPx(),
                )
            }

            // Real bright catalog stars at their exact current Alt/Az positions
            for (s in projectedStars) {
                val pt = Offset(s.x, s.y)
                val tint = Color(s.tintArgb)
                val sizePx = ((2.9f - s.mag).coerceIn(0.85f, 4.3f)) * (0.95f + 0.25f * density).coerceAtMost(1.75f)
                val tw = 0.78f + 0.22f * absSin((phase * 2f + s.azDeg * 0.03) * PI)
                drawCircle(tint.copy(alpha = tw * 0.24f), radius = sizePx * 2.9f, center = pt)
                if (s.mag < 0.7f) {
                    val spike = sizePx * 3.1f
                    drawLine(tint.copy(alpha = tw * 0.30f), Offset(pt.x - spike, pt.y), Offset(pt.x + spike, pt.y), strokeWidth = 0.9f)
                    drawLine(tint.copy(alpha = tw * 0.30f), Offset(pt.x, pt.y - spike), Offset(pt.x, pt.y + spike), strokeWidth = 0.9f)
                }
                drawCircle(tint.copy(alpha = tw), radius = sizePx, center = pt)
            }

            // Live naked-eye planets currently above the horizon
            for (p in projectedPlanets) {
                val pt = Offset(p.x, p.y)
                val tint = Color(p.tintArgb)
                val pr = (3.4f + (-p.mag).coerceIn(0f, 3f) * 0.55f) * (density * 0.45f).coerceAtLeast(1f)
                drawCircle(tint.copy(alpha = 0.26f), radius = pr * 2.8f, center = pt)
                drawCircle(tint, radius = pr, center = pt)
                if (p.name == "Saturn") {
                    drawLine(
                        tint.copy(alpha = 0.78f),
                        Offset(pt.x - pr * 2.1f, pt.y + pr * 0.55f),
                        Offset(pt.x + pr * 2.1f, pt.y - pr * 0.55f),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Live Moon rendered at its exact real sky position when above the horizon
            projectedMoon?.let { m ->
                val mc = Offset(m.x, m.y)
                val mr = 10.5.dp.toPx()
                drawCircle(Color(0xFFFFF6D6).copy(alpha = 0.20f), mr * 2.3f, mc)
                drawCircle(Color(0xFFFFF4CC), mr, mc)
                val distFromNew = if (moonEph.phase <= 0.5) moonEph.phase else (1.0 - moonEph.phase)
                if (distFromNew < 0.46) {
                    val shift = (distFromNew * 2.0).toFloat() * mr * 1.9f
                    val dir = if (moonEph.phase <= 0.5) -1f else 1f
                    drawCircle(Color(0xFF061024), mr * 0.98f, Offset(mc.x + dir * shift, mc.y))
                }
            }

            // Subtle highlight rings + hairline leader ticks for the currently rotating star names
            for (lbl in activeLabels) {
                val a = lbl.alphaAt(animNowMs, scheduler.fadeMs)
                if (a <= 0.01f) continue
                val tint = Color(lbl.tintArgb)
                val sc = Offset(lbl.starX, lbl.starY)
                drawCircle(tint.copy(alpha = 0.42f * a), radius = 7.5.dp.toPx(), center = sc, style = Stroke(1.dp.toPx()))

                // Connect star halo cleanly to the nearest point on the label box
                val nearestX = lbl.starX.coerceIn(lbl.rect.left, lbl.rect.right)
                val nearestY = lbl.starY.coerceIn(lbl.rect.top, lbl.rect.bottom)
                val dx = nearestX - lbl.starX
                val dy = nearestY - lbl.starY
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (dist > 9f * density) {
                    val startPad = 8f * density / dist
                    val endPad = 3f * density / dist
                    val sx = lbl.starX + dx * startPad
                    val sy = lbl.starY + dy * startPad
                    val ex = nearestX - dx * endPad
                    val ey = nearestY - dy * endPad
                    drawLine(
                        color = Color.White.copy(alpha = 0.28f * a),
                        start = Offset(sx, sy),
                        end = Offset(ex, ey),
                        strokeWidth = 0.85.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // Looking-up cardinal markers around the horizon dome (North top, East left, South bottom, West right)
        val cardOffset = skyR + 14f * density
        val cardinals = listOf(
            Triple("N", cx, cy - cardOffset),
            Triple("E", cx - cardOffset, cy),
            Triple("S", cx, cy + cardOffset),
            Triple("W", cx + cardOffset, cy),
        )
        cardinals.forEach { (dir, px, py) ->
            if (px in 6f..(canvasW - 6f) && py in 6f..(canvasH - 6f)) {
                Text(
                    dir,
                    style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
                    color = Color(0xFF9D9B95).copy(alpha = 0.55f),
                    modifier = Modifier.offset {
                        IntOffset((px - 5f * density).kotlinRound(), (py - 7f * density).kotlinRound())
                    },
                )
            }
        }

        // Slowly rotating, anti-clumped, zero-overlap star & planet names
        val labelShadow = remember { Shadow(Color(0xE602050D), Offset(0f, 1.5f), blurRadius = 6f) }
        activeLabels.forEach { lbl ->
            val a = lbl.alphaAt(animNowMs, scheduler.fadeMs)
            if (a > 0.01f) {
                Column(
                    Modifier
                        .offset { IntOffset(lbl.rect.left.kotlinRound(), lbl.rect.top.kotlinRound()) }
                        .graphicsLayer { alpha = a },
                ) {
                    Text(
                        lbl.name,
                        style = WcType.bodySm.copy(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 14.sp,
                            shadow = labelShadow,
                        ),
                        color = Color(lbl.tintArgb).copy(alpha = 0.96f),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        lbl.subtitle,
                        style = WcType.label.copy(
                            fontSize = 9.5.sp,
                            letterSpacing = 0.4.sp,
                            lineHeight = 11.sp,
                            shadow = labelShadow,
                        ),
                        color = Color(0xFFA8B9D6).copy(alpha = 0.72f),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
            }
        }
    }
}

internal fun Float.kotlinRound(): Int = kotlin.math.round(this).toInt()

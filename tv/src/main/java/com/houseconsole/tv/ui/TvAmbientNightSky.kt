package com.houseconsole.tv.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.core.ha.NightSkyEngine
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvWeatherSummary
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val TV_SKY_TIME_FMT = DateTimeFormatter.ofPattern("h:mm", Locale.getDefault())
private val TV_SKY_DATE_FMT = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.getDefault())

/**
 * Full-canvas 10-foot Google TV Astronomical Night Sky dome shared with `:core-ha`'s `NightSkyEngine`.
 */
@Composable
internal fun TvAmbientNightSkyContent(
    now: ZonedDateTime,
    live: TvLiveState,
    weather: TvWeatherSummary?,
) {
    val motionLevel = rememberTvMotionLevel()
    val skyReduced = motionLevel != TvMotionLevel.FULL
    val isStill = motionLevel == TvMotionLevel.STILL
    val twinkle = if (!skyReduced) {
        rememberInfiniteTransition(label = "tv_sky_twinkle").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(7500, easing = LinearEasing), RepeatMode.Restart),
            label = "tv_tw",
        ).value
    } else 0.5f

    var animNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var activeLabels by remember { mutableStateOf<List<NightSkyEngine.ActiveSkyLabel>>(emptyList()) }
    val scheduler = remember { NightSkyEngine.SkyLabelScheduler() }
    val density = LocalDensity.current.density

    val homeZone = live.visibleEntities["zone.home"]
    val latDeg = homeZone?.dbl("latitude") ?: -37.81
    val lonDeg = homeZone?.dbl("longitude") ?: 144.98
    val epochSec = now.toInstant().epochSecond.toDouble()
    val jd = NightSkyEngine.julianDate(epochSec)
    val lstDeg = NightSkyEngine.localSiderealDegrees(jd, lonDeg)
    val moonEph = remember(epochSec.toLong() / 60L) { NightSkyEngine.moonPosition(jd) }
    val planetsEph = remember(epochSec.toLong() / 300L) { NightSkyEngine.planetPositions(jd) }

    val skySummary = remember(epochSec.toLong() / 60L, latDeg, lonDeg, moonEph, planetsEph) {
        val visibleStars = NightSkyEngine.BRIGHT_STARS.count { s ->
            NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg).altDeg > 0.5
        }
        val visiblePlanets = planetsEph.mapNotNull { p ->
            if (NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg).altDeg > 1.0) p.name else null
        }
        val moonUp = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg).altDeg > 0.5
        buildList {
            add("$visibleStars stars overhead")
            if (visiblePlanets.isNotEmpty()) add(visiblePlanets.joinToString(", "))
            add(if (moonUp) "${moonEph.phaseName} up" else moonEph.phaseName)
        }.joinToString(" · ")
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF02040B), Color(0xFF061024), Color(0xFF0A162E))))
            .padding(top = 28.dp, bottom = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("LIVE SKY · ${skySummary.uppercase()}", style = TvType.eyebrow, color = TvColors.InkMuted)
        Spacer(Modifier.height(2.dp))
        Text(TV_SKY_TIME_FMT.format(now), style = TvType.heroClock.copy(fontSize = 58.sp), color = TvColors.Ink)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(TV_SKY_DATE_FMT.format(now), style = TvType.h3.copy(fontWeight = FontWeight.Light), color = TvColors.InkMuted)
            weather?.tempC?.let { t -> Text("· ${t.roundToInt()}° ${weather.conditionLabel}", style = TvType.body, color = TvColors.InkMuted) }
        }
        Spacer(Modifier.height(8.dp))

        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val canvasW = constraints.maxWidth.toFloat()
            val canvasH = constraints.maxHeight.toFloat()
            val cx = canvasW / 2f
            val cy = canvasH / 2f
            val skyR = (minOf(canvasW, canvasH) * 0.5f - 28f * density).coerceAtLeast(80f * density)

            val projectedStars = remember(epochSec.toLong() / 15L, latDeg, lonDeg, cx, cy, skyR) {
                NightSkyEngine.BRIGHT_STARS.mapNotNull { s ->
                    val hz = NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lstDeg, latDeg)
                    if (hz.altDeg <= 0.5) return@mapNotNull null
                    val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                    NightSkyEngine.ProjectedBody("star:${s.name}", s.name, s.constellation, pt.x, pt.y, hz.altDeg, hz.azDeg, s.mag, s.tintArgb)
                }
            }
            val projectedPlanets = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
                planetsEph.mapNotNull { p ->
                    val hz = NightSkyEngine.equatorialToHorizontal(p.raHours, p.decDeg, lstDeg, latDeg)
                    if (hz.altDeg <= 1.0) return@mapNotNull null
                    val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                    NightSkyEngine.ProjectedBody("planet:${p.name}", p.name, "Planet", pt.x, pt.y, hz.altDeg, hz.azDeg, p.mag, p.tintArgb, isPlanet = true)
                }
            }
            val projectedMoon = remember(epochSec.toLong() / 60L, latDeg, lonDeg, cx, cy, skyR) {
                val hz = NightSkyEngine.equatorialToHorizontal(moonEph.raHours, moonEph.decDeg, lstDeg, latDeg)
                if (hz.altDeg <= 0.5) null else {
                    val pt = NightSkyEngine.projectLookingUp(hz.altDeg, hz.azDeg, cx, cy, skyR)
                    NightSkyEngine.ProjectedBody("moon", "Moon", moonEph.phaseName, pt.x, pt.y, hz.altDeg, hz.azDeg, -12.0f, 0xFFFFF4CCL, isMoon = true)
                }
            }
            val allLabelable = remember(projectedStars, projectedPlanets, projectedMoon) {
                buildList { addAll(projectedStars); addAll(projectedPlanets); projectedMoon?.let { add(it) } }
            }

            LaunchedEffect(allLabelable, cx, cy, skyR, canvasW, canvasH, density, isStill) {
                if (isStill) {
                    scheduler.reset()
                    val tSeed = System.currentTimeMillis()
                    animNowMs = tSeed + scheduler.fadeMs + 100L
                    activeLabels = scheduler.update(tSeed, allLabelable, cx, cy, skyR, canvasW, canvasH, density, maxVisible = 5, excludedRects = emptyList())
                    return@LaunchedEffect
                }
                var prevNames = emptySet<String>()
                var steadyUntilMs = 0L
                while (true) {
                    val tNow = System.currentTimeMillis()
                    animNowMs = tNow
                    val next = scheduler.update(tNow, allLabelable, cx, cy, skyR, canvasW, canvasH, density, maxVisible = 5, excludedRects = emptyList())
                    val nextNames = next.map { it.name }.toSet()
                    if (nextNames != prevNames) { prevNames = nextNames; steadyUntilMs = tNow + 1_200L }
                    activeLabels = next
                    delay(if (tNow < steadyUntilMs) 66L else 1_000L)
                }
            }

            val highlighted = remember(activeLabels) { activeLabels.map { it.name }.toSet() }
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
                drawCircle(
                    Brush.radialGradient(listOf(Color(0xFF0E1D3A).copy(alpha = 0.55f), Color(0xFF050B18).copy(alpha = 0.35f), Color.Transparent), Offset(cx, cy), skyR * 1.04f),
                    radius = skyR * 1.04f, center = Offset(cx, cy),
                )
                val mwR = skyR * 0.24f
                for ((mx, my, intensity) in milkyWayPts) {
                    if (intensity <= 0.02f) continue
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF6B8DD6).copy(alpha = 0.10f * intensity), Color.Transparent), Offset(mx, my), mwR), radius = mwR, center = Offset(mx, my))
                }
                drawCircle(Color.White.copy(alpha = 0.12f), skyR, Offset(cx, cy), style = Stroke(1.dp.toPx()))
                drawCircle(Color.White.copy(alpha = 0.05f), skyR * 0.5f, Offset(cx, cy), style = Stroke(0.8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 8f))))
                drawCircle(Color.White.copy(alpha = 0.18f), 1.8.dp.toPx(), Offset(cx, cy))

                for ((pt, mag, idx) in bgFieldPts) {
                    val tw = 0.20f + 0.36f * abs(sin((twinkle * 2f + idx * 0.19f) * PI)).toFloat()
                    drawCircle(Color(0xFFD6E4FF).copy(alpha = tw), radius = if (mag < 3.7f) 1.5f else 1.0f, center = pt)
                }
                for ((a, b) in NightSkyEngine.CONSTELLATION_EDGES) {
                    val pa = starByName[a] ?: continue
                    val pb = starByName[b] ?: continue
                    val lit = a in highlighted || b in highlighted
                    drawLine(Color(0xFF93C5FD).copy(alpha = if (lit) 0.38f else 0.18f), Offset(pa.x, pa.y), Offset(pb.x, pb.y), strokeWidth = (if (lit) 1.3f else 0.9f).dp.toPx())
                }
                for (s in projectedStars) {
                    val pt = Offset(s.x, s.y); val tint = Color(s.tintArgb)
                    val sizePx = ((3.0f - s.mag).coerceIn(1.0f, 4.4f)) * (0.95f + 0.25f * density).coerceAtMost(1.85f)
                    val tw = 0.80f + 0.20f * abs(sin((twinkle * 2f + s.azDeg * 0.03) * PI)).toFloat()
                    drawCircle(tint.copy(alpha = tw * 0.24f), radius = sizePx * 2.8f, center = pt)
                    if (s.mag < 0.7f) {
                        val spike = sizePx * 3.0f
                        drawLine(tint.copy(alpha = tw * 0.32f), Offset(pt.x - spike, pt.y), Offset(pt.x + spike, pt.y), strokeWidth = 1f)
                        drawLine(tint.copy(alpha = tw * 0.32f), Offset(pt.x, pt.y - spike), Offset(pt.x, pt.y + spike), strokeWidth = 1f)
                    }
                    drawCircle(tint.copy(alpha = tw), radius = sizePx, center = pt)
                }
                for (p in projectedPlanets) {
                    val pt = Offset(p.x, p.y); val tint = Color(p.tintArgb)
                    val pr = (3.6f + (-p.mag).coerceIn(0f, 3f) * 0.55f) * (density * 0.45f).coerceAtLeast(1f)
                    drawCircle(tint.copy(alpha = 0.28f), radius = pr * 2.8f, center = pt)
                    drawCircle(tint, radius = pr, center = pt)
                    if (p.name == "Saturn") {
                        drawLine(tint.copy(alpha = 0.80f), Offset(pt.x - pr * 2.1f, pt.y + pr * 0.55f), Offset(pt.x + pr * 2.1f, pt.y - pr * 0.55f), strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
                projectedMoon?.let { m ->
                    val mc = Offset(m.x, m.y); val mr = 11.dp.toPx()
                    drawCircle(Color(0xFFFFF6D6).copy(alpha = 0.22f), mr * 2.3f, mc)
                    drawCircle(Color(0xFFFFF4CC), mr, mc)
                    val distFromNew = if (moonEph.phase <= 0.5) moonEph.phase else (1.0 - moonEph.phase)
                    if (distFromNew < 0.46) {
                        val shift = (distFromNew * 2.0).toFloat() * mr * 1.9f
                        val dir = if (moonEph.phase <= 0.5) -1f else 1f
                        drawCircle(Color(0xFF061024), mr * 0.98f, Offset(mc.x + dir * shift, mc.y))
                    }
                }
                for (lbl in activeLabels) {
                    val a = if (isStill) 1f else lbl.alphaAt(animNowMs, scheduler.fadeMs)
                    if (a <= 0.01f) continue
                    val tint = Color(lbl.tintArgb); val sc = Offset(lbl.starX, lbl.starY)
                    drawCircle(tint.copy(alpha = 0.44f * a), radius = 7.5.dp.toPx(), center = sc, style = Stroke(1.dp.toPx()))
                    val nx = lbl.starX.coerceIn(lbl.rect.left, lbl.rect.right); val ny = lbl.starY.coerceIn(lbl.rect.top, lbl.rect.bottom)
                    val dx = nx - lbl.starX; val dy = ny - lbl.starY; val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                    if (dist > 9f * density) {
                        val sp = 8f * density / dist; val ep = 3f * density / dist
                        drawLine(Color.White.copy(alpha = 0.30f * a), Offset(lbl.starX + dx * sp, lbl.starY + dy * sp), Offset(nx - dx * ep, ny - dy * ep), strokeWidth = 0.9.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
            }

            val cardOff = skyR + 14f * density
            listOf(Triple("N", cx, cy - cardOff), Triple("E", cx - cardOff, cy), Triple("S", cx, cy + cardOff), Triple("W", cx + cardOff, cy)).forEach { (dir, px, py) ->
                if (px in 6f..(canvasW - 6f) && py in 6f..(canvasH - 6f)) {
                    Text(
                        dir, style = TvType.eyebrow.copy(fontSize = 11.sp), color = TvColors.InkMuted.copy(alpha = 0.72f),
                        modifier = Modifier.offset { IntOffset((px - 5f * density).roundToInt(), (py - 7f * density).roundToInt()) },
                    )
                }
            }

            val labelShadow = remember { Shadow(Color(0xE602050D), Offset(0f, 1.5f), blurRadius = 6f) }
            activeLabels.forEach { lbl ->
                val a = if (isStill) 1f else lbl.alphaAt(animNowMs, scheduler.fadeMs)
                if (a > 0.01f) {
                    Column(Modifier.offset { IntOffset(lbl.rect.left.roundToInt(), lbl.rect.top.roundToInt()) }.graphicsLayer { alpha = a }) {
                        Text(lbl.name, style = TvType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 15.sp, shadow = labelShadow), color = Color(lbl.tintArgb).copy(alpha = 0.96f), maxLines = 1, softWrap = false)
                        Text(lbl.subtitle, style = TvType.eyebrow.copy(fontSize = 11.sp, letterSpacing = 0.4.sp, lineHeight = 12.sp, shadow = labelShadow), color = Color(0xFFA8B9D6).copy(alpha = 0.78f), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

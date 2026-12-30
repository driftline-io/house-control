package com.houseconsole.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.sin

/** Cardinal clock-face anchor ports (12, 3, 6, 9 o'clock) on a circular energy node. */
enum class CardinalPort { TOP_12, RIGHT_3, BOTTOM_6, LEFT_9 }

fun cardinalPortOffset(center: Offset, radius: Float, port: CardinalPort): Offset = when (port) {
    CardinalPort.TOP_12 -> Offset(center.x, center.y - radius)
    CardinalPort.RIGHT_3 -> Offset(center.x + radius, center.y)
    CardinalPort.BOTTOM_6 -> Offset(center.x, center.y + radius)
    CardinalPort.LEFT_9 -> Offset(center.x - radius, center.y)
}

internal fun cubicBezierPoint(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t
    val x = uuu * p0.x + 3f * uu * t * p1.x + 3f * u * tt * p2.x + ttt * p3.x
    val y = uuu * p0.y + 3f * uu * t * p1.y + 3f * u * tt * p2.y + ttt * p3.y
    return Offset(x, y)
}

internal fun lerpColor(a: Color, b: Color, t: Float): Color {
    val f = t.coerceIn(0f, 1f)
    return Color(
        red = a.red + (b.red - a.red) * f,
        green = a.green + (b.green - a.green) * f,
        blue = a.blue + (b.blue - a.blue) * f,
        alpha = a.alpha + (b.alpha - a.alpha) * f,
    )
}

@Composable
internal fun AmbientEnergyStatPill(
    label: String,
    value: String,
    accent: Color,
    bg: Color,
    border: Color,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Text(label, style = WcType.label.copy(fontSize = 10.5.sp), color = Color(0xFF9D9B95))
        Text(value, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFFE6E8EB))
    }
}

@Composable
internal fun AmbientEnergyOrbitalNode(
    center: Offset,
    diameter: Dp,
    density: Float,
    accent: Color,
    icon: ImageVector,
    label: String,
    primary: String,
    secondary: String?,
    wide: Boolean,
    ringFraction: Float? = null,
    active: Boolean = true,
) {
    val halfPx = (diameter.value * density) * 0.5f
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val animatedRing by animateFloatAsState(
        targetValue = (ringFraction ?: 0f).coerceIn(0f, 1f),
        animationSpec = if (isStill) androidx.compose.animation.core.snap() else Motion.SpringSettle,
        label = "orbital_ring_${label}",
    )
    Box(
        modifier = Modifier
            .offset { IntOffset((center.x - halfPx).kotlinRound(), (center.y - halfPx).kotlinRound()) }
            .size(diameter),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 3.dp.toPx()
            val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF0E1626).copy(alpha = 0.94f),
                        Color(0xFF070C16).copy(alpha = 0.96f),
                    ),
                ),
            )
            drawCircle(
                color = if (active) accent.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.10f),
                style = Stroke(width = 1.4.dp.toPx()),
            )
            if (ringFraction != null) {
                drawArc(
                    color = Color.White.copy(alpha = 0.08f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedRing.coerceIn(0.02f, 1f),
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = if (diameter < 64.dp) 4.dp else 8.dp),
        ) {
            Icon(
                icon,
                contentDescription = label,
                tint = if (active) accent else Color(0xFF63625D),
                modifier = Modifier.size(
                    when {
                        diameter >= 110.dp -> 22.dp
                        diameter >= 72.dp -> 17.dp
                        else -> 13.dp
                    },
                ),
            )
            Spacer(Modifier.height(if (diameter < 64.dp) 1.dp else 2.dp))
            Text(
                if (diameter < 72.dp) primary.replace(" kW", "k").replace(" W", "W") else primary,
                style = WcType.headlineSm.copy(
                    fontSize = when {
                        diameter >= 120.dp -> 21.sp
                        diameter >= 100.dp -> 18.sp
                        diameter >= 72.dp -> 14.5.sp
                        else -> 10.sp
                    },
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp,
                    fontFeatureSettings = "tnum",
                ),
                color = Color(0xFFF4F5F7),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
            if (diameter >= 58.dp) {
                if (!secondary.isNullOrBlank()) {
                    Text(
                        secondary,
                        style = WcType.label.copy(fontSize = if (diameter < 72.dp) 7.5.sp else if (wide) 10.sp else 9.sp),
                        color = if (active) accent.copy(alpha = 0.92f) else Color(0xFF63625D),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        label.uppercase(),
                        style = WcType.label.copy(fontSize = if (diameter < 72.dp) 7.5.sp else if (wide) 9.5.sp else 8.5.sp, letterSpacing = 0.8.sp),
                        color = Color(0xFF9D9B95),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun AmbientEnergyConduitCanvas(
    conduitFrameTick: () -> Long,
    breathe: () -> Float,
    wideLandscape: Boolean,
    density: Float,
    rx: Float,
    ryTop: Float,
    hPx: Float,
    nodeRadiusPx: Float,
    homeRadiusPx: Float,
    pHome: Offset,
    pSolar: Offset,
    pBat: Offset,
    pGrid: Offset,
    pEv: Offset,
    showEvNode: Boolean,
    solar: Double,
    headlineTone: Color,
    colSolar: Color,
    colHome: Color,
    colEv: Color,
    flows: AmbientEnergyFlows,
    conduitAnimator: EnergyConduitAnimator,
    enReduced: Boolean,
) {
    val reusableGuidePath = remember { Path() }
    val reusableSubPath = remember { Path() }
    val guideDashEffect = remember(density) { PathEffect.dashPathEffect(floatArrayOf(5f * density, 9f * density)) }
    Canvas(Modifier.fillMaxSize()) {
        val activeFrame = conduitFrameTick()
        val pulse = 0.5f + 0.5f * sin(breathe().toDouble()).toFloat()

        val guideR = if (wideLandscape) minOf(rx * 0.68f, hPx * 0.42f) else minOf(rx, ryTop)
        drawCircle(
            color = Color.White.copy(alpha = 0.045f),
            radius = guideR,
            center = pHome,
            style = Stroke(width = 1.dp.toPx(), pathEffect = guideDashEffect),
        )
        val homeHaloR = homeRadiusPx * (1.42f + 0.08f * pulse)
        drawCircle(
            brush = Brush.radialGradient(colors = listOf(headlineTone.copy(alpha = 0.22f), Color.Transparent), center = pHome, radius = homeHaloR),
            radius = homeHaloR,
            center = pHome,
        )
        if (solar > 0.05) {
            val sunBoost = (solar / 6.0).toFloat().coerceIn(0.25f, 1.0f)
            val sunHaloR = nodeRadiusPx * (1.45f + 0.25f * sunBoost + 0.06f * pulse)
            drawCircle(
                brush = Brush.radialGradient(colors = listOf(colSolar.copy(alpha = 0.28f * sunBoost), Color.Transparent), center = pSolar, radius = sunHaloR),
                radius = sunHaloR,
                center = pSolar,
            )
        }

        fun drawConduit(
            id: EnergyConduitId,
            from: Offset,
            to: Offset,
            ctrl1: Offset,
            ctrl2: Offset,
            startCol: Color,
            endCol: Color,
            drawDormantGuide: Boolean = true,
        ) {
            if (activeFrame < 0L) return
            if (drawDormantGuide) {
                reusableGuidePath.rewind()
                reusableGuidePath.moveTo(from.x, from.y)
                reusableGuidePath.cubicTo(ctrl1.x, ctrl1.y, ctrl2.x, ctrl2.y, to.x, to.y)
                drawPath(
                    path = reusableGuidePath,
                    color = Color.White.copy(alpha = 0.065f),
                    style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 7.dp.toPx()))),
                )
            }
            val ch = conduitAnimator.channel(id)
            if (!ch.hasVisibleState) return
            val lineBrush = Brush.linearGradient(colors = listOf(startCol, endCol), start = from, end = to)
            val glowBrush = Brush.linearGradient(colors = listOf(startCol.copy(alpha = 0.22f), endCol.copy(alpha = 0.22f)), start = from, end = to)

            for (seg in ch.segments) {
                val span = seg.headT - seg.tailT
                if (span <= 0.002f) continue
                val sub = sliceCubicBezier(from, ctrl1, ctrl2, to, seg.tailT, seg.headT)
                reusableSubPath.rewind()
                reusableSubPath.moveTo(sub.p0.x, sub.p0.y)
                reusableSubPath.cubicTo(sub.c1.x, sub.c1.y, sub.c2.x, sub.c2.y, sub.p3.x, sub.p3.y)
                val intensity = seg.intensity
                val coreW = (1.5f + 2.5f * intensity).dp.toPx()
                val glowW = coreW * 3.4f
                drawPath(
                    path = reusableSubPath,
                    brush = glowBrush,
                    alpha = (0.64f + 0.55f * intensity).coerceIn(0.4f, 1f),
                    style = Stroke(width = glowW, cap = StrokeCap.Round),
                )
                drawPath(path = reusableSubPath, brush = lineBrush, style = Stroke(width = coreW, cap = StrokeCap.Round))
                if (seg.headT < 0.995f) {
                    val tipCol = lerpColor(startCol, endCol, seg.headT)
                    drawCircle(tipCol.copy(alpha = 0.34f), radius = coreW * 2.1f, center = sub.p3)
                }
            }

            val pinR = 2.6.dp.toPx()
            val srcPin = ch.sourcePinAlpha()
            if (srcPin > 0.01f) {
                drawCircle(startCol.copy(alpha = 0.45f * srcPin), radius = pinR * 1.9f, center = from)
                drawCircle(startCol.copy(alpha = srcPin), radius = pinR, center = from)
            }
            val dstPin = ch.destPinAlpha()
            if (dstPin > 0.01f) {
                drawCircle(endCol.copy(alpha = 0.45f * dstPin), radius = pinR * 1.9f, center = to)
                drawCircle(endCol.copy(alpha = dstPin), radius = pinR, center = to)
            }

            if (enReduced) {
                for (ct in floatArrayOf(0.35f, 0.65f)) {
                    val p0 = cubicBezierPoint(from, ctrl1, ctrl2, to, (ct - 0.02f).coerceAtLeast(0f))
                    val p1 = cubicBezierPoint(from, ctrl1, ctrl2, to, (ct + 0.02f).coerceAtMost(1f))
                    val mid = cubicBezierPoint(from, ctrl1, ctrl2, to, ct)
                    val ang = kotlin.math.atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())
                    val len = 6.dp.toPx()
                    reusableSubPath.rewind()
                    reusableSubPath.moveTo(mid.x - (kotlin.math.cos(ang - 0.55) * len).toFloat(), mid.y - (kotlin.math.sin(ang - 0.55) * len).toFloat())
                    reusableSubPath.lineTo(mid.x, mid.y)
                    reusableSubPath.lineTo(mid.x - (kotlin.math.cos(ang + 0.55) * len).toFloat(), mid.y - (kotlin.math.sin(ang + 0.55) * len).toFloat())
                    drawPath(reusableSubPath, Color.White.copy(alpha = 0.88f), style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round))
                }
            } else for (p in ch.particles) {
                val headR = (2.6f + 1.8f * p.intensity).dp.toPx()
                val trailStep = (0.014f + 0.012f * p.intensity).coerceAtMost(0.024f)
                var minTrailT = 0f
                for (seg in ch.segments) {
                    if (p.t >= seg.tailT - 0.03f && p.t <= seg.headT + 0.03f) {
                        minTrailT = seg.tailT
                        break
                    }
                }
                for (step in 3 downTo 0) {
                    val tt = (p.t - step * trailStep).coerceIn(minTrailT, 1f)
                    val pt = cubicBezierPoint(from, ctrl1, ctrl2, to, tt)
                    val col = lerpColor(startCol, endCol, tt)
                    val fade = (1f - step * 0.24f)
                    val edgeFade = (minOf(tt, 1f - tt) * 8f).coerceIn(0f, 1f)
                    val a = fade * edgeFade
                    if (a <= 0.01f) continue
                    if (step == 0) {
                        drawCircle(col.copy(alpha = 0.36f * a), radius = headR * 2.4f, center = pt)
                        drawCircle(Color.White.copy(alpha = 0.94f * a), radius = headR * 0.72f, center = pt)
                    } else {
                        drawCircle(col.copy(alpha = 0.55f * a), radius = headR * (0.82f - step * 0.16f), center = pt)
                    }
                }
            }
        }

        fun drawCardinalCurve(
            id: EnergyConduitId,
            fromCenter: Offset,
            fromR: Float,
            fromPort: CardinalPort,
            toCenter: Offset,
            toR: Float,
            toPort: CardinalPort,
            startCol: Color,
            endCol: Color,
            drawDormantGuide: Boolean = true,
        ) {
            val from = cardinalPortOffset(fromCenter, fromR, fromPort)
            val to = cardinalPortOffset(toCenter, toR, toPort)
            val fromHoriz = fromPort == CardinalPort.LEFT_9 || fromPort == CardinalPort.RIGHT_3
            val toHoriz = toPort == CardinalPort.LEFT_9 || toPort == CardinalPort.RIGHT_3
            val (c1, c2) = when {
                fromHoriz && !toHoriz -> {
                    val k = 0.552f
                    val dySign = if (toPort == CardinalPort.TOP_12) -1f else 1f
                    val dy = kotlin.math.abs(to.y - from.y).coerceAtLeast(18f * density)
                    Offset(from.x + (to.x - from.x) * k, from.y) to Offset(to.x, to.y + dySign * dy * k)
                }
                !fromHoriz && toHoriz -> {
                    val k = 0.552f
                    val dySign = if (fromPort == CardinalPort.BOTTOM_6) 1f else -1f
                    val dy = kotlin.math.abs(to.y - from.y).coerceAtLeast(18f * density)
                    Offset(from.x, from.y + dySign * dy * k) to Offset(to.x + (from.x - to.x) * k, to.y)
                }
                fromHoriz && toHoriz -> {
                    val midX = (from.x + to.x) * 0.5f
                    Offset(midX, from.y) to Offset(midX, to.y)
                }
                else -> {
                    val midY = (from.y + to.y) * 0.5f
                    Offset(from.x, midY) to Offset(to.x, midY)
                }
            }
            drawConduit(id, from, to, c1, c2, startCol, endCol, drawDormantGuide)
        }

        if (wideLandscape) {
            drawCardinalCurve(EnergyConduitId.SOLAR_HOME, pSolar, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, colSolar, colHome)
            drawCardinalCurve(EnergyConduitId.SOLAR_BATTERY, pSolar, nodeRadiusPx, CardinalPort.BOTTOM_6, pBat, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF2FD494))
            drawCardinalCurve(
                EnergyConduitId.SOLAR_GRID, pSolar, nodeRadiusPx, CardinalPort.RIGHT_3, pGrid, nodeRadiusPx,
                if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.TOP_12, colSolar, Color(0xFF9387F7),
            )
            drawCardinalCurve(EnergyConduitId.BATTERY_HOME, pBat, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, Color(0xFF2BC4B2), colHome)
            drawCardinalCurve(EnergyConduitId.GRID_HOME, pGrid, nodeRadiusPx, CardinalPort.LEFT_9, pHome, homeRadiusPx, CardinalPort.RIGHT_3, Color(0xFF4DB6F2), colHome)
            if (flows.gridToBattery > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.GRID_BATTERY)) {
                drawCardinalCurve(
                    EnergyConduitId.GRID_BATTERY, pGrid, nodeRadiusPx, if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.BOTTOM_6,
                    pBat, nodeRadiusPx, CardinalPort.RIGHT_3, Color(0xFF4DB6F2), Color(0xFF2FD494), drawDormantGuide = false,
                )
            }
            if (flows.batteryToGrid > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.BATTERY_GRID)) {
                drawCardinalCurve(
                    EnergyConduitId.BATTERY_GRID, pBat, nodeRadiusPx, CardinalPort.RIGHT_3,
                    pGrid, nodeRadiusPx, if (showEvNode) CardinalPort.LEFT_9 else CardinalPort.BOTTOM_6, Color(0xFF2BC4B2), Color(0xFF9387F7), drawDormantGuide = false,
                )
            }
            if (showEvNode) {
                drawCardinalCurve(EnergyConduitId.HOME_EV, pHome, homeRadiusPx, CardinalPort.RIGHT_3, pEv, nodeRadiusPx, CardinalPort.LEFT_9, colHome, colEv)
            }
        } else {
            drawCardinalCurve(EnergyConduitId.SOLAR_HOME, pSolar, nodeRadiusPx, CardinalPort.BOTTOM_6, pHome, homeRadiusPx, CardinalPort.TOP_12, colSolar, colHome)
            drawCardinalCurve(EnergyConduitId.SOLAR_BATTERY, pSolar, nodeRadiusPx, CardinalPort.LEFT_9, pBat, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF2FD494))
            drawCardinalCurve(EnergyConduitId.SOLAR_GRID, pSolar, nodeRadiusPx, CardinalPort.RIGHT_3, pGrid, nodeRadiusPx, CardinalPort.TOP_12, colSolar, Color(0xFF9387F7))
            drawCardinalCurve(EnergyConduitId.BATTERY_HOME, pBat, nodeRadiusPx, CardinalPort.RIGHT_3, pHome, homeRadiusPx, CardinalPort.LEFT_9, Color(0xFF2BC4B2), colHome)
            drawCardinalCurve(EnergyConduitId.GRID_HOME, pGrid, nodeRadiusPx, CardinalPort.LEFT_9, pHome, homeRadiusPx, CardinalPort.RIGHT_3, Color(0xFF4DB6F2), colHome)

            val gSix = cardinalPortOffset(pGrid, nodeRadiusPx, CardinalPort.BOTTOM_6)
            val bSix = cardinalPortOffset(pBat, nodeRadiusPx, CardinalPort.BOTTOM_6)
            val archDipY = if (showEvNode) {
                val gapY = ((pHome.y + homeRadiusPx) + (pEv.y - nodeRadiusPx)) * 0.5f
                ((gapY - 0.25f * gSix.y) / 0.75f).coerceAtLeast(gSix.y + 18f * density)
            } else {
                (gSix.y + ryTop * 0.78f).coerceAtMost(hPx - 8f * density)
            }
            if (flows.gridToBattery > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.GRID_BATTERY)) {
                drawConduit(EnergyConduitId.GRID_BATTERY, gSix, bSix, Offset(gSix.x, archDipY), Offset(bSix.x, archDipY), Color(0xFF4DB6F2), Color(0xFF2FD494), drawDormantGuide = false)
            }
            if (flows.batteryToGrid > 0.05 || conduitAnimator.hasVisibleState(EnergyConduitId.BATTERY_GRID)) {
                drawConduit(EnergyConduitId.BATTERY_GRID, bSix, gSix, Offset(bSix.x, archDipY), Offset(gSix.x, archDipY), Color(0xFF2BC4B2), Color(0xFF9387F7), drawDormantGuide = false)
            }
            if (showEvNode) {
                drawCardinalCurve(EnergyConduitId.HOME_EV, pHome, homeRadiusPx, CardinalPort.BOTTOM_6, pEv, nodeRadiusPx, CardinalPort.TOP_12, colHome, colEv)
            }
        }
    }
}

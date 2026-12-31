package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricCar
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.house
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
internal fun EnergyFlowCard(x: EnergyNow) {
    val t = LocalWc.current
    val solar = pos(x.solarKw)
    val load = pos(x.loadKw)
    val batChg = pos(x.batteryKw)
    val batDis = pos(x.batteryKw?.let { -it })
    val gridIn = pos(x.importKw)
    val gridOut = pos(x.exportKw)
    val selfPctVal = x.liveSelfPowered ?: x.selfPowered
    val liveSelf = selfPctVal ?: 0
    val badgeColor by animateColorAsState(
        when {
            liveSelf >= 95 -> COL_BATTERY
            liveSelf >= 50 -> COL_SOLAR
            else -> COL_GRID
        },
        tween(550, easing = FastOutSlowInEasing),
        label = "selfBadgeCol",
    )
    val batCol by animateColorAsState(
        if (batDis > 0.03) COL_BAT_OUT else COL_BATTERY,
        tween(550, easing = FastOutSlowInEasing),
        label = "batFlowCol",
    )
    val animSoc by animateFloatAsState(
        ((x.soc ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f),
        tween(650, easing = FastOutSlowInEasing),
        label = "flowSoc",
    )

    val dashPhaseState = if (LocalReducedMotion.current) null else rememberInfiniteTransition(label = "sankey").animateFloat(0f, 1f, infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart), label = "sankeyDash")

    WcCard(padding = 20.dp) {
        // Header + pill badge
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Bolt, null, tint = COL_SOLAR, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Energy flow",
                style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selfPctVal != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeColor.copy(alpha = if (t.dark) 0.18f else 0.14f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        "$selfPctVal% self-powered",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 3 top stat tiles: Solar, Battery, House
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val narrow = maxWidth < 380.dp
            val numSize = if (maxWidth < 330.dp) 18.sp else if (narrow) 21.sp else 24.sp
            val padH = if (narrow) 8.dp else 12.dp
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Solar tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.SolarPower, null, tint = COL_SOLAR, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Solar", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    val (sv, su) = powerParts(solar)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(sv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), COL_SOLAR)
                        if (su.isNotEmpty()) Text(" $su", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(if (solar > 0.05) "generating" else "idle", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                // Battery tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.BatteryChargingFull, null, tint = COL_BATTERY, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Battery", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!narrow) x.soc?.let { Text("${it.roundToInt()}%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false) }
                    }
                    Spacer(Modifier.height(6.dp))
                    val batVal = if (batChg > 0.03) batChg else if (batDis > 0.03) batDis else 0.0
                    val (bv, bu) = powerParts(batVal)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(bv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), batCol)
                        if (bu.isNotEmpty()) Text(" $bu", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    val batStatus = when {
                        batChg > 0.05 -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · chg" else "charging"
                        batDis > 0.05 -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · out" else "discharging"
                        else -> if (narrow && x.soc != null) "${x.soc.roundToInt()}% · idle" else "idle"
                    }
                    AnimatedContent(
                        targetState = batStatus,
                        transitionSpec = { (fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 3 }) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 3 }) },
                        label = "batStatusAnim",
                    ) { txt ->
                        Text(txt, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(t.border)) {
                        Box(Modifier.fillMaxWidth(animSoc).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(batCol))
                    }
                }

                // House tile
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = padH, vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Home, null, tint = COL_HOUSE, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("House", style = WcType.bodySm.copy(fontSize = if (narrow) 12.sp else 13.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    val (hv, hu) = powerParts(load)
                    Row(verticalAlignment = Alignment.Bottom) {
                        TweenText(hv, WcType.headlineMd.copy(fontWeight = FontWeight.Bold, fontSize = numSize), COL_HOUSE)
                        if (hu.isNotEmpty()) Text(" $hu", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                    val gridNoteText = when {
                        gridOut > 0.04 -> if (narrow) "↑ ${powerText(gridOut)}" else "exporting ${powerText(gridOut)}"
                        gridIn > 0.04 -> if (narrow) "↓ ${powerText(gridIn)}" else "importing ${powerText(gridIn)}"
                        else -> "balanced"
                    }
                    val gridNoteCol by animateColorAsState(
                        when {
                            gridOut > 0.04 -> COL_EXPORT
                            gridIn > 0.04 -> COL_GRID
                            else -> t.inkDim
                        },
                        tween(500, easing = FastOutSlowInEasing),
                        label = "gridNoteCol",
                    )
                    AnimatedContent(
                        targetState = gridNoteText,
                        transitionSpec = { (fadeIn(tween(320)) + slideInVertically(tween(320)) { it / 3 }) togetherWith (fadeOut(tween(220)) + slideOutVertically(tween(220)) { -it / 3 }) },
                        label = "gridNoteAnim",
                    ) { txt ->
                        Text(txt, style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = gridNoteCol, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // Sankey flow canvas
        SankeyDiagram(
            solar = solar,
            batDis = batDis,
            gridIn = gridIn,
            house = load,
            batChg = batChg,
            gridOut = gridOut,
            dashPhaseState = dashPhaseState,
        )
    }
}

internal data class SankeyNode(val label: String, val kw: Double, val color: Color, val presence: Float)

@Composable
internal fun SankeyDiagram(
    solar: Double,
    batDis: Double,
    gridIn: Double,
    house: Double,
    batChg: Double,
    gridOut: Double,
    dashPhaseState: State<Float>?,
) {
    val t = LocalWc.current
    val ribbonPath = remember { Path() }
    val animSpec = tween<Float>(650, easing = FastOutSlowInEasing)
    val aSolar by animateFloatAsState(solar.toFloat(), animSpec, label = "sSolar")
    val aBatDis by animateFloatAsState(batDis.toFloat(), animSpec, label = "sBatDis")
    val aGridIn by animateFloatAsState(gridIn.toFloat(), animSpec, label = "sGridIn")
    val aHouse by animateFloatAsState(house.toFloat(), animSpec, label = "sHouse")
    val aBatChg by animateFloatAsState(batChg.toFloat(), animSpec, label = "sBatChg")
    val aGridOut by animateFloatAsState(gridOut.toFloat(), animSpec, label = "sGridOut")

    fun presence(v: Float): Float = (v / 0.06f).coerceIn(0f, 1f)

    val sources = buildList {
        if (aSolar > 0.005f) add(SankeyNode("Solar", aSolar.toDouble(), COL_SOLAR, presence(aSolar)))
        if (aBatDis > 0.005f) add(SankeyNode("Battery", aBatDis.toDouble(), COL_BAT_OUT, presence(aBatDis)))
        if (aGridIn > 0.005f) add(SankeyNode("Grid", aGridIn.toDouble(), COL_GRID, presence(aGridIn)))
    }
    val sinks = buildList {
        if (aHouse > 0.005f) add(SankeyNode("House", aHouse.toDouble(), COL_HOUSE, presence(aHouse)))
        if (aBatChg > 0.005f) add(SankeyNode("Battery", aBatChg.toDouble(), COL_BATTERY, presence(aBatChg)))
        if (aGridOut > 0.005f) add(SankeyNode("Export", aGridOut.toDouble(), COL_EXPORT, presence(aGridOut)))
    }

    if (sources.isEmpty() || sinks.isEmpty()) {
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            Text("No active power flow", style = WcType.bodySm, color = t.inkDim)
        }
        return
    }

    val totalIn = sources.sumOf { it.kw }.coerceAtLeast(0.05)
    val totalOut = sinks.sumOf { it.kw }.coerceAtLeast(0.05)
    val scale = max(totalIn, totalOut)

    Box(Modifier.fillMaxWidth().height(190.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            val barW = 8.dp.toPx()
            val gap = 8.dp.toPx()
            val topPad = 4.dp.toPx()
            val usableH = size.height - topPad * 2
            val xL = barW
            val xR = size.width - barW

            // Compute vertical spans smoothly scaled by presence so appearing/disappearing nodes never pop
            val srcGapSum = sources.drop(1).sumOf { (gap * it.presence).toDouble() }.toFloat()
            val snkGapSum = sinks.drop(1).sumOf { (gap * it.presence).toDouble() }.toFloat()
            val srcAvail = (usableH - srcGapSum).coerceAtLeast(24f)
            val snkAvail = (usableH - snkGapSum).coerceAtLeast(24f)

            val srcRects = mutableListOf<Triple<SankeyNode, Float, Float>>()
            var y = topPad
            for ((idx, s) in sources.withIndex()) {
                if (idx > 0) y += gap * s.presence
                val h = max(14.dp.toPx() * s.presence, (s.kw / scale * srcAvail).toFloat())
                srcRects += Triple(s, y, y + h)
                y += h
            }
            val srcEnd = srcRects.last().third
            if (srcEnd > size.height - topPad) {
                val k = (size.height - topPad * 2) / (srcEnd - topPad)
                for (i in srcRects.indices) {
                    val (n, y0, y1) = srcRects[i]
                    srcRects[i] = Triple(n, topPad + (y0 - topPad) * k, topPad + (y1 - topPad) * k)
                }
            }

            val snkRects = mutableListOf<Triple<SankeyNode, Float, Float>>()
            y = topPad
            for ((idx, s) in sinks.withIndex()) {
                if (idx > 0) y += gap * s.presence
                val h = max(14.dp.toPx() * s.presence, (s.kw / scale * snkAvail).toFloat())
                snkRects += Triple(s, y, y + h)
                y += h
            }
            val snkEnd = snkRects.last().third
            if (snkEnd > size.height - topPad) {
                val k = (size.height - topPad * 2) / (snkEnd - topPad)
                for (i in snkRects.indices) {
                    val (n, y0, y1) = snkRects[i]
                    snkRects[i] = Triple(n, topPad + (y0 - topPad) * k, topPad + (y1 - topPad) * k)
                }
            }

            val srcCursor = srcRects.map { it.second }.toMutableList()
            val snkCursor = snkRects.map { it.second }.toMutableList()
            val srcRem = sources.map { it.kw }.toMutableList()
            val snkRem = sinks.map { it.kw }.toMutableList()

            val alpha = if (t.dark) 0.42f else 0.30f
            val dotAlpha = if (t.dark) 0.55f else 0.45f
            val cx1 = xL + (xR - xL) * 0.42f
            val cx2 = xL + (xR - xL) * 0.58f

            for (si in sources.indices) {
                val srcH = srcRects[si].third - srcRects[si].second
                for (ti in sinks.indices) {
                    if (srcRem[si] <= 0.002 || snkRem[ti] <= 0.002) continue
                    val flow = min(srcRem[si], snkRem[ti])
                    srcRem[si] -= flow
                    snkRem[ti] -= flow

                    val dhL = (flow / sources[si].kw * srcH).toFloat()
                    val snkH = snkRects[ti].third - snkRects[ti].second
                    val dhR = (flow / sinks[ti].kw * snkH).toFloat()

                    val ly0 = srcCursor[si]; val ly1 = ly0 + dhL
                    val ry0 = snkCursor[ti]; val ry1 = ry0 + dhR
                    srcCursor[si] = ly1
                    snkCursor[ti] = ry1

                    val pFade = min(sources[si].presence, sinks[ti].presence)
                    ribbonPath.reset()
                    ribbonPath.apply {
                        moveTo(xL, ly0)
                        cubicTo(cx1, ly0, cx2, ry0, xR, ry0)
                        lineTo(xR, ry1)
                        cubicTo(cx2, ry1, cx1, ly1, xL, ly1)
                        close()
                    }
                    drawPath(
                        ribbonPath,
                        brush = Brush.horizontalGradient(
                            colors = listOf(sources[si].color.copy(alpha = alpha * pFade), sinks[ti].color.copy(alpha = alpha * pFade)),
                            startX = xL,
                            endX = xR,
                        ),
                    )

                    val midL = (ly0 + ly1) / 2f
                    val midR = (ry0 + ry1) / 2f
                    val dotCount = 12
                    val dashPhase = dashPhaseState?.value ?: 0f
                    val dotR = 2.dp.toPx() * pFade
                    if (dotR > 0.5f) {
                        for (d in 0 until dotCount) {
                            val u = ((d.toFloat() + dashPhase) / dotCount).coerceIn(0f, 1f)
                            val inv = 1f - u
                            val px = inv * inv * inv * xL + 3 * inv * inv * u * cx1 + 3 * inv * u * u * cx2 + u * u * u * xR
                            val py = inv * inv * inv * midL + 3 * inv * inv * u * midL + 3 * inv * u * u * midR + u * u * u * midR
                            drawCircle(Color.White.copy(alpha = dotAlpha * pFade), radius = dotR, center = Offset(px, py))
                        }
                    }
                }
            }

            for ((node, y0, y1) in srcRects) {
                val h = y1 - y0
                if (h > 1f) drawRoundRect(
                    color = node.color.copy(alpha = node.presence),
                    topLeft = Offset(0f, y0),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
            for ((node, y0, y1) in snkRects) {
                val h = y1 - y0
                if (h > 1f) drawRoundRect(
                    color = node.color.copy(alpha = node.presence),
                    topLeft = Offset(xR, y0),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }

        // Overlay labels on left (sources) and right (sinks) with smooth fade + size animation
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 10.dp).animateContentSize(tween(420, easing = FastOutSlowInEasing)),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in sources) {
                Row(
                    Modifier.graphicsLayer { alpha = s.presence }
                        .clip(RoundedCornerShape(6.dp)).background(t.surface.copy(alpha = 0.82f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp), color = t.ink, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(4.dp))
                    Text(powerText(s.kw), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 10.dp).animateContentSize(tween(420, easing = FastOutSlowInEasing)),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in sinks) {
                Row(
                    Modifier.graphicsLayer { alpha = s.presence }
                        .clip(RoundedCornerShape(6.dp)).background(t.surface.copy(alpha = 0.82f)).padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 11.sp), color = t.ink, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(4.dp))
                    Text(powerText(s.kw), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 2. HOME BATTERY CARD                                                       */
/* -------------------------------------------------------------------------- */

package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.ha.Entity
import java.time.Instant
import kotlin.math.roundToInt

/** Compact pill strip selecting HA `transition` fade time (`Instant · 1s · 3s · 10s · 45s`). */
@Composable
fun LightFadeBar(
    fadeSec: Int,
    onSelectFade: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "fade_lbl") {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 2.dp)) {
                MdiIcon("clock-outline", t.inkMuted, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    "FADE",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkMuted,
                )
            }
        }
        items(LightDynamics.FADE_PRESETS_SEC, key = { "fd_$it" }) { sec ->
            val sel = sec == fadeSec
            val fg = if (sel) t.onLights else t.inkMuted
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (sel) t.lights else t.surface)
                    .border(1.dp, if (sel) t.lights else t.border, RoundedCornerShape(50))
                    .clickable { onSelectFade(sec) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    LightDynamics.fadeLabel(sec),
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = fg,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Compact circadian warmth & daylight-harvesting card (shown only when Kelvin-capable lights exist). */
@Composable
fun CircadianLightingCard(
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    litKelvinCount: Int,
    pinnedRoomCount: Int,
    fadeSec: Int,
    onApplyCircadian: (LightDynamics.CircadianTarget, Int) -> Unit,
    onClearPins: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val nowMs = clockMinute()
    val zdt = remember(nowMs, homeZone) { Instant.ofEpochMilli(nowMs).atZone(homeZone) }
    val hourFloat = zdt.hour + zdt.minute / 60.0
    val indoorLux = remember(entities, areaOf) { LightDynamics.resolveIndoorLux(null, entities, areaOf) }
    val target = remember(hourFloat, indoorLux) {
        LightDynamics.circadianTarget(hourFloat = hourFloat, indoorLux = indoorLux)
    }
    val markerTint = remember(target.kelvin) { LightsModel.kelvinToColor(target.kelvin) }
    val appliedFade = if (fadeSec > 0) fadeSec else 10

    WcCard(modifier = modifier, padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(markerTint.copy(alpha = if (t.dark) 0.22f else 0.20f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("white-balance-sunny", cohesiveIconTint(t, markerTint), Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Circadian · ${target.phaseLabel}",
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val luxPart = target.sourceLux?.let { lx ->
                    if (target.daylightDimDeltaPct < 0) " · ${lx.roundToInt()} lx (${target.daylightDimDeltaPct}%)"
                    else " · ${lx.roundToInt()} lx"
                }.orEmpty()
                Text(
                    "${target.kelvin}K ${LightDynamics.kelvinLabel(target.kelvin)} · ${target.brightnessPct}%$luxPart",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (litKelvinCount > 0) t.lights else t.sunken)
                    .clickable(enabled = litKelvinCount > 0) { onApplyCircadian(target, appliedFade) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (litKelvinCount > 0) "Match (${LightDynamics.fadeLabel(appliedFade)})" else "None lit",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                    color = if (litKelvinCount > 0) t.onLights else t.inkDim,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(t.sunken),
        ) {
            val w = size.width
            val h = size.height
            val padY = 6.dp.toPx()
            val usableH = (h - padY * 2f).coerceAtLeast(4f)
            val path = Path()
            val steps = 48
            for (i in 0..steps) {
                val hr = (i.toDouble() / steps) * 24.0
                val pt = LightDynamics.circadianTarget(hr, indoorLux = null)
                val x = (i.toFloat() / steps) * w
                val frac = ((pt.kelvin - 2200f) / 2800f).coerceIn(0f, 1f)
                val y = padY + (1f - frac) * usableH
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            val grad = Brush.horizontalGradient(
                listOf(
                    LightsModel.kelvinToColor(2200),
                    LightsModel.kelvinToColor(3100),
                    LightsModel.kelvinToColor(5000),
                    LightsModel.kelvinToColor(3400),
                    LightsModel.kelvinToColor(2200),
                ),
            )
            drawPath(path, brush = grad, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))

            val curX = (hourFloat.toFloat() / 24f).coerceIn(0f, 1f) * w
            val curFrac = ((target.kelvin - 2200f) / 2800f).coerceIn(0f, 1f)
            val curY = padY + (1f - curFrac) * usableH
            drawCircle(color = t.surface, radius = 6.5.dp.toPx(), center = Offset(curX, curY))
            drawCircle(color = markerTint, radius = 4.5.dp.toPx(), center = Offset(curX, curY))
        }

        if (pinnedRoomCount > 0) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$pinnedRoomCount ${if (pinnedRoomCount == 1) "room" else "rooms"} manually pinned (skipped by Match)",
                    style = WcType.label.copy(fontSize = 11.sp),
                    color = t.inkMuted,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Unpin all",
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = t.accent,
                    modifier = Modifier.clickable(onClick = onClearPins).padding(start = 8.dp, top = 2.dp, bottom = 2.dp),
                )
            }
        }
    }
}

/**
 * Tactile room lighting gesture pad:
 * - Tap: toggle room on/off (with fade transition)
 * - Horizontal drag anywhere: dim `1–100%` with haptic detents (`10%`, `50%`, `100%`)
 * - Vertical drag on right warmth rail (Kelvin-capable rooms only): tune `minK ↔ maxK` smoothly
 * - Long press: open full [RoomLightsSheet] with per-bulb controls, colour swatches & effects
 */
@Composable
fun LightGesturePad(
    title: String,
    lights: List<Entity>,
    iconName: String?,
    isPinnedManual: Boolean,
    fadeSec: Int,
    onTapToggle: () -> Unit,
    onCommitBrightness: (Int) -> Unit,
    onCommitKelvin: (Int) -> Unit,
    onLongPressDetails: () -> Unit,
    onUnpin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val anyOn = lights.any { it.on }
    val anyAvailable = lights.any { it.available }
    val anyDimmable = lights.any { LightsModel.isDimmable(it) }
    val kelvinLights = remember(lights) { lights.filter { LightsModel.hasKelvin(it) } }
    val supportsKelvin = kelvinLights.isNotEmpty()
    val minK = kelvinLights.mapNotNull { it.int("min_color_temp_kelvin") }.maxOrNull() ?: 2200
    val maxK = kelvinLights.mapNotNull { it.int("max_color_temp_kelvin") }.minOrNull()?.coerceAtLeast(minK + 100) ?: 6500
    val serverPct = remember(lights) { LightsModel.averageBrightnessPct(lights) }
    val serverKelvin = remember(kelvinLights) {
        kelvinLights.filter { it.on }.mapNotNull { it.int("color_temp_kelvin") }
            .takeIf { it.isNotEmpty() }?.average()?.roundToInt() ?: 3000
    }
    val serverTint = remember(lights) { LightsModel.averageDisplayTint(lights) }

    var draggingDim by remember { mutableStateOf(false) }
    var dragStartPct by remember { mutableIntStateOf(serverPct) }
    var dragAccumX by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var livePct by remember { mutableIntStateOf(serverPct) }

    var draggingKelvin by remember { mutableStateOf(false) }
    var dragStartK by remember { mutableIntStateOf(serverKelvin) }
    var dragAccumY by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var liveK by remember { mutableIntStateOf(serverKelvin) }

    var padWidthPx by remember { mutableIntStateOf(1) }
    var padHeightPx by remember { mutableIntStateOf(1) }

    val shownPct = if (draggingDim) livePct else if (anyOn) serverPct else 0
    val shownFrac by animateFloatAsState(
        targetValue = (shownPct / 100f).coerceIn(0f, 1f),
        animationSpec = if (draggingDim) tween(0) else tween(240),
        label = "lgp_fill",
    )
    val activeTint = when {
        draggingKelvin -> LightsModel.kelvinToColor(liveK)
        else -> serverTint
    }
    val fillBase = cohesiveSliderFillColor(t, activeTint)
    val fillBg by animateColorAsState(
        targetValue = if (anyOn || draggingDim) fillBase.copy(alpha = if (t.dark) 0.30f else 0.24f) else Color.Transparent,
        animationSpec = tween(180),
        label = "lgp_bg",
    )
    val borderCol = when {
        draggingDim || draggingKelvin -> fillBase
        anyOn -> fillBase.copy(alpha = if (t.dark) 0.55f else 0.45f)
        else -> t.border
    }

    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(118.dp)
            .onSizeChanged {
                padWidthPx = it.width.coerceAtLeast(1)
                padHeightPx = it.height.coerceAtLeast(1)
            }
            .clip(shape)
            .background(t.surface)
            .border(if (draggingDim || draggingKelvin) 1.5.dp else 1.dp, borderCol, shape)
            .pointerInput(anyAvailable, onTapToggle, onLongPressDetails) {
                detectTapGestures(
                    onTap = { if (anyAvailable) onTapToggle() },
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onLongPressDetails()
                    },
                )
            }
            .pointerInput(anyAvailable, anyDimmable, serverPct) {
                if (!anyAvailable || !anyDimmable) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        draggingDim = true
                        dragStartPct = if (serverPct > 0) serverPct else 10
                        livePct = dragStartPct
                        dragAccumX = 0f
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumX += dragAmount
                        val next = LightDynamics.applyBrightnessDelta(dragStartPct, dragAccumX / padWidthPx.toFloat())
                        if (LightDynamics.crossedDetent(livePct, next) != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        livePct = next
                    },
                    onDragEnd = {
                        val commit = livePct
                        draggingDim = false
                        onCommitBrightness(commit)
                    },
                    onDragCancel = { draggingDim = false },
                )
            },
    ) {
        if (shownFrac > 0.005f) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(shownFrac)
                    .background(fillBg),
            )
        }

        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (anyOn || draggingDim) fillBase.copy(alpha = 0.22f) else t.sunken),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (iconName != null) {
                            Icon(Mdi.of(iconName), null, tint = cohesiveIconTint(t, activeTint), modifier = Modifier.size(17.dp))
                        } else {
                            MdiIcon(if (anyOn || draggingDim) "lightbulb" else "lightbulb-outline", cohesiveIconTint(t, activeTint), Modifier.size(17.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    if (isPinnedManual) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken.copy(alpha = 0.9f))
                                .clickable(onClick = onUnpin)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text("Pinned", style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted)
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val readout = when {
                        draggingKelvin -> "${liveK}K · ${LightDynamics.kelvinLabel(liveK)}"
                        draggingDim -> "$livePct % · ${LightDynamics.fadeLabel(fadeSec)}"
                        !anyAvailable -> "Unavailable"
                        anyOn && anyDimmable -> "$serverPct %" + (if (supportsKelvin) " · ${serverKelvin}K" else "")
                        anyOn -> "${lights.count { it.on }}/${lights.size} on"
                        else -> "Off · Tap"
                    }
                    Text(
                        text = readout,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (draggingDim || draggingKelvin) FontWeight.SemiBold else FontWeight.Normal),
                        color = if (draggingDim || draggingKelvin) fillBase else t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Right-edge vertical warmth scrub rail — rendered only for Kelvin-capable rooms
            if (supportsKelvin) {
                Box(
                    Modifier
                        .width(34.dp)
                        .fillMaxHeight()
                        .pointerInput(anyAvailable, serverKelvin, minK, maxK) {
                            if (!anyAvailable) return@pointerInput
                            detectVerticalDragGestures(
                                onDragStart = {
                                    draggingKelvin = true
                                    dragStartK = serverKelvin
                                    liveK = serverKelvin
                                    dragAccumY = 0f
                                },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    dragAccumY += dragAmount
                                    val upward = -dragAccumY / padHeightPx.toFloat()
                                    liveK = LightDynamics.applyKelvinDelta(dragStartK, upward, minK, maxK)
                                },
                                onDragEnd = {
                                    val commit = liveK
                                    draggingKelvin = false
                                    onCommitKelvin(commit)
                                },
                                onDragCancel = { draggingKelvin = false },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val railBrush = Brush.verticalGradient(
                        listOf(
                            LightsModel.kelvinToColor(maxK),
                            LightsModel.kelvinToColor((minK + maxK) / 2),
                            LightsModel.kelvinToColor(minK),
                        ),
                    )
                    Box(
                        Modifier
                            .width(6.dp)
                            .fillMaxHeight(0.68f)
                            .clip(CircleShape)
                            .background(railBrush)
                            .border(0.5.dp, t.border, CircleShape),
                    )
                    val kFrac = ((if (draggingKelvin) liveK else serverKelvin) - minK).toFloat() / (maxK - minK).coerceAtLeast(1)
                    val alignBias = (1f - kFrac.coerceIn(0f, 1f)) * 2f - 1f
                    Box(
                        Modifier
                            .fillMaxHeight(0.68f)
                            .width(14.dp),
                        contentAlignment = androidx.compose.ui.BiasAlignment(0f, alignBias),
                    ) {
                        Box(
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(t.surface)
                                .border(2.dp, LightsModel.kelvinToColor(if (draggingKelvin) liveK else serverKelvin), CircleShape),
                        )
                    }
                }
            }
        }
    }
}

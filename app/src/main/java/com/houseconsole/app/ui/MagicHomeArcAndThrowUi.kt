package com.houseconsole.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HousePulseEngine
import com.houseconsole.app.core.LightDynamics
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun HorizonSunArcControl(
    hourFloat: Double,
    onScrubHour: (Double) -> Unit,
    onCommitHour: (Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var commitTick by remember { mutableIntStateOf(0) }
    var liveHour by remember(hourFloat) { mutableFloatStateOf(hourFloat.toFloat().coerceIn(0f, 24f)) }
    val target = remember(liveHour) { LightDynamics.circadianTarget(liveHour.toDouble(), indoorLux = null) }
    val sunColor = remember(target.kelvin) { LightsModel.kelvinToColor(target.kelvin) }

    val hh = liveHour.toInt().coerceIn(0, 23)
    val mm = ((liveHour - hh) * 60f).roundToInt().coerceIn(0, 59)
    val timeLabel = "%02d:%02d".format(hh, mm)
    val detents = remember { listOf(6.5f, 12.5f, 18.5f, 21.5f) } // Wake, Noon, Golden/Dusk, Bedtime

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.sunken)
            .border(1.dp, if (dragging) sunColor.copy(alpha = 0.65f) else t.border, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("white-balance-sunny", sunColor, Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "HORIZON · ${target.phaseLabel.uppercase()}",
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                color = t.inkMuted,
                modifier = Modifier.weight(1f),
            )
            Text(
                "$timeLabel · ${target.kelvin}K · ${target.brightnessPct}%",
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
            )
            if (commitTick > 0) {
                Spacer(Modifier.width(6.dp))
                FadePreviewArcBadge(
                    fadeSec = 3,
                    targetPct = target.brightnessPct,
                    targetKelvin = target.kelvin,
                    triggerKey = commitTick,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            commitTick += 1
                            onCommitHour(liveHour.toDouble())
                        },
                        onDragCancel = { dragging = false },
                        onDrag = { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val next = frac * 24f
                            if (detents.any { d -> (liveHour < d && next >= d) || (liveHour > d && next <= d) }) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            liveHour = next
                            onScrubHour(next.toDouble())
                        },
                    )
                },
        ) {
            val w = size.width
            val h = size.height
            val padX = 12.dp.toPx()
            val arcW = (w - padX * 2f).coerceAtLeast(10f)
            val baseY = h - 8.dp.toPx()
            val peakLift = h - 18.dp.toPx()

            val path = Path()
            for (i in 0..48) {
                val f = i / 48f
                val x = padX + f * arcW
                val elev = sin(f * PI).toFloat()
                val y = baseY - elev * peakLift
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path,
                brush = Brush.horizontalGradient(
                    listOf(
                        LightsModel.kelvinToColor(2200),
                        LightsModel.kelvinToColor(3200),
                        LightsModel.kelvinToColor(5000),
                        LightsModel.kelvinToColor(2800),
                        LightsModel.kelvinToColor(2200),
                    ),
                ),
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
            )
            detents.forEach { d ->
                val f = d / 24f
                val dx = padX + f * arcW
                val dy = baseY - sin(f * PI).toFloat() * peakLift
                drawCircle(t.border, radius = 3.dp.toPx(), center = Offset(dx, dy))
            }
            val curF = (liveHour / 24f).coerceIn(0f, 1f)
            val cx = padX + curF * arcW
            val cy = baseY - sin(curF * PI).toFloat() * peakLift
            drawCircle(sunColor.copy(alpha = 0.28f), radius = if (dragging) 13.dp.toPx() else 10.dp.toPx(), center = Offset(cx, cy))
            drawCircle(sunColor, radius = 6.dp.toPx(), center = Offset(cx, cy))
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 6.2 HOUSE PULSE 4DP PERIPHERAL EDGE AURA                                   */
/* -------------------------------------------------------------------------- */

@Composable
fun HousePulseEdgeAura(
    pulse: HousePulseEngine.State,
    modifier: Modifier = Modifier,
) {
    if (pulse == HousePulseEngine.State.CALM) return
    val motionLevel = LocalMotionLevel.current
    val baseColor = Color(pulse.colorHex)

    if (motionLevel == MotionLevel.STILL) {
        var visible by remember(pulse) { mutableStateOf(true) }
        LaunchedEffect(pulse) {
            visible = true
            kotlinx.coroutines.delay(5_000L)
            visible = false
        }
        if (!visible) return
        Box(modifier.fillMaxSize()) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 12.dp, end = 12.dp)
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(baseColor),
            )
        }
        return
    }

    val sweep = remember { Animatable(0f) }
    LaunchedEffect(pulse) {
        sweep.snapTo(0f)
        sweep.animateTo(1f, animationSpec = tween(durationMillis = 1_200, easing = Motion.EaseOut))
    }
    val p = sweep.value
    if (p <= 0f || p >= 1f) return
    val alpha = (1f - p) * 0.85f
    Canvas(modifier.fillMaxSize()) {
        val thickness = 3.5.dp.toPx()
        val headX = size.width * p
        val tailW = (size.width * 0.35f).coerceAtMost(headX)
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, baseColor.copy(alpha = alpha), Color.Transparent),
                startX = (headX - tailW).coerceAtLeast(0f),
                endX = (headX + 24.dp.toPx()).coerceAtMost(size.width),
            ),
            topLeft = Offset.Zero,
            size = Size(size.width, thickness),
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 6.3 FLICK-TO-ROOM RADIAL THROW RING                                        */
/* -------------------------------------------------------------------------- */

data class ThrowRoomTarget(
    val areaId: String,
    val areaName: String,
    val speakerId: String,
)

@Composable
fun FlickToRoomThrowRing(
    originLabel: String,
    targets: List<ThrowRoomTarget>,
    onThrow: (ThrowRoomTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    var hoveredIdx by remember { mutableStateOf<Int?>(null) }
    var throwingTarget by remember { mutableStateOf<ThrowRoomTarget?>(null) }
    val throwProg = remember { Animatable(0f) }

    fun triggerThrow(target: ThrowRoomTarget) {
        if (throwingTarget != null) return
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (isStill) {
            onThrow(target)
        } else {
            throwingTarget = target
        }
    }

    LaunchedEffect(throwingTarget) {
        val target = throwingTarget ?: return@LaunchedEffect
        throwProg.snapTo(0f)
        throwProg.animateTo(1f, animationSpec = tween(durationMillis = 600, easing = Motion.EaseOut))
        onThrow(target)
        throwingTarget = null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("MOVE AUDIO", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.accent)
                Text("From $originLabel", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            }
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Drag toward a room or tap it to move sound with a 3s warm light handoff.", style = WcType.bodySm, color = t.inkMuted)
                Box(
                    Modifier
                        .size(220.dp)
                        .clip(CircleShape)
                        .background(t.sunken)
                        .border(1.dp, t.border, CircleShape)
                        .pointerInput(targets) {
                            if (targets.isEmpty()) return@pointerInput
                            detectDragGestures(
                                onDragEnd = {
                                    hoveredIdx?.let { idx -> triggerThrow(targets[idx]) }
                                    hoveredIdx = null
                                },
                                onDragCancel = { hoveredIdx = null },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val dx = change.position.x - cx
                                    val dy = change.position.y - cy
                                    val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                                    if (dist > size.width * 0.14f) {
                                        var angle = atan2(dy.toDouble(), dx.toDouble())
                                        if (angle < 0) angle += 2.0 * PI
                                        val sector = ((angle / (2.0 * PI)) * targets.size).toInt().coerceIn(0, targets.lastIndex)
                                        if (sector != hoveredIdx) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            hoveredIdx = sector
                                        }
                                    } else {
                                        hoveredIdx = null
                                    }
                                },
                            )
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val r = size.minDimension * 0.36f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        drawCircle(t.accent.copy(alpha = 0.25f), radius = 26.dp.toPx(), center = center)
                        targets.forEachIndexed { idx, tgt ->
                            val ang = (2.0 * PI * idx) / targets.size.coerceAtLeast(1)
                            val px = center.x + (cos(ang) * r).toFloat()
                            val py = center.y + (sin(ang) * r).toFloat()
                            val isActive = throwingTarget?.let { it.areaId == tgt.areaId && it.speakerId == tgt.speakerId } == true
                            val hot = idx == hoveredIdx || isActive
                            drawCircle(
                                color = if (hot) t.accent else t.border,
                                radius = if (hot) 16.dp.toPx() else 10.dp.toPx(),
                                center = Offset(px, py),
                            )
                            if (isActive && !isStill) {
                                val p = throwProg.value
                                val arcPath = Path().apply {
                                    moveTo(center.x, center.y)
                                    val ctrlX = (center.x + px) / 2f + (center.y - py) * 0.25f
                                    val ctrlY = (center.y + py) / 2f + (px - center.x) * 0.25f
                                    val tx = (1 - p) * (1 - p) * center.x + 2 * (1 - p) * p * ctrlX + p * p * px
                                    val ty = (1 - p) * (1 - p) * center.y + 2 * (1 - p) * p * ctrlY + p * p * py
                                    val midX = (1 - p * 0.5f) * (1 - p * 0.5f) * center.x + 2 * (1 - p * 0.5f) * (p * 0.5f) * ctrlX + (p * 0.5f) * (p * 0.5f) * px
                                    val midY = (1 - p * 0.5f) * (1 - p * 0.5f) * center.y + 2 * (1 - p * 0.5f) * (p * 0.5f) * ctrlY + (p * 0.5f) * (p * 0.5f) * py
                                    quadraticTo(midX, midY, tx, ty)
                                }
                                drawPath(arcPath, color = t.accent, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                                val dotX = (1 - p) * (1 - p) * center.x + 2 * (1 - p) * p * ((center.x + px) / 2f + (center.y - py) * 0.25f) + p * p * px
                                val dotY = (1 - p) * (1 - p) * center.y + 2 * (1 - p) * p * ((center.y + py) / 2f + (px - center.x) * 0.25f) + p * p * py
                                drawCircle(color = t.accent, radius = 6.dp.toPx(), center = Offset(dotX, dotY))
                            }
                        }
                    }
                    Text(
                        throwingTarget?.areaName ?: hoveredIdx?.let { targets[it].areaName } ?: "Drag",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    targets.forEach { target ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { triggerThrow(target) }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(target.areaName, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/* -------------------------------------------------------------------------- */
/* 5.1 CHAMELEON VEIL (USER-OPTIONAL WALL TABLET PRIVACY CLOAK)              */
/* -------------------------------------------------------------------------- */

@Composable
fun ChameleonVeilOverlay(
    homeName: String,
    reason: String,
    weatherSummary: String?,
    onUnlock: () -> Unit,
) {
    val t = LocalWc.current
    Box(
        Modifier
            .fillMaxSize()
            .background(t.canvas.copy(alpha = 0.94f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        WcCard(padding = 28.dp, modifier = Modifier.padding(24.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(t.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("shield-home-outline", t.accent, Modifier.size(26.dp))
                }
                Text(homeName, style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                if (!weatherSummary.isNullOrBlank()) {
                    Text(weatherSummary, style = WcType.body, color = t.inkMuted)
                }
                Text(
                    "Private controls cloaked ($reason). Cameras, alarms, bills, and family location are hidden.",
                    style = WcType.bodySm,
                    color = t.inkDim,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.accent)
                        .clickable(onClick = onUnlock)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                ) {
                    Text("Owner Unlock", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent)
                }
            }
        }
    }
}

package com.houseconsole.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.houseconsole.app.core.ChoreSlipstreamEngine
import com.houseconsole.app.core.EmpathyPulseEngine
import com.houseconsole.app.core.HousePulseEngine
import com.houseconsole.app.core.HouseRunwayEngine
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.WattageStethoscopeEngine
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/* -------------------------------------------------------------------------- */
/* 3.1 HOUSE RUNWAY CARD                                                      */
/* -------------------------------------------------------------------------- */

@Composable
fun HouseRunwayCard(
    plan: HouseRunwayEngine.RunwayPlan,
    onDismiss: () -> Unit,
    onPrepNow: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val tone = when (plan.urgency) {
        HouseRunwayEngine.Urgency.URGENT -> t.alert
        HouseRunwayEngine.Urgency.SOON -> t.lights
        HouseRunwayEngine.Urgency.CALM -> t.accent
    }
    WcCard(padding = 14.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tone.copy(alpha = if (t.dark) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("clock-fast", tone, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "HOUSE RUNWAY",
                    style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                    color = tone,
                )
                Text(
                    plan.headline,
                    style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    plan.detail,
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            if (onPrepNow != null && (plan.recommendedChargeMinutes > 0 || plan.preConditionAtMs != null)) {
                Text(
                    "Prep",
                    style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                    color = t.onAccent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(tone)
                        .clickable(onClick = onPrepNow)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(
                "Hide",
                style = WcType.label,
                color = t.inkMuted,
                modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 6.dp, vertical = 6.dp),
            )
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3.2 CHORE SLIPSTREAM BANNER                                                */
/* -------------------------------------------------------------------------- */

@Composable
fun ChoreSlipstreamBanner(
    cues: List<ChoreSlipstreamEngine.SlipstreamCue>,
    onTriggerCue: (ChoreSlipstreamEngine.SlipstreamCue) -> Unit,
    onDismissCue: (String) -> Unit,
) {
    val t = LocalWc.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        cues.forEach { cue ->
            WcCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon(
                        when (cue.kind) {
                            ChoreSlipstreamEngine.CueKind.MOVIE_PAUSE_LAUNDRY -> "tumble-dryer"
                            ChoreSlipstreamEngine.CueKind.EVENING_ARRIVAL_BATON -> "home-import-outline"
                            ChoreSlipstreamEngine.CueKind.PASSING_SHOP_GROCERIES -> "cart-outline"
                        },
                        t.lights,
                        Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cue.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(cue.detail, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (!cue.whisperOnly && cue.targetAreaId != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Light path",
                            style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                            color = t.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .clickable { onTriggerCue(cue) }
                                .padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Done",
                        style = WcType.label,
                        color = t.inkMuted,
                        modifier = Modifier.clickable { onDismissCue(cue.id) }.padding(horizontal = 6.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3.3 EMPATHY PULSE BANNER                                                   */
/* -------------------------------------------------------------------------- */

@Composable
fun EmpathyPulseBanner(
    plan: EmpathyPulseEngine.EmpathyPlan,
    applied: Boolean,
    onApply: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    WcCard(padding = 14.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("weather-night", t.lights, Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(plan.headline, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(plan.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (applied) "Undo" else "Ease in",
                style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                color = if (applied) t.ink else t.onLights,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (applied) t.sunken else t.lights)
                    .clickable(onClick = if (applied) onUndo else onApply)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                "Hide",
                style = WcType.label,
                color = t.inkMuted,
                modifier = Modifier.clickable(onClick = onDismiss).padding(horizontal = 6.dp, vertical = 6.dp),
            )
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 4.2 WATTAGE STETHOSCOPE CARD                                               */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WattageStethoscopeCard(
    signatures: List<WattageStethoscopeEngine.DetectedSignature>,
    shortCycleAlert: WattageStethoscopeEngine.ShortCycleAlert?,
    onNameSignature: (key: String, label: String) -> Unit,
) {
    val t = LocalWc.current
    var renamingSig by remember { mutableStateOf<WattageStethoscopeEngine.DetectedSignature?>(null) }
    var draftName by remember { mutableStateOf("") }
    if (signatures.isEmpty() && shortCycleAlert == null) return

    WcCard(padding = 16.dp) {
        Text(
            "WATTAGE STETHOSCOPE · ZERO-PLUG DNA",
            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
            color = t.accent,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Inferred from whole-home power jumps minus EV & battery ramps.",
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = t.inkMuted,
        )
        if (shortCycleAlert != null) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.alert.copy(alpha = if (t.dark) 0.18f else 0.10f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("alert-circle-outline", t.alert, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(shortCycleAlert.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert)
                    Text(shortCycleAlert.detail, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
            }
        }
        if (signatures.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                signatures.forEach { sig ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, if (sig.userNamed) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(12.dp))
                            .clickable {
                                draftName = if (sig.userNamed) sig.displayLabel else sig.displayLabel.removeSuffix("?")
                                renamingSig = sig
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(if (sig.userNamed) "check-circle-outline" else "waveform", if (sig.userNamed) t.accent else t.lights, Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Column {
                            Text(sig.displayLabel, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(sig.confidenceNote, style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                        }
                    }
                }
            }
        }
    }

    renamingSig?.let { sig ->
        AlertDialog(
            onDismissRequest = { renamingSig = null },
            title = { Text("Name This Appliance Signature") },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it.take(40) },
                    singleLine = true,
                    label = { Text("e.g. Kitchen Kettle, Hair Dryer") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (draftName.isNotBlank()) onNameSignature(sig.id, draftName)
                    renamingSig = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renamingSig = null }) { Text("Cancel") } },
        )
    }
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

/* -------------------------------------------------------------------------- */
/* 6.1 HORIZON SUN ARC (USER-OPTIONAL DRAGGABLE SOLAR SCRUBBER)               */
/* -------------------------------------------------------------------------- */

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
    val reduced = LocalReducedMotion.current
    val breath = if (reduced) {
        if (pulse == HousePulseEngine.State.CALM) 0.25f else 0.50f
    } else {
        val inf = rememberInfiniteTransition(label = "housePulse")
        inf.animateFloat(
            initialValue = 0.16f,
            targetValue = if (pulse == HousePulseEngine.State.CALM) 0.34f else 0.72f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = pulse.breathDurationMs, easing = Motion.EaseBreath),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "pulseAlpha",
        ).value
    }
    val baseColor = Color(pulse.colorHex)
    Canvas(modifier.fillMaxSize()) {
        val thickness = if (pulse == HousePulseEngine.State.CALM) 3.dp.toPx() else 4.dp.toPx()
        val c = baseColor.copy(alpha = breath)
        // Razor-thin top and bottom aura rails — zero visual clutter.
        drawRect(color = c, topLeft = Offset.Zero, size = Size(size.width, thickness))
        drawRect(color = c.copy(alpha = breath * 0.45f), topLeft = Offset(0f, size.height - thickness), size = Size(size.width, thickness))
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
    var hoveredIdx by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("FLICK TO ROOM", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.accent)
                Text("From $originLabel", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            }
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Drag toward a room or tap it to throw sound + a 3s warm light handoff.", style = WcType.bodySm, color = t.inkMuted)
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
                                    hoveredIdx?.let { idx ->
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onThrow(targets[idx])
                                    }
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
                        targets.forEachIndexed { idx, _ ->
                            val ang = (2.0 * PI * idx) / targets.size.coerceAtLeast(1)
                            val px = center.x + (cos(ang) * r).toFloat()
                            val py = center.y + (sin(ang) * r).toFloat()
                            val hot = idx == hoveredIdx
                            drawCircle(
                                color = if (hot) t.accent else t.border,
                                radius = if (hot) 16.dp.toPx() else 10.dp.toPx(),
                                center = Offset(px, py),
                            )
                        }
                    }
                    Text(
                        hoveredIdx?.let { targets[it].areaName } ?: "Drag",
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
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onThrow(target)
                                }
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

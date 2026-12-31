package com.houseconsole.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.TactileAudioEngine
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreTactileAndSpatialPhysics
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class TactilePrefs(
    val microAcoustics: Boolean = false,
    val quietHoursActive: Boolean = false,
)

val LocalTactilePrefs = staticCompositionLocalOf { TactilePrefs() }

/** Shared runtime cover motion estimator syncing optimistic drag/command travel with slatted blind UI. */
object CoverMotionTracker {
    val estimator = CoreReliabilityAndRules.CoverMotionEstimator()
}

/**
 * Tactile Atelier weighted rotary thermostat dial:
 * - Touch-draggable & tap-to-set 270° knurled arc with center deadzone & bottom gap clamp
 * - PRIMITIVE_TICK haptic + optional 2 ms micro-acoustic click on each step crossing (muted in Quiet Hours)
 * - Instant snap (no spring overshoot) under MotionLevel.STILL
 */
@Composable
fun WeightedRotaryDial(
    value: Double,
    min: Double,
    max: Double,
    step: Double,
    color: Color,
    label: String,
    now: Double?,
    small: Boolean = false,
    formatValue: (Double) -> String,
    onSet: (Double) -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val tactile = LocalTactilePrefs.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val lo = minOf(min, max)
    val hi = maxOf(min, max)
    val span = hi - lo
    val safeVal = if (value.isFinite()) value.coerceIn(lo, hi) else lo
    val safeStep = if (step.isFinite() && step > 0.0) step else 0.5
    var liveDragVal by remember { mutableStateOf<Double?>(null) }
    var lastDragAngleDeg by remember { mutableStateOf<Double?>(null) }
    var lastDragTimeMs by remember { mutableStateOf(0L) }
    var angularVelDegPerSec by remember { mutableFloatStateOf(0f) }
    var rubberBandDeg by remember { mutableFloatStateOf(0f) }
    val displayVal = (liveDragVal ?: safeVal).coerceIn(lo, hi)
    val targetFrac = if (span > 1e-6) ((displayVal - lo) / span).toFloat().coerceIn(0f, 1f) else 0f
    val frac by animateFloatAsState(
        targetValue = targetFrac,
        animationSpec = if (isStill || liveDragVal != null) snap() else Motion.SpringSettle,
        label = "weighted_dial_frac",
    )
    val animRubberDeg by animateFloatAsState(
        targetValue = if (isStill) 0f else rubberBandDeg,
        animationSpec = if (isStill || liveDragVal != null) snap() else Motion.SpringSettle,
        label = "weighted_dial_rubber",
    )
    val d = if (small) 230.dp else 280.dp

    fun applyPointer(px: Float, py: Float, w: Int, h: Int): Double? {
        val dx = px - w / 2f; val dy = py - h / 2f
        val nowMs = android.os.SystemClock.uptimeMillis()
        val ang = (Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())) + 360.0) % 360.0
        val prevA = lastDragAngleDeg
        if (prevA != null && lastDragTimeMs > 0L) {
            var da = ang - prevA
            if (da > 180.0) da -= 360.0 else if (da < -180.0) da += 360.0
            angularVelDegPerSec = (da / ((nowMs - lastDragTimeMs).coerceAtLeast(8L) / 1000.0)).toFloat()
        }
        lastDragAngleDeg = ang; lastDragTimeMs = nowMs
        val next = CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(dx, dy, lo, hi, safeStep) ?: return null
        val prev = liveDragVal ?: safeVal
        rubberBandDeg = if (!isStill && ((next <= lo && angularVelDegPerSec < 0f) || (next >= hi && angularVelDegPerSec > 0f))) {
            CoreTactileAndSpatialPhysics.RotaryDialPhysics.rubberBandOvershootDeg(angularVelDegPerSec * 0.03f)
        } else 0f
        if (CoreTactileAndSpatialPhysics.RotaryDialPhysics.crossedDetent(prev, next, safeStep)) {
            val pitch = CoreTactileAndSpatialPhysics.RotaryDialPhysics.pitchScaleForStep(next - prev, angularVelDegPerSec.toDouble())
            TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill, pitch)
        }
        return next
    }

    Box(Modifier.fillMaxWidth().padding(top = if (small) 8.dp else 24.dp).height(d + 20.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier
                .size(d)
                .pointerInput(lo, hi, safeStep, safeVal) {
                    detectTapGestures { offset ->
                        val next = applyPointer(offset.x, offset.y, size.width, size.height) ?: return@detectTapGestures
                        onSet(next)
                    }
                }
                .pointerInput(lo, hi, safeStep, safeVal) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            lastDragAngleDeg = null; lastDragTimeMs = 0L; angularVelDegPerSec = 0f
                            applyPointer(offset.x, offset.y, size.width, size.height)?.let { liveDragVal = it }
                        },
                        onDragEnd = {
                            val cur = liveDragVal
                            val vel = angularVelDegPerSec.toDouble()
                            liveDragVal = null; lastDragAngleDeg = null; lastDragTimeMs = 0L
                            angularVelDegPerSec = 0f; rubberBandDeg = 0f
                            if (cur != null) {
                                val target = if (isStill) cur else CoreTactileAndSpatialPhysics.RotaryDialPhysics.computeFlingTarget(cur, vel, lo, hi, safeStep)
                                onSet(target)
                            }
                        },
                        onDragCancel = { liveDragVal = null; lastDragAngleDeg = null; angularVelDegPerSec = 0f; rubberBandDeg = 0f },
                        onDrag = { change, _ ->
                            change.consume()
                            applyPointer(change.position.x, change.position.y, size.width, size.height)?.let { liveDragVal = it }
                        },
                    )
                },
        ) {
            val r = size.minDimension / 2 - 30f
            val c = Offset(size.width / 2, size.height / 2)
            // Knurled outer detent ticks
            for (i in 0..40) {
                val a = Math.toRadians(135.0 + animRubberDeg + 270.0 * i / 40)
                val r0 = r + 24f
                val r1 = r + (if (i % 5 == 0) 44f else 35f)
                val tickLit = i / 40f <= frac
                drawLine(
                    if (tickLit) color.copy(alpha = 0.62f) else t.border.copy(alpha = 0.65f),
                    Offset(c.x + r0 * cos(a).toFloat(), c.y + r0 * sin(a).toFloat()),
                    Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()),
                    strokeWidth = if (i % 5 == 0) 4.5f else 3f,
                    cap = StrokeCap.Round,
                )
            }
            val arcSize = Size(2 * r, 2 * r)
            val arcTopLeft = Offset(c.x - r, c.y - r)
            val trackW = if (small) 26f else 36f
            drawArc(t.sunken, 135f + animRubberDeg, 270f, false, arcTopLeft, arcSize, style = Stroke(trackW, cap = StrokeCap.Round))
            drawArc(color, 135f + animRubberDeg, 270f * frac, false, arcTopLeft, arcSize, style = Stroke(trackW, cap = StrokeCap.Round))
            val a = Math.toRadians(135.0 + animRubberDeg + 270.0 * frac)
            val k = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
            val activeRing = liveDragVal != null
            drawCircle(color.copy(alpha = if (activeRing) 0.28f else 0.12f), if (activeRing) 42f else 34f, k)
            drawCircle(Color.White, 30f, k)
            drawCircle(color, 12f, k)
            drawCircle(Color.Black.copy(alpha = 0.05f), r - 52f, c.copy(y = c.y + 8f))
            drawCircle(t.surface, r - 60f, c)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (liveDragVal != null) "SET TO" else label, style = WcType.label.copy(fontSize = 13.sp), color = color)
            TweenText(formatValue(displayVal), WcType.headlineXl.copy(fontWeight = FontWeight.SemiBold, fontSize = if (small) 48.sp else 60.sp), t.ink)
            now?.let { Text("Now ${formatValue(it)}", style = WcType.body, color = t.inkMuted) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = if (small) 80.dp else 64.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        RoundBtn(Icons.Filled.Remove) {
            val next = (safeVal - safeStep).coerceAtLeast(lo)
            TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
            onSet(next)
        }
        RoundBtn(Icons.Filled.Add) {
            val next = (safeVal + safeStep).coerceAtMost(hi)
            TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
            onSet(next)
        }
    }
}

/**
 * Direct-pull slatted blind visualization synced with CoverMotionEstimator.
 * Drag downward to close toward 0%, upward to open toward 100%.
 */
@Composable
fun DirectPullSlattedBlind(
    entity: Entity,
    onCommitPosition: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val tactile = LocalTactilePrefs.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val reportedPct = entity.int("current_position") ?: if (entity.state == "open") 100 else 0
    var estimatedView by remember(entity.id, reportedPct, entity.state) {
        mutableStateOf(CoverMotionTracker.estimator.view(entity.id, reportedPct, entity.state))
    }
    LaunchedEffect(entity.id, reportedPct, entity.state, isStill) {
        while (!isStill) {
            val next = CoverMotionTracker.estimator.view(entity.id, reportedPct, entity.state)
            estimatedView = next
            if (!next.isEstimated) break
            delay(100L)
        }
        if (isStill) {
            estimatedView = CoreReliabilityAndRules.EstimatedCoverView(reportedPct.coerceIn(0, 100), 0, false)
        }
    }
    var dragPct by remember(entity.id) { mutableStateOf<Int?>(null) }
    var dragStartPct by remember(entity.id) { mutableIntStateOf(reportedPct) }
    var dragAccumY by remember(entity.id) { mutableFloatStateOf(0f) }
    var dragVelY by remember(entity.id) { mutableFloatStateOf(0f) }
    var lastBlindDragMs by remember(entity.id) { mutableStateOf(0L) }
    var trackHeightPx by remember { mutableFloatStateOf(240f) }
    val consumeWhileDragging = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (dragPct != null) available else Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (dragPct != null) available else Offset.Zero
            override suspend fun onPreFling(available: Velocity): Velocity =
                if (dragPct != null) available else Velocity.Zero
            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                if (dragPct != null) available else Velocity.Zero
        }
    }
    val effectivePct = (dragPct ?: estimatedView.positionPct).coerceIn(0, 100)
    val smoothOpenFrac by animateFloatAsState(
        targetValue = effectivePct / 100f,
        animationSpec = if (isStill || dragPct != null) snap() else Motion.SpringSettle,
        label = "blind_slats_open",
    )
    val slatTiltDeg by animateFloatAsState(
        targetValue = if (isStill) 0f else CoreTactileAndSpatialPhysics.DirectBlindPullPhysics.slatTiltAngleDeg(dragVelY, smoothOpenFrac),
        animationSpec = if (isStill || dragPct != null) snap() else Motion.SpringSettle,
        label = "blind_slat_tilt",
    )

    Column(modifier.fillMaxWidth().nestedScroll(consumeWhileDragging), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (t.dark) Color(0xFF1A2535) else Color(0xFFDCEBF9),
                            if (t.dark) Color(0xFF111822) else Color(0xFFEDF4FA),
                        ),
                    ),
                )
                .border(1.dp, t.border, RoundedCornerShape(18.dp))
                .onSizeChanged { trackHeightPx = it.height.toFloat().coerceAtLeast(80f) }
                .pointerInput(entity.id, entity.available, reportedPct) {
                    if (!entity.available) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragStartPct = effectivePct; dragAccumY = 0f; dragVelY = 0f; lastBlindDragMs = 0L; dragPct = effectivePct
                        },
                        onDragEnd = {
                            val commit = dragPct
                            dragPct = null; dragVelY = 0f; lastBlindDragMs = 0L
                            if (commit != null) {
                                CoverMotionTracker.estimator.start(entity.id, dragStartPct, commit)
                                onCommitPosition(commit)
                            }
                        },
                        onDragCancel = { dragPct = null; dragVelY = 0f; lastBlindDragMs = 0L },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val nowMs = android.os.SystemClock.uptimeMillis()
                            if (lastBlindDragMs > 0L) dragVelY = dragAmount / ((nowMs - lastBlindDragMs).coerceAtLeast(8L) / 1000f)
                            lastBlindDragMs = nowMs
                            dragAccumY += dragAmount
                            val next = CoreTactileAndSpatialPhysics.DirectBlindPullPhysics.verticalDragToPositionPct(
                                startPct = dragStartPct,
                                deltaYPx = dragAccumY,
                                trackHeightPx = trackHeightPx,
                            )
                            val prev = dragPct ?: dragStartPct
                            if (prev / 10 != next / 10) {
                                TactileAudioEngine.performDetentFeedback(view, haptic, tactile.microAcoustics, tactile.quietHoursActive, isStill)
                            }
                            dragPct = next
                        },
                    )
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val valanceH = 12.dp.toPx()
                val dropBottom = valanceH + (size.height - valanceH) * (1f - smoothOpenFrac)
                drawRect(t.border, topLeft = Offset.Zero, size = Size(size.width, valanceH))
                val slatPitch = 13.dp.toPx()
                val slatH = 7.dp.toPx()
                var y = valanceH + 4.dp.toPx()
                while (y + slatH <= dropBottom) {
                    rotate(degrees = slatTiltDeg * 0.25f, pivot = Offset(size.width / 2f, y + slatH / 2f)) {
                        drawRoundRect(
                            color = if (t.dark) Color(0xFF475569) else Color(0xFFE9E2D7),
                            topLeft = Offset(8.dp.toPx(), y),
                            size = Size(size.width - 16.dp.toPx(), slatH),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        )
                        drawLine(
                            color = if (t.dark) Color(0xFF64748B) else Color(0xFFC5BAA9),
                            start = Offset(10.dp.toPx(), y + slatH),
                            end = Offset(size.width - 10.dp.toPx(), y + slatH),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    y += slatPitch
                }
                // Weighted bottom rail bar + pull handle
                drawRoundRect(
                    color = t.accent,
                    topLeft = Offset(8.dp.toPx(), (dropBottom - 6.dp.toPx()).coerceAtLeast(valanceH)),
                    size = Size(size.width - 16.dp.toPx(), 6.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(t.surface.copy(alpha = 0.88f))
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    if (dragPct != null) "Release: $effectivePct% open"
                    else if (estimatedView.isEstimated) "Moving · ~$effectivePct%"
                    else "Drag blind · $effectivePct% open",
                    style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
            }
        }
    }
}

/**
 * Magnetic deadbolt throw control:
 * - Drag bolt past 82% threshold to toggle (right to unlock, left to lock)
 * - Tap when unlocked locks immediately; long-press when locked unlocks for accessibility
 */
@Composable
fun MagneticDeadboltThrowControl(
    lock: Entity,
    onToggleLock: (Entity) -> Unit,
    onExplainEntity: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val tactile = LocalTactilePrefs.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val density = LocalDensity.current
    val unverified = !lock.available || lock.state in setOf("unavailable", "unknown")
    val locked = lock.state == "locked" && !unverified
    val tint = if (unverified) t.alert else if (locked) t.battery else WcTokens.Amber
    var dragPx by remember(lock.id, locked) { mutableFloatStateOf(0f) }
    var committedInDrag by remember(lock.id, locked) { mutableStateOf(false) }
    var prevResisted by remember(lock.id, locked) { mutableFloatStateOf(0f) }
    var trackWidthPx by remember { mutableFloatStateOf(160f) }
    val thumbSizeDp = 34.dp
    val thumbSizePx = with(density) { thumbSizeDp.toPx() }
    val maxTravelPx = (trackWidthPx - thumbSizePx - with(density) { 8.dp.toPx() }).coerceAtLeast(1f)
    val rawProgress = CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.throwProgress(dragPx, maxTravelPx, locked)
    val resistedProgress = CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.applyMagneticResistance(rawProgress)
    val baseFrac = if (locked) 0f else 1f
    val targetFrac = (if (locked) resistedProgress else 1f - resistedProgress).coerceIn(0f, 1f)
    val animFrac by animateFloatAsState(
        targetValue = if (dragPx != 0f) targetFrac else baseFrac,
        animationSpec = if (isStill || dragPx != 0f) snap() else Motion.SpringSettle,
        label = "deadbolt_throw_frac",
    )

    Row(
        Modifier
            .width(if (onExplainEntity != null) 256.dp else 216.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(14.dp))
                .background(tint.copy(alpha = 0.13f))
                .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(80f) }
                .combinedClickable(
                    onClick = { if (!locked && !unverified) onToggleLock(lock) },
                    onLongClick = { if (locked && !unverified) onToggleLock(lock) },
                )
                .pointerInput(lock.id, locked, unverified, maxTravelPx) {
                    if (unverified) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = { dragPx = 0f; prevResisted = 0f; committedInDrag = false },
                        onDragCancel = { dragPx = 0f; prevResisted = 0f; committedInDrag = false },
                        onHorizontalDrag = { change, amount ->
                            change.consume()
                            if (committedInDrag) return@detectHorizontalDragGestures
                            dragPx += amount
                            val nextRaw = CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.throwProgress(dragPx, maxTravelPx, locked)
                            val nextRes = CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.applyMagneticResistance(nextRaw)
                            if (CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.crossedMidDetent(prevResisted, nextRes)) {
                                TactileAudioEngine.performDeadboltMidTick(view, haptic, tactile.microAcoustics, tactile.quietHoursActive)
                            }
                            prevResisted = nextRes
                            if (CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.didCompleteThrow(nextRes)) {
                                committedInDrag = true
                                dragPx = 0f; prevResisted = 0f
                                TactileAudioEngine.performDeadboltLatchThud(view, haptic, tactile.microAcoustics, tactile.quietHoursActive)
                                onToggleLock(lock)
                            }
                        },
                    )
                }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                when {
                    unverified -> "${lock.name}: Offline"
                    locked -> "Slide → ${lock.name}"
                    else -> "${lock.name} · Slide ←"
                },
                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                color = t.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 36.dp),
            )
            Box(
                Modifier
                    .offset { IntOffset((animFrac * maxTravelPx).roundToInt(), 0) }
                    .size(thumbSizeDp)
                    .clip(CircleShape)
                    .background(tint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                    contentDescription = if (locked) "Locked" else "Unlocked",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (onExplainEntity != null) {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable { onExplainEntity(lock.id) },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "?",
                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = tint,
                    )
                }
            }
        }
    }
}

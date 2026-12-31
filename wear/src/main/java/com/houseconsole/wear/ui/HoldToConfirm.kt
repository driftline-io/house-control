package com.houseconsole.wear.ui

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import kotlinx.coroutines.launch

/** Triggers tactile wrist vibration feedback on Wear OS. */
object WearHaptics {
    private fun vibrator(context: Context): Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    fun tick(context: Context) {
        runCatching {
            vibrator(context)?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        }
    }

    fun confirm(context: Context) {
        runCatching {
            vibrator(context)?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        }
    }

    fun click(context: Context) {
        runCatching {
            vibrator(context)?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        }
    }

    /** Subtle wrist detent for Digital Crown / rotary bezel step crossings. */
    fun rotaryDetent(context: Context) {
        runCatching {
            val vib = vibrator(context) ?: return@runCatching
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)
            ) {
                vib.vibrate(
                    VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.35f)
                        .compose(),
                )
            } else {
                vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            }
        }
    }
}

/**
 * Full-width Wear OS chip requiring a deliberate 850 ms press-and-hold to execute sensitive actions
 * (unlocking doors, disarming alarms, opening garage/frunk/trunk), preventing accidental sleeve taps.
 */
@Composable
fun HoldToConfirmChip(
    label: String,
    icon: ImageVector,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryLabel: String = "Hold to confirm",
    accent: Color = WearColors.Coral,
    enabled: Boolean = true,
    holdDurationMs: Int = 850,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var holding by remember { mutableStateOf(false) }
    val isStillHold = LocalWearMotionLevel.current == WearMotionLevel.STILL

    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(shape)
            .background(if (enabled) WearColors.Surface else WearColors.Surface.copy(alpha = 0.45f))
            .border(
                width = 1.dp,
                color = if (holding) accent else accent.copy(alpha = if (enabled) 0.45f else 0.2f),
                shape = shape,
            )
            .pointerInput(enabled, label) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    holding = true
                    WearHaptics.tick(context)
                    val animJob = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = holdDurationMs, easing = LinearEasing),
                        )
                        if (holding && progress.value >= 0.99f) {
                            holding = false
                            WearHaptics.confirm(context)
                            onConfirmed()
                            progress.snapTo(0f)
                        }
                    }
                    waitForUpOrCancellation()
                    holding = false
                    animJob.cancel()
                    scope.launch { if (isStillHold) progress.snapTo(0f) else progress.animateTo(0f, tween(160)) }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Animated horizontal fill bar while holding
        if (progress.value > 0.005f) {
            Box(
                Modifier
                    .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                    .height(54.dp)
                    .background(accent.copy(alpha = 0.34f)),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (enabled) 0.18f else 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (enabled) accent else WearColors.InkMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = if (enabled) WearColors.Ink else WearColors.InkMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (holding) "Keep holding…" else secondaryLabel,
                    color = if (holding) accent else WearColors.InkMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Compact circular Hold-to-Confirm button with a glowing progress ring, great for EV quick grids
 * (Frunk, Trunk, Unlock) and compact wrist actions.
 */
@Composable
fun HoldToConfirmCircle(
    label: String,
    icon: ImageVector,
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = WearColors.Coral,
    enabled: Boolean = true,
    holdDurationMs: Int = 850,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var holding by remember { mutableStateOf(false) }
    val isStillHold = LocalWearMotionLevel.current == WearMotionLevel.STILL

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (holding) accent.copy(alpha = 0.25f) else WearColors.SurfaceElevated)
                .pointerInput(enabled, label) {
                    if (!enabled) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        holding = true
                        WearHaptics.tick(context)
                        val animJob = scope.launch {
                            progress.snapTo(0f)
                            progress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(durationMillis = holdDurationMs, easing = LinearEasing),
                            )
                            if (holding && progress.value >= 0.99f) {
                                holding = false
                                WearHaptics.confirm(context)
                                onConfirmed()
                                progress.snapTo(0f)
                            }
                        }
                        waitForUpOrCancellation()
                        holding = false
                        animJob.cancel()
                        scope.launch { if (isStillHold) progress.snapTo(0f) else progress.animateTo(0f, tween(160)) }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 3.dp.toPx()
                val pad = stroke / 2f + 1.dp.toPx()
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                drawArc(
                    color = accent.copy(alpha = 0.28f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (progress.value > 0.005f) {
                    drawArc(
                        color = accent,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.value,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = stroke + 1.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) accent else WearColors.InkMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        Text(
            text = if (holding) "Hold…" else label,
            color = if (holding) accent else WearColors.InkMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

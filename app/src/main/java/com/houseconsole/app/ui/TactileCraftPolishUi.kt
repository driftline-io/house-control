package com.houseconsole.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig

/** #19 Interactive mini-preview combining night dim, 1.3x font scale, and nav contrast before saving. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WallReadabilityPreviewCard(appConfig: AppConfig) {
    val t = LocalWc.current
    var previewDim by remember(appConfig.dimScheduleEnabled) { mutableStateOf(appConfig.dimScheduleEnabled) }
    var previewLargeText by remember { mutableStateOf(false) }
    val initialStill = LocalMotionLevel.current == MotionLevel.STILL
    var previewStill by remember(initialStill) { mutableStateOf(initialStill) }
    val scale = if (previewLargeText) 1.3f else 1.0f
    val cardBg = if (previewDim) Color(0xFF0A0D12) else t.sunken
    val cardBorder = if (previewDim) Color(0xFF263042) else t.border
    val pillOffBg = if (previewDim) Color(0xFF1A202C) else t.surface
    val pillOffBorder = if (previewDim) Color(0xFF334155) else t.border
    val pillOffInk = if (previewDim) Color(0xFFE2E8F0) else t.ink

    Spacer(Modifier.height(12.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cardBg)
            .border(1.dp, cardBorder, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "LIVE READABILITY PREVIEW",
            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp),
            color = if (previewDim) Color(0xFF94A3B8) else t.inkMuted,
            maxLines = 1,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (previewDim) t.accent else pillOffBg)
                    .border(1.dp, if (previewDim) Color.Transparent else pillOffBorder, RoundedCornerShape(50))
                    .clickable { previewDim = !previewDim }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    "Night Dim",
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = if (previewDim) t.onAccent else pillOffInk,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (previewLargeText) t.accent else pillOffBg)
                    .border(1.dp, if (previewLargeText) Color.Transparent else pillOffBorder, RoundedCornerShape(50))
                    .clickable { previewLargeText = !previewLargeText }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    "1.3× Text",
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = if (previewLargeText) t.onAccent else pillOffInk,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (previewStill) t.accent else pillOffBg)
                    .border(1.dp, if (previewStill) Color.Transparent else pillOffBorder, RoundedCornerShape(50))
                    .clickable { previewStill = !previewStill }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    "Still Motion",
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = if (previewStill) t.onAccent else pillOffInk,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Text(
            "Living Room · 21.5°C",
            style = WcType.headlineSm.copy(fontSize = (16f * scale).sp, lineHeight = (22f * scale).sp),
            color = if (previewDim) Color(0xFFD1D5DB) else t.ink,
        )
        Text(
            if (previewStill) "Static · Zero animation · Front Door locked" else "3 lights on · Front Door locked",
            style = WcType.bodySm.copy(fontSize = (12f * scale).sp, lineHeight = (17f * scale).sp),
            color = if (previewDim) Color(0xFF9CA3AF) else t.inkMuted,
        )
    }
}

/** #37 Compressed 1:10-tempo fade preview arc (instant static target badge in STILL). */
@Composable
fun FadePreviewArcBadge(
    fadeSec: Int,
    targetPct: Int,
    triggerKey: Int,
    modifier: Modifier = Modifier,
    targetKelvin: Int? = null,
) {
    if (fadeSec <= 0) return
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val arcColor = targetKelvin?.let { LightsModel.kelvinToColor(it) } ?: t.accent

    if (isStill) {
        Box(
            modifier.clip(RoundedCornerShape(50)).background(arcColor.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text("${targetPct}% · ${fadeSec}s", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
        }
        return
    }

    val prog = remember { Animatable(0f) }
    LaunchedEffect(triggerKey, fadeSec) {
        val durationMs = (fadeSec * 100).coerceIn(250, 4_500)
        prog.snapTo(0f)
        prog.animateTo(1f, tween(durationMillis = durationMs, easing = Motion.EaseOut))
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(16.dp)) {
            drawArc(
                color = t.border,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = arcColor,
                startAngle = -90f,
                sweepAngle = 360f * prog.value,
                useCenter = false,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        Text("${fadeSec}s", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
    }
}

/** #40 Low-luma 320ms wake bloom radiating from the swallowed wake-touch coordinate (static border in STILL). */
@Composable
fun TouchOriginWakeBloom(
    origin: Offset?,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (origin == null) return
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL

    if (isStill) {
        LaunchedEffect(origin) {
            kotlinx.coroutines.delay(220L)
            onFinished()
        }
        Box(modifier.fillMaxSize().border(2.dp, t.accent.copy(alpha = 0.28f)))
        return
    }

    val prog = remember(origin) { Animatable(0f) }
    LaunchedEffect(origin) {
        prog.snapTo(0f)
        prog.animateTo(1f, tween(durationMillis = 320, easing = Motion.EaseOut))
        onFinished()
    }
    val p = prog.value
    Canvas(modifier.fillMaxSize()) {
        val radius = 18.dp.toPx() + p * 72.dp.toPx()
        val alpha = (1f - p) * 0.24f
        drawCircle(
            color = t.accent.copy(alpha = alpha),
            radius = radius,
            center = origin,
            style = Stroke(width = 2.dp.toPx()),
        )
        drawArc(
            color = t.accent.copy(alpha = alpha * 0.5f),
            startAngle = 0f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(origin.x - radius * 0.55f, origin.y - radius * 0.55f),
            size = Size(radius * 1.1f, radius * 1.1f),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

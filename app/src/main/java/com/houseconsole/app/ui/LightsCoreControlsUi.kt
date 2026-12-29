package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

internal fun cohesiveSliderFillColor(t: WcTokens, lampTint: Color?): Color {
    // Native House Console Amber fill (gently blended with live RGB/Kelvin lamp tint when lit)
    val baseAmber = if (t.dark) WcTokens.Amber.copy(alpha = 0.72f) else WcTokens.Amber.copy(alpha = 0.78f)
    if (lampTint == null) return baseAmber
    val maxC = maxOf(lampTint.red, lampTint.green, lampTint.blue)
    val minC = minOf(lampTint.red, lampTint.green, lampTint.blue)
    val sat = if (maxC > 0.01f) (maxC - minC) / maxC else 0f
    // Preserve pastel bulb identity (sage, lavender, rose) instead of overriding with heavy Amber
    return if (sat > 0.18f) {
        lerp(WcTokens.Amber, lampTint, 0.82f).copy(alpha = if (t.dark) 0.78f else 0.82f)
    } else {
        lerp(WcTokens.Amber, lampTint, 0.36f).copy(alpha = if (t.dark) 0.74f else 0.78f)
    }
}

internal fun cohesiveIconTint(t: WcTokens, lampTint: Color?): Color {
    if (lampTint == null) return t.inkMuted
    val maxC = maxOf(lampTint.red, lampTint.green, lampTint.blue)
    val minC = minOf(lampTint.red, lampTint.green, lampTint.blue)
    val sat = if (maxC > 0.01f) (maxC - minC) / maxC else 0f
    return if (sat > 0.18f) lampTint else WcTokens.Amber
}

private fun isDimTheme(t: WcTokens): Boolean = t.isDim

/** Native House Console circular power button (`t.lights` when active, matching Climate's circular power button). */
@Composable
fun LightPowerButton(
    on: Boolean,
    enabled: Boolean = true,
    size: Dp = 42.dp,
    cornerRadius: Dp = 21.dp,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val onBg = t.lights
    val onFg = t.onLights
    val bg by animateColorAsState(if (on) onBg else t.sunken, tween(180), label = "pwr_bg")
    val fg by animateColorAsState(if (on) onFg else t.inkMuted, tween(180), label = "pwr_fg")
    val shape = CircleShape
    val haptic = LocalHapticFeedback.current

    Box(
        modifier = Modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(bg)
            .border(1.dp, if (on) Color.Transparent else t.border, shape)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = fg),
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        MdiIcon("power", fg, Modifier.size(size * 0.48f))
    }
}

/** Calm circular palette/tune button placed beside the power squircle. */
@Composable
fun LightPaletteButton(
    active: Boolean,
    lampTint: Color?,
    size: Dp = 40.dp,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val accent = cohesiveIconTint(t, lampTint ?: LightsModel.defaultWarmTint)
    val bg by animateColorAsState(
        if (active) accent.copy(alpha = if (t.dark) 0.20f else 0.16f) else t.sunken,
        tween(180),
        label = "pal_bg",
    )
    val fg by animateColorAsState(if (active) accent else t.inkMuted, tween(180), label = "pal_fg")

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, if (active) accent.copy(alpha = 0.42f) else t.border, CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = t.ink),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        MdiIcon("palette-outline", fg, Modifier.size(size * 0.48f))
    }
}

/** Rounded-square chevron toggle matching the exact height & radius of [CohesiveBrightnessSlider]. */
@Composable
fun LightExpandButton(
    expanded: Boolean,
    size: Dp = 40.dp,
    cornerRadius: Dp = 12.dp,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    val rot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
        label = "expand_rot",
    )
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(t.sunken)
            .border(1.dp, t.border, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, color = t.ink),
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        MdiIcon("chevron-down", t.inkMuted, Modifier.size(19.dp).graphicsLayer { rotationZ = rot })
    }
}

/**
 * Tactile pill brightness slider with inset vertical notch thumb & inline right-aligned percentage.
 * Supports both tap-to-set and smooth drag with finger-tracking value bubble.
 */
@Composable
fun CohesiveBrightnessSlider(
    percent: Int,
    isOn: Boolean,
    onCommit: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    lampTint: Color? = null,
    height: Dp = 40.dp,
    cornerRadius: Dp = 12.dp,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    var barWidthPx by remember { mutableIntStateOf(0) }

    val targetFrac = if (isOn) (percent.coerceIn(0, 100) / 100f) else 0f
    val animFrac by animateFloatAsState(
        targetValue = targetFrac,
        animationSpec = tween(200),
        label = "bri_frac",
    )
    val shownFrac = (dragFrac ?: animFrac).coerceIn(0f, 1f)
    val shownPct = if (dragFrac != null) {
        (dragFrac!! * 100f).roundToInt().coerceIn(1, 100)
    } else if (isOn) {
        percent.coerceIn(1, 100)
    } else {
        0
    }

    val fillColor by animateColorAsState(
        targetValue = cohesiveSliderFillColor(t, if (isOn || dragFrac != null) lampTint else null),
        animationSpec = tween(220),
        label = "bri_fill",
    )
    val thumbColor = Color.White.copy(alpha = 0.94f)
    val shape = RoundedCornerShape(cornerRadius)

    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .onSizeChanged { barWidthPx = it.width },
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(t.sunken)
                .border(1.dp, t.border, shape)
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { o ->
                        val pct = ((o.x / size.width.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, 100)
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCommit(pct)
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            dragFrac?.let {
                                val pct = (it * 100f).roundToInt().coerceIn(1, 100)
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onCommit(pct)
                            }
                            dragFrac = null
                        },
                        onDragCancel = { dragFrac = null },
                    ) { ch, _ ->
                        dragFrac = (ch.position.x / size.width.coerceAtLeast(1)).coerceIn(0.01f, 1f)
                    }
                },
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val fillW = size.width * shownFrac
                val cr = cornerRadius.toPx()
                if (fillW > 1f) {
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset.Zero,
                        size = Size(fillW.coerceAtLeast(cr * 0.9f).coerceAtMost(size.width), size.height),
                        cornerRadius = CornerRadius(cr, cr),
                    )
                    // Crisp vertical bar notch thumb inset near the fill's leading edge
                    val barW = 3.5.dp.toPx()
                    val barH = (size.height * 0.42f).coerceIn(12.dp.toPx(), 18.dp.toPx())
                    val inset = 8.dp.toPx()
                    val thumbX = (fillW - inset - barW).coerceIn(6.dp.toPx(), (size.width - barW - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                    val thumbY = (size.height - barH) / 2f
                    drawRoundRect(
                        color = thumbColor,
                        topLeft = Offset(thumbX, thumbY),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            val label = if (shownPct > 0) "$shownPct %" else "Off"
            val labelColor = when {
                shownFrac >= 0.94f -> t.onLights
                else -> t.inkMuted
            }
            Text(
                text = label,
                style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                color = labelColor,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 12.dp),
            )
        }

        SliderValueBubble(
            text = "$shownPct %",
            fraction = shownFrac,
            visible = dragFrac != null,
            trackWidthPx = barWidthPx,
            thumbInsetPx = 0f,
            bubbleColor = WcTokens.Amber,
            textColor = Color(0xFF111315),
            yOffsetDp = (-38).dp,
        )
    }
}

/** Smooth Kelvin warmth bar with vertical notch thumb matching [CohesiveBrightnessSlider]. */
@Composable
fun CohesiveWarmthSlider(
    kelvin: Int,
    minK: Int = 2200,
    maxK: Int = 6500,
    onCommit: (Int) -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val lo = minK.toFloat()
    val hi = maxK.coerceAtLeast(minK + 100).toFloat()
    val cur = kelvin.toFloat().coerceIn(lo, hi)
    var dragK by remember { mutableStateOf<Float?>(null) }
    var barWidthPx by remember { mutableIntStateOf(0) }
    val shownK = (dragK ?: cur).roundToInt()
    val frac = ((shownK - lo) / (hi - lo)).coerceIn(0f, 1f)
    val shape = RoundedCornerShape(11.dp)

    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("WARMTH", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
            Text("${shownK} K", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().onSizeChanged { barWidthPx = it.width }) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .clip(shape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color(0xFFF3B462), Color(0xFFF8E5C2), Color(0xFFF4F6FA), Color(0xFFBBDDF8)),
                        ),
                    )
                    .border(1.dp, t.border, shape)
                    .pointerInput(lo, hi) {
                        detectTapGestures { o ->
                            val f = (o.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val target = (lo + f * (hi - lo)).roundToInt()
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCommit(target)
                        }
                    }
                    .pointerInput(lo, hi) {
                        detectHorizontalDragGestures(
                            onDragEnd = {
                                dragK?.let {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onCommit(it.roundToInt())
                                }
                                dragK = null
                            },
                            onDragCancel = { dragK = null },
                        ) { ch, _ ->
                            val f = (ch.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            dragK = lo + f * (hi - lo)
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas
                    val barW = 4.dp.toPx()
                    val barH = 16.dp.toPx()
                    val pad = 8.dp.toPx()
                    val cx = (size.width * frac).coerceIn(pad, (size.width - pad).coerceAtLeast(pad))
                    val topY = (size.height - barH) / 2f
                    drawRoundRect(
                        color = Color(0x38000000),
                        topLeft = Offset(cx - barW / 2f - 1.dp.toPx(), topY - 1.dp.toPx()),
                        size = Size(barW + 2.dp.toPx(), barH + 2.dp.toPx()),
                        cornerRadius = CornerRadius(barW, barW),
                    )
                    drawRoundRect(
                        color = Color(0xFF2B2F38),
                        topLeft = Offset(cx - barW / 2f, topY),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }

            SliderValueBubble(
                text = "${shownK}K",
                fraction = frac,
                visible = dragK != null,
                trackWidthPx = barWidthPx,
                thumbInsetPx = 0f,
                bubbleColor = if (t.dark) Color(0xFFE7E9EF) else Color(0xFF3E424B),
                textColor = t.onLights,
                yOffsetDp = (-36).dp,
            )
        }
    }
}

/* ========================================================================== */
/* ATMOSPHERIC LIGHTING SCENE SWATCH STRIP                                    */
/* ========================================================================== */

@Composable
fun LightSceneStrip(
    activePresetId: String?,
    onSelectPreset: (LightScenePreset) -> Unit,
    modifier: Modifier = Modifier,
    includeCuratedPresets: Boolean = true,
    haScenes: List<Entity> = emptyList(),
    onActivateHaScene: ((Entity) -> Unit)? = null,
    onCanvas: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val tileBg = if (onCanvas) t.surface else t.sunken

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (includeCuratedPresets) {
            items(LightScenePresets.all, key = { it.id }) { preset ->
            val active = preset.id == activePresetId
            val borderColor by animateColorAsState(
                if (active) preset.dotColor.copy(alpha = if (t.dark) 0.36f else 0.44f) else t.border,
                tween(200),
                label = "scene_border",
            )
            val shape = RoundedCornerShape(18.dp)
            Column(
                modifier = Modifier
                    .width(90.dp)
                    .shadow(if (!t.dark && onCanvas) 2.dp else 0.dp, shape, ambientColor = Color(0x10111315), spotColor = Color(0x10111315))
                    .clip(shape)
                    .background(tileBg)
                    .border(if (active) 1.25.dp else 1.dp, borderColor, shape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = ripple(bounded = true, color = t.ink),
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onSelectPreset(preset)
                    }
                    .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 11.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AtmosphericSwatchSquare(preset.gradientColors, size = 68.dp, radius = 14.dp)
                Spacer(Modifier.height(9.dp))
                Text(
                    text = preset.label,
                    style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (active) {
                        Box(
                            Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(preset.dotColor),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = "${preset.brightnessPct} %",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = if (active) t.ink.copy(alpha = 0.80f) else t.inkMuted,
                        maxLines = 1,
                    )
                }
            }
            }
        }

        if (haScenes.isNotEmpty() && onActivateHaScene != null) {
            items(haScenes, key = { it.id }) { scene ->
                val shape = RoundedCornerShape(18.dp)
                val colors = remember(scene.id, scene.name) { LightsModel.gradientForHaScene(scene) }
                Column(
                    modifier = Modifier
                        .width(90.dp)
                        .shadow(if (!t.dark && onCanvas) 2.dp else 0.dp, shape, ambientColor = Color(0x10111315), spotColor = Color(0x10111315))
                        .clip(shape)
                        .background(tileBg)
                        .border(1.dp, t.border, shape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onActivateHaScene(scene)
                        }
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 11.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AtmosphericSwatchSquare(colors, size = 68.dp, radius = 14.dp)
                    Spacer(Modifier.height(9.dp))
                    Text(
                        text = scene.name,
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Scene",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                        color = t.inkMuted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun AtmosphericSwatchSquare(colors: List<Color>, size: Dp, radius: Dp) {
    val t = LocalWc.current
    val shape = RoundedCornerShape(radius)
    Box(
        Modifier
            .size(size)
            .clip(shape)
            .border(0.75.dp, Color.White.copy(alpha = if (t.dark) 0.14f else 0.35f), shape),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.linearGradient(
                    colors = colors,
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height),
                ),
            )
            // Soft luminous upper-left bloom for tactile painter-swatch depth
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(this.size.width * 0.22f, this.size.height * 0.20f),
                    radius = this.size.width * 0.85f,
                ),
            )
        }
    }
}

/* ========================================================================== */
/* INLINE TUNE PANEL (WARMTH + COLOUR + EFFECTS)                              */
/* ========================================================================== */

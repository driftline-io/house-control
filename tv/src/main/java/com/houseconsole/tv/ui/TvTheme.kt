package com.houseconsole.tv.ui

import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.R

/** Cinematic 10-foot living-room dark obsidian color palette tuned for OLED/QLED TVs. */
object TvColors {
    val Bg = Color(0xFF090A0C)
    val BgElevated = Color(0xFF0E1014)
    val Surface = Color(0xFF131519)
    val SurfaceFocused = Color(0xFF1C1F26)
    val SurfaceBright = Color(0xFF232730)
    val Border = Color(0xFF2A2E38)
    val BorderSubtle = Color(0xFF1C1F26)

    val Ink = Color(0xFFF4F5F7)
    val InkMuted = Color(0xFF9D9B95)
    val InkDim = Color(0xFF63625D)

    val Sky = Color(0xFF4DB6F2)
    val Blue = Color(0xFF649EFF)
    val Emerald = Color(0xFF2FD494)
    val Teal = Color(0xFF2BC4B2)
    val Amber = Color(0xFFF2AE30)
    val Gold = Color(0xFFF4BA42)
    val Violet = Color(0xFF9387F7)
    val Pink = Color(0xFFEC6E8A)
    val Rose = Color(0xFFF2646D)
    val Red = Color(0xFFF25F58)
}

/** Shared Google TV motion tokens aligned with phone/tablet `Motion.kt` and SwiftUI `HouseMotion`. */
object TvMotion {
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val SpringFocus = spring<Float>(dampingRatio = 0.76f, stiffness = 420f)
}

enum class TvMotionLevel(val prefKey: String, val label: String) {
    FULL("full", "Full"),
    REDUCED("reduced", "Reduced"),
    STILL("still", "Still");

    companion object {
        fun resolve(prefRaw: String, osReduced: Boolean): TvMotionLevel = when (prefRaw.trim().lowercase()) {
            "still" -> STILL
            "reduced" -> REDUCED
            "off" -> STILL
            else -> if (osReduced) REDUCED else FULL
        }
    }
}

val LocalTvMotionLevel = compositionLocalOf { TvMotionLevel.FULL }
val LocalTvReducedMotion = compositionLocalOf { false }
/** Tracks recent D-pad travel direction (`-1`..`+1` on X/Y) for subtle 2 dp focus anticipation nudges. */
class TvFocusDirectionState {
    var x by mutableStateOf(0f)
    var y by mutableStateOf(0f)
}
val LocalTvFocusDirection = compositionLocalOf { TvFocusDirectionState() }

@Composable
private fun rememberTvSystemReducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun readScale(): Boolean = runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0.1f
    }.getOrDefault(false)
    var reduced by remember(ctx) { mutableStateOf(readScale()) }
    DisposableEffect(ctx) {
        val obs = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = readScale() }
        }
        runCatching { ctx.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, obs) }
        onDispose { runCatching { ctx.contentResolver.unregisterContentObserver(obs) } }
    }
    return reduced
}

private val TvMontserratFamily = FontFamily(
    Font(R.font.montserrat_light, FontWeight.Light),
    Font(R.font.montserrat_regular, FontWeight.Normal),
    Font(R.font.montserrat_medium, FontWeight.Medium),
    Font(R.font.montserrat_semibold, FontWeight.SemiBold),
    Font(R.font.montserrat_bold, FontWeight.Bold),
)

/** 10-foot TV typography hierarchy calibrated for 1080p Google TV (960×540dp @ 320dpi). */
object TvType {
    val heroClock = TextStyle(fontFamily = TvMontserratFamily, fontSize = 68.sp, fontWeight = FontWeight.Light, letterSpacing = (-1.5).sp, fontFeatureSettings = "tnum")
    val display = TextStyle(fontFamily = TvMontserratFamily, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp, fontFeatureSettings = "tnum")
    val h1 = TextStyle(fontFamily = TvMontserratFamily, fontSize = 22.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp, fontFeatureSettings = "tnum")
    val h2 = TextStyle(fontFamily = TvMontserratFamily, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val h3 = TextStyle(fontFamily = TvMontserratFamily, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val body = TextStyle(fontFamily = TvMontserratFamily, fontSize = 13.sp, fontWeight = FontWeight.Normal, lineHeight = 18.sp)
    val bodySm = TextStyle(fontFamily = TvMontserratFamily, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")
    val eyebrow = TextStyle(fontFamily = TvMontserratFamily, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
}

private val TvDarkScheme = darkColorScheme(
    primary = TvColors.Sky,
    onPrimary = Color(0xFF04101C),
    secondary = TvColors.Emerald,
    background = TvColors.Bg,
    surface = TvColors.Surface,
    onBackground = TvColors.Ink,
    onSurface = TvColors.Ink,
    error = TvColors.Red,
)

@Composable
fun TvTheme(motionPref: String = "full", content: @Composable () -> Unit) {
    val osReduced = rememberTvSystemReducedMotion()
    val motionLevel = TvMotionLevel.resolve(motionPref, osReduced)
    CompositionLocalProvider(
        LocalTvMotionLevel provides motionLevel,
        LocalTvReducedMotion provides (motionLevel != TvMotionLevel.FULL),
    ) {
        MaterialTheme(colorScheme = TvDarkScheme, content = content)
    }
}

private fun Modifier.tvFocusGlowHalo(
    focused: Boolean,
    accent: Color,
    shape: RoundedCornerShape,
): Modifier = if (!focused) this else drawBehind {
    val layers = listOf(8.dp to 0.06f, 5.dp to 0.12f, 2.5.dp to 0.22f)
    layers.forEach { (pad, alpha) ->
        val padPx = pad.toPx()
        val outer = Size(size.width + padPx * 2f, size.height + padPx * 2f)
        translate(-padPx, -padPx) {
            drawOutline(
                outline = shape.createOutline(outer, layoutDirection, this),
                color = accent.copy(alpha = alpha),
            )
        }
    }
}

private fun compositeTvSurfaceColor(focused: Boolean, active: Boolean, accent: Color): Color {
    val baseSurface = if (focused) TvColors.SurfaceFocused else TvColors.Surface
    val tintAlpha = when {
        focused && active -> 0.20f
        focused -> 0.08f
        active -> 0.13f
        else -> 0f
    }
    return if (tintAlpha > 0f) accent.copy(alpha = tintAlpha).compositeOver(baseSurface) else baseSurface
}

/**
 * Primary 10-foot D-pad focusable card:
 * - Scales smoothly (`1.04x`) with a crisp glowing accent ring & outer halo on TV remote focus.
 * - Supports optional custom D-pad Left/Right handlers (e.g., dimming lights or adjusting thermostat right from a card!).
 */
@Composable
fun TvFocusCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = TvColors.Sky,
    active: Boolean = false,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    contentPadding: PaddingValues = PaddingValues(14.dp),
    onDpadLeft: (() -> Boolean)? = null,
    onDpadRight: (() -> Boolean)? = null,
    onFocusChange: ((Boolean) -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val motionLevel = LocalTvMotionLevel.current
    val isStill = motionLevel == TvMotionLevel.STILL
    val focusDir = LocalTvFocusDirection.current
    val scale by animateFloatAsState(
        targetValue = if (focused && !isStill) 1.04f else 1f,
        animationSpec = if (isStill) snap() else TvMotion.SpringFocus,
        label = "tv_card_scale",
    )
    val nudgeX by animateFloatAsState(
        targetValue = if (focused && !isStill) focusDir.x * 2f else 0f,
        animationSpec = if (isStill) snap() else TvMotion.SpringFocus,
        label = "tv_card_nudge_x",
    )
    val nudgeY by animateFloatAsState(
        targetValue = if (focused && !isStill) focusDir.y * 2f else 0f,
        animationSpec = if (isStill) snap() else TvMotion.SpringFocus,
        label = "tv_card_nudge_y",
    )
    val bgColor by animateColorAsState(
        targetValue = compositeTvSurfaceColor(focused, active, accent),
        animationSpec = if (isStill) tween(0) else tween(180, easing = FastOutSlowInEasing),
        label = "tv_card_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            focused -> accent
            active -> accent.copy(alpha = 0.48f)
            else -> TvColors.Border
        },
        animationSpec = if (isStill) tween(0) else tween(160),
        label = "tv_card_border",
    )
    val borderWidth = if (focused) 2.5.dp else 1.dp
    val cardBrush = if (focused) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.08f).compositeOver(bgColor), bgColor))
    } else {
        SolidColor(bgColor)
    }

    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = nudgeX.dp.toPx()
                translationY = nudgeY.dp.toPx()
            }
            .tvFocusGlowHalo(focused, accent, shape)
            .clip(shape)
            .background(cardBrush, shape)
            .border(BorderStroke(borderWidth, borderColor), shape)
            .onFocusChanged { st ->
                focused = st.isFocused
                onFocusChange?.invoke(st.isFocused)
            }
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                if (native.action == KeyEvent.ACTION_DOWN) {
                    when (native.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            focusDir.x = -1f; focusDir.y = 0f
                            if (onDpadLeft?.invoke() == true) return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            focusDir.x = 1f; focusDir.y = 0f
                            if (onDpadRight?.invoke() == true) return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_UP -> { focusDir.x = 0f; focusDir.y = -1f }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { focusDir.x = 0f; focusDir.y = 1f }
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            onClick()
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .focusable(interactionSource = interactionSource)
            .padding(contentPadding),
    ) {
        content(focused)
    }
}

/**
 * Safety-protected TV remote card requiring a deliberate ~1.0s hold of the D-pad Center / OK button
 * (or long-press click) before executing sensitive actions like unlocking doors, disarming alarms,
 * or opening garage doors / EV trunks.
 */
@Composable
fun TvHoldToConfirmCard(
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = TvColors.Amber,
    holdDurationMs: Int = 1050,
    shape: RoundedCornerShape = RoundedCornerShape(16.dp),
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable BoxScope.(focused: Boolean, holding: Boolean, progress: Float) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var holding by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val progress = remember { Animatable(0f) }
    val isStillHold = LocalTvMotionLevel.current == TvMotionLevel.STILL

    LaunchedEffect(holding, isStillHold) {
        if (holding) {
            progress.snapTo(0f)
            progress.animateTo(1f, animationSpec = tween(holdDurationMs, easing = LinearEasing))
            if (holding) {
                holding = false
                onConfirmed()
                progress.snapTo(0f)
            }
        } else {
            if (isStillHold) progress.snapTo(0f) else progress.animateTo(0f, animationSpec = tween(180))
        }
    }

    val scale by animateFloatAsState(
        targetValue = when {
            isStillHold -> 1f
            holding -> 1.02f
            focused -> 1.04f
            else -> 1f
        },
        animationSpec = if (isStillHold) tween(0) else TvMotion.SpringFocus,
        label = "tv_hold_scale",
    )
    val holdBg = compositeTvSurfaceColor(focused, active = false, accent = accent)

    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .tvFocusGlowHalo(focused, accent, shape)
            .clip(shape)
            .background(holdBg)
            .border(BorderStroke(if (focused) 2.5.dp else 1.dp, if (focused) accent else TvColors.Border), shape)
            .onFocusChanged { st ->
                focused = st.isFocused
                if (!st.isFocused) holding = false
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        holding = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            holding = false
                        }
                    },
                )
            }
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                val isConfirmKey = native.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    native.keyCode == KeyEvent.KEYCODE_ENTER ||
                    native.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                if (isConfirmKey) {
                    when (native.action) {
                        KeyEvent.ACTION_DOWN -> {
                            if (native.repeatCount == 0) holding = true
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.ACTION_UP -> {
                            holding = false
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            }
            .focusable(interactionSource = interactionSource),
    ) {
        if (progress.value > 0.01f) {
            val p = progress.value
            Canvas(Modifier.matchParentSize()) {
                val outerRadius = shape.topStart.toPx(size, this)
                val innerRadius = (outerRadius - 2.dp.toPx()).coerceAtLeast(0f)
                drawRoundRect(
                    color = accent.copy(alpha = 0.24f),
                    topLeft = Offset.Zero,
                    size = Size(size.width * p, size.height),
                    cornerRadius = CornerRadius(outerRadius, outerRadius),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(2.dp.toPx(), 2.dp.toPx()),
                    size = Size(size.width - 4.dp.toPx(), size.height - 4.dp.toPx()),
                    cornerRadius = CornerRadius(innerRadius, innerRadius),
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Box(Modifier.padding(contentPadding)) {
            content(focused, holding, progress.value)
        }
    }
}

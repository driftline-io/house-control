package com.houseconsole.app.ui

import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring as ComposeSpring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.core.graphics.scale

/** Unified cross-platform motion tokens shared with Google TV, Wear OS, and SwiftUI HouseMotion. */
object Motion {
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    val EaseSheet = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)
    val EaseBreath = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)
    val SpringTactile = spring<Float>(dampingRatio = 0.85f, stiffness = 580f)
    val SpringFocus = spring<Float>(dampingRatio = 0.76f, stiffness = 420f)
    val SpringSettle = spring<Float>(dampingRatio = 0.90f, stiffness = 240f)
    val SpringColor = spring<Color>(dampingRatio = ComposeSpring.DampingRatioNoBouncy, stiffness = 480f)
    const val MICRO_MS = 120
    const val FAST_MS = 180
    const val BASE_MS = 280
    const val SLOW_MS = 480
    const val AMBIENT_AUTO_MS = 950
    const val LEAVE_MS = 140
    const val STEP_MS = 35
    const val MAX_STAGGER = 8
    const val TWEEN_MS = 450
    const val FLASH_MS = 1100
    const val HOLD_CONFIRM_MS = 900
    fun wordStep(count: Int) = (180 / maxOf(1, count)).coerceIn(18, 46)
}

/** Explicit user-selectable motion tier (independent of OS developer animator scale). */
enum class MotionLevel(val id: String, val label: String) {
    FULL("full", "Full"),
    REDUCED("reduced", "Reduced"),
    STILL("still", "Still");

    companion object {
        fun fromPref(raw: String): MotionLevel = when (raw.trim().lowercase()) {
            "still" -> STILL
            "reduced" -> REDUCED
            else -> FULL
        }

        fun resolve(pref: String, osReduced: Boolean): MotionLevel {
            val chosen = fromPref(pref)
            return if (osReduced && chosen == FULL) REDUCED else chosen
        }
    }
}

val LocalMotionLevel = compositionLocalOf { MotionLevel.FULL }

/** True when OS animator duration scale is disabled (`<= 0.1f`) or user picked `Reduced` / `Still`. */
val LocalReducedMotion = compositionLocalOf { false }

@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun readScale(): Boolean = runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0.1f
    }.getOrDefault(false)
    var reduced by remember(ctx) { mutableStateOf(readScale()) }
    DisposableEffect(ctx) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = readScale()
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        runCatching { ctx.contentResolver.registerContentObserver(uri, false, observer) }
        onDispose { runCatching { ctx.contentResolver.unregisterContentObserver(observer) } }
    }
    return reduced
}

/** API-independent decode-time downscaled multi-pass box blur (eliminates per-frame GPU blur thrash & API 26–30 no-ops). */
fun createBlurredBackdrop(bytes: ByteArray, targetSize: Int = 96, radius: Int = 5, passes: Int = 3): ImageBitmap? = runCatching {
    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
    val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return@runCatching null
    try {
        createBlurredBackdrop(decoded, targetSize = targetSize, radius = radius, passes = passes)
    } finally {
        decoded.recycle()
    }
}.getOrNull()

/** API-independent downscaled multi-pass box blur overload for already-decoded [Bitmap] instances. */
fun createBlurredBackdrop(source: Bitmap, targetSize: Int = 96, radius: Int = 5, passes: Int = 3): ImageBitmap? = runCatching {
    if (source.isRecycled || source.width <= 0 || source.height <= 0) return@runCatching null
    val aspect = source.width.toFloat() / source.height.coerceAtLeast(1).toFloat()
    val w = if (aspect >= 1f) targetSize else (targetSize * aspect).toInt().coerceAtLeast(16)
    val h = if (aspect >= 1f) (targetSize / aspect).toInt().coerceAtLeast(16) else targetSize
    val scaled = source.scale(w, h, true)
    val working = if (scaled === source) scaled.copy(Bitmap.Config.ARGB_8888, true) else scaled
    val pixels = IntArray(w * h)
    val tmp = IntArray(w * h)
    working.getPixels(pixels, 0, w, 0, 0, w, h)
    val r = radius.coerceIn(1, 12)
    val div = r * 2 + 1
    repeat(passes.coerceIn(1, 4)) {
        for (y in 0 until h) {
            var rSum = 0; var gSum = 0; var bSum = 0
            val row = y * w
            for (k in -r..r) {
                val c = pixels[row + k.coerceIn(0, w - 1)]
                rSum += (c ushr 16) and 0xFF; gSum += (c ushr 8) and 0xFF; bSum += c and 0xFF
            }
            for (x in 0 until w) {
                tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = pixels[row + (x - r).coerceIn(0, w - 1)]
                val inC = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
        for (x in 0 until w) {
            var rSum = 0; var gSum = 0; var bSum = 0
            for (k in -r..r) {
                val c = tmp[k.coerceIn(0, h - 1) * w + x]
                rSum += (c ushr 16) and 0xFF; gSum += (c ushr 8) and 0xFF; bSum += c and 0xFF
            }
            for (y in 0 until h) {
                pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                val outC = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                val inC = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                rSum += ((inC ushr 16) and 0xFF) - ((outC ushr 16) and 0xFF)
                gSum += ((inC ushr 8) and 0xFF) - ((outC ushr 8) and 0xFF)
                bSum += (inC and 0xFF) - (outC and 0xFF)
            }
        }
    }
    working.setPixels(pixels, 0, w, 0, 0, w, h)
    working.asImageBitmap()
}.getOrNull()

/** Which view is showing, and since when: a new view replays its entrance. */
data class ViewEpoch(val id: Int, val startedAt: Long)
val LocalViewEpoch = compositionLocalOf { ViewEpoch(0, 0L) }

/**
 * enterView: a card rises into place as its view opens (22 dp up, subtle scale, 480 ms), staggered 35 ms a step (max 8).
 * Respects [LocalReducedMotion] (quick 120 ms opacity fade when enabled).
 */
fun Modifier.rise(): Modifier = composed {
    val epoch = LocalViewEpoch.current
    val reduced = LocalReducedMotion.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val density = LocalDensity.current
    val p = remember(epoch, isStill) { Animatable(if (isStill || System.currentTimeMillis() - epoch.startedAt > 1200) 1f else 0f) }
    var y by remember(epoch) { mutableStateOf<Float?>(null) }
    LaunchedEffect(epoch, y != null, reduced, isStill) {
        if (isStill) { p.snapTo(1f); return@LaunchedEffect }
        val top = y ?: return@LaunchedEffect
        if (p.value >= 1f) return@LaunchedEffect
        if (reduced) {
            p.animateTo(1f, tween(Motion.MICRO_MS))
            return@LaunchedEffect
        }
        val step = with(density) { 110.dp.toPx() }
        val i = (top / step).toInt().coerceIn(0, Motion.MAX_STAGGER)
        delay((if (epoch.id > 0) Motion.LEAVE_MS else 0) + i * Motion.STEP_MS.toLong())
        p.animateTo(1f, tween(Motion.SLOW_MS, easing = Motion.EaseOut))
    }
    this.onGloballyPositioned { if (y == null) y = it.positionInRoot().y }
        .graphicsLayer {
            val v = p.value
            alpha = v
            if (!reduced && !isStill) {
                translationY = (1 - v) * 22.dp.toPx()
                scaleX = 0.985f + 0.015f * v
                scaleY = scaleX
            }
        }
}

/** A tap's feedback: pressed things shrink a little (respects [LocalReducedMotion] and [MotionLevel.STILL]). */
fun Modifier.pressScale(source: MutableInteractionSource, scale: Float = 0.97f): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val pressed by source.collectIsPressedAsState()
    val s by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed && !reduced && !isStill) scale else 1f,
        animationSpec = if (isStill) androidx.compose.animation.core.snap() else Motion.SpringTactile,
        label = "press",
    )
    graphicsLayer { scaleX = s; scaleY = s }
}

private val risingSeen = object : LinkedHashMap<String, String>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > 128
}

/** Word-level rising headline preserving kerning, ligatures, and screen-reader word grouping (bounded LRU cache). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RisingText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, delayMs: Int = 0, cacheKey: String? = null) {
    val epoch = LocalViewEpoch.current
    val reduced = LocalReducedMotion.current
    val animKey: Any = if (cacheKey == null) epoch else cacheKey
    val shouldAnimate = remember(animKey, text, reduced) {
        if (reduced) false
        else if (cacheKey == null) true
        else risingSeen[cacheKey] != text
    }
    if (!shouldAnimate) {
        Text(text, style = style, color = color, modifier = modifier)
        return
    }
    if (cacheKey != null) {
        LaunchedEffect(cacheKey, text) { risingSeen[cacheKey] = text }
    }
    val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val step = Motion.wordStep(words.size)
    FlowRow(modifier) {
        words.forEachIndexed { wi, word ->
            val p = remember(animKey, text, wi) { Animatable(0f) }
            LaunchedEffect(animKey, text, wi) {
                delay((delayMs + wi * step).toLong())
                p.animateTo(1f, tween(Motion.SLOW_MS, easing = Motion.EaseOut))
            }
            Text(
                if (wi < words.lastIndex) "$word " else word,
                style = style,
                color = color,
                modifier = Modifier.graphicsLayer {
                    val v = p.value
                    alpha = v
                    translationY = (1f - v) * size.height * 0.65f
                },
            )
        }
    }
}

/**
 * A reading that changes counts its way to the new value via vsync-synced [Animatable] (450 ms, ease-out),
 * flashing theme battery/alert colors before settling.
 */
@Composable
fun TweenText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = 1, softWrap: Boolean = false) {
    val t = LocalWc.current
    val reduced = LocalReducedMotion.current
    val num = Regex("-?\\d+(?:\\.\\d+)?")
    var shown by remember { mutableStateOf(text) }
    var target by remember { mutableStateOf(text) }
    var flash by remember { mutableStateOf<Color?>(null) }
    val progress = remember { Animatable(1f) }
    val ink = remember { Animatable(0f) }
    LaunchedEffect(text, reduced) {
        val from = target; target = text
        val a = num.findAll(from).toList(); val b = num.findAll(text).toList()
        if (reduced || from == text || a.size != 1 || b.size != 1 || from.replace(num, "#") != text.replace(num, "#")) {
            shown = text
            return@LaunchedEffect
        }
        val x0 = a[0].value.toDouble(); val x1 = b[0].value.toDouble(); val dec = b[0].value.substringAfter('.', "").length
        if (x0 == x1) { shown = text; return@LaunchedEffect }
        flash = if (x1 > x0) t.battery else t.alert
        ink.snapTo(1f)
        progress.snapTo(0f)
        progress.animateTo(1f, tween(Motion.TWEEN_MS, easing = Motion.EaseOut)) {
            shown = text.replace(num, "%.${dec}f".format(x0 + (x1 - x0) * value))
        }
        shown = text
        ink.animateTo(0f, tween(Motion.FLASH_MS - Motion.TWEEN_MS, easing = Motion.EaseOut))
    }
    Text(
        shown,
        modifier,
        color = flash?.let { lerp(color, it, ink.value) } ?: color,
        style = style.copy(fontFeatureSettings = "tnum"),
        maxLines = maxLines,
        softWrap = softWrap,
    )
}

/** Weather icons: registers ONLY the single infinite animation matching [condition] (5× less clock churn), respects [LocalReducedMotion]. */
@Composable
fun WxIcon(condition: String?, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    if (reduced) {
        Icon(WeatherIcons.of(condition), null, tint = tint, modifier = modifier.androidxSize(size))
        return
    }
    val inf = rememberInfiniteTransition(label = "wx")
    val anim = when (condition) {
        "sunny" -> "spin"
        "clear-night", "exceptional" -> "glow"
        "lightning", "lightning-rainy" -> "flash"
        "fog", "windy", "windy-variant" -> "drift"
        else -> "bob"
    }
    val mod = when (anim) {
        "spin" -> {
            val spin by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(30_000, easing = LinearEasing)), label = "spin")
            Modifier.graphicsLayer { rotationZ = spin }
        }
        "drift" -> {
            val drift by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2500, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "drift")
            Modifier.graphicsLayer { translationX = 4.dp.toPx() * drift }
        }
        "glow" -> {
            val breathe by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2200, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "breathe")
            Modifier.graphicsLayer { scaleX = 1 + 0.06f * breathe; scaleY = scaleX; alpha = 1 - 0.15f * breathe }
        }
        "flash" -> {
            val bob by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2250, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "bob")
            val strobe by inf.animateFloat(1f, 1f, infiniteRepeatable(keyframes { durationMillis = 5000; 1f at 0; 0.35f at 300; 1f at 450; 0.45f at 600; 1f at 750 }), label = "flash")
            Modifier.graphicsLayer { translationY = -3.dp.toPx() * bob; alpha = strobe }
        }
        else -> {
            val bob by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2250, easing = Motion.EaseBreath), RepeatMode.Reverse), label = "bob")
            Modifier.graphicsLayer { translationY = -3.dp.toPx() * bob }
        }
    }
    Icon(WeatherIcons.of(condition), null, tint = tint, modifier = modifier.androidxSize(size).then(mod))
}

private fun Modifier.androidxSize(s: Dp) = this.then(Modifier.size(s))

/** A placeholder block while data loads: the sunken colour, its brightness breathing slowly. */
@Composable
fun Skeleton(modifier: Modifier, radius: Dp = 8.dp) {
    val t = LocalWc.current
    val reduced = LocalReducedMotion.current
    val pulse = if (reduced) 0.78f else rememberInfiniteTransition(label = "skeleton").animateFloat(
        0.55f, 1f,
        infiniteRepeatable(tween(950, easing = Motion.EaseBreath), RepeatMode.Reverse),
        label = "pulse",
    ).value
    androidx.compose.foundation.layout.Box(modifier.graphicsLayer { alpha = pulse }.clip(RoundedCornerShape(radius)).background(t.sunken))
}

/** An event row's placeholder: the coloured bar, a title and a time line, a name pill. */
@Composable
fun EventSkeleton(modifier: Modifier = Modifier, titleWidth: Float = 0.6f) {
    Row(modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Skeleton(Modifier.width(5.dp).height(46.dp), 3.dp)
        Spacer(Modifier.width(12.dp))
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Skeleton(Modifier.fillMaxWidth(titleWidth).height(18.dp))
            Spacer(Modifier.height(8.dp))
            Skeleton(Modifier.fillMaxWidth(0.35f).height(14.dp))
        }
        Skeleton(Modifier.width(76.dp).height(30.dp), 15.dp)
    }
}

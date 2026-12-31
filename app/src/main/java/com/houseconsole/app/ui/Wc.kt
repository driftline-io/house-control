package com.houseconsole.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The wall console's design tokens ("A2 Luminous Stone" light, dark, and night-dimmed palettes,
 * plus automatic/optional WCAG 2.1 AA high-contrast "A2+" variants when OS High Contrast is active).
 */
data class WcTokens(
    val canvas: Color, val surface: Color, val sunken: Color,
    val ink: Color, val inkMuted: Color, val inkDim: Color,
    val accent: Color, val accent2: Color, val alert: Color, val border: Color,
    val dockBg: Color = Color(0xFA111315), val dockInk: Color = Color(0xFFF4F5F7), val dockInkMuted: Color,
    val dark: Boolean,
    val isDim: Boolean = false,
    val highContrast: Boolean = false,
    val solar: Color = if (dark) Color(0xFFF2AE30) else Color(0xFFDF840C),
    val lights: Color = if (dark) Color(0xFFF2AE30) else Color(0xFFE48C12),
    val battery: Color = if (dark) Color(0xFF2FD494) else Color(0xFF13A46D),
    val cool: Color = if (dark) Color(0xFF4DB6F2) else Color(0xFF1684C4),
    val house: Color = if (dark) Color(0xFF649EFF) else Color(0xFF2C6CE0),
    val export: Color = if (dark) Color(0xFF9387F7) else Color(0xFF6C5CE0),
    val ev: Color = if (dark) Color(0xFFEC6E8A) else Color(0xFFCE4D69),
    val fillSolar: Color = solar,
    val fillLights: Color = lights,
    val fillBattery: Color = battery,
    val fillCool: Color = cool,
    val fillHouse: Color = house,
    val fillExport: Color = export,
    val onAccent: Color = if (dark) Color(0xFF090A0C) else Color.White,
    val onAlert: Color = if (dark) Color(0xFF090A0C) else Color.White,
    val onLights: Color = if (dark) Color(0xFF090A0C) else Color.White,
    val onSolar: Color = if (dark) Color(0xFF090A0C) else Color.White,
    val onBattery: Color = if (dark) Color(0xFF090A0C) else Color.White,
) {
    companion object {
        // Default: A2 Luminous Stone (warm stone light & carbon obsidian dark, mineral accents)
        val Light = WcTokens(
            canvas = Color(0xFFF4F5F7), surface = Color.White, sunken = Color(0xFFEFF0F2),
            ink = Color(0xFF111315), inkMuted = Color(0xFF52565E), inkDim = Color(0xFF8A8F98),
            accent = Color(0xFF2155DB), accent2 = Color(0xFF119B67), alert = Color(0xFFD93832),
            border = Color(0x1A111315), dockBg = Color(0xFA111315), dockInk = Color(0xFFF4F5F7),
            dockInkMuted = Color(0xFF92969E), dark = false,
            solar = Color(0xFFDF840C), lights = Color(0xFFE48C12), battery = Color(0xFF13A46D),
            cool = Color(0xFF1684C4), house = Color(0xFF2C6CE0), export = Color(0xFF6C5CE0), ev = Color(0xFFCE4D69),
            onAccent = Color.White, onAlert = Color.White,
            onLights = Color(0xFF111315), onSolar = Color(0xFF111315), onBattery = Color.White,
        )
        val Dark = WcTokens(
            canvas = Color(0xFF090A0C), surface = Color(0xFF131519), sunken = Color(0xFF1C1F26),
            ink = Color(0xFFF4F5F7), inkMuted = Color(0xFF9D9B95), inkDim = Color(0xFF63625D),
            accent = Color(0xFF588DFF), accent2 = Color(0xFF2FD494), alert = Color(0xFFF25F58),
            border = Color(0x1CFFFFFF), dockBg = Color(0xFA101215), dockInk = Color(0xFFF4F5F7),
            dockInkMuted = Color(0xFF74726C), dark = true,
            solar = Color(0xFFF2AE30), lights = Color(0xFFF2AE30), battery = Color(0xFF2FD494),
            cool = Color(0xFF4DB6F2), house = Color(0xFF649EFF), export = Color(0xFF9387F7), ev = Color(0xFFEC6E8A),
        )
        val Dim = Dark.copy(
            canvas = Color(0xFF050607), surface = Color(0xFF0C0E11), sunken = Color(0xFF13161B),
            ink = Color(0xFFC5C8CE), inkMuted = Color(0xFF7A7872), inkDim = Color(0xFF4E4D49),
            accent = Color(0xFF3A64C4), accent2 = Color(0xFF23996A), alert = Color(0xFFC24B46),
            border = Color(0x10FFFFFF), dockBg = Color(0xFA0A0B0D), dockInk = Color(0xFFC5C8CE),
            dockInkMuted = Color(0xFF4E4D49), isDim = true,
            solar = Color(0xFFC88F28), lights = Color(0xFFC88F28), battery = Color(0xFF23996A),
            cool = Color(0xFF3C8EC2), house = Color(0xFF4B78C4), export = Color(0xFF6E64B8), ev = Color(0xFFB05067),
            fillSolar = Color(0xFFC88F28), fillLights = Color(0xFFC88F28), fillBattery = Color(0xFF23996A),
            fillCool = Color(0xFF3C8EC2), fillHouse = Color(0xFF4B78C4), fillExport = Color(0xFF6E64B8),
            onAccent = Color.White, onAlert = Color.White,
            onLights = Color(0xFF050607), onSolar = Color(0xFF050607), onBattery = Color(0xFF050607),
        )

        // Accessibility / High-Contrast: A2+ Luminous Stone (WCAG 2.1 AA >= 4.7:1 text, >= 3.16:1 fills)
        val LightHighContrast = Light.copy(
            inkDim = Color(0xFF5F636B), border = Color(0x28111315), dockInkMuted = Color(0xFFB0B4BC),
            accent = Color(0xFF1E4ED8), accent2 = Color(0xFF0A724C), alert = Color(0xFFBC2522),
            highContrast = true,
            solar = Color(0xFF945403), lights = Color(0xFF945403), battery = Color(0xFF0A724C),
            cool = Color(0xFF0D67A3), house = Color(0xFF1E4ED8), export = Color(0xFF5A48CE), ev = Color(0xFFAD314E),
            fillSolar = Color(0xFFC26E04), fillLights = Color(0xFFC26E04), fillBattery = Color(0xFF109463),
            fillCool = Color(0xFF1684C4), fillHouse = Color(0xFF2C6CE0), fillExport = Color(0xFF6C5CE0),
            onAccent = Color.White, onAlert = Color.White,
            onLights = Color(0xFF111315), onSolar = Color(0xFF111315), onBattery = Color.White,
        )
        val DarkHighContrast = Dark.copy(
            inkDim = Color(0xFF8E8C86), border = Color(0x24FFFFFF), dockInkMuted = Color(0xFF9D9B95),
            accent = Color(0xFF6696FF), accent2 = Color(0xFF2FD494), alert = Color(0xFFF2646D),
            highContrast = true,
            solar = Color(0xFFF4BA42), lights = Color(0xFFF4BA42), battery = Color(0xFF2FD494),
            cool = Color(0xFF4DB6F2), house = Color(0xFF6696FF), export = Color(0xFF9A8EF8), ev = Color(0xFFF07893),
            fillSolar = Color(0xFFF4BA42), fillLights = Color(0xFFF4BA42), fillBattery = Color(0xFF2FD494),
            fillCool = Color(0xFF4DB6F2), fillHouse = Color(0xFF6696FF), fillExport = Color(0xFF9A8EF8),
        )
        val DimHighContrast = Dim.copy(
            ink = Color(0xFFDFDDD6), inkMuted = Color(0xFFA09E97), inkDim = Color(0xFF7F7D77),
            border = Color(0x1FFFFFFF), dockInk = Color(0xFFDFDDD6), dockInkMuted = Color(0xFF7F7D77),
            accent = Color(0xFF5E8EFF), accent2 = Color(0xFF2CC489), alert = Color(0xFFE85E66),
            highContrast = true,
            solar = Color(0xFFE5AE3C), lights = Color(0xFFE5AE3C), battery = Color(0xFF2CC489),
            cool = Color(0xFF4AAAE3), house = Color(0xFF5E8EFF), export = Color(0xFF9286EE), ev = Color(0xFFE3708A),
            fillSolar = Color(0xFFE5AE3C), fillLights = Color(0xFFE5AE3C), fillBattery = Color(0xFF2CC489),
            fillCool = Color(0xFF4AAAE3), fillHouse = Color(0xFF5E8EFF), fillExport = Color(0xFF9286EE),
            onAccent = Color(0xFF050607), onAlert = Color(0xFF050607),
            onLights = Color(0xFF050607), onSolar = Color(0xFF050607), onBattery = Color(0xFF050607),
        )

        fun resolve(dark: Boolean, isDimHour: Boolean, highContrast: Boolean): WcTokens = when {
            !dark -> if (highContrast) LightHighContrast else Light
            isDimHour -> if (highContrast) DimHighContrast else Dim
            else -> if (highContrast) DarkHighContrast else Dark
        }

        /** The card's own marigold amber for heating/lamps (A2 Raw default; prefer `t.lights`/`t.solar` in Composables). */
        val Amber = Color(0xFFDF840C)
    }
}

/**
 * Tracks Android's system High Contrast settings live:
 * - Accessibility "High contrast text" (`Settings.Secure.high_text_contrast_enabled`) across API 28+.
 * - Android 14+ (`API 34+`) `UiModeManager.contrast` display contrast preference (`>= 0.4f`).
 */
@Composable
fun rememberSystemHighContrast(): Boolean {
    val context = androidx.compose.ui.platform.LocalContext.current
    fun query(): Boolean {
        val textHc = runCatching {
            android.provider.Settings.Secure.getInt(context.contentResolver, "high_text_contrast_enabled", 0) == 1
        }.getOrDefault(false)
        val uiHc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val ui = context.getSystemService(android.app.UiModeManager::class.java)
                (ui?.contrast ?: 0f) >= 0.4f
            }.getOrDefault(false)
        } else false
        return textHc || uiHc
    }
    var enabled by remember(context) { mutableStateOf(query()) }
    androidx.compose.runtime.DisposableEffect(context) {
        val resolver = context.contentResolver
        val uri = android.provider.Settings.Secure.getUriFor("high_text_contrast_enabled")
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = query()
            }
        }
        runCatching { if (uri != null) resolver.registerContentObserver(uri, false, observer) }
        val uiListener = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val ui = context.getSystemService(android.app.UiModeManager::class.java)
            val l = android.app.UiModeManager.ContrastChangeListener { enabled = query() }
            runCatching { ui?.addContrastChangeListener(context.mainExecutor, l) }
            ui to l
        } else null
        enabled = query()
        onDispose {
            runCatching { resolver.unregisterContentObserver(observer) }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE && uiListener != null) {
                runCatching { uiListener.first?.removeContrastChangeListener(uiListener.second) }
            }
        }
    }
    return enabled
}

val LocalWc = staticCompositionLocalOf { WcTokens.Dark }

/** Extra bottom padding reserved when the floating mobile dock is visible. */
val LocalBottomDockClearance = staticCompositionLocalOf { 0.dp }

/** Home Assistant's configured house timezone, used for all house-wide clocks, schedules, tariffs, and alerts. */
val LocalHomeZone = staticCompositionLocalOf { java.time.ZoneId.systemDefault() }

/** Resolved unit system, distance/speed, 12h/24h clock, and English regional variant preferences. */
val LocalUnitPrefs = staticCompositionLocalOf { com.houseconsole.app.core.ResolvedUnitPrefs.METRIC }

/** Opt-in per-device screen-share privacy toggle masking MACs, BSSIDs, LAN IPs & exact coordinates. */
val LocalRedactHardwareIds = staticCompositionLocalOf { false }

val Montserrat = FontFamily(
    Font(R.font.montserrat_light, FontWeight.Light),
    Font(R.font.montserrat_regular, FontWeight.Normal),
    Font(R.font.montserrat_medium, FontWeight.Medium),
    Font(R.font.montserrat_semibold, FontWeight.SemiBold),
    Font(R.font.montserrat_bold, FontWeight.Bold),
)

val MontserratTypography = Typography().let { d ->
    Typography(
        displayLarge = d.displayLarge.copy(fontFamily = Montserrat),
        displayMedium = d.displayMedium.copy(fontFamily = Montserrat),
        displaySmall = d.displaySmall.copy(fontFamily = Montserrat),
        headlineLarge = d.headlineLarge.copy(fontFamily = Montserrat),
        headlineMedium = d.headlineMedium.copy(fontFamily = Montserrat),
        headlineSmall = d.headlineSmall.copy(fontFamily = Montserrat),
        titleLarge = d.titleLarge.copy(fontFamily = Montserrat),
        titleMedium = d.titleMedium.copy(fontFamily = Montserrat),
        titleSmall = d.titleSmall.copy(fontFamily = Montserrat),
        bodyLarge = d.bodyLarge.copy(fontFamily = Montserrat),
        bodyMedium = d.bodyMedium.copy(fontFamily = Montserrat),
        bodySmall = d.bodySmall.copy(fontFamily = Montserrat),
        labelLarge = d.labelLarge.copy(fontFamily = Montserrat),
        labelMedium = d.labelMedium.copy(fontFamily = Montserrat),
        labelSmall = d.labelSmall.copy(fontFamily = Montserrat),
    )
}

object WcType {
    // .label-md / topbar labels: small caps-like uppercase
    val label = TextStyle(fontFamily = Montserrat, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.08.em)
    val bodySm = TextStyle(fontFamily = Montserrat, fontSize = 13.sp, lineHeight = 18.sp)
    val body = TextStyle(fontFamily = Montserrat, fontSize = 15.sp, lineHeight = 21.sp)
    val headlineSm = TextStyle(fontFamily = Montserrat, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val headlineMd = TextStyle(fontFamily = Montserrat, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.01).em)
    val headlineLg = TextStyle(fontFamily = Montserrat, fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.02).em)
    val headlineXl = TextStyle(fontFamily = Montserrat, fontSize = 64.sp, lineHeight = 68.sp, fontWeight = FontWeight.Light, letterSpacing = (-0.03).em)
    val greeting = TextStyle(fontFamily = Montserrat, fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.02).em)
    val pageTitle = TextStyle(fontFamily = Montserrat, fontSize = 18.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.03).em)
}

val LocalAmbientOptics = staticCompositionLocalOf { com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec() }

@Composable
fun WcTheme(
    tokens: WcTokens,
    homeZone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    unitPrefs: com.houseconsole.app.core.ResolvedUnitPrefs = com.houseconsole.app.core.ResolvedUnitPrefs.METRIC,
    redactHardwareIds: Boolean = false,
    ambientOptics: com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec = com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec(),
    tactilePrefs: TactilePrefs = TactilePrefs(),
    content: @Composable () -> Unit,
) {
    val scheme = if (tokens.dark) darkColorScheme(primary = tokens.accent, background = tokens.canvas, surface = tokens.canvas, surfaceContainer = tokens.surface,
        surfaceContainerHigh = tokens.sunken, surfaceContainerLow = tokens.surface, onBackground = tokens.ink, onSurface = tokens.ink, onSurfaceVariant = tokens.inkMuted, outline = tokens.border)
    else lightColorScheme(primary = tokens.accent, background = tokens.canvas, surface = tokens.canvas, surfaceContainer = tokens.surface,
        surfaceContainerHigh = tokens.sunken, surfaceContainerLow = tokens.surface, onBackground = tokens.ink, onSurface = tokens.ink, onSurfaceVariant = tokens.inkMuted, outline = tokens.border)
    CompositionLocalProvider(
        LocalWc provides tokens,
        LocalHomeZone provides homeZone,
        LocalUnitPrefs provides unitPrefs,
        LocalRedactHardwareIds provides redactHardwareIds,
        LocalAmbientOptics provides ambientOptics,
        LocalTactilePrefs provides tactilePrefs,
    ) { MaterialTheme(colorScheme = scheme, typography = MontserratTypography, content = content) }
}

/** .wc-card: refined Apple/Bento surface, 24 dp corners, crisp 1 dp hairline ring. */
@Composable
fun WcCard(
    modifier: Modifier = Modifier,
    padding: Dp = 20.dp,
    enter: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalWc.current
    val optics = LocalAmbientOptics.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val animAngleDeg by animateFloatAsState(
        targetValue = optics.lightAngleDeg,
        animationSpec = if (isStill) snap() else Motion.SpringSettle,
        label = "wc_card_rim_angle",
    )
    val effectiveAngleDeg = if (isStill) optics.lightAngleDeg else animAngleDeg
    val shape = RoundedCornerShape(24.dp)
    val rimModifier = if (optics.alpha > 0.005f) {
        val rimTint = Color(optics.tintRgbHex).copy(alpha = optics.alpha)
        val rad = Math.toRadians(effectiveAngleDeg.toDouble())
        val dx = kotlin.math.cos(rad).toFloat()
        val dy = kotlin.math.sin(rad).toFloat()
        Modifier.drawWithContent {
            drawContent()
            val halfW = size.width * 0.5f; val halfH = size.height * 0.5f
            val brush = Brush.linearGradient(
                colors = listOf(rimTint, Color.Transparent, rimTint.copy(alpha = optics.alpha * 0.25f)),
                start = Offset(halfW + dx * halfW, halfH + dy * halfH),
                end = Offset(halfW - dx * halfW, halfH - dy * halfH),
            )
            val strokePx = 1.25.dp.toPx()
            val rPx = 24.dp.toPx()
            drawRoundRect(brush, topLeft = Offset(strokePx / 2f, strokePx / 2f), size = androidx.compose.ui.geometry.Size(size.width - strokePx, size.height - strokePx), cornerRadius = CornerRadius(rPx, rPx), style = Stroke(width = strokePx))
        }
    } else Modifier
    Column(
        (if (enter) Modifier.rise() else Modifier).then(modifier).fillMaxWidth()
            .shadow(if (t.dark) 0.dp else 3.dp, shape, ambientColor = Color(0x12111315), spotColor = Color(0x12111315))
            .clip(shape).background(t.surface)
            .border(1.dp, t.border, shape)
            .then(rimModifier)
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true, color = t.ink),
                    onClick = onClick,
                ) else Modifier
            )
            .padding(padding),
        content = content,
    )
}

/**
 * A tab's page: its cards in as many columns as fit at least `min` wide (one on a phone, two or three on the tablet), each column
 * packed on its own (a masonry, as the console's), so a wide screen is used rather than one stretched column.
 */
@androidx.compose.runtime.Composable
fun TabGrid(
    min: androidx.compose.ui.unit.Dp,
    spacing: androidx.compose.ui.unit.Dp = 16.dp,
    state: androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState(),
    content: androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.() -> Unit,
) {
    val navBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imeBottom = androidx.compose.foundation.layout.WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val dockBottom = LocalBottomDockClearance.current
    val effectiveNavBottom = (navBottom - imeBottom).coerceAtLeast(0.dp) + dockBottom
    androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid(
        columns = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells.Adaptive(min),
        state = state,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp + effectiveNavBottom),
        verticalItemSpacing = spacing, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(if (spacing < 16.dp) 32.dp else spacing), content = content)
}

/**
 * Floating pill + pointer bubble that glides smoothly above a slider thumb or drag bar at 120 Hz
 * while the user is pressing/dragging, so they see the exact target value before lifting off.
 */
@Composable
fun SliderValueBubble(
    text: String,
    fraction: Float,
    visible: Boolean,
    trackWidthPx: Int,
    thumbInsetPx: Float,
    bubbleColor: Color = LocalWc.current.accent,
    textColor: Color = LocalWc.current.onAccent,
    yOffsetDp: Dp = (-38).dp,
) {
    var lastText by remember { mutableStateOf(text) }
    if (visible && text.isNotEmpty()) lastText = text
    val isStillBubble = LocalMotionLevel.current == MotionLevel.STILL
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (isStillBubble) 0 else if (visible) 100 else 150),
        label = "bubbleAlpha",
    )
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.78f,
        animationSpec = tween(durationMillis = if (isStillBubble) 0 else if (visible) 110 else 150),
        label = "bubbleScale",
    )
    if (alpha <= 0.01f || trackWidthPx <= 0 || !fraction.isFinite()) return

    val density = LocalDensity.current
    var bubbleWidthPx by remember { mutableIntStateOf(0) }
    val clampedFrac = fraction.coerceIn(0f, 1f)
    val usable = (trackWidthPx - 2f * thumbInsetPx).coerceAtLeast(1f)
    val thumbX = thumbInsetPx + clampedFrac * usable
    val maxTx = (trackWidthPx - bubbleWidthPx).toFloat().coerceAtLeast(0f)
    val tx = (thumbX - bubbleWidthPx / 2f).coerceIn(0f, maxTx)
    val caretMax = with(density) { ((bubbleWidthPx / 2f) - 10.dp.toPx()).coerceAtLeast(0f) }
    val caretShift = (thumbX - (tx + bubbleWidthPx / 2f)).coerceIn(-caretMax, caretMax)
    val yPx = with(density) { yOffsetDp.toPx() }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .zIndex(20f)
            .onSizeChanged { bubbleWidthPx = it.width }
            .graphicsLayer {
                translationX = tx
                translationY = yPx
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
    ) {
        Box(
            Modifier
                .shadow(6.dp, RoundedCornerShape(10.dp), ambientColor = Color(0x40000000), spotColor = Color(0x55000000))
                .clip(RoundedCornerShape(10.dp))
                .background(bubbleColor)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                lastText,
                style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                color = textColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        val caretPath = remember { Path() }
        Canvas(
            Modifier
                .width(10.dp)
                .height(5.dp)
                .graphicsLayer { translationX = caretShift },
        ) {
            caretPath.reset()
            caretPath.moveTo(0f, 0f)
            caretPath.lineTo(size.width, 0f)
            caretPath.lineTo(size.width / 2f, size.height)
            caretPath.close()
            drawPath(caretPath, bubbleColor)
        }
    }
}

/** Material3 Slider paired with a finger-tracking [SliderValueBubble] shown while dragging or pressing. */
@Composable
fun BubbleSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = SliderDefaults.colors(),
    bubbleColor: Color = LocalWc.current.accent,
    bubbleTextColor: Color = LocalWc.current.onAccent,
    active: Boolean = false,
    formatValue: (Float) -> String = { "${Math.round(it)}" },
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isDragged by interactionSource.collectIsDraggedAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    var widthPx by remember { mutableIntStateOf(0) }
    val thumbInsetPx = with(LocalDensity.current) { 10.dp.toPx() }
    val lo = valueRange.start
    val hi = valueRange.endInclusive.coerceAtLeast(lo)
    val safeRange = lo..hi
    val safeValue = if (value.isFinite()) value.coerceIn(lo, hi) else lo
    val span = (hi - lo).takeIf { it > 0f } ?: 1f
    val frac = ((safeValue - lo) / span).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
    val showBubble = active || isDragged || isPressed

    Box(
        modifier.onSizeChanged { widthPx = it.width },
        contentAlignment = Alignment.CenterStart,
    ) {
        Slider(
            value = safeValue,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            valueRange = safeRange,
            onValueChangeFinished = onValueChangeFinished,
            colors = colors,
            interactionSource = interactionSource,
        )
        SliderValueBubble(
            text = formatValue(safeValue),
            fraction = frac,
            visible = showBubble,
            trackWidthPx = widthPx,
            thumbInsetPx = thumbInsetPx,
            bubbleColor = bubbleColor,
            textColor = bubbleTextColor,
            yOffsetDp = (-34).dp,
        )
    }
}

/** A heading across all the grid's columns. */
val FullLine = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan.FullLine

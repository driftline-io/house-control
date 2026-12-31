package com.houseconsole.wear.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

/** A2 Luminous Stone obsidian dark palette tuned for OLED Wear OS displays & battery efficiency. */
object WearColors {
    val Canvas = Color.Black             // True #000000 OLED black — zero glowing bezel edge, lowest battery draw
    val Surface = Color(0xFF131519)
    val SurfaceElevated = Color(0xFF1C1F26)
    val Border = Color(0xFF2A2E38)
    val Ink = Color(0xFFF4F5F7)
    val InkMuted = Color(0xFF9D9B95)

    val Accent = Color(0xFF588DFF)       // Mineral blue: climate, navigation, home load
    val Sky = Color(0xFF4DB6F2)          // Sky: grid import, cool
    val Gold = Color(0xFFF2AE30)         // Amber gold: lights, solar
    val Emerald = Color(0xFF2FD494)      // Emerald: home battery, locked, free power, home
    val Coral = Color(0xFFF25F58)        // Mineral coral: unlocked, alert, disarm, hold-to-confirm danger
    val Violet = Color(0xFF9387F7)       // Soft violet: grid export, voice assist, scenes
}

/** Shared Wear OS motion tokens matching Android `Motion.kt`, TV `TvMotion`, and iOS `HouseMotion`. */
object WearMotion {
    val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val SpringTactile = spring<Float>(dampingRatio = 0.85f, stiffness = 580f)
    val SpringFocus = spring<Float>(dampingRatio = 0.76f, stiffness = 420f)
    val SpringSettle = spring<Float>(dampingRatio = 0.90f, stiffness = 240f)
}

enum class WearMotionLevel(val prefKey: String, val label: String) {
    FULL("full", "Full"),
    REDUCED("reduced", "Reduced"),
    STILL("still", "Still");

    companion object {
        fun resolve(prefRaw: String, osReduced: Boolean): WearMotionLevel = when (prefRaw.trim().lowercase()) {
            "still", "off" -> STILL
            "reduced" -> REDUCED
            else -> if (osReduced) REDUCED else FULL
        }
    }
}

val LocalWearMotionLevel = compositionLocalOf { WearMotionLevel.FULL }
val LocalWearReducedMotion = compositionLocalOf { false }

@Composable
private fun rememberWearSystemReducedMotion(): Boolean {
    val ctx = LocalContext.current
    fun readScale(): Boolean = runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0.1f
    }.getOrDefault(false)
    var reduced by remember(ctx) { mutableStateOf(readScale()) }
    DisposableEffect(ctx) {
        val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = readScale() }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(
                Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
                false,
                obs,
            )
        }
        onDispose { runCatching { ctx.contentResolver.unregisterContentObserver(obs) } }
    }
    return reduced
}

private val wearPalette = Colors(
    primary = WearColors.Accent,
    primaryVariant = Color(0xFF3E6EDB),
    secondary = WearColors.Emerald,
    secondaryVariant = Color(0xFF21A873),
    background = WearColors.Canvas,
    surface = WearColors.Surface,
    error = WearColors.Coral,
    onPrimary = Color(0xFF060B16),
    onSecondary = Color(0xFF031710),
    onBackground = WearColors.Ink,
    onSurface = WearColors.Ink,
    onSurfaceVariant = WearColors.InkMuted,
    onError = Color.White,
)

@Composable
fun WearHouseTheme(motionPref: String = "full", content: @Composable () -> Unit) {
    val osReduced = rememberWearSystemReducedMotion()
    val motionLevel = WearMotionLevel.resolve(motionPref, osReduced)
    CompositionLocalProvider(
        LocalWearMotionLevel provides motionLevel,
        LocalWearReducedMotion provides (motionLevel != WearMotionLevel.FULL),
    ) {
        MaterialTheme(
            colors = wearPalette,
            content = content,
        )
    }
}

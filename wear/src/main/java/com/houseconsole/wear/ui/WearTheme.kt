package com.houseconsole.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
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
fun WearHouseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colors = wearPalette,
        content = content,
    )
}

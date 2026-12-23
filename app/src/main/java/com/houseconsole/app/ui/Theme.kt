package com.houseconsole.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The web app's colours (src/web/style.css): deep navy canvas, blue accent, warm lamp yellow
object Palette {
    val canvas = Color(0xFF0A0E1A)
    val card = Color(0xFF141A2A)
    val cardOn = Color(0xFF1E2538)
    val text = Color(0xFFE8ECF4)
    val muted = Color(0xFF8C96A8)
    val accent = Color(0xFF5B8DEF)
    val lamp = Color(0xFFFFC861)
    val ok = Color(0xFF4CD38A)
    val bad = Color(0xFFEF6B5B)
}

@Composable
fun HouseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent, background = Palette.canvas, surface = Palette.canvas, surfaceContainer = Palette.card,
            surfaceContainerHigh = Palette.cardOn, onBackground = Palette.text, onSurface = Palette.text, onSurfaceVariant = Palette.muted,
        ),
        typography = MontserratTypography,
        content = content,
    )
}

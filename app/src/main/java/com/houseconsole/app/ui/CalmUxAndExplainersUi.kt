package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Plain-language household copy helpers shared across Media, Energy, Lights, and TV views. */
object HouseholdCopy {
    fun formatStreamerType(raw: String): String {
        val clean = raw.trim().lowercase().replace('-', '_')
        return when (clean) {
            "apple_tv", "appletv" -> "Apple TV"
            "android_tv", "androidtv" -> "Android TV"
            "google_tv", "googletv" -> "Google TV"
            "fire_tv", "firetv" -> "Fire TV"
            "roku" -> "Roku"
            "chromecast" -> "Chromecast"
            "shield" -> "NVIDIA Shield"
            "webos" -> "LG webOS"
            "tizen" -> "Samsung Tizen"
            "" -> "Media box"
            else -> clean.split('_').filter { it.isNotBlank() }.joinToString(" ") { part ->
                part.replaceFirstChar { it.uppercase() }
            }
        }
    }
}

/** Compact 2-pill segmented control toggling calm Glance summaries vs. detailed Tuning views. */
@Composable
fun GlanceTuningToggleBar(
    isTuning: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(false to "Glance", true to "Tuning").forEach { (tuningVal, label) ->
            val selected = isTuning == tuningVal
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) t.accent else Color.Transparent)
                    .clickable { onToggle(tuningVal) }
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    label,
                    style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                    color = if (selected) t.onAccent else t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Small "?" button opening a one-sentence plain-language household explanation dialog. */
@Composable
fun PlainExplainerButton(
    title: String,
    explanation: String,
) {
    val t = LocalWc.current
    var open by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(28.dp)
            .clip(CircleShape)
            .clickable { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.HelpOutline,
            contentDescription = "About $title",
            tint = t.inkMuted,
            modifier = Modifier.size(16.dp),
        )
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title, style = WcType.headlineSm, color = t.ink) },
            text = { Text(explanation, style = WcType.bodySm, color = t.inkMuted) },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text("Got it") }
            },
        )
    }
}

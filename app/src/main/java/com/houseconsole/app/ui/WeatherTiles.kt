package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun SectionTitle(icon: ImageVector, text: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = t.ink, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = WcType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = 16.sp), color = t.ink)
    }
}

@Composable
internal fun PrecipitationTile(rainMm: Double?, chancePct: Double?, raining: Boolean?, modifier: Modifier) {
    val t = LocalWc.current
    Box(modifier.clip(RoundedCornerShape(26.dp)).background(t.surface).border(1.dp, t.border, RoundedCornerShape(26.dp)).padding(16.dp)) {
        val unitPrefs = LocalUnitPrefs.current
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Umbrella, null, tint = Color(0xFF588DFF), modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Precipitation", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                val precipVal = rainMm?.let { mm ->
                    val d = com.houseconsole.app.core.HouseUnits.mmToDisplay(mm, unitPrefs.isImperialDistance)
                    if (unitPrefs.isImperialDistance) {
                        if (mm > 0 && d < 0.01) "<0.01" else "%.2f".format(Locale.US, d)
                    } else {
                        if (mm > 0 && d < 0.2) "<0.2" else "%.1f".format(Locale.US, d).removeSuffix(".0")
                    }
                }
                TweenText(
                    precipVal ?: "—",
                    WcType.headlineXl.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.Medium),
                    t.ink,
                )
                if (rainMm != null) {
                    Text(" ${unitPrefs.precipUnit}", style = WcType.body.copy(fontSize = 16.sp), color = t.inkMuted, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp))
                }
            }
            Text(
                when {
                    raining == true -> "Raining now"
                    chancePct != null -> "${chancePct.roundToInt()}% chance today"
                    else -> "Rain since 9 am"
                },
                style = WcType.bodySm,
                color = if (raining == true) Color(0xFF588DFF) else t.inkMuted,
                maxLines = 2,
            )
        }
    }
}

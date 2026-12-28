package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun UsageMiniTile(value: String, unit: String, label: String, color: Color, modifier: Modifier) {
    val t = LocalWc.current
    Column(modifier.clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            TweenText(value, WcType.headlineSm.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp), color)
            if (unit.isNotEmpty()) {
                Text(
                    " $unit",
                    style = WcType.bodySm.copy(fontSize = 11.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(bottom = 1.dp),
                )
            }
        }
        Text(label, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun LegendDot(color: Color, text: String) {
    val t = LocalWc.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1)
    }
}

@Composable
internal fun StatChip(
    icon: String,
    c: Color,
    label: String,
    value: String,
    sub: String,
    modifier: Modifier,
    iconContent: (@Composable () -> Unit)? = null,
) {
    val t = LocalWc.current
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(horizontal = 11.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(t.surface), contentAlignment = Alignment.Center) {
            if (iconContent != null) iconContent() else MdiIcon(icon, c, Modifier.size(19.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = WcType.headlineSm.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.window.Dialog

@Composable
internal fun EventDetailDialog(e: Event, onDismiss: () -> Unit) {
    val t = LocalWc.current
    val shape = RoundedCornerShape(22.dp)
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(t.surface)
                .border(1.dp, t.border, shape)
                .padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    e.sharedCals.forEach { c ->
                        Box(Modifier.size(11.dp).clip(CircleShape).background(c.color))
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    e.sharedCals.joinToString(" · ") { it.label },
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = e.cal.color,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.inkMuted, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(e.summary, style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(8.dp))
            Text(
                "${CAL_WEEKDAY_FULL_DATE_FMT.format(e.start)} · ${timeRange(e)}",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
            if (e.location.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(e.location, style = WcType.bodySm, color = t.inkMuted)
            }
        }
    }
}

/** Stacked multi-color vertical stripe showing every family member sharing an event. */
@Composable
internal fun MultiCalStripe(cals: List<Cal>, modifier: Modifier) {
    val list = cals.ifEmpty { listOf(Cal("", "", Color(0xFF588DFF))) }
    if (list.size == 1) {
        Box(modifier.background(list.first().color))
    } else {
        Column(modifier) {
            list.forEach { c ->
                Box(Modifier.weight(1f).fillMaxWidth().background(c.color))
            }
        }
    }
}

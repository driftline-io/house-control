package com.houseconsole.app.ui

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecurityReadinessReport
import com.houseconsole.app.core.SecuritySensorSnapshot

/**
 * #1 + #3 "Is Everything Closed?" readiness banner with open duration badges, semantic tokens,
 * tabular numerals, animated color transitions, and 1-tap close/action buttons.
 */
@Composable
fun SecurityReadinessCard(
    report: SecurityReadinessReport,
    onActionItem: ((SecuritySensorSnapshot) -> Unit)? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    val t = LocalWc.current
    val targetTone = when {
        report.activeDetectors.isNotEmpty() -> t.alert
        report.openItems.isNotEmpty() -> t.solar
        else -> t.accent2
    }
    val tone by animateColorAsState(targetTone, Motion.SpringColor, label = "sec_tone")

    WcCard(padding = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(tone.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (report.allClosed) "shield-check" else "shield-alert-outline", tone, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("SECURITY READINESS", style = WcType.label.copy(fontSize = 11.5.sp), color = t.inkMuted)
                Text(
                    report.headline,
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = if (report.allClosed) t.ink else tone,
                )
            }
        }
        val listed = report.activeDetectors + report.openItems
        if (listed.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listed.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = WcType.body.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(SecurityReadinessPolicy.formatOpenDuration(item.lastChangedMs, nowMs), style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"), color = tone)
                        }
                        if (onActionItem != null) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(t.accent.copy(alpha = 0.14f))
                                    .clickable { onActionItem(item) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Close", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = t.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}

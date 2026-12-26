package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.ActionableAlert
import com.houseconsole.app.core.AlertActionKind
import com.houseconsole.app.core.PowerBreakdownSummary
import com.houseconsole.app.core.PresenceRoutinePrompt
import com.houseconsole.app.core.VirtualPowerEngine

/**
 * #3.2 Actionable Alert Center Card with 1-tap closed-loop responses.
 */
@Composable
fun ActionableAlertCenterCard(
    alerts: List<ActionableAlert>,
    onAction: (ActionableAlert, AlertActionKind) -> Unit,
) {
    val t = LocalWc.current
    if (alerts.isEmpty()) return
    WcCard(padding = 18.dp) {
        Text("ACTIONABLE ALERTS", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            alerts.take(6).forEach { alert ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(30.dp).clip(CircleShape).background(t.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon(alert.icon, t.accent, Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(alert.title, style = WcType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            if (alert.subtitle.isNotBlank()) {
                                Text(
                                    if (alert.silent) "${alert.subtitle} · Silent" else alert.subtitle,
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        alert.actions.forEach { act ->
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (act == AlertActionKind.OPEN_DOOR || act == AlertActionKind.MARK_DONE) t.accent.copy(alpha = 0.15f) else t.surface)
                                    .border(1.dp, t.border, RoundedCornerShape(50))
                                    .clickable { onAction(alert, act) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(act.label, style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * #3.3 Room-Level Energy & "Mystery Load" Insights Card powered by [VirtualPowerEngine].
 */
@Composable
fun RoomEnergyInsightsCard(
    summary: PowerBreakdownSummary,
    ratePerKwh: Double = 0.30,
    currencySymbol: String = "$",
) {
    val t = LocalWc.current
    WcCard(padding = 18.dp) {
        Text("ENERGY & MYSTERY LOAD", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(6.dp))
        Text(
            "Est. ${VirtualPowerEngine.formatCostBadge(summary.totalEstimatedWatts, ratePerKwh, currencySymbol)} · ${summary.standbyWatts.toInt()}W standby",
            style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = t.ink,
        )
        if (summary.unaccountedWatts > 20.0) {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(t.solar.copy(alpha = 0.14f))
                    .border(1.dp, t.solar.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("lightning-bolt-outline", t.solar, Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "${summary.unaccountedWatts.toInt()}W unexplained baseline (${VirtualPowerEngine.formatCostBadge(summary.unaccountedWatts, ratePerKwh, currencySymbol)})",
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                    color = t.solar,
                )
            }
        }
        if (summary.byRoom.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                summary.byRoom.entries.sortedByDescending { it.value }.take(5).forEach { (room, watts) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(room.replace('_', ' ').replaceFirstChar(Char::uppercase), style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                        Text(
                            "${watts.toInt()}W · ${VirtualPowerEngine.formatCostBadge(watts, ratePerKwh, currencySymbol)}",
                            style = WcType.label.copy(fontSize = 11.5.sp, fontFeatureSettings = "tnum"),
                            color = t.inkMuted,
                        )
                    }
                }
            }
        }
    }
}

/**
 * #3.4 Smart Presence-Driven Household Routine Prompts Card.
 */
@Composable
fun PresenceRoutinePromptCard(
    prompts: List<PresenceRoutinePrompt>,
    onAccept: (PresenceRoutinePrompt) -> Unit,
    onDismiss: (PresenceRoutinePrompt) -> Unit,
) {
    val t = LocalWc.current
    if (prompts.isEmpty()) return
    WcCard(padding = 18.dp) {
        Text("SUGGESTED ROUTINES", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            prompts.forEach { p ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(p.icon, t.accent, Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, style = WcType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(p.subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        p.actionLabel,
                        style = WcType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                        color = t.accent,
                        modifier = Modifier.clickable { onAccept(p) }.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    MdiIcon("close", t.inkDim, Modifier.size(16.dp).clickable { onDismiss(p) })
                }
            }
        }
    }
}

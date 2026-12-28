package com.houseconsole.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.ServiceCallSpec
import kotlin.math.roundToInt

/* -------------------------------------------------------------------------- */
/* 6.1 SEVERE-WEATHER AUTOPILOT CARD                                          */
/* -------------------------------------------------------------------------- */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SevereWeatherCard(
    alert: HouseholdMagic.SevereWeatherAlert,
    onRunAction: (String, List<ServiceCallSpec>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val tint = when (alert.kind) {
        "smoke" -> Color(0xFFD93832)
        "storm" -> Color(0xFF588DFF)
        else -> WcTokens.Amber
    }
    val icon = when (alert.kind) {
        "smoke" -> Icons.Filled.Air
        "storm" -> Icons.Filled.Thunderstorm
        else -> Icons.Filled.WbSunny
    }

    SwipeToDismissCard(itemKey = alert.id, cornerRadiusDp = 20, onDismiss = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(tint.copy(alpha = if (t.dark) 0.16f else 0.10f))
                .border(1.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(20.dp))
                .padding(horizontal = 15.dp, vertical = 13.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(alert.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), color = t.ink)
                    Text(alert.detail, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(t.surface.copy(alpha = 0.65f)).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
            }
            if (alert.actions.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    alert.actions.forEach { act ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(tint)
                                .clickable { onRunAction(act.label, act.calls) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(act.label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 6.2 BEDROOM ENVIRONMENT COACH CARD                                         */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepCoachCard(
    report: HouseholdMagic.SleepCoachReport,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val indigo = Color(0xFF818CF8)
    SwipeToDismissCard(itemKey = report.id, cornerRadiusDp = 22, onDismiss = onDismiss) {
        WcCard(padding = 18.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(indigo.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Bedtime, null, tint = indigo, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("SLEEP ENVIRONMENT COACH", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = indigo)
                    Text(report.headline, style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
            }
            Spacer(Modifier.height(6.dp))
            Text(report.advice, style = WcType.bodySm, color = t.inkMuted)
            if (report.stats.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    report.stats.forEach { st ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(st, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3.4 SOLAR SOILING DETECTOR BANNER                                          */
/* -------------------------------------------------------------------------- */

@Composable
fun SolarSoilingBanner(
    report: HouseholdMagic.SolarSoilingReport,
    onMarkCleaned: () -> Unit,
) {
    val t = LocalWc.current
    Column(
        Modifier
            .rise()
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(WcTokens.Amber.copy(alpha = if (t.dark) 0.15f else 0.10f))
            .border(1.dp, WcTokens.Amber.copy(alpha = 0.38f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(WcTokens.Amber.copy(alpha = 0.2f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.SolarPower, null, tint = WcTokens.Amber, modifier = Modifier.size(18.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Panels may need cleaning (−${report.dropPercent}% vs forecast)",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
                Text(report.message, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(WcTokens.Amber)
                .clickable(onClick = onMarkCleaned)
                .padding(horizontal = 14.dp, vertical = 7.dp),
        ) {
            Text("Mark Panels Cleaned", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 2.3 SMART PLUG APPLIANCE CYCLES CARD                                       */
/* -------------------------------------------------------------------------- */

@Composable
fun SmartPlugCyclesCard(
    cycles: List<HouseholdMagic.PlugApplianceCycle>,
    onDismissFinished: (String) -> Unit,
) {
    if (cycles.isEmpty()) return
    val t = LocalWc.current
    val emerald = Color(0xFF119B67)
    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(9.dp)).background(t.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Power, null, tint = t.accent, modifier = Modifier.size(17.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("SMART PLUG CYCLES", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
                Text("Detected from live power signatures", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cycles.forEach { c ->
                val badgeColor = if (c.finished) emerald else WcTokens.Amber
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .border(1.dp, badgeColor.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(c.icon, badgeColor, Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val sub = if (c.finished) {
                            val ago = (((System.currentTimeMillis() - (c.finishedAtMs ?: System.currentTimeMillis())) / 60_000L).coerceAtLeast(0L))
                            val agoStr = when {
                                ago == 0L -> "Just finished"
                                ago < 60L -> "Finished ${ago}m ago"
                                else -> "Finished ${ago / 60}h ${ago % 60}m ago"
                            }
                            "$agoStr — ready to unload"
                        } else {
                            val w = if (c.watts.isFinite()) c.watts.roundToInt() else 0
                            "Running · $w W"
                        }
                        Text(sub, style = WcType.bodySm.copy(fontSize = 12.sp), color = badgeColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (c.finished) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(emerald.copy(alpha = 0.16f)).clickable { onDismissFinished(c.entityId) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.CheckCircle, "Acknowledge", tint = emerald, modifier = Modifier.size(16.dp)) }
                    }
                }
            }
        }
    }
}

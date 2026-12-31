package com.houseconsole.app.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.NotificationsPaused
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.assistant.VoiceSatelliteConfig
import com.houseconsole.app.core.LenaSafetiesRuntime
import com.houseconsole.app.house
import kotlinx.coroutines.launch

/** #1 One-tap non-destructive Emergency Rehearsal card for speakers, phones & shutoff valves (< 45s). */
@Composable
fun EmergencyRehearsalCard() {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = remember(ctx) { runCatching { ctx.house }.getOrNull() }
    val entitiesState = app?.ha?.entities?.collectAsStateWithLifecycle()
    val notifyState = app?.ha?.notifyServices?.collectAsStateWithLifecycle()
    val report by LenaSafetiesRuntime.rehearsalReport.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.HealthAndSafety, null, tint = t.accent2, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Emergency Drill & Spark-Safe Gas", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    report?.detail ?: "Verify room speakers, phones & 45s shutoff valve response (non-destructive)",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = if (report?.passed == false) t.alert else t.inkMuted,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (running) t.sunken else t.accent2)
                    .clickable(enabled = !running) {
                        running = true
                        scope.launch {
                            runCatching {
                                LenaSafetiesRuntime.rehearseEmergency(
                                    entities = entitiesState?.value.orEmpty(),
                                    notifyServices = notifyState?.value.orEmpty().toList(),
                                    ha = app?.ha,
                                )
                            }
                            running = false
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    if (running) "Checking…" else "Rehearse",
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = if (running) t.inkMuted else Color.White,
                )
            }
        }
    }
}

/** #3 Shows "Why the house stayed quiet" logs and active 14-day manual-undo automation pauses. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeptQuietAndRespectCard() {
    val t = LocalWc.current
    val entries by LenaSafetiesRuntime.keptQuietLog.collectAsStateWithLifecycle()
    val respects by LenaSafetiesRuntime.respectWindows.collectAsStateWithLifecycle()
    if (entries.isEmpty() && respects.isEmpty()) return

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.NotificationsPaused, null, tint = t.accent, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Kept Quiet & 14-Day Undo Respect", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text("Why automations held back or yielded after your Undo", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }
        if (respects.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                respects.values.forEach { win ->
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.solar.copy(alpha = 0.14f))
                            .border(1.dp, t.solar.copy(alpha = 0.35f), RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${win.ruleTitle} · Paused 14d", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.ink)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Resume",
                            style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                            color = t.accent,
                            modifier = Modifier.clickable { LenaSafetiesRuntime.clearManualUndo(win.ruleKey) },
                        )
                    }
                }
            }
        }
        if (entries.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                entries.take(4).forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(e.ruleTitle, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(e.reasonText, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/** #2 / #3 / #4 Acoustic barge-in, Voice ID confirm, ephemeral 5m tone, and tool-less Prompt Firewall panel. */
@Composable
fun LenaVoiceAndFirewallSection(
    voiceCfg: VoiceSatelliteConfig,
    onUpdateVoiceCfg: ((VoiceSatelliteConfig) -> VoiceSatelliteConfig) -> Unit,
) {
    val t = LocalWc.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.surface)
            .border(1.dp, t.border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Shield, null, tint = t.accent2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Prompt Firewall · Tool-less summaries active", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent2)
        }
        LenaToggleRow("Barge-In Echo & 2s Ring Pauses", "Listen for \"Stop\" cleanly during 2s alarm pauses", voiceCfg.bargeInEchoFilter) { v ->
            onUpdateVoiceCfg { it.copy(bargeInEchoFilter = v) }
        }
        LenaToggleRow("Voice ID Confirmation", "Ask \"Was that you?\" before acting on unsure speaker matches", voiceCfg.voiceIdConfirmMaybe) { v ->
            onUpdateVoiceCfg { it.copy(voiceIdConfirmMaybe = v) }
        }
        LenaToggleRow("Ephemeral Whisper/Tone (5m TTL)", "Soften replies to whispers; purged in 5m, never saved", voiceCfg.ephemeralToneHints) { v ->
            onUpdateVoiceCfg { it.copy(ephemeralToneHints = v) }
        }
    }
}

@Composable
private fun LenaToggleRow(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val t = LocalWc.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

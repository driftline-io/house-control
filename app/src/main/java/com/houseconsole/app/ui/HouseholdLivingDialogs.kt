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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.BatonConfig
import com.houseconsole.app.core.HouseholdBaton
import com.houseconsole.app.core.HouseholdLivingEngine

@Composable
fun BatonManagerDialog(
    config: BatonConfig,
    onSave: (BatonConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var batons by remember(config) { mutableStateOf(config.batons) }
    var newTitle by remember { mutableStateOf("") }
    var newSchedule by remember { mutableStateOf("daily") }
    val emerald = Color(0xFF0E7C52)
    val coral = Color(0xFFD93832)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Pass the Baton · Check-Offs", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Shared auto-resetting check-offs synced across every phone, tablet & watch.", style = WcType.bodySm, color = t.inkMuted)
            Spacer(Modifier.height(12.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (batons.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(emerald.copy(alpha = if (t.dark) 0.16f else 0.10f))
                            .border(1.dp, emerald.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .clickable { batons = HouseholdLivingEngine.starterBatons() }
                            .padding(14.dp),
                    ) {
                        Text(
                            "+ Add Starter Pack (Feed Pets, Dishwasher, Meds, Bins, Plants)",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = emerald,
                        )
                    }
                }
                batons.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(b.icon.ifBlank { "check-circle" }, t.accent, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(b.title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Resets: ${b.resetSchedule.replace('_', ' ')}",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Box(
                            Modifier.size(40.dp).clip(CircleShape).clickable { batons = batons.filterNot { it.id == b.id } },
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("delete-outline", coral, Modifier.size(17.dp)) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("New check-off (e.g. Feed Cat, Lock Shed)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("daily" to "Daily", "twice_daily" to "2× Day", "weekly" to "Weekly", "manual" to "Manual").forEach { (k, lbl) ->
                        val sel = newSchedule == k
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(10.dp))
                                .clickable { newSchedule = k }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.accent else t.inkMuted)
                        }
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .clickable {
                            val clean = newTitle.trim()
                            if (clean.isNotBlank()) {
                                batons = batons + HouseholdBaton(
                                    id = "baton_${System.currentTimeMillis()}",
                                    title = clean,
                                    icon = "check-circle",
                                    resetSchedule = newSchedule,
                                )
                                newTitle = ""
                            }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+ Add Check-Off", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.accent)
                    .clickable {
                        onSave(config.copy(batons = batons))
                        onClose()
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Save Check-Offs", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent)
            }
        }
    }
}

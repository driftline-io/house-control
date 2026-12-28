package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Crib
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Healing
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.ActiveLifeEventMode
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.PredictiveActionEngine
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Area

@Composable
fun ActivateLifeModeDialog(
    kind: String,
    areas: List<Area>,
    onConfirm: (areaId: String, durationMinutes: Int) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val needsRoom = kind in setOf(
        LifeEventModesEngine.KIND_NAP,
        LifeEventModesEngine.KIND_SICK_DAY,
        LifeEventModesEngine.KIND_FOCUS_CALL,
    )
    val preferredArea = remember(kind, areas) {
        when (kind) {
            LifeEventModesEngine.KIND_NAP -> areas.firstOrNull {
                val n = it.name.lowercase(); "nursery" in n || "baby" in n || "bed" in n || "kid" in n
            }
            LifeEventModesEngine.KIND_FOCUS_CALL -> areas.firstOrNull {
                val n = it.name.lowercase(); "office" in n || "study" in n || "desk" in n
            }
            LifeEventModesEngine.KIND_SICK_DAY -> areas.firstOrNull { "bed" in it.name.lowercase() }
            else -> null
        } ?: areas.firstOrNull()
    }
    var selectedAreaId by remember(kind) { mutableStateOf(if (needsRoom) preferredArea?.id.orEmpty() else "") }
    var durationMin by remember(kind) { mutableIntStateOf(LifeEventModesEngine.defaultDurationMinutes(kind)) }
    val accent = lifeModeAccent(kind)
    val title = when (kind) {
        LifeEventModesEngine.KIND_NAP -> "Nap / Baby Asleep"
        LifeEventModesEngine.KIND_HOSTING -> "Hosting / Dinner Party"
        LifeEventModesEngine.KIND_SICK_DAY -> "Sick Day / Rest Mode"
        LifeEventModesEngine.KIND_FOCUS_CALL -> "Focus / On a Call"
        else -> "Activate Mode"
    }
    val subtitle = when (kind) {
        LifeEventModesEngine.KIND_NAP -> "Dims room lights, closes blinds, silences TTS & chimes in that room, and restores automatically when done."
        LifeEventModesEngine.KIND_HOSTING -> "Sets warm dining & living lighting, hides private bedroom views on the Wall Tablet, and suspends bedtime nudges."
        LifeEventModesEngine.KIND_SICK_DAY -> "Softens room lighting, sets gentle comfort climate, and mutes room chimes & routine nudges."
        LifeEventModesEngine.KIND_FOCUS_CALL -> "Sets crisp 4500K desk lighting, illuminates an On-Air lamp if mapped, and silences office TTS broadcasts."
        else -> ""
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.52f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        Icon(lifeModeIcon(kind), null, tint = accent, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(title, style = WcType.headlineSm, color = t.ink)
                        Text(subtitle, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                }

                if (needsRoom) {
                    Spacer(Modifier.height(14.dp))
                    Text("ROOM", style = WcType.label, color = t.inkDim)
                    Spacer(Modifier.height(6.dp))
                    if (areas.isEmpty()) {
                        Text(
                            "No areas configured in Home Assistant yet. Add rooms in Home Assistant to target this mode.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    } else {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            areas.forEach { a ->
                                val sel = a.id == selectedAreaId
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (sel) accent.copy(alpha = 0.22f) else t.sunken)
                                        .border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50))
                                        .clickable { selectedAreaId = a.id }
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                ) {
                                    Text(a.name, style = WcType.bodySm.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = if (sel) t.ink else t.inkMuted, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("AUTO-RESTORE AFTER", style = WcType.label, color = t.inkDim)
                Spacer(Modifier.height(6.dp))
                val durations = listOf(30 to "30m", 60 to "1h", 90 to "1.5h", 180 to "3h", 240 to "4h", 0 to "Manual")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    durations.forEach { (mins, lbl) ->
                        val sel = durationMin == mins
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) accent.copy(alpha = 0.22f) else t.sunken)
                                .border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50))
                                .clickable { durationMin = mins }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Text(lbl, style = WcType.bodySm.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = if (sel) t.ink else t.inkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }

                val canConfirm = !needsRoom || selectedAreaId.isNotBlank()
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Cancel", maxLines = 1, softWrap = false) }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (canConfirm) accent else t.sunken)
                            .clickable(enabled = canConfirm) {
                                onConfirm(selectedAreaId, durationMin)
                                onClose()
                            }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                    ) {
                        Text("Activate Mode", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (canConfirm) Color.White else t.inkDim, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** Interactive Grid Outage & Storm Survival Load-Shedding Sheet. */
@Composable
fun StormSurvivalDialog(
    status: LifeEventModesEngine.StormSurvivalStatus,
    onShedSingle: (LifeEventModesEngine.LoadShedCandidate) -> Unit,
    onShedAllAndArm: () -> Unit,
    onDisarm: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val red = Color(0xFFD93832)
    val emerald = Color(0xFF119B67)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.56f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(red.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Thunderstorm, null, tint = red, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Storm & Grid Outage Survival", style = WcType.headlineSm, color = t.ink)
                        Text(
                            if (status.gridOutageDetected) "Grid outage detected — running on home battery"
                            else if (status.modeArmed) "Storm survival mode armed"
                            else "Estimate battery backup runtime & shed heavy loads",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = if (status.gridOutageDetected) red else t.inkMuted,
                        )
                    }
                    Box(Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(12.dp),
                    ) {
                        Text("CURRENT BACKUP", style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkDim)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            status.survivalHours?.let { LifeEventModesEngine.formatDurationHours(it) } ?: "—",
                            style = WcType.headlineMd,
                            color = t.ink,
                        )
                        Text(
                            listOfNotNull(
                                status.batterySocPct?.let { "${it.toInt()}% SoC" },
                                status.currentLoadWatts?.let { "${it.toInt()} W load" },
                            ).joinToString(" · ").ifBlank { "Map battery & load sensors" },
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkMuted,
                        )
                    }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(emerald.copy(alpha = 0.12f))
                            .border(1.dp, emerald.copy(alpha = 0.3f), RoundedCornerShape(16.dp)).padding(12.dp),
                    ) {
                        Text("AFTER LOAD SHED", style = WcType.label.copy(fontSize = 9.5.sp), color = emerald)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            status.survivalHoursAfterShed?.let { LifeEventModesEngine.formatDurationHours(it) } ?: "—",
                            style = WcType.headlineMd,
                            color = emerald,
                        )
                        Text(
                            if (status.totalSheddableWatts > 0) "Saves ~${(status.totalSheddableWatts / 1000.0).let { "%.1f".format(it) }} kW" else "No heavy loads on",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkMuted,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                Text("HEAVY LOADS TO SHED", style = WcType.label, color = t.inkDim)
                Spacer(Modifier.height(6.dp))
                if (status.loadShedCandidates.isEmpty()) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(14.dp)) {
                        Text(
                            "No heavy non-essential loads (AC, pool pump, dryer, EV charger) are currently running.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                } else {
                    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(status.loadShedCandidates, key = { it.entityId }) { cand ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(t.sunken)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(cand.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val gainStr = if (cand.extraHoursGained >= 0.1) " · +${LifeEventModesEngine.formatDurationHours(cand.extraHoursGained)} battery" else ""
                                    Text("~${cand.estimatedWatts.toInt()} W$gainStr", style = WcType.label.copy(fontSize = 10.5.sp), color = emerald, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(red.copy(alpha = 0.16f))
                                        .border(1.dp, red.copy(alpha = 0.4f), RoundedCornerShape(50))
                                        .clickable { onShedSingle(cand) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.PowerSettingsNew, null, tint = red, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Turn Off", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = red, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (status.modeArmed) {
                        TextButton(onClick = { onDisarm(); onClose() }) { Text("End & Restore", color = t.inkMuted, maxLines = 1, softWrap = false) }
                    }
                    TextButton(onClick = onClose) { Text("Close", maxLines = 1, softWrap = false) }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(red)
                            .clickable {
                                onShedAllAndArm()
                                onClose()
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(
                            if (status.loadShedCandidates.isNotEmpty()) "Shed All & Arm" else "Arm Storm Mode",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

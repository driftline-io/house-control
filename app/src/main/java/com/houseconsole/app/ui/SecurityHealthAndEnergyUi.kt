package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SpeakerGroup
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.assistant.EnergyScheduler
import com.houseconsole.app.assistant.HomeHealthScanner
import com.houseconsole.app.core.EnergyAutoJob
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
internal fun CameraStillGridTile(cam: Entity, still: suspend (String) -> ByteArray, onClick: () -> Unit) {
    val t = LocalWc.current
    var bmp by remember(cam.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(cam.id) {
        bmp = withContext(Dispatchers.IO) {
            runCatching { still(cam.id).let { b -> decodeCameraStillOrNull(b, maxDimPx = 640) } }.getOrNull()
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 10f)
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        if (bmp != null) {
            Image(bmp!!, cam.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.Videocam, null, tint = t.inkDim, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.height(4.dp))
                    Text("Live · Tap to view", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.52f))
                .padding(horizontal = 8.dp, vertical = 5.dp),
        ) {
            Text(cam.name, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3.2 — MULTI-ROOM SPEAKER GROUPING & "MUSIC FOLLOW ME"                      */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakerGroupingCard(
    entities: Map<String, Entity>,
    devices: List<MediaDevice>,
    areaOf: Map<String, String>,
    currentRoomAreaId: String?,
    currentRoomName: String?,
    onJoin: (leaderId: String, memberIds: List<String>) -> Unit,
    onUnjoin: (memberId: String) -> Unit,
    onVolume: (entityId: String, level: Float) -> Unit,
) {
    val t = LocalWc.current
    val speakers = remember(devices, entities) {
        devices.filter { d ->
            val e = entities[d.id] ?: return@filter false
            d.kind == "speaker" || e.strings("group_members").isNotEmpty()
        }.mapNotNull { entities[it.id] }
    }
    if (speakers.size < 2) return

    val leader = remember(speakers) {
        speakers.firstOrNull { it.state == "playing" }
            ?: speakers.firstOrNull { it.strings("group_members").size > 1 }
            ?: speakers.first()
    }
    val groupMembers = remember(leader) { leader.strings("group_members").toSet().ifEmpty { setOf(leader.id) } }
    val roomSpeaker = remember(speakers, areaOf, currentRoomAreaId) {
        currentRoomAreaId?.let { aId -> speakers.firstOrNull { areaOf[it.id] == aId && it.id != leader.id } }
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.SpeakerGroup, null, tint = t.ev, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Multi-room speakers", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    if (groupMembers.size > 1) "${groupMembers.size} speakers grouped with ${leader.name}"
                    else "Tap speakers below to group with ${leader.name}",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
        }

        // "Music follow me" 1-tap transfer to the room you're physically standing in
        if (roomSpeaker != null && currentRoomName != null && leader.state == "playing" && roomSpeaker.id !in groupMembers) {
            Spacer(Modifier.height(10.dp))
            SecChip("Move music to $currentRoomName", t.ev, Color.White, null) {
                onJoin(leader.id, listOf(roomSpeaker.id))
            }
        }

        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            speakers.forEach { sp ->
                val isLeader = sp.id == leader.id
                val inGroup = isLeader || sp.id in groupMembers
                val vol = (sp.double("volume_level") ?: 0.4).toFloat().coerceIn(0f, 1f)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = inGroup,
                            enabled = !isLeader,
                            onCheckedChange = { checked ->
                                if (checked) onJoin(leader.id, listOf(sp.id)) else onUnjoin(sp.id)
                            },
                            modifier = Modifier.size(28.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(sp.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (isLeader) "Leader" else if (inGroup) "Grouped" else "${(vol * 100).roundToInt()}%",
                            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                            color = if (inGroup) t.ev else t.inkMuted,
                        )
                    }
                    if (inGroup) {
                        var dragVol by remember(sp.id) { mutableStateOf<Float?>(null) }
                        Slider(
                            value = dragVol ?: vol,
                            onValueChange = { next ->
                                dragVol = next
                                onVolume(sp.id, next)
                            },
                            onValueChangeFinished = { dragVol = null },
                            modifier = Modifier.fillMaxWidth().height(26.dp),
                        )
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 5.1 — HOME HEALTH & SILENT-FAILURE WATCHDOG DIALOG                         */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeHealthDialog(
    report: HomeHealthScanner.HealthReport,
    anomalies: List<com.houseconsole.app.core.ApplianceAnomalyEngine.HealthAnomaly> = emptyList(),
    doctorReport: com.houseconsole.core.ha.EntityHealthDoctor.HealthDoctorReport? = null,
    onInstallUpdate: (String) -> Unit,
    onSetBatteryType: (String, String) -> Unit,
    onConfirmApplyPatch: ((com.houseconsole.core.ha.EntityHealthDoctor.DoctorPatch) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val scoreCol = when { report.score >= 85 -> SEC_EMERALD; report.score >= 65 -> SEC_AMBER; else -> SEC_RED }
    var editingBatId by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(scoreCol.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Text("${report.score}", style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = scoreCol)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Home Health Watchdog", style = WcType.headlineSm, color = t.ink)
                        Text(
                            if (report.totalIssues == 0) "Every sensor, update and battery looks healthy"
                            else "${report.totalIssues} item${if (report.totalIssues == 1) "" else "s"} need attention",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                        )
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }

                if (report.pendingUpdates.isNotEmpty()) {
                    HealthHeader(Icons.Filled.SystemUpdate, "Firmware & software updates (${report.pendingUpdates.size})", SEC_INDIGO)
                    report.pendingUpdates.forEach { u ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(u.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("${u.installed} → ${u.latest}", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            SecChip("Install", SEC_INDIGO, Color.White, null) { onInstallUpdate(u.entityId) }
                        }
                    }
                }

                if (report.lowBatteries.isNotEmpty()) {
                    HealthHeader(Icons.Filled.BatteryAlert, "Low batteries (${report.lowBatteries.size})", SEC_AMBER)
                    report.lowBatteries.forEach { b ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(b.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                    Text(
                                        "${b.pct}%${if (b.batteryType.isNotBlank()) " · needs ${b.batteryType}" else ""}",
                                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                        color = SEC_AMBER,
                                    )
                                }
                                SecChip(if (b.batteryType.isBlank()) "Tag size" else b.batteryType, t.surface, t.ink, t.border) {
                                    editingBatId = if (editingBatId == b.entityId) null else b.entityId
                                }
                            }
                            if (editingBatId == b.entityId) {
                                Spacer(Modifier.height(6.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("CR2032", "CR2450", "CR123A", "2×AA", "2×AAA", "9V", "Clear").forEach { sz ->
                                        SecChip(sz, t.surface, t.ink, t.border) {
                                            onSetBatteryType(b.entityId, if (sz == "Clear") "" else sz)
                                            editingBatId = null
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (anomalies.isNotEmpty()) {
                    HealthHeader(Icons.Filled.Bolt, "HVAC & appliance anomalies (${anomalies.size})", SEC_AMBER)
                    anomalies.forEach { a ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(a.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                        }
                    }
                }

                if (report.unavailable.isNotEmpty()) {
                    HealthHeader(Icons.Filled.WifiOff, "Offline / unavailable (${report.unavailable.size})", SEC_RED)
                    report.unavailable.take(12).forEach { i ->
                        HealthIssueRow(i)
                    }
                }

                if (report.staleSensors.isNotEmpty()) {
                    HealthHeader(Icons.Filled.HealthAndSafety, "Silent / stale sensors (${report.staleSensors.size})", SEC_AMBER)
                    report.staleSensors.take(12).forEach { i ->
                        HealthIssueRow(i)
                    }
                }

                if (report.weakSignal.isNotEmpty()) {
                    HealthHeader(Icons.Filled.WifiOff, "Weak signal (${report.weakSignal.size})", SEC_AMBER)
                    report.weakSignal.take(10).forEach { i -> HealthIssueRow(i) }
                }
                doctorReport?.let { EntityHealthDoctorSection(report = it, onConfirmApplyPatch = onConfirmApplyPatch) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onClose) { Text("Done") } }
            }
        }
    }
}

@Composable
private fun HealthHeader(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 0.8.sp), color = color)
    }
}

@Composable
private fun HealthIssueRow(issue: HomeHealthScanner.HealthIssue) {
    val t = LocalWc.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(issue.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(issue.areaName?.takeIf { it.isNotBlank() }, issue.detail.takeIf { it.isNotBlank() }).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(meta, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 5.3 — AUTO-RUN ENERGY SCHEDULER CARD ("RUN WHEN FREE / SOLAR")             */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnergyAutoRunCard(
    entities: Map<String, Entity>,
    evals: List<EnergyScheduler.JobEvaluation>,
    onSaveJob: (EnergyAutoJob) -> Unit,
    onToggleJob: (String, Boolean) -> Unit,
    onDeleteJob: (String) -> Unit,
    onRunNow: (EnergyAutoJob) -> Unit,
) {
    val t = LocalWc.current
    var adding by remember { mutableStateOf(false) }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(SEC_EMERALD.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Bolt, null, tint = SEC_EMERALD, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Auto-run when power is free", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text("Arm any plug, pool pump, or appliance to start on free power or solar surplus", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
            SecChip("+ Schedule", SEC_EMERALD, Color.White, null) { adding = true }
        }

        if (evals.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("No scheduled energy jobs yet. Tap + Schedule to arm a load for the next free or solar-surplus window.", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkDim)
        } else {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                evals.forEach { ev ->
                    val j = ev.job
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(j.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ev.statusText, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (ev.readyNow) SEC_EMERALD else t.inkMuted)
                        }
                        Box(Modifier.size(30.dp).clip(CircleShape).background(t.surface).clickable { onRunNow(j) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.PlayArrow, "Run now", tint = t.accent, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = j.armed, onCheckedChange = { onToggleJob(j.id, it) })
                        Spacer(Modifier.width(4.dp))
                        Box(Modifier.size(28.dp).clip(CircleShape).clickable { onDeleteJob(j.id) }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.DeleteOutline, "Delete", tint = t.inkMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (adding) {
        ScheduleEnergyJobDialog(
            entities = entities,
            onSave = { job -> onSaveJob(job); adding = false },
            onClose = { adding = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleEnergyJobDialog(
    entities: Map<String, Entity>,
    onSave: (EnergyAutoJob) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Entity?>(null) }
    var mode by remember { mutableStateOf("free_or_solar") }
    var oneShot by remember { mutableStateOf(true) }

    val candidates = remember(entities, query) {
        val q = query.trim().lowercase()
        entities.values
            .filter { it.domain in setOf("switch", "input_boolean", "button", "script", "climate") && it.available }
            .filter { q.isEmpty() || it.name.lowercase().contains(q) || it.id.lowercase().contains(q) }
            .sortedBy { it.name.lowercase() }
            .take(35)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Schedule energy load", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }
                OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search switch, pump, charger, or appliance") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).clip(RoundedCornerShape(12.dp)).background(t.sunken).verticalScroll(rememberScrollState()).padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (candidates.isEmpty()) {
                        Text(
                            if (query.isBlank()) "No controllable switches, plugs, or appliances found in Home Assistant." else "No matching entities found.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                            modifier = Modifier.padding(10.dp),
                        )
                    } else {
                        candidates.forEach { c ->
                            val isSel = selected?.id == c.id
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (isSel) SEC_EMERALD.copy(alpha = 0.16f) else t.surface).clickable { selected = c }.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(c.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (isSel) SEC_EMERALD else t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.width(8.dp))
                                Text(c.state, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 88.dp))
                            }
                        }
                    }
                }
                Text("Start when:", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "free_or_solar" to "Free power or solar surplus",
                        "free_window" to "Free window only",
                        "solar_surplus" to "Solar surplus ≥ 1.5 kW",
                        "battery_full" to "Battery ≥ 80%",
                        "cheapest_today" to "Cheapest hour today",
                    ).forEach { (k, lbl) ->
                        SecChip(lbl, if (mode == k) SEC_EMERALD else t.sunken, if (mode == k) Color.White else t.ink, if (mode == k) null else t.border) {
                            mode = k
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = oneShot, onCheckedChange = { oneShot = it }, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Run once then disarm (untick for daily)", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Cancel") }
                    TextButton(
                        enabled = selected != null,
                        onClick = {
                            val e = selected ?: return@TextButton
                            val svc = if (e.domain == "button") "press" else "turn_on"
                            onSave(
                                EnergyAutoJob(
                                    id = "ejob_${System.currentTimeMillis()}",
                                    label = e.name,
                                    entityId = e.id,
                                    domain = e.domain,
                                    service = svc,
                                    mode = mode,
                                    oneShot = oneShot,
                                    createdAtMs = System.currentTimeMillis(),
                                ),
                            )
                        },
                    ) { Text("Arm job") }
                }
            }
        }
    }
}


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

/* ========================================================================== */
/* #1 PREDICTIVE "RIGHT NOW" ACTION BAR                                       */
/* ========================================================================== */

@Composable
fun PredictiveActionBar(
    actions: List<PredictiveActionEngine.PredictedAction>,
    onRun: (PredictiveActionEngine.PredictedAction) -> Unit,
    onDismiss: (PredictiveActionEngine.PredictedAction) -> Unit,
) {
    if (actions.isEmpty()) return
    val t = LocalWc.current
    Column(Modifier.rise().fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text(
                "RIGHT NOW · PREDICTED FOR YOU",
                style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                color = t.inkDim,
            )
        }
        Spacer(Modifier.height(7.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            items(actions, key = { it.id }) { act ->
                val accent = Color(act.accentHex)
                val shape = RoundedCornerShape(18.dp)
                Row(
                    Modifier
                        .clip(shape)
                        .background(t.surface)
                        .border(1.dp, accent.copy(alpha = if (t.dark) 0.38f else 0.28f), shape)
                        .clickable { onRun(act) }
                        .padding(start = 10.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        MdiIcon(act.icon, accent, Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.widthIn(max = 190.dp)) {
                        Text(
                            act.title,
                            style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            act.subtitle,
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable { onDismiss(act) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, "Dismiss ${act.title}", tint = t.inkDim, modifier = Modifier.size(13.dp))
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* #3 SITUATIONAL LIFE-EVENT MODES CARD & DIALOGS                             */
/* ========================================================================== */

internal fun lifeModeIcon(kind: String): ImageVector = when (kind) {
    LifeEventModesEngine.KIND_NAP -> Icons.Filled.Crib
    LifeEventModesEngine.KIND_HOSTING -> Icons.Filled.Celebration
    LifeEventModesEngine.KIND_SICK_DAY -> Icons.Filled.Healing
    LifeEventModesEngine.KIND_STORM_OUTAGE -> Icons.Filled.Thunderstorm
    LifeEventModesEngine.KIND_FOCUS_CALL -> Icons.Filled.HeadsetMic
    else -> Icons.Filled.AutoAwesome
}

internal fun lifeModeAccent(kind: String): Color = when (kind) {
    LifeEventModesEngine.KIND_NAP -> Color(0xFF818CF8)
    LifeEventModesEngine.KIND_HOSTING -> Color(0xFFDF840C)
    LifeEventModesEngine.KIND_SICK_DAY -> Color(0xFF14B8A6)
    LifeEventModesEngine.KIND_STORM_OUTAGE -> Color(0xFFD93832)
    LifeEventModesEngine.KIND_FOCUS_CALL -> Color(0xFF1684C4)
    else -> Color(0xFF6366F1)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LifeEventModesCard(
    activeModes: List<ActiveLifeEventMode>,
    stormStatus: LifeEventModesEngine.StormSurvivalStatus,
    nowMs: Long,
    onQuickActivate: (String) -> Unit,
    onEndMode: (ActiveLifeEventMode) -> Unit,
    onOpenStormSheet: () -> Unit,
) {
    val t = LocalWc.current
    val activeKinds = remember(activeModes) { activeModes.map { it.kind }.toSet() }
    val stormBanner = stormStatus.gridOutageDetected || stormStatus.modeArmed

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "HOUSE MODES",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkDim,
                )
                Text(
                    if (activeModes.isEmpty()) "Adapt the house to what's happening" else "${activeModes.size} active mode${if (activeModes.size == 1) "" else "s"}",
                    style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
                    color = t.ink,
                )
            }
            if (stormBanner || stormStatus.survivalHours != null) {
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (stormBanner) Color(0xFFD93832).copy(alpha = 0.16f) else t.sunken)
                        .border(
                            1.dp,
                            if (stormBanner) Color(0xFFD93832).copy(alpha = 0.45f) else t.border,
                            RoundedCornerShape(50),
                        )
                        .clickable(onClick = onOpenStormSheet)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (stormBanner) Icons.Filled.BatteryAlert else Icons.Filled.Bolt,
                        null,
                        tint = if (stormBanner) Color(0xFFD93832) else t.accent2,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stormStatus.survivalHours?.let {
                            if (stormBanner) "OUTAGE · ${LifeEventModesEngine.formatDurationHours(it)}" else "Backup ${LifeEventModesEngine.formatDurationHours(it)}"
                        } ?: "Storm Plan",
                        style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (stormBanner) Color(0xFFD93832) else t.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Active mode badges with live countdown + 1-tap End & Restore
        if (activeModes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                activeModes.forEach { m ->
                    val accent = lifeModeAccent(m.kind)
                    val remMin = if (m.untilMs > 0L) ((m.untilMs - nowMs).coerceAtLeast(0L) / 60_000L) else null
                    val elapsedMin = if (m.startedAtMs > 0L) ((nowMs - m.startedAtMs).coerceAtLeast(0L) / 60_000L) else 0L
                    val meta = buildList {
                        if (m.kind == LifeEventModesEngine.KIND_NAP) add("Shh · ${elapsedMin}m asleep")
                        if (remMin != null) add("${remMin}m left")
                        if (m.muteRoomTts && m.areaName.isNotBlank()) add("TTS muted")
                        if (m.hidePrivateAreasOnWall) add("Private rooms hidden")
                    }.joinToString(" · ")

                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(accent.copy(alpha = if (t.dark) 0.16f else 0.11f))
                            .border(1.dp, accent.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
                            .clickable {
                                if (m.kind == LifeEventModesEngine.KIND_STORM_OUTAGE) onOpenStormSheet()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(lifeModeIcon(m.kind), null, tint = accent, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.label.ifBlank { m.kind },
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (meta.isNotBlank()) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (m.muteRoomTts) {
                                        Icon(Icons.Filled.VolumeOff, null, tint = accent, modifier = Modifier.size(11.dp))
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    Text(meta, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.surface)
                                .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                                .clickable { onEndMode(m) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(
                                if (m.restoreStates.isNotEmpty()) "End & Restore" else "End",
                                style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val pills = listOf(
                Triple(LifeEventModesEngine.KIND_NAP, "Nap / Baby", Icons.Filled.Crib),
                Triple(LifeEventModesEngine.KIND_HOSTING, "Hosting", Icons.Filled.Celebration),
                Triple(LifeEventModesEngine.KIND_SICK_DAY, "Sick / Rest", Icons.Filled.Healing),
                Triple(LifeEventModesEngine.KIND_FOCUS_CALL, "On a Call", Icons.Filled.HeadsetMic),
                Triple(LifeEventModesEngine.KIND_STORM_OUTAGE, "Storm / Outage", Icons.Filled.Thunderstorm),
            )
            pills.forEach { (kind, label, icon) ->
                val active = kind in activeKinds
                val accent = lifeModeAccent(kind)
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) accent.copy(alpha = 0.22f) else t.sunken)
                        .border(1.dp, if (active) accent.copy(alpha = 0.55f) else t.border, RoundedCornerShape(50))
                        .clickable {
                            if (kind == LifeEventModesEngine.KIND_STORM_OUTAGE) onOpenStormSheet()
                            else onQuickActivate(kind)
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = if (active) accent else t.inkMuted, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        label,
                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (active) t.ink else t.inkMuted,
                    )
                }
            }
        }
    }
}

/** Room + duration picker dialog when starting Nap / Sick Day / Focus / Hosting mode. */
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

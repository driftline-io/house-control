package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.SecurityItemKind
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Shared sub-view segmented bar, relocated Security "Home Today" readiness surface,
 * and Senior Mode Family Chat + Schedule sheets for the 7-Space shell.
 */
@Composable
fun SpaceSubViewBar(
    options: List<Pair<String, String>>,
    activeKey: String,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    if (options.size <= 1) return
    val t = LocalWc.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (key, label) ->
            val selected = key == activeKey
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) t.accent else t.sunken)
                    .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
                    .clickable { onSelect(key) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                    color = if (selected) t.onAccent else t.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private val SEC_HOME_IGNORE_RE = Regex("""\b(?:hob|stove|oven|cooktop|microwave|fridge|freezer|dishwasher|washer|washing|dryer|vacuum|carpet|carbon|faceplate|joinery|cupboard|wardrobe|closet|cabinet|pantry|drawer|battery|tamper|linkquality|rssi|lqi|signal|update|firmware)\b""")

@Composable
fun HomeTodaySecuritySubPane(
    allEntities: Map<String, Entity>,
    areaOf: Map<String, String>,
    areas: List<com.houseconsole.app.ha.Area> = emptyList(),
    appConfig: AppConfig,
    onUpdateEntityConfig: ((EntityConfig) -> Unit)? = null,
    onOpenSecurity: (() -> Unit)? = null,
    onOpenVisit: ((com.houseconsole.app.core.FrontDoorVisit) -> Unit)? = null,
) {
    val t = LocalWc.current
    val dockClearance = LocalBottomDockClearance.current
    val secItems = remember(allEntities, areaOf, appConfig) {
        allEntities.values.mapNotNull { e ->
            if (e.domain == "lock" && com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id)) {
                return@mapNotNull null
            }
            val dc = e.str("device_class")?.lowercase().orEmpty()
            val hay = "${e.id} ${e.name}".lowercase()
            if (e.domain != "lock" && SEC_HOME_IGNORE_RE.containsMatchIn(hay)) {
                return@mapNotNull null
            }
            val kind = when {
                e.domain == "lock" -> SecurityItemKind.LOCK
                e.domain == "cover" && (dc in setOf("garage", "gate", "door", "shutter", "blind") || dc.isEmpty()) -> SecurityItemKind.SHUTTER
                e.domain == "binary_sensor" && dc in setOf("door", "garage_door", "opening") -> SecurityItemKind.DOOR
                e.domain == "binary_sensor" && dc == "window" -> SecurityItemKind.WINDOW
                e.domain == "binary_sensor" && dc in setOf("moisture", "water") -> SecurityItemKind.LEAK
                e.domain == "binary_sensor" && dc.isEmpty() && ("door" in e.id || "gate" in e.id) -> SecurityItemKind.DOOR
                e.domain == "binary_sensor" && dc.isEmpty() && "window" in e.id -> SecurityItemKind.WINDOW
                e.domain == "binary_sensor" && dc.isEmpty() && "leak" in e.id -> SecurityItemKind.LEAK
                else -> return@mapNotNull null
            }
            val open = e.state.lowercase() in setOf("on", "open", "unlocked", "detected")
            SecuritySensorSnapshot(e.id, e.name, kind, open, areaId = areaOf[e.id].orEmpty())
        }
    }
    val secReport = remember(secItems, appConfig.entities.securityPanel) {
        SecurityReadinessPolicy.evaluate(secItems, appConfig.entities.securityPanel)
    }
    val lowBats = remember(allEntities, appConfig.entities.lowBatteryThresholdPct) {
        LowBatteryWatchPolicy.scan(
            allEntities.mapValues { it.value.name to it.value.state },
            lowThresholdPct = appConfig.entities.lowBatteryThresholdPct,
            onlyFlagged = true,
        )
    }

    var mapWasteOpen by remember { mutableStateOf(false) }
    var bedtimeOpen by remember { mutableStateOf(false) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + dockClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "home_today_hdr") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Home Today & Readiness", style = WcType.headlineSm, color = t.ink)
                    Text("Security perimeter, waste bins, low batteries, upkeep & front-door visits", style = WcType.bodySm, color = t.inkMuted)
                }
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f))
                        .clickable { bedtimeOpen = true }.padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text("Bedtime Quiet", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1) }
            }
        }
        item(key = "day7_vote") { Day7CardVotePrompt() }
        item(key = "home_today_body") {
            HouseholdReadyCheckSection(
                securityReport = secReport,
                wasteBins = appConfig.entities.wasteBins,
                lowBatteries = lowBats,
                upkeepTasks = appConfig.entities.upkeepTasks,
                visits = appConfig.entities.frontDoorVisits,
                onUpdateUpkeep = { next -> onUpdateEntityConfig?.invoke(appConfig.entities.copy(upkeepTasks = next)) },
                onMapWasteSensors = if (onUpdateEntityConfig != null) ({ mapWasteOpen = true }) else null,
                onOpenVisit = onOpenVisit,
            )
        }
    }
    if (bedtimeOpen) {
        BedtimeQuietCheckDialog(areas = areas, entities = allEntities, areaOf = areaOf, onDismiss = { bedtimeOpen = false })
    }
    if (mapWasteOpen && onUpdateEntityConfig != null) {
        WasteBinMapperDialog(
            initialBins = appConfig.entities.wasteBins,
            onSave = { next -> onUpdateEntityConfig(appConfig.entities.copy(wasteBins = next)) },
            onDismiss = { mapWasteOpen = false },
        )
    }
}

@Composable
fun SeniorScheduleDialog(
    homeName: String,
    events: List<Event>,
    homeZone: ZoneId,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val today = remember(homeZone) { LocalDate.now(homeZone) }
    val upcoming = remember(events, today, homeZone) {
        events.filter { !it.end.withZoneSameInstant(homeZone).toLocalDate().isBefore(today) }
            .sortedBy { it.start.toInstant().toEpochMilli() }
            .take(15)
    }
    val hmFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 720.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(2.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("TODAY'S SCHEDULE", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                    Text(homeName, style = WcType.headlineSm.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = t.ink)
                }
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.5.dp, t.border, CircleShape).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(22.dp)) }
            }
            Spacer(Modifier.height(14.dp))
            if (upcoming.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    Text("No upcoming events on the family calendar.", style = WcType.body.copy(fontSize = 18.sp), color = t.inkMuted)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f, fill = false)) {
                    items(upcoming, key = { "${it.cal.id}_${it.summary}_${it.start.toInstant().toEpochMilli()}" }) { ev ->
                        val localStart = ev.start.withZoneSameInstant(homeZone)
                        val whenStr = if (ev.allDay) {
                            if (localStart.toLocalDate() == today) "Today · All day" else "${dayFmt.format(localStart)} · All day"
                        } else {
                            val prefix = if (localStart.toLocalDate() == today) "Today" else dayFmt.format(localStart)
                            "$prefix · ${hmFmt.format(localStart)}"
                        }
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(t.sunken)
                                .border(1.5.dp, t.border, RoundedCornerShape(18.dp))
                                .padding(16.dp),
                        ) {
                            Text(ev.summary, style = WcType.body.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), color = t.ink)
                            Spacer(Modifier.height(4.dp))
                            Text(whenStr, style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.accent)
                            if (ev.location.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(ev.location, style = WcType.bodySm.copy(fontSize = 14.sp), color = t.inkMuted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SeniorFamilyChatDialog(
    messages: List<FamilyMessage>,
    homeZone: ZoneId,
    onSendMessage: (suspend (String) -> Result<FamilyMessage>)?,
    onClose: () -> Unit,
    selfPersonId: String = FamilyMessaging.HOME_ID,
    people: List<Pair<String, String>> = emptyList(),
    onSendDirectMessage: (suspend (peerId: String, peerName: String, text: String) -> Result<FamilyMessage>)? = null,
    onPlayVoice: ((FamilyMessage) -> Unit)? = null,
    playingMessageId: String? = null,
    onStopVoice: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val hmFmt = remember { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()) }
    var activePeerId by remember { mutableStateOf(FamilyMessaging.FAMILY_GROUP_ID) }
    var draft by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var statusErr by remember { mutableStateOf<String?>(null) }

    val dmPeers = remember(people, selfPersonId) {
        people.filter { (id, _) -> id.isNotBlank() && !id.equals(selfPersonId, ignoreCase = true) }
    }
    val activePeerName = remember(activePeerId, dmPeers) {
        if (activePeerId == FamilyMessaging.FAMILY_GROUP_ID) "Family Chat"
        else dmPeers.firstOrNull { it.first == activePeerId }?.second ?: activePeerId
    }
    val recent = remember(messages, activePeerId, selfPersonId) {
        messages.filter { m ->
            if (m.deleted) return@filter false
            if (activePeerId == FamilyMessaging.FAMILY_GROUP_ID) {
                m.recipientPersonId == FamilyMessaging.FAMILY_GROUP_ID || m.recipientPersonId == FamilyMessaging.HOME_ID
            } else {
                (m.senderPersonId.equals(activePeerId, ignoreCase = true) &&
                    (m.recipientPersonId.equals(selfPersonId, ignoreCase = true) || m.recipientPersonId == FamilyMessaging.HOME_ID)) ||
                    (m.senderPersonId.equals(selfPersonId, ignoreCase = true) && m.recipientPersonId.equals(activePeerId, ignoreCase = true))
            }
        }
            .sortedByDescending { it.ts }
            .take(20)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.95f)
                .heightIn(max = 740.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(2.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("FAMILY CHAT", style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                    Text(activePeerName, style = WcType.headlineSm.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = t.ink)
                }
                Box(
                    Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.5.dp, t.border, CircleShape).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(22.dp)) }
            }
            if (dmPeers.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val grpSel = activePeerId == FamilyMessaging.FAMILY_GROUP_ID
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (grpSel) t.accent else t.sunken)
                            .border(1.5.dp, if (grpSel) t.accent else t.border, RoundedCornerShape(50))
                            .clickable { activePeerId = FamilyMessaging.FAMILY_GROUP_ID }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Family Group", style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = if (grpSel) t.onAccent else t.ink)
                    }
                    dmPeers.forEach { (pid, pname) ->
                        val sel = activePeerId == pid
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (sel) t.accent else t.sunken)
                                .border(1.5.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                .clickable { activePeerId = pid }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(pname, style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (recent.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    Text("No messages in this thread yet.", style = WcType.body.copy(fontSize = 18.sp), color = t.inkMuted)
                }
            } else {
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(recent, key = { it.id }) { m ->
                        val timeStr = runCatching { hmFmt.format(Instant.ofEpochMilli(m.ts).atZone(homeZone)) }.getOrDefault("")
                        val hasVoice = m.audioMediaId.isNotBlank() || m.audioBase64.isNotBlank()
                        val isPlaying = playingMessageId == m.id
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(m.senderName.ifBlank { "Family" }, style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.weight(1f))
                                if (timeStr.isNotEmpty()) Text(timeStr, style = WcType.bodySm.copy(fontSize = 13.sp), color = t.inkMuted)
                            }
                            if (m.text.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(m.text, style = WcType.body.copy(fontSize = 18.sp), color = t.ink)
                            }
                            if (hasVoice) {
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(if (isPlaying) t.alert.copy(alpha = 0.16f) else t.accent.copy(alpha = 0.14f))
                                        .border(1.dp, if (isPlaying) t.alert else t.accent, RoundedCornerShape(50))
                                        .clickable(enabled = onPlayVoice != null || onStopVoice != null) {
                                            if (isPlaying) onStopVoice?.invoke() else onPlayVoice?.invoke(m)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    MdiIcon(if (isPlaying) "stop" else "play", if (isPlaying) t.alert else t.accent, Modifier.size(18.dp))
                                    Text(
                                        if (isPlaying) "Stop Voice Note" else "Play Voice Note (${m.audioDurationSec}s)",
                                        style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                                        color = if (isPlaying) t.alert else t.ink,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (onSendMessage != null || onSendDirectMessage != null) {
                suspend fun dispatchMessage(msgText: String): Result<FamilyMessage> {
                    return if (activePeerId != FamilyMessaging.FAMILY_GROUP_ID && onSendDirectMessage != null) {
                        onSendDirectMessage(activePeerId, activePeerName, msgText)
                    } else if (onSendMessage != null) {
                        onSendMessage(msgText)
                    } else {
                        Result.failure(IllegalStateException("Sending unavailable"))
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("On my way", "Everything is fine", "Please call me", "Need help").forEach { reply ->
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .border(1.dp, t.accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                                .clickable(enabled = !sending) {
                                    sending = true
                                    statusErr = null
                                    scope.launch {
                                        dispatchMessage(reply).onFailure { statusErr = it.message ?: "Could not send reply" }
                                        sending = false
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(reply, style = WcType.bodySm.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = { Text("Write a message to $activePeerName…") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (draft.isNotBlank() && !sending) t.accent else t.sunken)
                            .clickable(enabled = draft.isNotBlank() && !sending) {
                                val clean = draft.trim()
                                sending = true
                                statusErr = null
                                scope.launch {
                                    dispatchMessage(clean)
                                        .onSuccess { draft = "" }
                                        .onFailure { statusErr = it.message ?: "Could not send message" }
                                    sending = false
                                }
                            }
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (sending) "…" else "Send", style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = if (draft.isNotBlank() && !sending) t.onAccent else t.inkDim)
                    }
                }
                statusErr?.let { err ->
                    Spacer(Modifier.height(6.dp))
                    Text(err, style = WcType.bodySm.copy(fontSize = 14.sp), color = t.alert)
                }
            }
        }
    }
}

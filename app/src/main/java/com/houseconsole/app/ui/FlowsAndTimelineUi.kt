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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.houseconsole.app.assistant.AssistantLogEntry
import com.houseconsole.app.assistant.BrainLogSync
import com.houseconsole.app.assistant.NaturalFlowParser
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.house
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val FLOW_INDIGO = Color(0xFF6366F1)
private val FLOW_EMERALD = Color(0xFF119B67)
private val FLOW_AMBER = Color(0xFFDF840C)

/**
 * Unified Flows & House Timeline tab (1.1 House Activity Timeline, 1.2 Visual Flow Builder,
 * 1.3 Natural-Language Flow Creator, plus native HA Automations manager).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlowsTab(
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    flows: List<HouseFlow>,
    brainLogs: List<AssistantLogEntry>,
    has3d: Boolean,
    loadLogbook: suspend (Long, Long) -> List<HaSocket.LogbookEntry>,
    onSaveFlow: (HouseFlow, Boolean) -> Unit,
    onToggleFlow: (String, Boolean) -> Unit,
    onDeleteFlow: (String) -> Unit,
    onRunFlow: (HouseFlow) -> Unit,
    onToggleHaAutomation: (String, Boolean) -> Unit,
    onTriggerHaAutomation: (String) -> Unit,
    onPauseHaAutomation: (String) -> Unit,
    onUndoEntity: (Entity) -> Unit,
    onShowIn3d: (String, String?) -> Unit,
    onParseFlowWithAi: (suspend (String) -> Result<HouseFlow>)? = null,
    onUndoCalls: ((List<ServiceCallSpec>, String) -> Unit)? = null,
    onOpenBrainLog: (() -> Unit)? = null,
    onExplainEntity: ((String) -> Unit)? = null,
    habitState: com.houseconsole.app.assistant.HabitState = com.houseconsole.app.assistant.HabitState(),
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val ghostCtx = androidx.compose.ui.platform.LocalContext.current
    val ghostPrefs = remember(ghostCtx) { ghostCtx.getSharedPreferences("ghost_automations", android.content.Context.MODE_PRIVATE) }
    var dismissedGhosts by remember { mutableStateOf(ghostPrefs.getStringSet("dismissed", emptySet()).orEmpty()) }
    var section by remember { mutableIntStateOf(0) } // 0 = Timeline, 1 = Flows, 2 = HA Automations
    var editingFlow by remember { mutableStateOf<HouseFlow?>(null) }
    var nlPrompt by remember { mutableStateOf("") }
    var nlMirrorHa by remember { mutableStateOf(false) }
    var aiParsedFlow by remember { mutableStateOf<HouseFlow?>(null) }
    var aiParsing by remember { mutableStateOf(false) }
    var aiParseError by remember { mutableStateOf<String?>(null) }

    // Timeline state
    var logbook by remember { mutableStateOf<List<HaSocket.LogbookEntry>>(emptyList()) }
    var loadingLog by remember { mutableStateOf(false) }
    var timelineFilter by remember { mutableStateOf("All") }
    var timelineQuery by remember { mutableStateOf("") }
    var autoQuery by remember { mutableStateOf("") }
    val ghosts = remember(habitState, entities, flows, dismissedGhosts, areas, areaOf) {
        com.houseconsole.app.core.GhostAutomationEngine.suggestGhosts(
            habitState = habitState,
            entities = entities,
            existingFlows = flows,
            dismissedIds = dismissedGhosts,
            areas = areas,
            areaOf = areaOf,
        )
    }

    fun refreshLogbook() {
        scope.launch {
            loadingLog = true
            val now = System.currentTimeMillis()
            logbook = runCatching { loadLogbook(now - 24 * 3_600_000L, now) }.getOrDefault(emptyList())
            loadingLog = false
        }
    }

    LaunchedEffect(section) {
        if (section == 0 && logbook.isEmpty()) refreshLogbook()
    }

    TabGrid(560.dp) {
        // Section switcher header
        item(span = FullLine) {
            WcCard(padding = 14.dp) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    listOf("Timeline" to 0, "Flows (${flows.size})" to 1, "Automations" to 2).forEach { (lbl, idx) ->
                        val active = section == idx
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (active) t.surface else Color.Transparent)
                                .then(if (active) Modifier.border(1.dp, t.border, RoundedCornerShape(11.dp)) else Modifier)
                                .clickable { section = idx }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                lbl,
                                style = WcType.bodySm.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
                                color = if (active) t.ink else t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        when (section) {
            // 1.1 UNIFIED HOUSE TIMELINE ("Why did that just happen?")
            0 -> {
                item(span = FullLine) {
                    WcCard(padding = 18.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.History, null, tint = FLOW_INDIGO, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("House timeline", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(
                                    if (timelineFilter == "Brain") "House Brain decisions & why it acted (last 7 days)"
                                    else "Everything that happened in the last 24h — with 1-tap undo or pause",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                    color = t.inkMuted,
                                )
                            }
                            if (onOpenBrainLog != null) {
                                MiniChip("Brain log", FLOW_INDIGO.copy(alpha = 0.14f), FLOW_INDIGO, null) { onOpenBrainLog() }
                                Spacer(Modifier.width(6.dp))
                            }
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { refreshLogbook() },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Refresh, "Refresh", tint = t.ink, modifier = Modifier.size(18.dp)) }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = timelineQuery,
                            onValueChange = { timelineQuery = it },
                            label = { Text("Search room, device, reason, or automation") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("All", "Brain", "Security", "Lights", "Climate", "Automations").forEach { f ->
                                val sel = timelineFilter == f
                                val bg = if (sel) (if (f == "Brain") FLOW_INDIGO else t.accent) else t.sunken
                                val bd = if (sel) bg else t.border
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(bg)
                                        .border(1.dp, bd, RoundedCornerShape(50))
                                        .clickable { timelineFilter = f }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                ) {
                                    Text(f, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                }

                data class TimelineRow(
                    val ts: Long,
                    val title: String,
                    val detail: String,
                    val category: String,
                    val entityId: String? = null,
                    val contextEntityId: String? = null,
                    val contextName: String? = null,
                    val brainKind: String? = null,
                    val reason: String? = null,
                    val actions: List<String> = emptyList(),
                    val areaLabel: String? = null,
                    val undoCalls: List<ServiceCallSpec> = emptyList(),
                )

                val areaNamesById = areas.associate { it.id to it.name }
                val nowMs = System.currentTimeMillis()
                val brainWindowMs = if (timelineFilter == "Brain") 7 * 86_400_000L else 24 * 3_600_000L
                val merged = buildList {
                    brainLogs.filter { nowMs - it.ts <= brainWindowMs }.forEach { b ->
                        val kindLbl = BrainLogSync.kindLabel(b.kind)
                        val meta = buildList {
                            add("House Brain · $kindLbl")
                            if (b.device.isNotBlank()) add(b.device)
                        }.joinToString(" · ")
                        add(
                            TimelineRow(
                                ts = b.ts,
                                title = b.title,
                                detail = meta,
                                category = "Brain",
                                entityId = b.entityIds.firstOrNull(),
                                brainKind = b.kind,
                                reason = b.reason.takeIf { it.isNotBlank() },
                                actions = b.actions,
                                areaLabel = b.areaName.takeIf { it.isNotBlank() },
                                undoCalls = b.undo.map { it.toSpec() },
                            ),
                        )
                    }
                    logbook
                        .filterNot { it.name.equals("House Brain", ignoreCase = true) }
                        .forEach { e ->
                            val dom = e.domain ?: e.entityId?.substringBefore('.').orEmpty()
                            val cat = when (dom) {
                                "lock", "alarm_control_panel", "camera", "person", "binary_sensor" -> "Security"
                                "light", "switch" -> "Lights"
                                "climate", "cover", "fan" -> "Climate"
                                "automation", "script" -> "Automations"
                                else -> "All"
                            }
                            add(TimelineRow(e.whenMs, e.name, e.message, cat, e.entityId, e.contextEntityId, e.contextName))
                        }
                }.sortedByDescending { it.ts }

                val q = timelineQuery.trim().lowercase()
                val shown = merged.filter { row ->
                    val catOk = timelineFilter == "All" || row.category == timelineFilter
                    val areaName = row.areaLabel ?: row.entityId?.let { areaOf[it] }?.let { areaNamesById[it] }.orEmpty()
                    val qOk = q.isEmpty() ||
                        row.title.lowercase().contains(q) ||
                        row.detail.lowercase().contains(q) ||
                        (row.reason?.lowercase()?.contains(q) == true) ||
                        row.actions.any { it.lowercase().contains(q) } ||
                        areaName.lowercase().contains(q)
                    catOk && qOk
                }.take(80)

                item(span = FullLine) { KeptQuietAndRespectCard() }
                if (loadingLog && shown.isEmpty()) {
                    item(span = FullLine) { WcCard(padding = 18.dp) { Text("Loading recent house activity…", style = WcType.bodySm, color = t.inkMuted) } }
                } else if (shown.isEmpty()) {
                    item(span = FullLine) {
                        WcCard(padding = 18.dp) { Text(if (timelineFilter == "Brain") "No House Brain actions recorded in the last 7 days." else "No matching events in the last 24 hours.", style = WcType.bodySm, color = t.inkMuted) }
                    }
                } else {
                    item(span = FullLine) {
                        WcCard(padding = 14.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                shown.forEach { row ->
                                    val ent = row.entityId?.let { entities[it] }
                                    val areaId = row.entityId?.let { areaOf[it] }
                                        ?: row.areaLabel?.let { lbl -> areas.firstOrNull { it.name.equals(lbl, ignoreCase = true) }?.id }
                                    val areaName = row.areaLabel ?: areaId?.let { areaNamesById[it] }
                                    val autoId = when {
                                        row.contextEntityId?.startsWith("automation.") == true -> row.contextEntityId
                                        row.entityId?.startsWith("automation.") == true -> row.entityId
                                        else -> null
                                    }
                                    val canUndoBrain = row.undoCalls.isNotEmpty() && onUndoCalls != null
                                    val undoable = !canUndoBrain && ent != null && ent.domain in setOf("light", "switch", "cover", "fan", "lock")
                                    val isBrain = row.category == "Brain"
                                    val badgeColor = row.brainKind?.let { brainKindColor(it) } ?: FLOW_INDIGO
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(t.sunken)
                                            .then(
                                                if (isBrain) Modifier.border(1.dp, badgeColor.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                                else Modifier,
                                            )
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        val homeZone = LocalHomeZone.current
                                        Text(
                                            formatTimelineClock(row.ts, homeZone),
                                            style = WcType.label.copy(fontSize = 10.5.sp),
                                            color = t.inkMuted,
                                            modifier = Modifier.width(58.dp).padding(top = 2.dp),
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(row.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            val sub = buildList {
                                                if (row.detail.isNotBlank()) add(row.detail)
                                                if (!areaName.isNullOrBlank()) add(areaName)
                                                if (!row.contextName.isNullOrBlank()) add("by ${row.contextName}")
                                            }.joinToString(" · ")
                                            if (sub.isNotBlank()) {
                                                Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (!row.reason.isNullOrBlank()) {
                                                Box(
                                                    Modifier
                                                        .padding(top = 3.dp)
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(9.dp))
                                                        .background(badgeColor.copy(alpha = if (t.dark) 0.14f else 0.08f))
                                                        .padding(horizontal = 9.dp, vertical = 6.dp),
                                                ) {
                                                    Text(
                                                        "Why: ${row.reason}",
                                                        style = WcType.bodySm.copy(fontSize = 11.5.sp, lineHeight = 15.5.sp),
                                                        color = t.ink,
                                                    )
                                                }
                                            }
                                            if (row.actions.isNotEmpty()) {
                                                Text(
                                                    row.actions.take(4).joinToString(" · ") + if (row.actions.size > 4) " +${row.actions.size - 4} more" else "",
                                                    style = WcType.bodySm.copy(fontSize = 11.sp),
                                                    color = t.inkDim,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            val explainId = row.entityId?.takeIf { it.isNotBlank() }
                                            if (canUndoBrain || undoable || autoId != null || (has3d && areaId != null) || (onExplainEntity != null && explainId != null)) {
                                                Spacer(Modifier.height(3.dp))
                                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (canUndoBrain && onUndoCalls != null) MiniChip("Undo", t.surface, t.ink, t.border) {
                                                        com.houseconsole.app.core.LenaSafetiesRuntime.recordManualUndo(row.brainKind ?: row.entityId ?: row.title, row.title)
                                                        onUndoCalls(row.undoCalls, row.title)
                                                    } else if (undoable && ent != null) MiniChip("Undo", t.surface, t.ink, t.border) { onUndoEntity(ent) }
                                                    if (autoId != null) MiniChip("Pause 2h", FLOW_AMBER.copy(alpha = 0.16f), FLOW_AMBER, null) { onPauseHaAutomation(autoId) }
                                                    if (onExplainEntity != null && explainId != null) MiniChip("Why?", t.surface, t.inkMuted, t.border) { onExplainEntity(explainId) }
                                                    if (has3d && areaId != null) MiniChip("3D", t.accent.copy(alpha = 0.14f), t.accent, null) { onShowIn3d(areaId, "${row.title}: ${row.reason ?: row.detail}") }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                item(key = "flows_light_schedules", span = FullLine) {
                    val appCtx = androidx.compose.ui.platform.LocalContext.current
                    val appCfg by appCtx.house.config.config.collectAsState()
                    val schedLogs by appCtx.house.assistant.lightScheduleRuntime.logs.collectAsState()
                    val scope = rememberCoroutineScope()
                    val curEntities = entities
                    val curAreas = areas
                    val curAreaOf = areaOf
                    ScheduleTimelineCard(
                        schedules = appCfg.entities.lightSchedules,
                        logs = schedLogs,
                        entities = curEntities,
                        areas = curAreas,
                        areaOf = curAreaOf,
                        vacation = appCfg.entities.vacation,
                        onSaveSchedule = { saved ->
                            val cur = appCtx.house.config.current.entities
                            val next = cur.lightSchedules.filterNot { it.id == saved.id } + saved
                            appCtx.house.config.save(appCtx.house.config.current.copy(entities = cur.copy(lightSchedules = next)))
                            appCtx.house.assistant.refresh()
                        },
                        onDeleteSchedule = { id ->
                            val cur = appCtx.house.config.current.entities
                            val next = cur.lightSchedules.filterNot { it.id == id }
                            appCtx.house.config.save(appCtx.house.config.current.copy(entities = cur.copy(lightSchedules = next)))
                        },
                        onRunSchedule = { rule, shadow ->
                            scope.launch { appCtx.house.assistant.lightScheduleRuntime.executeSchedule(rule, "on", curEntities, curAreas, curAreaOf, forceShadow = shadow) }
                        },
                    )
                }
                item(span = FullLine) {
                    val heuristicParsed = remember(nlPrompt, entities, areas) { NaturalFlowParser.parse(nlPrompt, entities, areas) }
                    val parsed = aiParsedFlow ?: heuristicParsed
                    val fromAi = aiParsedFlow != null
                    WcCard(padding = 18.dp) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = FLOW_INDIGO, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Create a flow in plain English", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(if (onParseFlowWithAi != null) "Type what you want — instant rules or on-device Gemma AI" else "Type what you want — preview the rule, edit, or save in 1 tap", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(FLOW_INDIGO).clickable { editingFlow = HouseFlow(id = "flow_${System.currentTimeMillis()}", name = "New Flow") }.padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Filled.Add, null, tint = Color.White, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(4.dp))
                                    Text("Visual", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = nlPrompt,
                            onValueChange = {
                                nlPrompt = it
                                aiParsedFlow = null
                                aiParseError = null
                            },
                            label = { Text("e.g. Close west blinds when over 30° and sunny") },
                            singleLine = false,
                            maxLines = 2,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "Turn on porch light at sunset if nobody is home",
                                "Close blinds when over 30° and sunny",
                                "Turn off living light at 11pm",
                                "Notify me when front door opens if everyone is away",
                            ).forEach { ex ->
                                MiniChip(ex, t.sunken, t.inkMuted, t.border) {
                                    nlPrompt = ex
                                    aiParsedFlow = null
                                    aiParseError = null
                                }
                            }
                        }
                        if (onParseFlowWithAi != null && nlPrompt.trim().length >= 5) {
                            Spacer(Modifier.height(10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (aiParsing) FLOW_INDIGO.copy(alpha = 0.55f) else FLOW_INDIGO)
                                        .clickable(enabled = !aiParsing) {
                                            val p = nlPrompt.trim()
                                            aiParsing = true
                                            aiParseError = null
                                            scope.launch {
                                                onParseFlowWithAi(p)
                                                    .onSuccess { aiParsedFlow = it }
                                                    .onFailure { aiParseError = it.message?.take(120) ?: "Gemma parse failed" }
                                                aiParsing = false
                                            }
                                        }
                                        .padding(horizontal = 13.dp, vertical = 7.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Filled.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(14.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (aiParsing) "Gemma is thinking…" else "Parse with Gemma AI",
                                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                            color = Color.White,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                                if (fromAi) {
                                    Text("Private on-device", style = WcType.label.copy(fontSize = 10.sp), color = FLOW_EMERALD, maxLines = 1, softWrap = false, modifier = Modifier.align(Alignment.CenterVertically))
                                }
                            }
                        }
                        if (!aiParseError.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(aiParseError!!, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
                        }
                        if (parsed != null) {
                            Spacer(Modifier.height(12.dp))
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(FLOW_INDIGO.copy(alpha = if (t.dark) 0.16f else 0.08f))
                                    .border(1.dp, FLOW_INDIGO.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .padding(12.dp),
                            ) {
                                Text(
                                    if (fromAi) "PREVIEW · GEMMA ON-DEVICE" else "PREVIEW",
                                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp),
                                    color = FLOW_INDIGO,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(NaturalFlowParser.describe(parsed, entities), style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = nlMirrorHa, onCheckedChange = { nlMirrorHa = it }, modifier = Modifier.size(28.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Also save as native Home Assistant automation", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                                }
                                Spacer(Modifier.height(8.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MiniChip("Save flow", FLOW_INDIGO, Color.White, null) {
                                        onSaveFlow(parsed, nlMirrorHa)
                                        nlPrompt = ""
                                        aiParsedFlow = null
                                        aiParseError = null
                                    }
                                    MiniChip("Edit in visual builder", t.surface, t.ink, t.border) {
                                        editingFlow = parsed
                                    }
                                }
                            }
                        }
                    }
                }

                if (ghosts.isNotEmpty()) {
                    item(key = "flows_ghost_suggestions", span = FullLine) {
                        WcCard(padding = 16.dp) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.AutoAwesome, null, tint = FLOW_EMERALD, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("GHOST AUTOMATIONS · LEARNED HABITS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold), color = FLOW_EMERALD)
                                    Text("Recurring habits noticed — try automatically without writing YAML", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ghosts.forEach { g ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(t.sunken)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Column {
                                            Text(g.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                            Text(g.subtitle, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                                        }
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            MiniChip("Try 3 days", FLOW_INDIGO, Color.White, null) {
                                                onSaveFlow(com.houseconsole.app.core.GhostAutomationEngine.buildTrialFlow(g), false)
                                            }
                                            MiniChip("Keep Always", FLOW_EMERALD, Color.White, null) {
                                                onSaveFlow(com.houseconsole.app.core.GhostAutomationEngine.buildPermanentFlow(g), true)
                                            }
                                            MiniChip("Dismiss", t.surface, t.inkMuted, t.border) {
                                                val next = dismissedGhosts + g.id
                                                dismissedGhosts = next
                                                ghostPrefs.edit().putStringSet("dismissed", next).apply()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (flows.isEmpty()) {
                    item(span = FullLine) {
                        WcCard(padding = 20.dp) {
                            Text("No custom flows yet", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Spacer(Modifier.height(4.dp))
                            Text("Describe a rule above or tap + Visual to build a When → And → Then flow synced across all your devices.", style = WcType.bodySm, color = t.inkMuted)
                        }
                    }
                } else {
                    flows.forEach { flow ->
                        item(key = flow.id) {
                            WcCard(padding = 16.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(flow.name, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(NaturalFlowParser.describe(flow, entities), style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                                        val meta = buildList {
                                            if (flow.lastTriggeredMs > 0L) add("Last ran ${formatTimelineClock(flow.lastTriggeredMs, LocalHomeZone.current)}")
                                            if (flow.haAutomationId.isNotBlank()) add("Mirrored in HA")
                                        }.joinToString(" · ")
                                        if (meta.isNotEmpty()) {
                                            Text(meta, style = WcType.bodySm.copy(fontSize = 11.sp), color = FLOW_EMERALD)
                                        }
                                    }
                                    Switch(checked = flow.enabled, onCheckedChange = { onToggleFlow(flow.id, it) })
                                }
                                Spacer(Modifier.height(10.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    MiniChip("Run now", FLOW_INDIGO.copy(alpha = 0.14f), FLOW_INDIGO, null) { onRunFlow(flow) }
                                    MiniChip("Edit", t.sunken, t.ink, t.border) { editingFlow = flow }
                                    MiniChip("Delete", t.sunken, t.inkMuted, t.border) { onDeleteFlow(flow.id) }
                                }
                            }
                        }
                    }
                }
            }

            // NATIVE HA AUTOMATIONS MANAGER
            2 -> {
                item(span = FullLine) {
                    WcCard(padding = 16.dp) {
                        Text("Home Assistant automations", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = autoQuery,
                            onValueChange = { autoQuery = it },
                            label = { Text("Filter automations") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                val q = autoQuery.trim().lowercase()
                val autos = entities.values
                    .filter { it.domain == "automation" && (q.isEmpty() || it.name.lowercase().contains(q) || it.id.lowercase().contains(q)) }
                    .sortedBy { it.name.lowercase() }
                val areaNamesById = areas.associate { it.id to it.name }
                if (autos.isEmpty()) {
                    item(span = FullLine) {
                        WcCard(padding = 18.dp) { Text("No matching automations.", style = WcType.bodySm, color = t.inkMuted) }
                    }
                } else {
                    autos.forEach { a ->
                        item(key = a.id) {
                            val homeZone = LocalHomeZone.current
                            val lastTrig = a.str("last_triggered")?.let { iso ->
                                runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()?.let { "Last ran ${formatTimelineClock(it, homeZone)}" }
                            }
                            val areaName = areaOf[a.id]?.let { areaNamesById[it] }
                            WcCard(padding = 14.dp) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(a.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = listOfNotNull(areaName, lastTrig ?: "Never triggered").joinToString(" · ")
                                        Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Box(
                                        Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable { onTriggerHaAutomation(a.id) },
                                        contentAlignment = Alignment.Center,
                                    ) { Icon(Icons.Filled.PlayArrow, "Run", tint = t.accent, modifier = Modifier.size(18.dp)) }
                                    Spacer(Modifier.width(8.dp))
                                    Switch(checked = a.on, onCheckedChange = { onToggleHaAutomation(a.id, it) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingFlow?.let { initial ->
        VisualFlowBuilderDialog(
            initial = initial,
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            onSave = { f, mirror ->
                onSaveFlow(f, mirror)
                editingFlow = null
            },
            onClose = { editingFlow = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisualFlowBuilderDialog(
    initial: HouseFlow,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    onSave: (HouseFlow, Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var trigKind by remember(initial.id) { mutableStateOf(initial.triggerKind) }
    var trigEnt by remember(initial.id) { mutableStateOf(initial.triggerEntityId) }
    var trigVal by remember(initial.id) { mutableStateOf(initial.triggerValue) }
    var condKind by remember(initial.id) { mutableStateOf(initial.conditionKind) }
    var condEnt by remember(initial.id) { mutableStateOf(initial.conditionEntityId) }
    var condVal by remember(initial.id) { mutableStateOf(initial.conditionValue) }
    var actKind by remember(initial.id) { mutableStateOf(initial.actionKind) }
    var actEnt by remember(initial.id) { mutableStateOf(initial.actionEntityId) }
    var actVal by remember(initial.id) { mutableStateOf(initial.actionValue) }
    var mirrorHa by remember(initial.id) { mutableStateOf(initial.haAutomationId.isNotBlank()) }
    var pickerMode by remember { mutableStateOf<String?>(null) } // "trig", "cond", "act"
    var pickerQuery by remember { mutableStateOf("") }

    val draft = initial.copy(
        name = name.ifBlank { "House Flow" },
        triggerKind = trigKind, triggerEntityId = trigEnt, triggerValue = trigVal,
        conditionKind = condKind, conditionEntityId = condEnt, conditionValue = condVal,
        actionKind = actKind, actionEntityId = actEnt, actionValue = actVal,
    )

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
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Edit, null, tint = FLOW_INDIGO, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Visual Flow Builder", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Flow name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                // WHEN
                Text("WHEN", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = FLOW_INDIGO)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "entity_state" to "Device changes",
                        "time" to "At time",
                        "sunset" to "Sunset",
                        "sunrise" to "Sunrise",
                        "temp_above" to "Temp ≥",
                        "temp_below" to "Temp ≤",
                        "everyone_away" to "Everyone away",
                        "anyone_home" to "Anyone home",
                    ).forEach { (k, lbl) ->
                        MiniChip(lbl, if (trigKind == k) FLOW_INDIGO else t.sunken, if (trigKind == k) Color.White else t.ink, if (trigKind == k) null else t.border) {
                            trigKind = k
                            if (k == "time" && trigVal.isBlank()) trigVal = "22:00"
                            if (k == "temp_above" && trigVal.isBlank()) trigVal = "30"
                            if (k == "temp_below" && trigVal.isBlank()) trigVal = "14"
                        }
                    }
                }
                val unitPrefs = LocalUnitPrefs.current
                if (trigKind == "entity_state") {
                    EntityPickRow("Trigger entity", trigEnt, entities) { pickerMode = "trig"; pickerQuery = "" }
                    OutlinedTextField(value = trigVal, onValueChange = { trigVal = it }, label = { Text("Becomes state (e.g. on, off, open)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else if (trigKind in setOf("time", "temp_above", "temp_below")) {
                    OutlinedTextField(
                        value = trigVal,
                        onValueChange = { trigVal = it },
                        label = { Text(if (trigKind == "time") "Clock time (HH:mm, 24h)" else "Temperature (${unitPrefs.tempUnit})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                // AND
                Text("AND (OPTIONAL)", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = FLOW_AMBER)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "none" to "Always",
                        "anyone_home" to "Someone home",
                        "everyone_away" to "Everyone away",
                        "sun_up" to "Sun up",
                        "sun_down" to "After sunset",
                        "battery_above" to "Battery ≥ %",
                        "entity_state" to "Entity is…",
                    ).forEach { (k, lbl) ->
                        MiniChip(lbl, if (condKind == k) FLOW_AMBER else t.sunken, if (condKind == k) Color.White else t.ink, if (condKind == k) null else t.border) {
                            condKind = k
                            if (k == "battery_above" && condVal.isBlank()) condVal = "80"
                        }
                    }
                }
                if (condKind == "entity_state") {
                    EntityPickRow("Condition entity", condEnt, entities) { pickerMode = "cond"; pickerQuery = "" }
                    OutlinedTextField(value = condVal, onValueChange = { condVal = it }, label = { Text("Must equal state") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else if (condKind == "battery_above") {
                    OutlinedTextField(value = condVal, onValueChange = { condVal = it.filter(Char::isDigit) }, label = { Text("Minimum battery %") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                // THEN
                Text("THEN", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp), color = FLOW_EMERALD)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "turn_on" to "Turn on",
                        "turn_off" to "Turn off",
                        "close_cover" to "Close cover",
                        "open_cover" to "Open cover",
                        "set_climate" to "Set AC temp",
                        "notify" to "Notify phones",
                    ).forEach { (k, lbl) ->
                        MiniChip(lbl, if (actKind == k) FLOW_EMERALD else t.sunken, if (actKind == k) Color.White else t.ink, if (actKind == k) null else t.border) {
                            actKind = k
                        }
                    }
                }
                if (actKind != "notify") {
                    EntityPickRow("Target device", actEnt, entities) { pickerMode = "act"; pickerQuery = "" }
                }
                if (actKind == "set_climate" || actKind == "notify") {
                    val sampleTemp = if (unitPrefs.isFahrenheit) "72" else "22"
                    OutlinedTextField(
                        value = actVal,
                        onValueChange = { actVal = it },
                        label = { Text(if (actKind == "set_climate") "Target ${unitPrefs.tempUnit} (e.g. $sampleTemp)" else "Notification message") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = mirrorHa, onCheckedChange = { mirrorHa = it }, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Also mirror into Home Assistant automations", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }

                Text(NaturalFlowParser.describe(draft, entities), style = WcType.bodySm, color = t.inkMuted)

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Cancel") }
                    TextButton(onClick = { onSave(draft, mirrorHa) }) { Text("Save Flow") }
                }
            }
        }
    }

    // Focused modal entity picker dialog so tapping "Pick" opens immediately in front of the user
    pickerMode?.let { mode ->
        val allowed = when (mode) {
            "act" -> when (actKind) {
                "close_cover", "open_cover" -> setOf("cover")
                "set_climate" -> setOf("climate")
                else -> setOf("light", "switch", "fan", "climate", "cover", "media_player", "lock", "scene", "script")
            }
            else -> setOf("binary_sensor", "sensor", "switch", "light", "cover", "lock", "climate", "person", "fan", "media_player")
        }
        val title = when (mode) {
            "trig" -> "Pick trigger entity"
            "cond" -> "Pick condition entity"
            else -> "Pick target device"
        }
        val areaNameById = remember(areas) { areas.associate { it.id to it.name } }
        var domainFilter by remember(mode) { mutableStateOf("All") }
        val q = pickerQuery.trim().lowercase()
        val cands = remember(entities, mode, actKind, domainFilter, q, areaOf, areaNameById) {
            val pool = entities.values.filter { e ->
                if (e.domain !in allowed) return@filter false
                // Hide unavailable junk unless explicitly searched
                if (!e.available && q.isEmpty()) return@filter false
                val okDomain = when (domainFilter) {
                    "Doors & Locks" -> e.domain == "lock" || e.str("device_class")?.lowercase() in setOf("door", "window", "garage_door", "opening") || "door" in e.name.lowercase()
                    "Lights" -> e.domain == "light"
                    "Covers" -> e.domain == "cover"
                    "Climate" -> e.domain == "climate"
                    "Sensors" -> e.domain in setOf("binary_sensor", "sensor")
                    "Switches" -> e.domain in setOf("switch", "fan", "media_player")
                    else -> true
                }
                if (!okDomain) return@filter false
                if (q.isEmpty()) true
                else {
                    val areaNm = areaOf[e.id]?.let { areaNameById[it] }.orEmpty().lowercase()
                    e.name.lowercase().contains(q) || e.id.lowercase().contains(q) || areaNm.contains(q)
                }
            }
            pool.sortedWith(
                compareByDescending<Entity> { it.available }
                    .thenBy { e ->
                        when {
                            e.domain == "lock" || e.str("device_class")?.lowercase() in setOf("door", "window", "garage_door", "opening") -> 0
                            e.domain in setOf("light", "cover", "climate") -> 1
                            e.domain in setOf("binary_sensor", "switch", "fan", "media_player", "person") -> 2
                            else -> 3
                        }
                    }
                    .thenBy { it.name.lowercase() },
            ).take(60)
        }
        Dialog(onDismissRequest = { pickerMode = null }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable { pickerMode = null }.padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .heightIn(max = 580.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(t.surface)
                        .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                        Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable { pickerMode = null }, contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                        }
                    }
                    OutlinedTextField(
                        value = pickerQuery,
                        onValueChange = { pickerQuery = it },
                        label = { Text("Search by name, room, or ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (allowed.size > 1) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("All", "Doors & Locks", "Lights", "Covers", "Climate", "Sensors", "Switches").forEach { df ->
                                val sel = domainFilter == df
                                MiniChip(df, if (sel) t.accent else t.sunken, if (sel) Color.White else t.ink, if (sel) null else t.border) {
                                    domainFilter = df
                                }
                            }
                        }
                    }
                    if (cands.isEmpty()) {
                        Text("No matching devices.", style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.padding(vertical = 12.dp))
                    } else {
                        Column(
                            Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            cands.forEach { e ->
                                val areaNm = areaOf[e.id]?.let { areaNameById[it] }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.sunken)
                                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                                        .clickable {
                                            when (mode) {
                                                "trig" -> {
                                                    trigEnt = e.id
                                                    if (e.domain == "lock" && trigVal in setOf("on", "open")) trigVal = "unlocked"
                                                    if (e.domain == "cover" && trigVal == "on") trigVal = "open"
                                                }
                                                "cond" -> condEnt = e.id
                                                "act" -> actEnt = e.id
                                            }
                                            pickerMode = null
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = listOfNotNull(areaNm, e.id).joinToString(" · ")
                                        Text(sub, style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.widthIn(max = 110.dp).clip(RoundedCornerShape(50)).background(t.surface).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                        Text(
                                            e.state.ifBlank { "—" },
                                            style = WcType.bodySm.copy(fontSize = 11.sp),
                                            color = if (e.available) t.inkMuted else t.inkDim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntityPickRow(label: String, entityId: String, entities: Map<String, Entity>, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            Text(entities[entityId]?.name ?: entityId.ifBlank { "Tap to choose entity…" }, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (entityId.isBlank()) t.inkDim else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text("Pick", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MiniChip(text: String, bg: Color, fg: Color, border: Color?, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg)
            .then(if (border != null) Modifier.border(1.dp, border, RoundedCornerShape(50)) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
    ) { Text(text, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
}

private fun formatTimelineClock(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (epochMs <= 0L) return "—"
    val zdt = Instant.ofEpochMilli(epochMs).atZone(zone)
    return DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).format(zdt).lowercase()
}

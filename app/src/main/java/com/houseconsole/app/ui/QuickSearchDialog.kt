package com.houseconsole.app.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch

private sealed interface SearchHit {
    val key: String
    data class RoomHit(val area: AreaSummary) : SearchHit { override val key = "area:${area.area.id}" }
    data class EntityHit(val entity: Entity) : SearchHit { override val key = "ent:${entity.id}" }
}

/**
 * 1.4 Global Quick Search command palette: search rooms, lights, switches, scenes, scripts,
 * climates, covers, locks, media, and sensors (tap sensors to view 24h history sparklines).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun QuickSearchDialog(
    areas: List<AreaSummary>,
    entities: Map<String, Entity>,
    onOpenArea: (String) -> Unit,
    onToggleEntity: (Entity) -> Unit,
    onTriggerSceneOrScript: (Entity) -> Unit,
    onOpenClimate: (String) -> Unit,
    onOpenCover: (String) -> Unit,
    onOpenMedia: (String) -> Unit,
    onOpenVacuum: (String) -> Unit,
    onOpenCamera: (String, String) -> Unit,
    onOpenHistory: (Entity) -> Unit,
    onAskAssist: (suspend (String) -> com.houseconsole.app.ha.HaSocket.AssistResult)? = null,
    onAskGemma: (suspend (String) -> Result<com.houseconsole.app.ai.AiHouseAnswer>)? = null,
    onRunAiAction: ((com.houseconsole.app.core.ServiceCallSpec) -> Unit)? = null,
    areaOf: Map<String, String> = emptyMap(),
    onRunCompoundPlan: ((com.houseconsole.app.core.CompoundConciergeEngine.CompoundPlan) -> Unit)? = null,
    onSaveCompoundAsFlow: ((com.houseconsole.app.core.CompoundConciergeEngine.CompoundPlan) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var query by remember { mutableStateOf("") }
    var assistLoading by remember { mutableStateOf(false) }
    var assistAnswer by remember { mutableStateOf<com.houseconsole.app.ha.HaSocket.AssistResult?>(null) }
    var gemmaLoading by remember { mutableStateOf(false) }
    var gemmaAnswer by remember { mutableStateOf<com.houseconsole.app.ai.AiHouseAnswer?>(null) }
    var gemmaError by remember { mutableStateOf<String?>(null) }
    var ranActionKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var compoundPlanRan by remember { mutableStateOf(false) }
    val assistScope = androidx.compose.runtime.rememberCoroutineScope()
    val listState = rememberLazyListState()

    val compoundPlan = remember(query, areas, entities, areaOf) {
        if (onRunCompoundPlan == null || query.trim().length < 5) {
            null
        } else {
            com.houseconsole.app.core.CompoundConciergeEngine.parse(
                query = query,
                config = com.houseconsole.app.core.Endpoints.currentConfig(),
                entities = entities,
                areas = areas.map { it.area },
                areaOf = areaOf,
            ).takeIf { it.steps.isNotEmpty() }
        }
    }

    LaunchedEffect(query) {
        listState.scrollToItem(0)
        assistAnswer = null
        gemmaAnswer = null
        gemmaError = null
        ranActionKeys = emptySet()
        compoundPlanRan = false
    }

    val results = remember(query, areas, entities) {
        val q = query.trim().lowercase()
        val roomHits = areas
            .filter { q.isEmpty() || q in it.area.name.lowercase() || q in it.area.id.lowercase() }
            .sortedBy { it.area.name.lowercase() }
            .take(if (q.isEmpty()) 6 else 12)
            .map { SearchHit.RoomHit(it) }

        val priorityDomains = setOf("light", "switch", "scene", "script", "climate", "cover", "lock", "fan", "media_player", "vacuum", "camera", "sensor", "binary_sensor")
        val entityHits = entities.values
            .asSequence()
            .filter { e ->
                e.domain in priorityDomains && (
                    q.isEmpty() && e.domain in setOf("scene", "script", "light", "climate") ||
                        q.isNotEmpty() && (q in e.name.lowercase() || q in e.id.lowercase())
                    )
            }
            .sortedWith(
                compareBy<Entity> {
                    when (it.domain) {
                        "light", "switch", "fan" -> 0
                        "scene", "script" -> 1
                        "climate", "cover", "lock" -> 2
                        "camera", "media_player", "vacuum" -> 3
                        else -> 4
                    }
                }.thenByDescending { it.on }.thenBy { it.name.lowercase() },
            )
            .take(if (q.isEmpty()) 14 else 40)
            .map { SearchHit.EntityHit(it) }
            .toList()

        roomHits + entityHits
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focusRequester = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            if (res.resultCode == Activity.RESULT_OK) {
                val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
                if (!spoken.isNullOrBlank()) query = spoken
            }
        }
        LaunchedEffect(Unit) {
            kotlinx.coroutines.delay(80)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .padding(top = 48.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = {
                            Text(
                                if (onAskAssist != null) "Search or ask the house…" else "Search rooms, devices, scenes…",
                                style = WcType.bodySm,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = { Icon(Icons.Filled.Search, null, tint = t.inkMuted, modifier = Modifier.size(19.dp)) },
                        singleLine = true,
                        textStyle = WcType.bodySm,
                        modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(t.accent.copy(alpha = if (t.dark) 0.18f else 0.12f))
                            .clickable {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Search or command your home")
                                }
                                runCatching { voiceLauncher.launch(intent) }
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Mic, "Voice search", tint = t.accent, modifier = Modifier.size(18.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
                if (compoundPlan != null && onRunCompoundPlan != null) {
                    Spacer(Modifier.height(10.dp))
                    if (compoundPlanRan) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF119B67).copy(alpha = 0.16f))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "✓ Ran ${compoundPlan.steps.size} action${if (compoundPlan.steps.size == 1) "" else "s"}",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = Color(0xFF119B67),
                            )
                        }
                    } else {
                        CompoundActionPlanCard(
                            plan = compoundPlan,
                            onRunAll = { p ->
                                onRunCompoundPlan(p)
                                compoundPlanRan = true
                            },
                            onSaveAsFlow = onSaveCompoundAsFlow,
                        )
                    }
                }
                if (onAskGemma != null && query.trim().length >= 3) {
                    Spacer(Modifier.height(8.dp))
                    val gemmaAccent = Color(0xFF7C3AED)
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(gemmaAccent.copy(alpha = if (t.dark) 0.18f else 0.10f))
                            .border(1.dp, gemmaAccent.copy(alpha = 0.38f), RoundedCornerShape(14.dp))
                            .clickable(enabled = !gemmaLoading) {
                                val prompt = query.trim()
                                gemmaLoading = true
                                gemmaAnswer = null
                                gemmaError = null
                                ranActionKeys = emptySet()
                                assistScope.launch {
                                    onAskGemma(prompt)
                                        .onSuccess { gemmaAnswer = it }
                                        .onFailure { gemmaError = it.message?.take(120) ?: "Gemma error" }
                                    gemmaLoading = false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = gemmaAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (gemmaLoading) "Gemma is thinking on-device…" else "Ask Gemma (On-Device): \"${query.trim()}\"",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = gemmaAccent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        gemmaError?.let { err ->
                            Spacer(Modifier.height(4.dp))
                            Text(err, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.alert)
                        }
                        gemmaAnswer?.let { ans ->
                            Spacer(Modifier.height(5.dp))
                            Text(ans.answer, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.ink)
                            if (ans.actions.isNotEmpty() && onRunAiAction != null) {
                                Spacer(Modifier.height(8.dp))
                                androidx.compose.foundation.layout.FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ans.actions.forEachIndexed { idx, act ->
                                        val key = "$idx:${act.call.entityId}:${act.call.service}"
                                        val done = key in ranActionKeys
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(if (done) Color(0xFF119B67) else gemmaAccent)
                                                .clickable(enabled = !done) {
                                                    onRunAiAction(act.call)
                                                    ranActionKeys = ranActionKeys + key
                                                }
                                                .padding(horizontal = 11.dp, vertical = 6.dp),
                                        ) {
                                            Text(
                                                if (done) "✓ ${act.label}" else act.label,
                                                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                                                color = Color.White,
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
                if (onAskAssist != null && query.trim().length >= 3) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.accent.copy(alpha = 0.14f))
                            .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .clickable(enabled = !assistLoading) {
                                val prompt = query.trim()
                                assistLoading = true
                                assistAnswer = null
                                assistScope.launch {
                                    assistAnswer = runCatching { onAskAssist(prompt) }
                                        .getOrElse { com.houseconsole.app.ha.HaSocket.AssistResult(it.message ?: "Assist unavailable", false) }
                                    assistLoading = false
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = t.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (assistLoading) "Asking Home Assistant…" else "Ask House: \"${query.trim()}\"",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = t.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            assistAnswer?.let { ans ->
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    ans.speech,
                                    style = WcType.bodySm.copy(fontSize = 12.5.sp),
                                    color = if (ans.success) t.ink else t.alert,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (results.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (query.isBlank()) "No rooms or devices synced yet."
                            else "No matching rooms, devices, or scenes for \"${query.trim()}\".",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(results, key = { it.key }) { hit ->
                        when (hit) {
                            is SearchHit.RoomHit -> {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(t.sunken)
                                        .clickable {
                                            onClose()
                                            onOpenArea(hit.area.area.id)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.GridView, null, tint = t.accent, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(hit.area.area.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            buildList {
                                                add("Room")
                                                if (hit.area.lightsOn > 0) add("${hit.area.lightsOn} lights on")
                                                hit.area.temp?.let { add("${"%.1f".format(it)}°") }
                                            }.joinToString(" · "),
                                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                            color = t.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            is SearchHit.EntityHit -> {
                                val e = hit.entity
                                val icon = when (e.domain) {
                                    "light" -> Icons.Filled.Lightbulb
                                    "scene" -> Icons.Filled.AutoAwesome
                                    "script" -> Icons.Filled.PlayArrow
                                    "climate" -> Icons.Filled.AcUnit
                                    "cover" -> Icons.Filled.Window
                                    "lock" -> Icons.Filled.Lock
                                    "sensor", "binary_sensor" -> Icons.Filled.ShowChart
                                    else -> Icons.Filled.PowerSettingsNew
                                }
                                val unit = e.str("unit_of_measurement").orEmpty()
                                val stateLabel = if (unit.isNotBlank()) "${e.state} $unit" else e.state
                                val actionHint = when (e.domain) {
                                    "light", "switch", "fan" -> if (e.on) "On · tap to turn off" else "Off · tap to turn on"
                                    "lock" -> if (e.state == "locked") "Locked · hold to unlock" else "Unlocked · tap to lock"
                                    "scene", "script" -> "Tap to run"
                                    "sensor", "binary_sensor" -> "$stateLabel · tap for 24h history"
                                    else -> stateLabel
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (e.on && e.domain in setOf("light", "switch", "fan")) t.accent.copy(alpha = 0.12f) else t.sunken)
                                        .border(1.dp, if (e.on && e.domain in setOf("light", "switch", "fan")) t.accent.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = {
                                                when (e.domain) {
                                                    "light", "switch", "fan" -> onToggleEntity(e)
                                                    "lock" -> if (e.state != "locked") onToggleEntity(e)
                                                    "scene", "script" -> { onTriggerSceneOrScript(e); onClose() }
                                                    "climate" -> { onClose(); onOpenClimate(e.id) }
                                                    "cover" -> { onClose(); onOpenCover(e.id) }
                                                    "media_player" -> { onClose(); onOpenMedia(e.id) }
                                                    "vacuum" -> { onClose(); onOpenVacuum(e.id) }
                                                    "camera" -> { onClose(); onOpenCamera(e.id, e.name) }
                                                    else -> { onClose(); onOpenHistory(e) }
                                                }
                                            },
                                            onLongClick = {
                                                if (e.domain == "lock" && e.state == "locked") onToggleEntity(e)
                                            },
                                        )
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(icon, null, tint = if (e.on) t.accent else t.inkMuted, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(actionHint, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
}

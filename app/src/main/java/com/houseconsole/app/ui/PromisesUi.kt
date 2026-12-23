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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.HousePromise
import com.houseconsole.app.core.RoomHold
import com.houseconsole.app.ha.Entity

private val PROMISE_DOMAINS = setOf("light", "cover", "switch", "fan", "climate", "lock", "scene", "script")

/** Compact horizontal strip on Overview showing queued One-Off Promises & paused Room Automations. */
@Composable
fun ActivePromisesStrip(
    promises: List<HousePromise>,
    roomHolds: List<RoomHold>,
    nowMs: Long,
    onCancelPromise: (String) -> Unit,
    onResumeRoomHold: (RoomHold) -> Unit,
    onCreateNew: () -> Unit,
) {
    val activeHolds = roomHolds.filter { it.untilMs > nowMs }
    if (promises.isEmpty() && activeHolds.isEmpty()) return
    val t = LocalWc.current

    Row(
        Modifier.rise().fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        activeHolds.forEach { h ->
            val remMin = ((h.untilMs - nowMs) / 60_000L).coerceAtLeast(1L)
            Row(
                Modifier
                    .widthIn(max = 260.dp)
                    .clip(RoundedCornerShape(50))
                    .background(WcTokens.Amber.copy(alpha = 0.16f))
                    .border(1.dp, WcTokens.Amber.copy(alpha = 0.4f), RoundedCornerShape(50))
                    .clickable { onResumeRoomHold(h) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.PauseCircle, null, tint = WcTokens.Amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "${h.areaName} paused · ${remMin}m",
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Filled.Close, "Resume", tint = t.inkMuted, modifier = Modifier.size(14.dp))
            }
        }
        promises.forEach { p ->
            val whenLabel = when (p.triggerKind) {
                "at_time" -> {
                    val remMin = ((p.triggerAtMs - nowMs) / 60_000L).coerceAtLeast(1L)
                    if (remMin >= 60) "in ${remMin / 60}h ${remMin % 60}m" else "in ${remMin}m"
                }
                "sunset" -> "at sunset"
                "everyone_away" -> "when all away"
                "entity_state" -> "when done"
                else -> "queued"
            }
            Row(
                Modifier
                    .widthIn(max = 260.dp)
                    .clip(RoundedCornerShape(50))
                    .background(t.accent.copy(alpha = 0.14f))
                    .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(50))
                    .clickable { onCancelPromise(p.id) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Schedule, null, tint = t.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "${p.label} · $whenLabel",
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Filled.Close, "Cancel", tint = t.inkMuted, modifier = Modifier.size(14.dp))
            }
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(t.sunken)
                .border(1.dp, t.border, RoundedCornerShape(50))
                .clickable(onClick = onCreateNew)
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(3.dp))
            Text("Later…", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
        }
    }
}

/**
 * 2-tap creator for disposable "One-Off Promises" ("Turn off Pool Jets in 45m",
 * "Close Skymax at sunset", "Turn off Lights when everyone leaves").
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreatePromiseDialog(
    preselected: Entity? = null,
    entities: Map<String, Entity>,
    onSave: (HousePromise) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var picked by remember(preselected?.id) { mutableStateOf(preselected) }
    var search by remember { mutableStateOf("") }
    var actionKey by remember(picked?.id) {
        val def = when (picked?.domain) {
            "cover" -> if (picked?.state == "closed") "open_cover" else "close_cover"
            "lock" -> "lock"
            "scene", "script" -> "turn_on"
            else -> if (picked?.on == true || picked?.state !in setOf("off", "closed")) "turn_off" else "turn_on"
        }
        mutableStateOf(def)
    }
    var triggerKey by remember { mutableStateOf("in_30") }

    val candidates = remember(entities, search) {
        val q = search.trim().lowercase()
        entities.values
            .filter { it.domain in PROMISE_DOMAINS && it.available }
            .filter { q.isEmpty() || q in it.name.lowercase() || q in it.id.lowercase() }
            .sortedWith(compareByDescending<Entity> { it.on || it.state == "open" }.thenBy { it.name.lowercase() })
            .take(30)
    }

    val actionOptions = remember(picked?.id) {
        when (picked?.domain) {
            "cover" -> listOf("close_cover" to "Close", "open_cover" to "Open")
            "lock" -> listOf("lock" to "Lock", "unlock" to "Unlock")
            "climate" -> listOf("turn_off" to "Turn off", "turn_on" to "Turn on")
            "scene", "script" -> listOf("turn_on" to "Run")
            else -> listOf("turn_off" to "Turn off", "turn_on" to "Turn on")
        }
    }

    val triggerOptions = listOf(
        "in_15" to "In 15m",
        "in_30" to "In 30m",
        "in_45" to "In 45m",
        "in_60" to "In 1 hour",
        "in_120" to "In 2 hours",
        "sunset" to "At sunset",
        "away" to "When everyone leaves",
    )

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 480.dp)
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Schedule, null, tint = t.accent, modifier = Modifier.size(19.dp)) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("One-Off Promise", style = WcType.headlineSm, color = t.ink)
                        Text("Runs once automatically, then clears itself", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(16.dp)) }
                }

                Spacer(Modifier.height(14.dp))
                if (picked == null) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = { Text("Pick a device or scene…") },
                        leadingIcon = { Icon(Icons.Filled.Search, null, tint = t.inkMuted) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    if (candidates.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (search.isBlank()) "No controllable devices available right now."
                                else "No devices matching \"${search.trim()}\".",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                            )
                        }
                    } else {
                        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(candidates, key = { it.id }) { e ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(t.sunken)
                                        .clickable {
                                            picked = e
                                            actionKey = when (e.domain) {
                                                "cover" -> if (e.state == "closed") "open_cover" else "close_cover"
                                                "lock" -> "lock"
                                                "scene", "script" -> "turn_on"
                                                else -> if (e.on || e.state != "off") "turn_off" else "turn_on"
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        e.name,
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                                        color = t.ink,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        e.state,
                                        style = WcType.label.copy(fontSize = 11.sp),
                                        color = if (e.on) WcTokens.Amber else t.inkDim,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 96.dp),
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val ent = picked!!
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(ent.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Currently ${ent.state}", style = WcType.label.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (preselected == null) {
                            Spacer(Modifier.width(8.dp))
                            Text("Change", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false, modifier = Modifier.clickable { picked = null })
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("ACTION", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        actionOptions.forEach { (svc, lbl) ->
                            val sel = actionKey == svc
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) t.accent else t.sunken)
                                    .clickable { actionKey = svc }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) { Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink) }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Text("WHEN", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        triggerOptions.forEach { (key, lbl) ->
                            val sel = triggerKey == key
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) t.accent else t.sunken)
                                    .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                    .clickable { triggerKey = key }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                            ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink) }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
                    val actionLabel = actionOptions.firstOrNull { it.first == actionKey }?.second ?: actionKey
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.accent)
                            .clickable {
                                val now = System.currentTimeMillis()
                                val (tKind, tAt) = when (triggerKey) {
                                    "in_15" -> "at_time" to (now + 15 * 60_000L)
                                    "in_30" -> "at_time" to (now + 30 * 60_000L)
                                    "in_45" -> "at_time" to (now + 45 * 60_000L)
                                    "in_60" -> "at_time" to (now + 60 * 60_000L)
                                    "in_120" -> "at_time" to (now + 120 * 60_000L)
                                    "sunset" -> "sunset" to 0L
                                    "away" -> "everyone_away" to 0L
                                    else -> "at_time" to (now + 30 * 60_000L)
                                }
                                onSave(
                                    HousePromise(
                                        id = "promise_$now",
                                        label = "$actionLabel ${ent.name}",
                                        entityId = ent.id,
                                        domain = ent.domain,
                                        service = actionKey,
                                        triggerKind = tKind,
                                        triggerAtMs = tAt,
                                        createdAt = now,
                                    ),
                                )
                                onClose()
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Schedule Promise", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                    }
                }
            }
        }
    }
}

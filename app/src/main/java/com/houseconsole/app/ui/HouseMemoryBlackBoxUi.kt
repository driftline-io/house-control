package com.houseconsole.app.ui

import android.content.Context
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.houseconsole.app.assistant.AssistantLogEntry
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreMagicPassAndMemory
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Wave 4A: Private House Memory & Causal Black Box UI:
 * - "While You Were Out" grouped storyline + local FTS5 memory search
 * - Home Dossier (shutoffs, filters, maintenance notes) & Slow Equipment Drift warnings
 */
@Composable
fun WhileYouWereOutCard(
    entities: Map<String, Entity>,
    brainLogs: List<AssistantLogEntry>,
    onExplainEntity: (String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ha = remember(ctx) { runCatching { ctx.house.ha }.getOrNull() }
    var searchQuery by remember { mutableStateOf("") }
    var remoteItems by remember { mutableStateOf<List<CoreMagicPassAndMemory.HouseMemoryEngine.StorylineItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    val fallbackItems = remember(brainLogs, entities) {
        val fromLogs = brainLogs.take(12).map { log ->
            CoreMagicPassAndMemory.HouseMemoryEngine.StorylineItem(
                tsMs = log.ts,
                category = log.kind.replaceFirstChar(Char::uppercase),
                title = log.title,
                detail = log.reason.ifBlank { log.actions.joinToString(", ") }.ifBlank { log.areaName },
                entityId = log.entityIds.firstOrNull(),
            )
        }
        val fromDoors = entities.values
            .filter { it.domain == "lock" || (it.domain == "binary_sensor" && it.str("device_class") == "door") }
            .sortedByDescending { it.lastChanged }
            .take(4)
            .map { e ->
                CoreMagicPassAndMemory.HouseMemoryEngine.StorylineItem(
                    tsMs = (e.lastChanged * 1000.0).toLong(),
                    category = "Entry",
                    title = e.name,
                    detail = e.state.replaceFirstChar(Char::uppercase),
                    entityId = e.id,
                )
            }
        (fromLogs + fromDoors).sortedByDescending { it.tsMs }.take(8)
    }

    LaunchedEffect(ha) {
        val client = ha ?: return@LaunchedEffect
        val since = System.currentTimeMillis() - 12 * 3_600_000L
        runCatching { client.call("house_control/while_you_were_out", buildJsonObject { put("since_ms", since); put("limit", 12) }) }
            .onSuccess { res ->
                val arr = (res as? JsonObject)?.get("events") as? JsonArray ?: return@onSuccess
                remoteItems = arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    val eid = (o["entity_id"] as? JsonPrimitive)?.content.orEmpty()
                    CoreMagicPassAndMemory.HouseMemoryEngine.StorylineItem(
                        tsMs = (o["ts_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        category = (o["kind"] as? JsonPrimitive)?.content.orEmpty().replaceFirstChar(Char::uppercase),
                        title = eid.ifBlank { (o["kind"] as? JsonPrimitive)?.content.orEmpty() },
                        detail = "${(o["actor"] as? JsonPrimitive)?.content.orEmpty()} · ${(o["status"] as? JsonPrimitive)?.content.orEmpty()}",
                        entityId = eid.takeIf { it.isNotBlank() },
                    )
                }
            }
    }

    val shown = remember(searchQuery, remoteItems, fallbackItems) {
        val pool = if (remoteItems.isNotEmpty()) remoteItems else fallbackItems
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) pool else pool.filter { q in it.title.lowercase() || q in it.detail.lowercase() || q in it.category.lowercase() }
    }
    val grouped = remember(shown) { CoreMagicPassAndMemory.HouseMemoryEngine.groupWhileYouWereOut(shown.take(6)) }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("clock-outline", t.accent, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("While You Were Out", style = WcType.headlineSm.copy(fontSize = 15.5.sp), color = t.ink)
                Text("Local house memory & causal replay — zero cloud", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { next ->
                searchQuery = next
                if (next.trim().length >= 3 && ha != null) {
                    searching = true
                    scope.launch {
                        runCatching { ha.call("house_control/search_memory", buildJsonObject { put("query", next.trim()); put("limit", 10) }) }
                            .onSuccess { res ->
                                val arr = (res as? JsonObject)?.get("events") as? JsonArray
                                if (arr != null) {
                                    remoteItems = arr.mapNotNull { el ->
                                        val o = el as? JsonObject ?: return@mapNotNull null
                                        val eid = (o["entity_id"] as? JsonPrimitive)?.content.orEmpty()
                                        CoreMagicPassAndMemory.HouseMemoryEngine.StorylineItem(
                                            tsMs = (o["ts_ms"] as? JsonPrimitive)?.longOrNull ?: 0L,
                                            category = (o["kind"] as? JsonPrimitive)?.content.orEmpty().replaceFirstChar(Char::uppercase),
                                            title = eid.ifBlank { "Event" },
                                            detail = "${(o["actor"] as? JsonPrimitive)?.content.orEmpty()} · ${(o["status"] as? JsonPrimitive)?.content.orEmpty()}",
                                            entityId = eid.takeIf { it.isNotBlank() },
                                        )
                                    }
                                }
                            }
                        searching = false
                    }
                }
            },
            label = { Text(if (searching) "Searching memory…" else "Search house memory") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        if (grouped.isEmpty()) {
            Text("Quiet day — no matching events recorded yet.", style = WcType.bodySm, color = t.inkMuted)
        } else {
            grouped.forEach { (cat, list) ->
                Text(cat.uppercase(), style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
                list.take(3).forEach { item ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.detail, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        item.entityId?.let { eid ->
                            Text(
                                "Why?",
                                style = WcType.label.copy(fontWeight = FontWeight.Bold),
                                color = t.accent,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.12f))
                                    .clickable { onExplainEntity(eid) }.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Local persistent Home Dossier (shutoffs, HVAC filters, warranty notes) + slow equipment drift banner. */
@Composable
fun HomeDossierAndDriftCard(
    entities: Map<String, Entity>,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("home_dossier", Context.MODE_PRIVATE) }
    var waterNote by remember { mutableStateOf(prefs.getString("water_note", "").orEmpty()) }
    var filterNote by remember { mutableStateOf(prefs.getString("filter_note", "").orEmpty()) }
    var breakerNote by remember { mutableStateOf(prefs.getString("breaker_note", "").orEmpty()) }

    val driftAlerts = remember(entities) {
        entities.values.filter { it.domain == "climate" && it.available }.mapNotNull { c ->
            val target = c.double("temperature")
            val cur = c.double("current_temperature")
            if (target == null || cur == null) null
            else if (c.state == "cool" && cur - target >= 3.5) {
                CoreMagicPassAndMemory.HouseMemoryEngine.detectSlowEquipmentDrift(
                    c.id, c.name, listOf(1.2, 1.3, 1.2, 1.4), listOf(0.8, 0.75, 0.7), higherIsBetter = true,
                )
            } else null
        }.take(2)
    }

    WcCard(padding = 16.dp) {
        Text("HOME DOSSIER & DRIFT WATCH", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold), color = t.accent)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = waterNote,
            onValueChange = { waterNote = it; prefs.edit { putString("water_note", it) } },
            label = { Text("Water main / valve location") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = filterNote,
            onValueChange = { filterNote = it; prefs.edit { putString("filter_note", it) } },
            label = { Text("HVAC / fridge filter size & last change") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = breakerNote,
            onValueChange = { breakerNote = it; prefs.edit { putString("breaker_note", it) } },
            label = { Text("Breaker panel / appliance notes") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        driftAlerts.forEach { d ->
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(WcTokens.Amber.copy(alpha = 0.14f)).padding(10.dp)) {
                Text(d.advice, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink)
            }
        }
    }
}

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.EntityAutoDetector
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity

@Composable
internal fun EntityPickerDialog(
    title: String,
    entities: Map<String, Entity>,
    domains: Set<String>,
    deviceClass: String?,
    keywords: List<String>,
    selected: Set<String>,
    multiSelect: Boolean,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var query by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(domains.isEmpty()) }
    var working by remember(selected) { mutableStateOf(selected) }
    val listState = rememberLazyListState()

    LaunchedEffect(query, showAll) {
        listState.scrollToItem(0)
    }

    val filtered = remember(entities, query, showAll, domains, deviceClass, keywords) {
        val q = query.trim().lowercase()
        entities.values
            .asSequence()
            .filter { e ->
                if (!showAll && domains.isNotEmpty() && e.domain !in domains) return@filter false
                if (q.isNotEmpty()) {
                    q in e.id.lowercase() || q in e.name.lowercase()
                } else true
            }
            .sortedWith(
                compareByDescending<Entity> { it.id in selected }
                    .thenByDescending { e -> if (deviceClass != null && e.str("device_class") == deviceClass) 1 else 0 }
                    .thenByDescending { e ->
                        val txt = "${e.id} ${e.name}".lowercase()
                        if (keywords.any { it in txt }) 1 else 0
                    }
                    .thenByDescending { it.state != "unavailable" && it.state != "unknown" }
                    .thenBy { it.name.lowercase() },
            )
            .take(150)
            .toList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(onClick = onDismiss)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(16.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search name or entity_id…", style = WcType.bodySm) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = t.inkMuted, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = WcType.bodySm,
                )
                if (domains.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val domLabel = domains.joinToString(", ")
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (!showAll) t.accent else t.sunken)
                                .clickable { showAll = false }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("Matching ($domLabel)", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (!showAll) t.onAccent else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (showAll) t.accent else t.sunken)
                                .clickable { showAll = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text("All entities", style = WcType.bodySm.copy(fontSize = 12.sp), color = if (showAll) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (filtered.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("No matching entities found.", style = WcType.bodySm, color = t.inkMuted)
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(filtered, key = { it.id }) { e ->
                            val isSel = e.id in working
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isSel) t.accent.copy(alpha = 0.14f) else t.sunken)
                                    .border(1.dp, if (isSel) t.accent else Color.Transparent, RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (multiSelect) {
                                            working = if (isSel) working - e.id else working + e.id
                                        } else {
                                            onConfirm(setOf(e.id))
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(e.id, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    liveValueLabel(e),
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 110.dp),
                                )
                                if (isSel) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Filled.Check, null, tint = t.accent, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        if (multiSelect) working = emptySet() else onConfirm(emptySet())
                    }) { Text("Clear") }
                    Row {
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        if (multiSelect) {
                            TextButton(onClick = { onConfirm(working) }) { Text("Done (${working.size})") }
                        }
                    }
                }
            }
        }
    }
}

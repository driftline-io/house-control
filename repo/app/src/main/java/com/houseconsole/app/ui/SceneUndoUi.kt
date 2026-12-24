package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Weekend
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.CapturedEntityState
import com.houseconsole.app.core.SavedScene
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay

/** Reversible bulk/mood/3D action backed by exact pre-action captured states. */
data class UndoAction(
    val id: Long = System.nanoTime(),
    val message: String,
    val states: List<CapturedEntityState>,
    val durationMs: Long = 6_000L,
)

private val MOOD_ICONS: List<Pair<String, ImageVector>> = listOf(
    "auto_awesome" to Icons.Filled.AutoAwesome,
    "movie" to Icons.Filled.Movie,
    "nightlight" to Icons.Filled.NightlightRound,
    "wb_sunny" to Icons.Filled.WbSunny,
    "restaurant" to Icons.Filled.Restaurant,
    "weekend" to Icons.Filled.Weekend,
    "celebration" to Icons.Filled.Celebration,
    "work" to Icons.Filled.LaptopMac,
)

fun moodIconVector(key: String): ImageVector =
    MOOD_ICONS.firstOrNull { it.first == key }?.second ?: Icons.Filled.AutoAwesome

/**
 * Floating 6-second Undo banner with shrinking progress strip.
 * Used both in the main console and in the full-screen 3D HUD.
 */
@Composable
fun UndoFloatingBar(
    action: UndoAction?,
    onUndo: (UndoAction) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    darkGlass: Boolean = false,
) {
    val t = LocalWc.current
    var shown by remember { mutableStateOf<UndoAction?>(null) }
    if (action != null) shown = action
    val progress = remember(action?.id) { Animatable(1f) }

    LaunchedEffect(action?.id) {
        val current = action ?: return@LaunchedEffect
        progress.snapTo(1f)
        progress.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = current.durationMs.toInt().coerceAtLeast(1000), easing = LinearEasing),
        )
        onDismiss()
    }

    val bg = when {
        darkGlass -> Color(0xE80B0E16)
        t.dark -> Color(0xF0171D2A)
        else -> Color(0xF2141925)
    }
    val borderCol = if (darkGlass) Color(0xFFF5B762).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f)
    val accentCol = if (darkGlass) Color(0xFFF5B762) else t.accent

    AnimatedVisibility(
        visible = action != null,
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 2 },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
    ) {
        val item = action ?: shown ?: return@AnimatedVisibility
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(bg)
                .border(1.dp, borderCol, RoundedCornerShape(18.dp)),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Undo, null, tint = accentCol, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    item.message,
                    style = WcType.bodySm.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(accentCol)
                        .clickable { onUndo(item) }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text(
                        "Undo",
                        style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                        color = if (darkGlass) Color(0xFF0B0E16) else Color.White,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, "Dismiss", tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(15.dp))
                }
            }
            Box(Modifier.fillMaxWidth().height(2.5.dp).background(Color.White.copy(alpha = 0.08f))) {
                Box(
                    Modifier
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(accentCol),
                )
            }
        }
    }
}

/** Compact Saved Moods strip shown at the top of a room's AreaDetail page. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun RoomMoodsSection(
    areaId: String,
    areaName: String,
    roomMoods: List<SavedScene>,
    onApply: (SavedScene) -> Unit,
    onCaptureNew: () -> Unit,
    onManage: (SavedScene) -> Unit,
) {
    val t = LocalWc.current
    var justAppliedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(justAppliedId) {
        if (justAppliedId != null) {
            delay(1800)
            justAppliedId = null
        }
    }

    Column(Modifier.rise().fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (roomMoods.isEmpty()) "ROOM MOODS" else "MOODS · LONG-PRESS TO EDIT",
                style = WcType.label.copy(fontSize = 12.sp, letterSpacing = 1.1.sp),
                color = t.inkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent.copy(alpha = 0.14f))
                    .border(1.dp, t.accent.copy(alpha = 0.32f), RoundedCornerShape(50))
                    .clickable(onClick = onCaptureNew)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Add, null, tint = t.accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save Mood", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
            }
        }
        if (roomMoods.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                roomMoods.forEach { mood ->
                    val ran = justAppliedId == mood.id
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (ran) Color(0xFF119B67).copy(alpha = 0.18f) else t.surface)
                            .border(
                                1.dp,
                                if (ran) Color(0xFF119B67).copy(alpha = 0.5f) else t.border,
                                RoundedCornerShape(50),
                            )
                            .combinedClickable(
                                onClick = {
                                    justAppliedId = mood.id
                                    onApply(mood)
                                },
                                onLongClick = { onManage(mood) },
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (ran) Icons.Filled.Check else moodIconVector(mood.icon),
                            null,
                            tint = if (ran) Color(0xFF119B67) else t.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            mood.name,
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            "${mood.states.size}",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkDim,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** Dialog to capture current room or whole-home light/blind/switch state into a persistent Saved Mood. */
@Composable
fun CaptureMoodDialog(
    scopeLabel: String,
    areaId: String?,
    candidates: List<Entity>,
    existingScene: SavedScene? = null,
    onSave: (SavedScene) -> Unit,
    onDelete: ((String) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val sortedCandidates = remember(candidates) {
        candidates
            .filter { it.available && it.domain in SceneSnapshotter.MOOD_DOMAINS }
            .sortedWith(
                compareByDescending<Entity> { it.on || (it.domain == "cover" && it.state != "closed") }
                    .thenBy {
                        when (it.domain) {
                            "light" -> 0
                            "cover" -> 1
                            "fan" -> 2
                            else -> 3
                        }
                    }
                    .thenBy { it.name.lowercase() },
            )
    }

    var name by remember(existingScene?.id) { mutableStateOf(existingScene?.name ?: "") }
    var iconKey by remember(existingScene?.id) { mutableStateOf(existingScene?.icon ?: "auto_awesome") }
    var selectedIds by remember(existingScene?.id, sortedCandidates) {
        val initial = if (existingScene != null) {
            existingScene.states.map { it.entityId }.toSet()
        } else if (areaId != null) {
            // In a single room: capture all lights & blinds by default (including off lights so mood turns extras off!)
            sortedCandidates.filter { it.domain == "light" || it.domain == "cover" }.map { it.id }.toSet()
                .ifEmpty { sortedCandidates.map { it.id }.toSet() }
        } else {
            // Whole home: default to currently active lights/switches/open blinds so we don't accidentally capture 60 off entities
            sortedCandidates.filter { it.on || (it.domain == "cover" && (it.int("current_position") ?: 0) > 0) }
                .map { it.id }
                .toSet()
                .ifEmpty { sortedCandidates.filter { it.domain == "light" }.take(12).map { it.id }.toSet() }
        }
        mutableStateOf(initial)
    }

    val presets = remember(areaId) {
        if (areaId != null) listOf("Cozy" to "nightlight", "Movie" to "movie", "Bright" to "wb_sunny", "Relax" to "weekend", "Dinner" to "restaurant")
        else listOf("Evening Cozy" to "nightlight", "Movie Night" to "movie", "Morning" to "wb_sunny", "Dinner" to "restaurant", "Entertain" to "celebration")
    }

    val capturedList = remember(sortedCandidates, selectedIds) {
        SceneSnapshotter.captureAll(sortedCandidates.filter { it.id in selectedIds })
    }
    val canSave = name.trim().isNotEmpty() && capturedList.isNotEmpty()

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(t.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(moodIconVector(iconKey), null, tint = t.accent, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (existingScene != null) "Update Mood" else "Save Current Mood",
                            style = WcType.headlineSm,
                            color = t.ink,
                        )
                        Text(
                            "$scopeLabel · snapshots live brightness, color & blinds",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                Spacer(Modifier.height(14.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Mood name") },
                    placeholder = { Text("e.g. Movie Night") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Quick name presets
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    presets.forEach { (label, presetIcon) ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (name.equals(label, true)) t.accent.copy(alpha = 0.18f) else t.sunken)
                                .border(1.dp, if (name.equals(label, true)) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                                .clickable {
                                    name = label
                                    iconKey = presetIcon
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(label, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                }

                // Icon selector
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MOOD_ICONS.forEach { (key, vec) ->
                        val active = key == iconKey
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (active) t.accent else t.sunken)
                                .border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(11.dp))
                                .clickable { iconKey = key },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(vec, key, tint = if (active) Color.White else t.inkMuted, modifier = Modifier.size(19.dp))
                        }
                    }
                }

                // Filter helpers
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "DEVICES (${capturedList.size})",
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    @Composable
                    fun FilterPill(lbl: String, onClick: () -> Unit) {
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable(onClick = onClick).padding(horizontal = 9.dp, vertical = 4.dp),
                        ) { Text(lbl, style = WcType.label.copy(fontSize = 10.5.sp), color = t.accent, maxLines = 1, softWrap = false) }
                    }
                    FilterPill("On only") {
                        selectedIds = sortedCandidates.filter { it.on || (it.domain == "cover" && (it.int("current_position") ?: 0) > 0) }.map { it.id }.toSet()
                    }
                    FilterPill("Lights") {
                        selectedIds = sortedCandidates.filter { it.domain == "light" }.map { it.id }.toSet()
                    }
                    FilterPill("All") {
                        selectedIds = sortedCandidates.map { it.id }.toSet()
                    }
                }

                Spacer(Modifier.height(8.dp))
                if (sortedCandidates.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(t.sunken)
                            .padding(horizontal = 14.dp, vertical = 18.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No compatible lights, blinds, fans, or switches available in this scope.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                    }
                } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 260.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(sortedCandidates, key = { it.id }) { e ->
                        val checked = e.id in selectedIds
                        val snap = remember(e) { SceneSnapshotter.capture(e) }
                        val stateDesc = snap?.let { SceneSnapshotter.describeState(it) } ?: e.state
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (checked) t.accent.copy(alpha = 0.10f) else t.sunken)
                                .border(1.dp, if (checked) t.accent.copy(alpha = 0.35f) else Color.Transparent, RoundedCornerShape(13.dp))
                                .clickable {
                                    selectedIds = if (checked) selectedIds - e.id else selectedIds + e.id
                                }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(20.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (checked) t.accent else t.surface)
                                    .border(1.dp, if (checked) t.accent else t.border, RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (checked) Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(13.dp))
                            }
                            Spacer(Modifier.width(10.dp))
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
                                stateDesc,
                                style = WcType.label.copy(fontSize = 11.sp),
                                color = if (e.on) WcTokens.Amber else t.inkDim,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 110.dp),
                            )
                        }
                    }
                }
                }

                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (existingScene != null && onDelete != null) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.alert.copy(alpha = 0.14f))
                                .clickable {
                                    onDelete(existingScene.id)
                                    onClose()
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.DeleteOutline, "Delete", tint = t.alert, modifier = Modifier.size(20.dp)) }
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (canSave) t.accent else t.sunken)
                            .clickable(enabled = canSave) {
                                val cleanName = name.trim()
                                val now = System.currentTimeMillis()
                                onSave(
                                    SavedScene(
                                        id = existingScene?.id ?: SceneSnapshotter.makeSceneId(cleanName, now),
                                        name = cleanName,
                                        areaId = existingScene?.areaId ?: areaId,
                                        areaName = existingScene?.areaName ?: scopeLabel.takeIf { areaId != null },
                                        icon = iconKey,
                                        createdAt = now,
                                        states = capturedList,
                                    ),
                                )
                                onClose()
                            }
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (existingScene != null) "Update Mood (${capturedList.size})" else "Save Mood (${capturedList.size})",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = if (canSave) Color.White else t.inkMuted,
                        )
                    }
                }
            }
        }
    }
}

/** Quick action dialog when long-pressing an existing Saved Mood (Update in place / Edit / Delete). */
@Composable
fun ManageMoodDialog(
    mood: SavedScene,
    onOverwriteNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(onClick = onClose).padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(moodIconVector(mood.icon), null, tint = t.accent, modifier = Modifier.size(19.dp)) }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(mood.name, style = WcType.headlineSm, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(mood.areaName?.takeIf { it.isNotBlank() } ?: "Whole Home", "${mood.states.size} devices").joinToString(" · "),
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(16.dp)) }
                }

                @Composable
                fun ActionRow(icon: ImageVector, label: String, sub: String, tint: Color, onClick: () -> Unit) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .clickable { onClick(); onClose() }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (tint == t.alert) t.alert else t.ink)
                            Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                    }
                }

                ActionRow(Icons.Filled.Refresh, "Re-capture current state", "Overwrite with live brightness, color & blinds", t.accent, onOverwriteNow)
                ActionRow(Icons.Filled.Edit, "Edit name, icon & devices", "Choose which devices belong in this mood", t.ink, onEdit)
                ActionRow(Icons.Filled.DeleteOutline, "Delete mood", "Remove from all synced household devices", t.alert, onDelete)
            }
        }
    }
}

package com.houseconsole.app.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.core.content.edit

/** Ensures every [Tab] appears exactly once, preserving [order] and appending any new/missing tabs. */
fun normalizeTabOrder(order: List<Tab>): List<Tab> {
    val seen = LinkedHashSet<Tab>(Tab.entries.size)
    order.forEach { seen += it }
    Tab.entries.forEach { seen += it }
    return seen.toList()
}

/** Parses a persisted comma-separated list of legacy or canonical tab names into a complete normalized 8-Space order. */
fun parseTabOrder(raw: String?): List<Tab> {
    if (raw.isNullOrBlank()) return Tab.entries.toList()
    val byName = Tab.entries.associateBy { it.name }
    val tokens = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val migrated = com.houseconsole.core.ha.SpaceMigration.migrateOrder(tokens)
    val parsed = migrated.mapNotNull { byName[it] }
    return normalizeTabOrder(parsed)
}

/** Serializes a normalized tab order for per-device SharedPreferences storage. */
fun serializeTabOrder(order: List<Tab>): String =
    normalizeTabOrder(order).joinToString(",") { it.name }

/** Parses a persisted comma-separated list of hidden [Tab.name] values ([Tab.Overview] can never be hidden). */
fun parseHiddenTabs(raw: String?): Set<Tab> {
    if (raw.isNullOrBlank()) return emptySet()
    val byName = Tab.entries.associateBy { it.name }
    val tokens = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    return com.houseconsole.core.ha.SpaceMigration.migrateHidden(tokens)
        .mapNotNull { byName[it] }
        .filter { it != Tab.Overview }
        .toSet()
}

/** Serializes hidden tabs for per-device SharedPreferences storage ([Tab.Overview] is always excluded). */
fun serializeHiddenTabs(hidden: Set<Tab>): String =
    hidden.filter { it != Tab.Overview }.sortedBy { it.ordinal }.joinToString(",") { it.name }

/** Returns the visible navigation tabs in customized order, always keeping [Tab.Overview] visible. */
fun visibleTabsFor(order: List<Tab>, hidden: Set<Tab>, allowHideOverview: Boolean = false): List<Tab> {
    val filtered = normalizeTabOrder(order).filter { (if (allowHideOverview) false else it == Tab.Overview) || it !in hidden }
    return filtered.ifEmpty { listOf(Tab.Overview) }
}

/** Default 4-slot phone dock prioritizes family essentials: Home · Rooms · Family · Security. */
val DEFAULT_FAMILY_DOCK_ORDER: List<Tab> = normalizeTabOrder(
    listOf(Tab.Overview, Tab.Areas, Tab.Family, Tab.Security, Tab.Weather, Tab.Energy, Tab.Cars, Tab.Devices),
)

/** Per-device local storage for the left navigation rail / drawer tab order and visibility. */
class NavMenuOrderStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun load(): List<Tab> = prefs.getString(KEY_ORDER, null)?.let { parseTabOrder(it) } ?: DEFAULT_FAMILY_DOCK_ORDER

    fun loadHidden(): Set<Tab> = parseHiddenTabs(prefs.getString(KEY_HIDDEN, null))

    fun hasCustomMenu(): Boolean = prefs.contains(KEY_ORDER) || prefs.contains(KEY_HIDDEN)

    fun save(order: List<Tab>) {
        prefs.edit { putString(KEY_ORDER, serializeTabOrder(order)) }
    }

    fun saveHidden(hidden: Set<Tab>) {
        prefs.edit { putString(KEY_HIDDEN, serializeHiddenTabs(hidden)) }
    }

    companion object {
        private const val KEY_ORDER = "nav_tab_order"
        private const val KEY_HIDDEN = "nav_hidden_tabs"
    }
}

/** Dialog allowing the user to show, hide, and reorder menu items on this device. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MenuOrderDialog(
    initial: List<Tab>,
    initialHidden: Set<Tab> = emptySet(),
    onSave: (List<Tab>, Set<Tab>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val haptic = LocalHapticFeedback.current
    val rowStepPx = with(LocalDensity.current) { 58.dp.toPx() }
    val listState = rememberLazyListState()
    var order by remember(initial) { mutableStateOf(normalizeTabOrder(initial)) }
    var hidden by remember(initialHidden) { mutableStateOf(initialHidden - Tab.Overview) }
    var draggingTab by remember { mutableStateOf<Tab?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f))
                .clickable(onClick = onClose)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Customize Menu", style = WcType.headlineSm, color = t.ink)
                        val shownCount = order.count { it == Tab.Overview || it !in hidden }
                        Text(
                            "Show, hide, or reorder navigation items on this device ($shownCount/${order.size} visible)",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = t.inkMuted,
                        )
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(t.sunken)
                            .clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("QUICK DOCK PRESETS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Home + Weather" to listOf(Tab.Overview, Tab.Areas, Tab.Weather, Tab.Security, Tab.Family, Tab.Energy, Tab.Cars, Tab.Devices),
                        "Family First" to DEFAULT_FAMILY_DOCK_ORDER,
                        "Energy & Solar" to listOf(Tab.Overview, Tab.Energy, Tab.Areas, Tab.Weather, Tab.Security, Tab.Family, Tab.Cars, Tab.Devices),
                    ).forEach { (presetName, presetOrder) ->
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable { order = normalizeTabOrder(presetOrder) }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text(presetName, style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val visibleDockSet = visibleTabsFor(order, hidden).take(4).toSet()
                    val firstOverflowIdx = order.indices.firstOrNull { i ->
                        val tabItem = order[i]
                        (tabItem == Tab.Overview || tabItem !in hidden) && tabItem !in visibleDockSet
                    }
                    itemsIndexed(order, key = { _, tb -> tb.name }) { idx, tb ->
                        val isOverview = tb == Tab.Overview
                        val isVisible = isOverview || tb !in hidden
                        val isDocked = isVisible && tb in visibleDockSet
                        val isDragging = draggingTab == tb
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (idx == 0) {
                            Text("PHONE DOCK (TOP 4 PINNED)", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.accent, modifier = Modifier.padding(top = 2.dp))
                        } else if (firstOverflowIdx != null && idx == firstOverflowIdx) {
                            Text("MORE MENU", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted, modifier = Modifier.padding(top = 6.dp))
                        }
                        Row(
                            Modifier
                                .zIndex(if (isDragging) 2f else 0f)
                                .graphicsLayer {
                                    translationY = if (isDragging) dragOffsetY else 0f
                                    scaleX = if (isDragging) 1.02f else 1f
                                    scaleY = if (isDragging) 1.02f else 1f
                                }
                                .fillMaxWidth()
                                .then(if (isDragging) Modifier.shadow(10.dp, RoundedCornerShape(14.dp)) else Modifier)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isDragging) t.surface else t.sunken)
                                .border(
                                    if (isDragging) 1.5.dp else 1.dp,
                                    if (isDragging) t.accent else Color.Transparent,
                                    RoundedCornerShape(14.dp),
                                )
                                .alpha(if (isVisible || isDragging) 1f else 0.55f)
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .pointerInput(tb) {
                                        detectVerticalDragGestures(
                                            onDragStart = {
                                                draggingTab = tb
                                                dragOffsetY = 0f
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            },
                                            onDragEnd = { draggingTab = null; dragOffsetY = 0f },
                                            onDragCancel = { draggingTab = null; dragOffsetY = 0f },
                                            onVerticalDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount
                                                val curIdx = order.indexOf(tb)
                                                if (curIdx >= 0) {
                                                    if (dragOffsetY > rowStepPx * 0.6f && curIdx < order.lastIndex) {
                                                        val m = order.toMutableList()
                                                        val moved = m.removeAt(curIdx)
                                                        m.add(curIdx + 1, moved)
                                                        order = m
                                                        dragOffsetY -= rowStepPx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    } else if (dragOffsetY < -rowStepPx * 0.6f && curIdx > 0) {
                                                        val m = order.toMutableList()
                                                        val moved = m.removeAt(curIdx)
                                                        m.add(curIdx - 1, moved)
                                                        order = m
                                                        dragOffsetY += rowStepPx
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            },
                                        )
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.DragHandle, "Drag ${tb.label}", tint = if (isDragging) t.accent else t.inkMuted, modifier = Modifier.size(19.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(t.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(tb.icon, null, tint = if (isVisible) t.ink else t.inkMuted, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        tb.label,
                                        style = WcType.bodySm.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                                        color = if (isVisible) t.ink else t.inkMuted,
                                    )
                                    if (isDocked) {
                                        Text(
                                            "DOCK",
                                            style = WcType.label.copy(fontSize = 8.5.sp, fontWeight = FontWeight.Bold),
                                            color = t.accent,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(t.accent.copy(alpha = 0.14f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                if (isOverview) {
                                    Text(
                                        "Always shown",
                                        style = WcType.label.copy(fontSize = 9.5.sp),
                                        color = t.inkDim,
                                    )
                                } else if (!isVisible) {
                                    Text(
                                        "Hidden on this device",
                                        style = WcType.label.copy(fontSize = 9.5.sp),
                                        color = t.inkDim,
                                    )
                                }
                            }
                            Switch(
                                checked = isVisible,
                                enabled = !isOverview,
                                onCheckedChange = { show ->
                                    hidden = if (show) hidden - tb else hidden + tb
                                },
                                modifier = Modifier.scale(0.82f),
                            )
                            Spacer(Modifier.width(4.dp))
                            val canUp = idx > 0
                            val canDown = idx < order.lastIndex
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (canUp) t.surface else Color.Transparent)
                                    .border(1.dp, if (canUp) t.border else Color.Transparent, RoundedCornerShape(10.dp))
                                    .clickable(enabled = canUp) {
                                        val m = order.toMutableList()
                                        val item = m.removeAt(idx)
                                        m.add(idx - 1, item)
                                        order = m
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.ArrowUpward,
                                    "Move ${tb.label} up",
                                    tint = if (canUp) t.ink else t.inkDim.copy(alpha = 0.35f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (canDown) t.surface else Color.Transparent)
                                    .border(1.dp, if (canDown) t.border else Color.Transparent, RoundedCornerShape(10.dp))
                                    .clickable(enabled = canDown) {
                                        val m = order.toMutableList()
                                        val item = m.removeAt(idx)
                                        m.add(idx + 1, item)
                                        order = m
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Filled.ArrowDownward,
                                    "Move ${tb.label} down",
                                    tint = if (canDown) t.ink else t.inkDim.copy(alpha = 0.35f),
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = {
                        order = DEFAULT_FAMILY_DOCK_ORDER
                        hidden = emptySet()
                    }) { Text("Reset") }
                    Row {
                        TextButton(onClick = onClose) { Text("Cancel") }
                        TextButton(onClick = {
                            onSave(normalizeTabOrder(order), hidden - Tab.Overview)
                            onClose()
                        }) { Text("Save", fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

package com.houseconsole.app.ui

import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch

interface CoverActions { fun open(id: String); fun close(id: String); fun stop(id: String); fun position(id: String, pct: Int) }

fun coverStatus(e: Entity): String = when (e.state) {
    "opening" -> "Opening"; "closing" -> "Closing"; "unavailable" -> "Unavailable"
    else -> e.int("current_position")?.let { p -> when (p) { 0 -> "Closed"; 100 -> "Open"; else -> "$p% open" } } ?: if (e.state == "open") "Open" else "Closed"
}

/** The Covers tab: Tunet Bento blind & cover cards sorted by most recently used (default) or A–Z. */
@Composable
fun CoversTab(
    entities: Map<String, Entity>,
    act: CoverActions,
    onOpenAll: (() -> Unit)? = null,
    onCloseAll: (() -> Unit)? = null,
    onOpen: (String) -> Unit,
) {
    val t = LocalWc.current
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    val gridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var sortMode by rememberTabSortMode("covers")
    val localTouches by EntityRecencyStore.touches.collectAsStateWithLifecycle()
    val historyTimes by EntityRecencyStore.historyTimes.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { EntityRecencyStore.flush() }

    val covers = rememberDelayedOrder(
        items = sortByMode(
            items = entities.values.filter { it.domain == "cover" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) },
            mode = sortMode,
            nameOf = { it.name },
            lastUsedSecOf = { effectiveLastUsedSec(it, localTouches, historyTimes) },
        ),
        keyOf = { it.id },
        immediateKey = sortMode,
    )
    val summary = remember(covers) { computeCoversSummary(covers) }
    val openCount = summary.fullyOpenCount + summary.partialCount + summary.movingCount
    TabGrid(360.dp, 14.dp, state = gridState) {
        if (covers.isNotEmpty()) {
        item(key = "covers_summary", span = FullLine) {
            CoversSummaryCard(
                summary = summary,
                onOpenAll = {
                    if (onOpenAll != null) {
                        onOpenAll()
                    } else {
                        covers.filter { e ->
                            if (!e.available || e.state == "opening") return@filter false
                            val pos = e.int("current_position")
                            if (pos != null) pos < 100 else e.state != "open"
                        }.forEach { act.open(it.id) }
                    }
                },
                onCloseAll = {
                    if (onCloseAll != null) {
                        onCloseAll()
                    } else {
                        covers.filter { e ->
                            if (!e.available || e.state == "closing") return@filter false
                            val pos = e.int("current_position")
                            if (pos != null) pos > 0 else (e.state == "open" || e.state == "opening")
                        }.forEach { act.close(it.id) }
                    }
                },
                onSelectCover = onOpen,
            )
        }
        item(key = "covers_hdr_main", span = FullLine) {
            Row(Modifier.rise().fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "BLINDS & COVERS",
                    style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                    color = t.inkMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "$openCount OF ${covers.size} OPEN",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                    color = if (openCount > 0) t.accent else t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
                Spacer(Modifier.width(10.dp))
                TabSortPill(sortMode, onToggle = {
                    sortMode = sortMode.next()
                    scope.launch { gridState.animateScrollToItem(0) }
                })
            }
        }
        items(covers, key = { it.id }) { e ->
            CoverCard(
                e = e,
                act = act,
                modifier = Modifier.animateItem(
                    placementSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                    ),
                ),
            ) { onOpen(e.id) }
        }
        } else {
            item(key = "covers_empty", span = FullLine) {
                WcCard(padding = 24.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon("blinds", t.inkMuted, Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("No blinds or covers found", style = WcType.headlineSm, color = t.ink)
                            Text("Configure cover entities in Home Assistant to control shades and blinds here.", style = WcType.bodySm, color = t.inkMuted)
                        }
                    }
                }
            }
        }
    }
}

/** A cover's Tunet-style Bento card. */
@Composable
fun CoverCard(e: Entity, act: CoverActions, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val t = LocalWc.current
    val pos = e.int("current_position")
    val isOpen = e.state == "open" || e.state == "opening"
    val accent = if (isOpen) t.accent else t.inkMuted
    WcCard(modifier = modifier, padding = 18.dp, onClick = onOpen) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (isOpen) t.accent.copy(alpha = 0.15f) else t.sunken),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon("blinds", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    e.name,
                    style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(coverStatus(e), style = WcType.bodySm.copy(fontSize = 12.5.sp), color = if (isOpen) t.accent else t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (pos != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (isOpen) t.accent.copy(alpha = 0.14f) else t.sunken)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("$pos%", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = if (isOpen) t.accent else t.inkMuted, maxLines = 1, softWrap = false)
                }
            }
        }
        val enabled = e.available
        if (pos != null) {
            Spacer(Modifier.height(10.dp))
            PositionSlider(e, act, enabled, Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf(
                Triple("arrow-down", "Close") { CoverMotionTracker.estimator.start(e.id, pos ?: 100, 0); act.close(e.id) },
                Triple("stop", "Stop") { CoverMotionTracker.estimator.stop(e.id); act.stop(e.id) },
                Triple("arrow-up", "Open") { CoverMotionTracker.estimator.start(e.id, pos ?: 0, 100); act.open(e.id) },
            ).forEach { (icon, lbl, go) ->
                Row(
                    Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(12.dp))
                        .background(t.sunken.copy(alpha = if (enabled) 1f else 0.5f))
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled) { go() },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    MdiIcon(icon, if (enabled) t.ink else t.inkDim, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (enabled) t.inkMuted else t.inkDim, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun PositionSlider(e: Entity, act: CoverActions, enabled: Boolean, modifier: Modifier) {
    val t = LocalWc.current
    var drag by remember(e.id) { mutableStateOf<Float?>(null) }
    val curVal = drag ?: (e.int("current_position") ?: 0).toFloat()
    BubbleSlider(
        value = curVal,
        onValueChange = { if (enabled) drag = it },
        modifier = modifier,
        valueRange = 0f..100f,
        onValueChangeFinished = {
            if (enabled) drag?.let {
                val target = Math.round(it).coerceIn(0, 100)
                CoverMotionTracker.estimator.start(e.id, e.int("current_position") ?: target, target)
                act.position(e.id, target)
            }
            drag = null
        },
        colors = SliderDefaults.colors(thumbColor = t.accent, activeTrackColor = t.accent, inactiveTrackColor = t.sunken),
        bubbleColor = t.accent,
        active = drag != null,
        formatValue = { "${Math.round(it)}%" },
    )
}

/** A cover's sheet: its current position large, a slider with finger-tracking value bubble, and presets. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun CoverSheet(
    e: Entity,
    act: CoverActions,
    onCreatePromise: ((Entity) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = t.surface,
    ) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("blinds", t.ink, Modifier.size(28.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) { Text(e.name, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                if (onCreatePromise != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent.copy(alpha = 0.14f))
                            .clickable { onClose(); onCreatePromise(e) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text("Later…", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = t.accent, maxLines = 1, softWrap = false)
                    }
                }
            }
            Text("POSITION", style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted, modifier = Modifier.padding(top = 24.dp))
            TweenText(e.int("current_position")?.let { "$it%" } ?: "—", WcType.headlineLg.copy(fontWeight = FontWeight.SemiBold), t.ink, Modifier.padding(top = 8.dp))
            Text(coverStatus(e), style = WcType.bodySm, color = t.inkMuted)
            Spacer(Modifier.height(10.dp))
            DirectPullSlattedBlind(entity = e, onCommitPosition = { pct -> act.position(e.id, pct) })
            PositionSlider(e, act, enabled = e.available, modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 25, 50, 75, 100).forEach { p ->
                    val on = e.int("current_position") == p
                    Box(Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (on) t.accent else t.sunken).clickable(enabled = e.available) { CoverMotionTracker.estimator.start(e.id, e.int("current_position") ?: p, p); act.position(e.id, p) }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                        Text(
                            when (p) { 0 -> "Closed"; 100 -> "Open"; else -> "$p%" },
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                            color = if (on) androidx.compose.ui.graphics.Color.White else t.ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}


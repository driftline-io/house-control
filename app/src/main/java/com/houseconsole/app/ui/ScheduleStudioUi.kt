package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.LightScheduleRuntime
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreLightScheduler
import com.houseconsole.core.ha.LightScheduleLogEntry
import com.houseconsole.core.ha.LightScheduleRule
import com.houseconsole.core.ha.ScheduleTimeKind
import com.houseconsole.core.ha.ScheduleTimeSpec
import com.houseconsole.core.ha.ScheduleTransitionSpec
import java.time.Instant
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.roundToInt

private val DAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val SMOOTH_FADE_PRESETS_SEC = listOf(0, 15, 60, 300, 900, 1800, 3600)

private fun fmtMin(minOfDay: Int): String {
    val norm = ((minOfDay % 1440) + 1440) % 1440
    return "%02d:%02d".format(Locale.US, norm / 60, norm % 60)
}

private fun fmtFade(sec: Int): String = when {
    sec <= 0 -> "Instant"
    sec < 60 -> "${sec}s"
    else -> "${sec / 60}m"
}

/**
 * Interactive 24-Hour Lighting Schedule Timeline, Conflict Ring Inspector (#5),
 * Smart Skip Next / Move Once (#3), Sunrise/Sunset Clamps (#4), and Shadow Dry-Run Banner.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleTimelineCard(
    schedules: List<LightScheduleRule>,
    logs: List<LightScheduleLogEntry>,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    vacation: VacationConfig,
    onSaveSchedule: (LightScheduleRule) -> Unit,
    onDeleteSchedule: (String) -> Unit,
    onRunSchedule: (LightScheduleRule, Boolean) -> Unit,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val now = remember(clockMinute(), homeZone) { ZonedDateTime.now(homeZone) }
    val todayDow = (now.dayOfWeek.value - 1) % 7
    var selectedDay by remember { mutableIntStateOf(todayDow) }
    var editingRule by remember { mutableStateOf<LightScheduleRule?>(null) }
    var quickActionRule by remember { mutableStateOf<LightScheduleRule?>(null) }

    val candidates = remember(entities, areaOf) {
        entities.values.filter { it.domain == "light" }.map { e ->
            com.houseconsole.core.ha.LightCapabilityCandidate(
                entityId = e.id,
                areaId = areaOf[e.id],
                isGroupWrapper = e.attrs["entity_id"] is kotlinx.serialization.json.JsonArray,
                minColorTempKelvin = e.double("min_color_temp_kelvin")?.roundToInt(),
                maxColorTempKelvin = e.double("max_color_temp_kelvin")?.roundToInt(),
                supportedFeatures = e.double("supported_features")?.roundToInt() ?: 0,
            )
        }
    }
    val floorMap = remember(areas) { areas.mapNotNull { a -> a.floor?.takeIf { it.isNotBlank() }?.let { a.id to it } }.toMap() }
    val (sunriseMin, sunsetMin) = remember(entities, homeZone) {
        val sun = entities["sun.sun"]
        fun parseSun(attr: String, fb: Int): Int {
            val raw = sun?.str(attr) ?: return fb
            return runCatching { Instant.parse(raw).atZone(homeZone).let { it.hour * 60 + it.minute } }.getOrDefault(fb)
        }
        parseSun("next_rising", 390) to parseSun("next_setting", 1140)
    }

    val conflicts = remember(schedules, candidates, floorMap, sunriseMin, sunsetMin) {
        CoreLightScheduler.detectConflicts(schedules, candidates, floorMap, sunriseMin, sunsetMin)
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WbTwilight, null, tint = t.lights, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("24-hour Lighting Timeline", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(
                    "Sunrise ${fmtMin(sunriseMin)} · Sunset ${fmtMin(sunsetMin)} · Gamma fades & rescue",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable {
                        editingRule = LightScheduleRule(
                            id = "sched_${System.currentTimeMillis()}",
                            name = "Evening Glow",
                            start = ScheduleTimeSpec(ScheduleTimeKind.SUNSET, sunOffsetMin = -15, notAfterMinutes = 21 * 60),
                            autoOff = ScheduleTimeSpec(ScheduleTimeKind.FIXED, hour = 23, minute = 0),
                            transition = ScheduleTransitionSpec(smooth = true, durationSec = 300),
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Add, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Schedule", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        val crossConflicts = remember(schedules, conflicts) { if (conflicts.isNotEmpty()) emptyList() else com.houseconsole.core.ha.CoreReliabilityAndRules.detectRuleConflicts(schedules.map { s -> com.houseconsole.core.ha.CoreReliabilityAndRules.AutomationRuleSpec(s.id, s.name, s.enabled, listOf(com.houseconsole.core.ha.CoreReliabilityAndRules.RuleTriggerSpec(s.start.kind.name, if (s.start.kind.name == "FIXED_TIME") "${s.start.hour}:${s.start.minute}" else s.start.kind.name, s.days.toSet(), s.start.sunOffsetMin)), emptyList(), true, s.entityIds.map { com.houseconsole.core.ha.CoreReliabilityAndRules.RuleActionSpec(it, if (s.brightnessPct > 0) "turn_on" else "turn_off", s.brightnessPct.toString()) }) }) }
        RuleConflictBanner(crossConflicts)
        // Day of week selector strip
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            DAY_LABELS.forEachIndexed { idx, lbl ->
                val active = idx == selectedDay
                Box(Modifier.clip(RoundedCornerShape(50)).background(if (active) t.accent else t.sunken).border(1.dp, if (active) t.accent else t.border, RoundedCornerShape(50)).clickable { selectedDay = idx }.padding(horizontal = 11.dp, vertical = 5.dp)) {
                    Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (active) Color.White else t.inkMuted)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        // Interactive 24h visual canvas with circadian sky strip, sun markers, vacation overlay, and active rule bars
        val nowMin = now.hour * 60 + now.minute
        val daySchedules = remember(schedules, selectedDay) {
            schedules.filter { it.days.isEmpty() || selectedDay in it.days }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp)) {
            Canvas(Modifier.fillMaxWidth().height(52.dp)) {
                val w = size.width
                val h = size.height
                // Circadian sky ribbon
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        0.0f to Color(0xFF1E293B).copy(alpha = 0.25f),
                        (sunriseMin / 1440f).coerceIn(0.05f, 0.45f) to Color(0xFFF59E0B).copy(alpha = 0.28f),
                        0.5f to Color(0xFF38BDF8).copy(alpha = 0.22f),
                        (sunsetMin / 1440f).coerceIn(0.55f, 0.92f) to Color(0xFFFB7185).copy(alpha = 0.28f),
                        1.0f to Color(0xFF1E293B).copy(alpha = 0.25f),
                    ),
                    cornerRadius = CornerRadius(10f, 10f),
                    size = Size(w, h * 0.24f),
                )
                // Vacation evening window overlay
                if (vacation.enabled) {
                    val vx0 = (vacation.activeFromHour * 60f / 1440f) * w
                    val vx1 = (vacation.activeUntilHour * 60f / 1440f) * w
                    drawRect(
                        color = t.accent.copy(alpha = 0.14f),
                        topLeft = Offset(vx0, h * 0.28f),
                        size = Size((vx1 - vx0).coerceAtLeast(8f), h * 0.72f),
                    )
                }
                // Schedule bars
                daySchedules.forEachIndexed { idx, sched ->
                    val win = CoreLightScheduler.resolveDailyWindow(sched, sunriseMin, sunsetMin)
                    val sx = (win.startMin / 1440f) * w
                    val offMin = win.offMin ?: (win.startMin + 45).coerceAtMost(1439)
                    val ex = if (win.spansOvernight) w else (offMin / 1440f) * w
                    val barY = h * (0.34f + (idx % 3) * 0.21f)
                    val barColor = when {
                        !sched.enabled -> t.inkDim.copy(alpha = 0.35f)
                        sched.shadowMode -> Color(0xFF8B5CF6).copy(alpha = 0.75f)
                        sched.skipMode != LightScheduleRule.SKIP_NONE -> t.inkMuted.copy(alpha = 0.45f)
                        else -> t.lights
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(sx, barY),
                        size = Size((ex - sx).coerceAtLeast(10f), h * 0.16f),
                        cornerRadius = CornerRadius(6f, 6f),
                    )
                }
                // Sunrise / Sunset / Now markers
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))
                listOf(sunriseMin to Color(0xFFF59E0B), sunsetMin to Color(0xFFEC4899)).forEach { (m, col) ->
                    val mx = (m / 1440f) * w
                    drawLine(col, Offset(mx, 0f), Offset(mx, h), strokeWidth = 2f, pathEffect = dash)
                }
                if (selectedDay == todayDow) {
                    val nx = (nowMin / 1440f) * w
                    drawLine(t.ink, Offset(nx, 0f), Offset(nx, h), strokeWidth = 2.5f)
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { hr ->
                    Text(hr, style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkDim)
                }
            }
        }

        // Conflict ring alerts (#5)
        if (conflicts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.alert.copy(alpha = if (t.dark) 0.18f else 0.10f))
                    .border(1.dp, t.alert.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.WarningAmber, null, tint = t.alert, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("${conflicts.size} schedule overlap${if (conflicts.size == 1) "" else "s"} detected", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert)
                }
                conflicts.take(3).forEach { c ->
                    Text("• ${c.summary}", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (schedules.isEmpty()) {
            Text(
                "Tap + Schedule to create sunrise/sunset routines with perceptual gamma fades, brightness rescue, and Skip Next.",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                schedules.forEach { sched ->
                    val win = CoreLightScheduler.resolveDailyWindow(sched, sunriseMin, sunsetMin)
                    val targetCount = CoreLightScheduler.resolveTargetEntities(sched, candidates, floorMap).size
                    val skipSuggestion = CoreLightScheduler.recommendedSkipMode(nowMin, win, selectedDay in sched.days || sched.days.isEmpty())
                    val hasConflict = conflicts.any { it.ruleAId == sched.id || it.ruleBId == sched.id }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, if (hasConflict) t.alert.copy(alpha = 0.5f) else t.border, RoundedCornerShape(14.dp))
                            .clickable { quickActionRule = sched }
                            .padding(12.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(sched.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (sched.shadowMode) {
                                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF8B5CF6).copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                            Text("DRY-RUN", style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = Color(0xFF8B5CF6))
                                        }
                                    }
                                    if (sched.skipMode != LightScheduleRule.SKIP_NONE) {
                                        Box(Modifier.clip(RoundedCornerShape(50)).background(t.solar.copy(alpha = 0.16f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                            Text(if (sched.skipMode == LightScheduleRule.SKIP_OFF_ONLY) "SKIP OFF" else "SKIP NEXT", style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold), color = t.solar)
                                        }
                                    }
                                }
                                val spanTxt = buildString {
                                    append("${fmtMin(win.startMin)}")
                                    win.offMin?.let { append(" → ${fmtMin(it)}${if (win.spansOvernight) " (+1d)" else ""}") }
                                    append(" · $targetCount light${if (targetCount == 1) "" else "s"}")
                                    append(" · ${if (sched.transition.smooth) "Fade ${fmtFade(sched.transition.durationSec)}" else "Instant"}")
                                    if (sched.rescueEnabled) append(" · Rescue")
                                }
                                Text(spanTxt, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(checked = sched.enabled, onCheckedChange = { onSaveSchedule(sched.copy(enabled = it)) })
                        }
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SchedChip(if (sched.skipMode == LightScheduleRule.SKIP_NONE) (if (skipSuggestion == LightScheduleRule.SKIP_OFF_ONLY) "Skip Off" else "Skip Next") else "Clear Skip", t.surface, t.ink, t.border) {
                                val nextSkip = if (sched.skipMode == LightScheduleRule.SKIP_NONE) skipSuggestion else LightScheduleRule.SKIP_NONE
                                onSaveSchedule(sched.copy(skipMode = nextSkip))
                            }
                            SchedChip(if (sched.overrideNextEpochMin != null) "Moved ✓" else "Move +30m", t.surface, t.accent, t.border) {
                                val nextOvr = if (sched.overrideNextEpochMin != null) null else (now.toEpochSecond() / 60L) + 30L
                                onSaveSchedule(sched.copy(overrideNextEpochMin = nextOvr))
                            }
                            SchedChip(if (sched.shadowMode) "Dry Test" else "Test Now", t.surface, t.ink, t.border) {
                                onRunSchedule(sched, sched.shadowMode)
                            }
                            SchedChip("Edit", t.surface, t.inkMuted, t.border) { editingRule = sched }
                        }
                    }
                }
            }
        }

        if (logs.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Text("RECENT SCHEDULE ACTIVITY", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
            Spacer(Modifier.height(4.dp))
            logs.take(3).forEach { entry ->
                Text("• ${entry.ruleName}: ${entry.detail}", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    quickActionRule?.let { qr ->
        AlertDialog(
            onDismissRequest = { quickActionRule = null },
            title = { Text(qr.name, style = WcType.headlineSm) },
            text = { Text("Quick schedule actions, shadow test, or remove rule.", style = WcType.bodySm, color = t.inkMuted) },
            confirmButton = {
                TextButton(onClick = { quickActionRule = null; editingRule = qr }) { Text("Edit") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { onRunSchedule(qr, true); quickActionRule = null }) { Text("Dry-Run") }
                    TextButton(onClick = { onDeleteSchedule(qr.id); quickActionRule = null }) { Text("Delete", color = t.alert) }
                }
            },
        )
    }

    editingRule?.let { draft ->
        LightScheduleEditorDialog(
            initial = draft,
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            sunriseMin = sunriseMin,
            sunsetMin = sunsetMin,
            onDismiss = { editingRule = null },
            onSave = { saved -> onSaveSchedule(saved); editingRule = null },
        )
    }
}

@Composable
private fun SchedChip(label: String, bg: Color, fg: Color, border: Color, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(bg).border(1.dp, border, RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(label, style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = fg, maxLines = 1, softWrap = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LightScheduleEditorDialog(
    initial: LightScheduleRule,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    sunriseMin: Int,
    sunsetMin: Int,
    onDismiss: () -> Unit,
    onSave: (LightScheduleRule) -> Unit,
) {
    val t = LocalWc.current
    var name by remember(initial) { mutableStateOf(initial.name) }
    var days by remember(initial) { mutableStateOf(initial.days.toSet()) }
    var startKind by remember(initial) { mutableStateOf(initial.start.kind) }
    var startHour by remember(initial) { mutableIntStateOf(initial.start.hour) }
    var startOffset by remember(initial) { mutableIntStateOf(initial.start.sunOffsetMin) }
    var notBeforeHr by remember(initial) { mutableStateOf(initial.start.notBeforeMinutes?.let { it / 60 }) }
    var notAfterHr by remember(initial) { mutableStateOf(initial.start.notAfterMinutes?.let { it / 60 }) }
    var hasAutoOff by remember(initial) { mutableStateOf(initial.autoOff != null) }
    var offHour by remember(initial) { mutableIntStateOf(initial.autoOff?.hour ?: 23) }
    var selFloors by remember(initial) { mutableStateOf(initial.floorIds.toSet()) }
    var selAreas by remember(initial) { mutableStateOf(initial.areaIds.toSet()) }
    var selEntities by remember(initial) { mutableStateOf(initial.entityIds.toSet()) }
    var excluded by remember(initial) { mutableStateOf(initial.excludeEntityIds.toSet()) }
    var briPct by remember(initial) { mutableIntStateOf(initial.brightnessPct) }
    var fadeSec by remember(initial) { mutableIntStateOf(if (initial.transition.smooth) initial.transition.durationSec else 0) }
    var rescueOn by remember(initial) { mutableStateOf(initial.rescueEnabled) }
    var shadowOn by remember(initial) { mutableStateOf(initial.shadowMode) }

    val availableLights = remember(entities) {
        entities.values.filter { it.domain == "light" && it.attrs["entity_id"] !is kotlinx.serialization.json.JsonArray }.sortedBy { it.name.lowercase() }
    }
    val floorList = remember(areas) { areas.mapNotNull { it.floor?.takeIf { f -> f.isNotBlank() } }.distinct().sorted() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(t.surface).padding(18.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Edit Light Schedule", style = WcType.headlineSm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.inkMuted, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Rule name") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                    Text("1. WHEN", style = WcType.label, color = t.accent)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DAY_LABELS.forEachIndexed { idx, lbl ->
                            val on = idx in days
                            SchedChip(lbl, if (on) t.accent else t.sunken, if (on) Color.White else t.inkMuted, t.border) {
                                days = if (on) days - idx else days + idx
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ScheduleTimeKind.entries.forEach { k ->
                            val sel = k == startKind
                            SchedChip(k.name.lowercase().replaceFirstChar { it.uppercase() }, if (sel) t.lights else t.sunken, if (sel) Color.White else t.inkMuted, t.border) {
                                startKind = k
                            }
                        }
                    }
                    if (startKind == ScheduleTimeKind.FIXED) {
                        Text("Start time: ${"%02d:00".format(Locale.US, startHour)}", style = WcType.bodySm, color = t.ink)
                        Slider(value = startHour.toFloat(), onValueChange = { startHour = it.roundToInt().coerceIn(0, 23) }, valueRange = 0f..23f)
                    } else {
                        val resolved = CoreLightScheduler.resolveMinuteOfDay(
                            ScheduleTimeSpec(startKind, sunOffsetMin = startOffset, notBeforeMinutes = notBeforeHr?.times(60), notAfterMinutes = notAfterHr?.times(60)),
                            sunriseMin,
                            sunsetMin,
                        )
                        Text("Sun offset: ${if (startOffset >= 0) "+${startOffset}m" else "${startOffset}m"} (resolves ${fmtMin(resolved)})", style = WcType.bodySm, color = t.ink)
                        Slider(value = startOffset.toFloat(), onValueChange = { startOffset = ((it.roundToInt() + 5) / 10 * 10).coerceIn(-180, 180) }, valueRange = -180f..180f)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SchedChip(if (notBeforeHr == null) "+ Not Before" else "Min ${notBeforeHr}:00", t.sunken, t.ink, t.border) {
                                notBeforeHr = if (notBeforeHr == null) 16 else if (notBeforeHr!! >= 20) null else notBeforeHr!! + 1
                            }
                            SchedChip(if (notAfterHr == null) "+ Not After" else "Max ${notAfterHr}:00", t.sunken, t.ink, t.border) {
                                notAfterHr = if (notAfterHr == null) 21 else if (notAfterHr!! >= 23) null else notAfterHr!! + 1
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Paired Auto-Off", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                        Switch(checked = hasAutoOff, onCheckedChange = { hasAutoOff = it })
                    }
                    if (hasAutoOff) {
                        Text("Auto-Off: ${"%02d:00".format(Locale.US, offHour)}", style = WcType.bodySm, color = t.inkMuted)
                        Slider(value = offHour.toFloat(), onValueChange = { offHour = it.roundToInt().coerceIn(0, 23) }, valueRange = 0f..23f)
                    }

                    Text("2. TARGETS (DYNAMIC FLOORS / ROOMS MINUS EXCLUSIONS)", style = WcType.label, color = t.accent)
                    if (floorList.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            floorList.forEach { fl ->
                                val on = fl in selFloors
                                SchedChip("Floor: $fl", if (on) t.accent else t.sunken, if (on) Color.White else t.inkMuted, t.border) {
                                    selFloors = if (on) selFloors - fl else selFloors + fl
                                }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        areas.forEach { area ->
                            val on = area.id in selAreas
                            SchedChip(area.name, if (on) t.lights else t.sunken, if (on) Color.White else t.inkMuted, t.border) {
                                selAreas = if (on) selAreas - area.id else selAreas + area.id
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableLights.take(18).forEach { l ->
                            val inc = l.id in selEntities
                            val exc = l.id in excluded
                            val lbl = if (exc) "✕ ${l.name}" else l.name
                            SchedChip(
                                lbl,
                                when { exc -> t.alert.copy(alpha = 0.16f); inc -> t.accent; else -> t.sunken },
                                when { exc -> t.alert; inc -> Color.White; else -> t.inkMuted },
                                t.border,
                            ) {
                                when {
                                    !inc && !exc -> selEntities = selEntities + l.id
                                    inc -> { selEntities = selEntities - l.id; excluded = excluded + l.id }
                                    else -> excluded = excluded - l.id
                                }
                            }
                        }
                    }

                    Text("3. FADE, RESCUE & DRY-RUN", style = WcType.label, color = t.accent)
                    Text("Brightness target: $briPct%", style = WcType.bodySm, color = t.ink)
                    Slider(value = briPct.toFloat(), onValueChange = { briPct = it.roundToInt().coerceIn(5, 100) }, valueRange = 5f..100f)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SMOOTH_FADE_PRESETS_SEC.forEach { sec ->
                            val sel = sec == fadeSec
                            SchedChip(fmtFade(sec), if (sel) t.lights else t.sunken, if (sel) Color.White else t.inkMuted, t.border) { fadeSec = sec }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Brightness & Colour Rescue", style = WcType.bodySm, color = t.ink)
                            Text("Restores prior brightness/colour on manual turn-on", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                        }
                        Switch(checked = rescueOn, onCheckedChange = { rescueOn = it })
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Shadow (Dry-Run) Mode", style = WcType.bodySm, color = t.ink)
                            Text("Logs triggers without changing real lights", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                        }
                        Switch(checked = shadowOn, onCheckedChange = { shadowOn = it })
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    TextButton(
                        onClick = {
                            onSave(
                                initial.copy(
                                    name = name.ifBlank { "Light Schedule" },
                                    days = days.sorted(),
                                    start = ScheduleTimeSpec(startKind, hour = startHour, sunOffsetMin = startOffset, notBeforeMinutes = notBeforeHr?.times(60), notAfterMinutes = notAfterHr?.times(60)),
                                    autoOff = if (hasAutoOff) ScheduleTimeSpec(ScheduleTimeKind.FIXED, hour = offHour) else null,
                                    floorIds = selFloors.sorted(),
                                    areaIds = selAreas.sorted(),
                                    entityIds = selEntities.sorted(),
                                    excludeEntityIds = excluded.sorted(),
                                    brightnessPct = briPct,
                                    transition = ScheduleTransitionSpec(smooth = fadeSec >= 15, durationSec = fadeSec),
                                    rescueEnabled = rescueOn,
                                    shadowMode = shadowOn,
                                ),
                            )
                        },
                    ) { Text("Save") }
                }
            }
        }
    }
}

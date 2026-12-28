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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BeachAccess
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.houseconsole.app.assistant.VacationLightHistoryState
import com.houseconsole.app.assistant.VacationSimulator
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val VAC_DAY_FMT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

private fun formatVacTime(minuteOfDay: Int): String {
    val norm = ((minuteOfDay % 1440) + 1440) % 1440
    val h24 = norm / 60
    val m = norm % 60
    val suffix = if (h24 < 12) "am" else "pm"
    val h12 = when {
        h24 == 0 -> 12
        h24 > 12 -> h24 - 12
        else -> h24
    }
    return if (m == 0) "$h12:00 $suffix" else "$h12:${"%02d".format(Locale.US, m)} $suffix"
}

private fun formatVacDuration(minutes: Int): String {
    val safe = minutes.coerceAtLeast(1)
    val h = safe / 60
    val m = safe % 60
    return when {
        h == 0 -> "${m}m"
        m == 0 -> "${h}h"
        else -> "${h}h ${m}m"
    }
}

private fun formatVacHourShort(hour24: Int): String {
    val h = ((hour24 % 24) + 24) % 24
    return when {
        h == 0 -> "12am"
        h < 12 -> "${h}am"
        h == 12 -> "12pm"
        else -> "${h - 12}pm"
    }
}

/**
 * Full transparent breakdown of what Vacation / Holiday mode will run and when:
 *  - Home Assistant vacation/holiday helper toggle & active HA automations (e.g. hot-day AC Dry)
 *  - Room-by-room evening lighting ON/OFF timeline learned from past day-of-week & time-of-day usage
 *  - Interactive 7-day selector, room filter chips, and active-hour controls with live updates
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VacationScheduleDialog(
    config: AppConfig,
    vacationConfig: VacationConfig,
    vacationSimulating: Boolean,
    history: VacationLightHistoryState = VacationLightHistoryState(),
    historyRefreshing: Boolean = false,
    entities: Map<String, Entity>,
    areas: List<Area>,
    areaOf: Map<String, String>,
    homeZone: ZoneId = ZoneId.systemDefault(),
    onUpdateVacation: (VacationConfig) -> Unit,
    onRefreshHistory: () -> Unit = {},
    onToggleHaEntity: (entityId: String, turnOn: Boolean) -> Unit,
    onOpenSecurity: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val accent = if (t.dark) Color(0xFF1C9E90) else Color(0xFF0D9488)
    val amber = if (t.dark) Color(0xFFF2AE30) else Color(0xFFC8740A)
    var dayOffset by remember { mutableIntStateOf(0) } // 0 = today .. 6 = +6 days

    LaunchedEffect(Unit) {
        if (history.days.isEmpty() && !historyRefreshing) onRefreshHistory()
    }

    val now = remember(entities.size, dayOffset, homeZone) { ZonedDateTime.now(homeZone) }
    val today = remember(now) { now.toLocalDate() }
    val targetDate = remember(today, dayOffset) { today.plusDays(dayOffset.toLong()) }
    val travellingTimezone = remember(homeZone) { homeZone != ZoneId.systemDefault() }
    val preview = remember(vacationConfig, entities, areaOf, areas, targetDate, vacationSimulating, history) {
        VacationSimulator.previewSchedule(
            cfg = vacationConfig,
            entities = entities,
            areaOf = areaOf,
            areas = areas,
            date = targetDate,
            now = now,
            simulatingNow = vacationSimulating,
            history = history,
        )
    }
    val haModeEntity = remember(config, entities) { EntityResolver.vacationModeEntity(config, entities) }
    val haModeToggleable = haModeEntity != null && (haModeEntity.domain == "input_boolean" || haModeEntity.domain == "switch")
    val haModeOn = haModeEntity != null && EntityResolver.isVacationModeEntityActive(haModeEntity)
    val haAutomations = remember(entities) { EntityResolver.vacationAutomations(entities) }

    val people = remember(entities) { EntityResolver.people(entities) }
    val everyoneAway = people.isNotEmpty() && people.none { it.state.equals("home", ignoreCase = true) }
    val energy = remember(entities, config) { EnergyNow(entities, config) }
    val freeWindowText = remember(config.entities.tariff) {
        config.entities.tariff.importWindows
            .firstOrNull { it.ratePerKwh <= 0.001 }
            ?.let { "${formatVacHourShort(it.startHour)}–${formatVacHourShort(it.endHour)}" }
    }
    val dryAcs = remember(entities, config) {
        entities.values.filter { e ->
            e.domain == "climate" && e.available && e.state.equals("dry", ignoreCase = true) &&
                !EntityResolver.isEvEntity(config, e.id) && e.id != config.entities.poolHeater &&
                "underfloor" !in e.id.lowercase()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 760.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(26.dp)),
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = if (t.dark) 0.20f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.BeachAccess, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Vacation Mode Schedule",
                        style = WcType.headlineSm.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    Text(
                        when {
                            vacationSimulating -> "Simulating evening lights now (everyone away)"
                            haModeOn && vacationConfig.enabled -> "Holiday mode ON · evening lights armed for when away"
                            haModeOn -> "Holiday mode ON in Home Assistant"
                            vacationConfig.enabled && everyoneAway -> "Armed — waiting for ${formatVacHourShort(vacationConfig.activeFromHour)}"
                            vacationConfig.enabled -> "Armed — runs when everyone is away"
                            else -> "Off · auto-arms after ${vacationConfig.autoAfterHours}h everyone is away"
                        },
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = if (vacationSimulating || haModeOn) accent else t.inkMuted,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(t.sunken)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close", tint = t.inkMuted, modifier = Modifier.size(18.dp))
                }
            }

            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Mode toggles
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.sunken)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (haModeToggleable) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    haModeEntity.name.ifBlank { "Vacation Mode" },
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                    color = t.ink,
                                )
                                Text(
                                    "Home Assistant helper (${haModeEntity.id})",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                    color = t.inkMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = haModeOn,
                                onCheckedChange = { onToggleHaEntity(haModeEntity.id, it) },
                            )
                        }
                        Box(Modifier.fillMaxWidth().height(1.dp).background(t.border.copy(alpha = 0.6f)))
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Evening light simulator",
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                            )
                            Text(
                                "Replays lived-in lights ${formatVacHourShort(vacationConfig.activeFromHour)}–${formatVacHourShort(vacationConfig.activeUntilHour)} when everyone is away",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Switch(
                            checked = vacationConfig.enabled,
                            onCheckedChange = { onUpdateVacation(vacationConfig.copy(enabled = it)) },
                        )
                    }
                }

                // Home Assistant Vacation / Holiday Automations
                if (haAutomations.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "HOME ASSISTANT AUTOMATIONS",
                                style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                                color = t.inkMuted,
                            )
                        }
                        haAutomations.forEach { auto ->
                            val enabled = auto.on
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(t.sunken)
                                    .border(1.dp, t.border, RoundedCornerShape(14.dp))
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        auto.name,
                                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                        color = t.ink,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background((if (enabled) accent else t.inkDim).copy(alpha = 0.16f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    ) {
                                        Text(
                                            if (enabled) "ENABLED" else "PAUSED",
                                            style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 0.8.sp),
                                            color = if (enabled) accent else t.inkMuted,
                                        )
                                    }
                                }
                                val isLightsReplayAuto = auto.id == com.houseconsole.app.assistant.VacationAutomationSync.AUTOMATION_ENTITY_ID
                                val contextBits = if (isLightsReplayAuto) {
                                    buildList {
                                        add("Runs natively in Home Assistant (${homeZone.id})")
                                        add("Refreshes daily · repeats if House Brain is offline")
                                    }
                                } else {
                                    buildList {
                                        freeWindowText?.let { add("Free power $it") }
                                        energy.soc?.let { add("Battery ${Math.round(it)}%") }
                                        if (dryAcs.isNotEmpty()) add("${dryAcs.size} ${if (dryAcs.size == 1) "AC" else "ACs"} on Dry now")
                                    }
                                }
                                if (contextBits.isNotEmpty()) {
                                    Text(
                                        contextBits.joinToString(" · "),
                                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                        color = t.inkMuted,
                                    )
                                }
                            }
                        }
                    }
                }

                // Evening Lighting Timeline
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = amber, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (travellingTimezone) "EVENING LIGHTING SCHEDULE · HOME TIME" else "EVENING LIGHTING SCHEDULE",
                            style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                            color = t.inkMuted,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(50))
                                .clickable(enabled = !historyRefreshing) { onRefreshHistory() }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Refresh,
                                contentDescription = "Refresh history",
                                tint = if (historyRefreshing) accent else t.inkMuted,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (historyRefreshing) "Syncing…" else "Sync",
                                style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                                color = if (historyRefreshing) accent else t.inkMuted,
                            )
                        }
                    }

                    // 7-day strip so users can compare weekday vs weekend learned schedules
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val currentLocale = androidx.compose.ui.platform.LocalLocale.current.platformLocale
                        (0..6).forEach { off ->
                            val d = today.plusDays(off.toLong())
                            val label = when (off) {
                                0 -> "Today"
                                1 -> "Tomorrow"
                                else -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, currentLocale)
                            }
                            val sel = dayOffset == off
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) accent.copy(alpha = if (t.dark) 0.24f else 0.16f) else t.sunken)
                                    .border(1.dp, if (sel) accent.copy(alpha = 0.55f) else t.border, RoundedCornerShape(50))
                                    .clickable { dayOffset = off }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    label,
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium),
                                    color = if (sel) accent else t.inkMuted,
                                )
                            }
                        }
                    }

                    // Algorithm / history basis transparency row
                    val isHistoryBased = preview.basis != VacationSimulator.ScheduleBasis.FALLBACK_ROTATION
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background((if (isHistoryBased) accent else t.inkDim).copy(alpha = if (t.dark) 0.18f else 0.12f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.History,
                                contentDescription = null,
                                tint = if (isHistoryBased) accent else t.inkMuted,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (isHistoryBased) "HISTORY REPLAY" else "FALLBACK",
                                style = WcType.label.copy(fontSize = 9.sp, letterSpacing = 0.7.sp, fontWeight = FontWeight.Bold),
                                color = if (isHistoryBased) accent else t.inkMuted,
                            )
                        }
                        Text(
                            preview.basisSummary.ifBlank { "${VAC_DAY_FMT.format(targetDate)}" },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Text(
                        "${VAC_DAY_FMT.format(targetDate)} · ${formatVacTime(preview.fromHour * 60)} – ${formatVacTime(preview.untilHour * 60)} (${preview.entries.size} light events across ${preview.entries.map { it.areaId }.distinct().size} rooms)",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )

                    if (preview.entries.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .padding(14.dp),
                        ) {
                            Text(
                                "No eligible room lights match the selected rooms. Pick at least one room below or reset to All rooms.",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            preview.entries.forEach { entry ->
                                val dotColor = if (entry.activeNow) accent else amber
                                val durText = formatVacDuration(entry.endMinute - entry.startMinute)
                                val rightMeta = entry.confidencePct?.let { "$it% · $durText" } ?: durText
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (entry.activeNow) accent.copy(alpha = if (t.dark) 0.16f else 0.11f) else Color.Transparent)
                                        .padding(horizontal = 6.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                entry.lightName,
                                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                                color = t.ink,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            if (entry.activeNow) {
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    "NOW",
                                                    style = WcType.label.copy(fontSize = 9.sp, letterSpacing = 0.8.sp, fontWeight = FontWeight.Bold),
                                                    color = accent,
                                                )
                                            }
                                        }
                                        Text(
                                            "${entry.areaName} · ON ${formatVacTime(entry.startMinute)} → OFF ${formatVacTime(entry.endMinute)}",
                                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                            color = t.inkMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        rightMeta,
                                        style = WcType.label.copy(fontSize = 10.5.sp),
                                        color = t.inkDim,
                                    )
                                }
                            }

                            Box(Modifier.fillMaxWidth().height(1.dp).background(t.border.copy(alpha = 0.6f)))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Filled.PowerSettingsNew, contentDescription = null, tint = t.inkMuted, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${formatVacTime(preview.untilHour * 60)} · All simulated lights turn off (or immediately when anyone arrives home)",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                    color = t.inkMuted,
                                )
                            }
                        }
                    }
                }

                // Active Hours & Room Filter Controls
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Schedule, contentDescription = null, tint = t.inkMuted, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "EVENING WINDOW & INCLUDED ROOMS",
                            style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                            color = t.inkMuted,
                        )
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Start:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                        listOf(17, 18, 19, 20).forEach { h ->
                            val sel = vacationConfig.activeFromHour == h
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) accent else t.sunken)
                                    .border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50))
                                    .clickable {
                                        val nextUntil = maxOf(vacationConfig.activeUntilHour, h + 1)
                                        onUpdateVacation(vacationConfig.copy(activeFromHour = h, activeUntilHour = nextUntil))
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    formatVacHourShort(h),
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                    color = if (sel) Color.White else t.ink,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("End:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                        listOf(21, 22, 23, 24).forEach { h ->
                            val sel = vacationConfig.activeUntilHour == h
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (sel) accent else t.sunken)
                                    .border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50))
                                    .clickable { val nextFrom = minOf(vacationConfig.activeFromHour, h - 1); onUpdateVacation(vacationConfig.copy(activeFromHour = nextFrom, activeUntilHour = h)) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) { Text(formatVacHourShort(h), style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, softWrap = false) }
                        }
                    }
                    FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Jitter:", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, modifier = Modifier.align(Alignment.CenterVertically))
                        listOf(0 to "Off", 15 to "±15m", 30 to "±30m", 45 to "±45m", 60 to "±60m").forEach { (mins, lbl) ->
                            val sel = vacationConfig.jitterMinutes == mins
                            Box(
                                Modifier.clip(RoundedCornerShape(50)).background(if (sel) accent else t.sunken).border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50)).clickable { onUpdateVacation(vacationConfig.copy(jitterMinutes = mins)) }.padding(horizontal = 10.dp, vertical = 5.dp),
                            ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, softWrap = false) }
                        }
                    }

                    if (preview.eligibleAreas.isNotEmpty()) {
                        Text(
                            if (vacationConfig.areaIds.isEmpty()) "Rooms: All ${preview.eligibleAreas.size} rooms (tap rooms below to choose specific ones)"
                            else "Rooms: ${vacationConfig.areaIds.size} selected (tap to toggle)",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val allSelected = vacationConfig.areaIds.isEmpty()
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (allSelected) accent else t.sunken)
                                    .border(1.dp, if (allSelected) accent else t.border, RoundedCornerShape(50))
                                    .clickable { onUpdateVacation(vacationConfig.copy(areaIds = emptyList())) }
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    "All rooms",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                    color = if (allSelected) Color.White else t.ink,
                                )
                            }
                            preview.eligibleAreas.forEach { (areaId, areaName) ->
                                val sel = areaId in vacationConfig.areaIds
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (sel) accent else t.sunken)
                                        .border(1.dp, if (sel) accent else t.border, RoundedCornerShape(50))
                                        .clickable {
                                            val next = if (sel) vacationConfig.areaIds - areaId else vacationConfig.areaIds + areaId
                                            onUpdateVacation(vacationConfig.copy(areaIds = next))
                                        }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        areaName,
                                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                                        color = if (sel) Color.White else t.ink,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (onOpenSecurity != null) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { onDismiss(); onOpenSecurity() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Security, contentDescription = null, tint = t.inkMuted, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Open Security & Alarm",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                    ) {
                        Text("Done", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

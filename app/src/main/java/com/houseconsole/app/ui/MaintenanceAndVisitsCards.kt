package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.houseconsole.app.core.FrontDoorVisit
import com.houseconsole.app.core.FrontDoorVisitsPolicy
import com.houseconsole.app.core.MaintenanceLogPolicy
import com.houseconsole.app.core.MaintenanceStatus
import com.houseconsole.app.core.UpkeepTask

/**
 * #1 Home Maintenance Log & Recurring Chores card.
 */
@Composable
fun MaintenanceLogCard(
    tasks: List<UpkeepTask>,
    onUpdateTasks: (List<UpkeepTask>) -> Unit,
    nowMs: Long = System.currentTimeMillis(),
) {
    val t = LocalWc.current
    var adding by remember { mutableStateOf(false) }
    var newTitle by remember { mutableStateOf("") }
    var newDays by remember { mutableStateOf("90") }

    val sorted = remember(tasks, nowMs) { MaintenanceLogPolicy.sortedByUrgency(tasks, nowMs) }
    val urgentCount = sorted.count {
        val st = MaintenanceLogPolicy.statusAt(it, nowMs)
        st == MaintenanceStatus.OVERDUE || st == MaintenanceStatus.DUE_SOON
    }

    WcCard(padding = 18.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("MAINTENANCE LOG", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
                Text(
                    when {
                        tasks.isEmpty() -> "Track recurring home upkeep"
                        urgentCount > 0 -> "$urgentCount task${if (urgentCount == 1) "" else "s"} due or overdue"
                        else -> "All ${tasks.size} tasks on track"
                    },
                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                    color = t.ink,
                )
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(50))
                    .clickable { adding = !adding }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (adding) "close" else "plus", t.accent, Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (adding) "Cancel" else "Add", style = WcType.label.copy(fontSize = 11.5.sp), color = t.accent)
            }
        }

        if (adding) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    placeholder = { Text("Task (e.g. Range hood filter)", style = WcType.bodySm) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = newDays,
                    onValueChange = { newDays = it.filter(Char::isDigit).take(4) },
                    placeholder = { Text("Days", style = WcType.bodySm) },
                    singleLine = true,
                    modifier = Modifier.width(74.dp),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.accent)
                        .clickable {
                            val title = newTitle.trim()
                            if (title.isNotEmpty()) {
                                val days = newDays.toIntOrNull()?.coerceIn(1, 3650) ?: 90
                                val item = UpkeepTask(
                                    id = "maint_${System.currentTimeMillis()}",
                                    title = title,
                                    intervalDays = days,
                                )
                                onUpdateTasks(tasks + item)
                                newTitle = ""
                                adding = false
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 14.dp),
                ) {
                    Text("Save", style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = t.onAccent)
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (sorted.isEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.sunken)
                    .clickable { onUpdateTasks(MaintenanceLogPolicy.defaultStarterTasks()) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon("playlist-plus", t.accent, Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    "Load starter checklist (HVAC, smoke alarms, water filter, gutters, washer)",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.ink,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sorted.forEach { task ->
                    val status = MaintenanceLogPolicy.statusAt(task, nowMs)
                    val tone = when (status) {
                        MaintenanceStatus.OVERDUE -> Color(0xFFEF4444)
                        MaintenanceStatus.DUE_SOON -> Color(0xFFF59E0B)
                        MaintenanceStatus.NEVER_DONE -> t.inkMuted
                        MaintenanceStatus.OK -> Color(0xFF22C55E)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(tone.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon(task.resolvedIcon, tone, Modifier.size(17.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                task.title,
                                style = WcType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                MaintenanceLogPolicy.dueSummary(task, nowMs),
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = tone,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .border(1.dp, t.accent.copy(alpha = 0.4f), RoundedCornerShape(50))
                                .clickable {
                                    onUpdateTasks(tasks.map { if (it.id == task.id) MaintenanceLogPolicy.markDone(it, nowMs) else it })
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp),
                        ) {
                            Text("Done", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = t.accent)
                        }
                    }
                }
            }
        }
    }
}

/**
 * #2 Front Door Visits Timeline card.
 */
@Composable
fun FrontDoorVisitsCard(
    visits: List<FrontDoorVisit>,
    onOpenVisit: ((FrontDoorVisit) -> Unit)? = null,
    nowMs: Long = System.currentTimeMillis(),
) {
    val t = LocalWc.current
    var filterKind by remember { mutableStateOf("all") }
    val shown = remember(visits, filterKind) { FrontDoorVisitsPolicy.filterByKind(visits, filterKind) }

    WcCard(padding = 18.dp) {
        Text("FRONT DOOR VISITS", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "all" to "All",
                FrontDoorVisit.KIND_DELIVERY to "Delivery",
                FrontDoorVisit.KIND_VISITOR to "Visitor",
                FrontDoorVisit.KIND_VEHICLE to "Vehicle",
            ).forEach { (id, lbl) ->
                val sel = filterKind == id
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.sunken)
                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable { filterKind = id }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(lbl, style = WcType.label.copy(fontSize = 11.5.sp), color = if (sel) t.onAccent else t.ink)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (shown.isEmpty()) {
            Text(
                "No front door visits logged yet.",
                style = WcType.bodySm.copy(fontSize = 12.sp),
                color = t.inkMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.take(12).forEach { v ->
                    val tone = when (v.classification) {
                        FrontDoorVisit.KIND_DELIVERY -> Color(0xFFF59E0B)
                        FrontDoorVisit.KIND_VEHICLE -> Color(0xFF3B82F6)
                        else -> t.accent
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(12.dp))
                            .then(if (onOpenVisit != null) Modifier.clickable { onOpenVisit(v) } else Modifier)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(tone.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            MdiIcon(v.icon, tone, Modifier.size(17.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                v.label,
                                style = WcType.body.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                buildString {
                                    append(v.classification.replaceFirstChar(Char::uppercase))
                                    if (v.answered) append(" · Answered")
                                    if (v.note.isNotBlank()) append(" · ${v.note}")
                                },
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            FrontDoorVisitsPolicy.formatRelativeAge(v.ts, nowMs),
                            style = WcType.label.copy(fontSize = 11.sp),
                            color = t.inkDim,
                        )
                    }
                }
            }
        }
    }
}

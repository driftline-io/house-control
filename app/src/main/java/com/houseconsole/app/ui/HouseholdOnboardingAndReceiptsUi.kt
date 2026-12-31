package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.FirstWeekChecklistEngine
import com.houseconsole.app.core.WasteBin
import com.houseconsole.app.core.WasteCollectionPolicy
import com.houseconsole.app.ha.CommandReceipt
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.house
import java.util.UUID

/** Bundle B (#11 + #32): Role-aware First-Week Starter Checklist shown until dismissed or completed. */
@Composable
fun FirstWeekChecklistCard(
    onGo: (Tab) -> Unit,
    hasSolar: Boolean = false,
    hasClimate: Boolean = true,
    isAdminOverride: Boolean? = null,
    onOpenCustomizeMenu: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onOpenBedtime: (() -> Unit)? = null,
    onGoSpaceKey: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val ha = remember(ctx) { (ctx.applicationContext as? com.houseconsole.app.HouseApp)?.ha }
    val isAdminFlow = remember(ha) { ha?.isAdmin ?: MutableStateFlow(false) }
    val isAdminRaw by isAdminFlow.collectAsStateWithLifecycle()
    val isAdmin = isAdminOverride ?: (isAdminRaw && ha?.isRestrictedOrChildSession() != true)
    var dismissed by remember { mutableStateOf(FirstWeekChecklistEngine.isDismissed(ctx)) }
    var doneIds by remember(isAdmin) { mutableStateOf(FirstWeekChecklistEngine.completedIds(ctx, isAdmin)) }
    if (dismissed) return

    val steps = remember(isAdmin, hasSolar, hasClimate) {
        FirstWeekChecklistEngine.stepsFor(isAdmin, hasSolar, hasClimate)
    }
    if (doneIds.containsAll(steps.map { it.id })) return
    val t = LocalWc.current

    Column {
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (isAdmin) "FIRST-WEEK CHECKLIST" else "WELCOME CHECKLIST",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.3.sp, fontWeight = FontWeight.Bold),
                    color = t.accent,
                )
                Text("${doneIds.count { id -> steps.any { it.id == id } }} of ${steps.size} done", style = WcType.bodySm, color = t.inkMuted)
            }
            Text(
                "Dismiss",
                style = WcType.label,
                color = t.inkMuted,
                modifier = Modifier.clickable {
                    FirstWeekChecklistEngine.setDismissed(ctx, true)
                    dismissed = true
                }.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            steps.forEach { step ->
                val done = step.id in doneIds
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (done) t.battery.copy(alpha = 0.10f) else t.sunken)
                        .clickable {
                            FirstWeekChecklistEngine.markCompleted(ctx, isAdmin, step.id)
                            doneIds = FirstWeekChecklistEngine.completedIds(ctx, isAdmin)
                            when (step.targetAction) {
                                "dock" -> if (onOpenCustomizeMenu != null) onOpenCustomizeMenu() else onGo(Tab.Devices)
                                "climate" -> if (onGoSpaceKey != null) onGoSpaceKey("climate") else onGo(Tab.Areas)
                                "energy" -> if (onGoSpaceKey != null) onGoSpaceKey("energy") else onGo(Tab.Energy)
                                "security" -> if (onOpenBedtime != null) onOpenBedtime() else onGo(Tab.Security)
                                "family" -> onGo(Tab.Family)
                                "settings" -> if (onOpenSettings != null) onOpenSettings() else onGo(Tab.Devices)
                                else -> onGo(Tab.Devices)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(if (done) t.battery else t.surface)
                            .border(1.dp, if (done) t.battery else t.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (done) Text("✓", style = WcType.label.copy(fontSize = 11.sp), color = Color.White)
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(step.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(step.subtitle, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    }
}

/** Dialog allowing admins to add/remove household waste bin schedules (`appConfig.entities.wasteBins`). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WasteBinMapperDialog(
    initialBins: List<WasteBin>,
    onSave: (List<WasteBin>) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var bins by remember(initialBins) { mutableStateOf(initialBins) }
    var label by remember { mutableStateOf("") }
    var dateIso by remember { mutableStateOf("") }
    var sensorId by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Map Waste Bins", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add bin collection days or optional Home Assistant sensor IDs.", style = WcType.bodySm, color = t.inkMuted)
                bins.forEach { bin ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(bin.colorHex)))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(bin.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(bin.entityId.ifBlank { bin.nextDateIso.ifBlank { "No date set" } }, style = WcType.label, color = t.inkMuted)
                        }
                        Text("Remove", style = WcType.label, color = t.alert, modifier = Modifier.clickable { bins = bins.filterNot { it.id == bin.id } }.padding(4.dp))
                    }
                }
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Bin name (e.g. Recycling)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = dateIso, onValueChange = { dateIso = it }, label = { Text("Next pickup (YYYY-MM-DD, optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = sensorId, onValueChange = { sensorId = it }, label = { Text("HA sensor entity (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f)).clickable {
                            val clean = label.trim()
                            if (clean.isNotEmpty()) {
                                bins = bins + WasteBin(
                                    id = "bin_${UUID.randomUUID().toString().take(8)}",
                                    label = clean,
                                    colorHex = WasteCollectionPolicy.colorForName(clean),
                                    nextDateIso = dateIso.trim(),
                                    entityId = sensorId.trim(),
                                )
                                label = ""; dateIso = ""; sensorId = ""
                            }
                        }.padding(horizontal = 12.dp, vertical = 6.dp),
                    ) { Text("+ Add Bin", style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(bins); onDismiss() }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** Bundle D (#20): Expandable 5-action receipt tray showing confirmed/waiting/failed commands with Undo/Retry. */
@Composable
fun CommandReceiptTray(
    receipts: List<CommandReceipt>,
    onUndo: (CommandReceipt) -> Unit,
    onRetry: (CommandReceipt) -> Unit,
    onDismiss: (String) -> Unit,
    onClearAll: (() -> Unit)? = null,
    expandedOverride: Boolean? = null,
    onExpandedChange: ((Boolean) -> Unit)? = null,
) {
    if (receipts.isEmpty()) return
    val t = LocalWc.current
    var localExpanded by remember { mutableStateOf(false) }
    val expanded = expandedOverride ?: localExpanded
    val setExpanded: (Boolean) -> Unit = { next ->
        localExpanded = next
        onExpandedChange?.invoke(next)
    }
    val failedCount = receipts.count { it.status == ReceiptStatus.FAILED }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.surface)
            .border(1.dp, if (failedCount > 0) t.alert.copy(alpha = 0.45f) else t.border, RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { setExpanded(!expanded) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(
                    when {
                        failedCount > 0 -> t.alert
                        receipts.any { it.status == ReceiptStatus.WAITING } -> Color(0xFFF59E0B)
                        else -> t.battery
                    },
                ),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (failedCount > 0) "Recent actions (${receipts.size}) · $failedCount failed" else "Recent actions (${receipts.size})",
                style = WcType.label.copy(fontWeight = FontWeight.SemiBold),
                color = t.ink,
                modifier = Modifier.weight(1f),
            )
            if (onClearAll != null) {
                Text(
                    "×",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                    color = t.inkMuted,
                    modifier = Modifier.clickable { onClearAll() }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            MdiIcon(if (expanded) "chevron-down" else "chevron-up", t.inkMuted, Modifier.size(16.dp))
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                receipts.forEach { r ->
                    val statusCol = when (r.status) {
                        ReceiptStatus.CONFIRMED -> t.battery
                        ReceiptStatus.WAITING -> Color(0xFFF59E0B)
                        ReceiptStatus.FAILED -> t.alert
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(r.label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                r.error?.takeIf { it.isNotBlank() } ?: r.status.label,
                                style = WcType.label.copy(fontSize = 10.sp),
                                color = statusCol,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (r.status == ReceiptStatus.FAILED) {
                            Text("Retry", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable { onRetry(r) }.padding(4.dp))
                        } else if (r.undoService != null) {
                            Text("Undo", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable { onUndo(r) }.padding(4.dp))
                        }
                        Text("×", style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = t.inkMuted, modifier = Modifier.clickable { onDismiss(r.id) }.padding(horizontal = 4.dp))
                    }
                }
            }
        }
    }
}

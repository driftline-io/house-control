package com.houseconsole.app.ui

import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.houseconsole.app.core.EvConfig
import com.houseconsole.core.ha.CoreVehicleGarageAndReminders
import com.houseconsole.core.ha.EvGarageMeta
import com.houseconsole.core.ha.ReminderUrgency
import kotlin.math.roundToInt

/**
 * Mixed-powertrain garage card: parked-spot pin (with Bluetooth auto-pin pairing),
 * manual odometer, and service/registration/insurance reminders.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VehicleMaintenanceAndParkCard(
    v: VehicleSnapshot,
    deviceLoc: Pair<Double, Double>?,
    canEdit: Boolean,
    onUpdateEv: (EvConfig) -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val meta = v.garageMeta ?: EvGarageMeta()
    var editOpen by remember { mutableStateOf(false) }

    val reminders = remember(meta, v.odometer) {
        CoreVehicleGarageAndReminders.evaluateReminders(meta, v.odometer)
    }
    val hasPin = meta.parkedLat != null && meta.parkedLon != null
    val powertrainBadge = CoreVehicleGarageAndReminders.powertrainLabel(meta, v.isElectric, v.isHybrid)

    WcCard(padding = 20.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoHead("wrench", t.accent, "CARE & PARKING", t.accent)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(t.sunken)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                val badgeTxt = if (meta.licensePlate.isNotBlank()) "$powertrainBadge · ${meta.licensePlate}" else powertrainBadge
                Text(badgeTxt, style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text("Maintenance & Parked Spot", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))

        // Parked Spot Pin block
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("map-marker", if (hasPin) t.accent else t.inkMuted, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (hasPin) "Parked spot pinned" else "No parked spot pinned",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    val age = CoreVehicleGarageAndReminders.formatParkedAge(meta.parkedAtMs)
                    val sub = listOfNotNull(
                        age.takeIf { it.isNotBlank() },
                        meta.parkedNote.takeIf { it.isNotBlank() },
                        meta.bluetoothDeviceName.takeIf { it.isNotBlank() }?.let { "Auto-pin on BT: $it" },
                    ).joinToString(" · ").ifBlank { "Pin manually or add your car's Bluetooth name" }
                    Text(sub, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (hasPin) {
                    GaragePillButton("Navigate", "navigation-variant", t.accent) {
                        val uri = CoreVehicleGarageAndReminders.buildGeoUri(meta.parkedLat!!, meta.parkedLon!!, v.name)
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri())) }
                    }
                    if (canEdit) {
                        GaragePillButton("Clear Pin", "close", t.inkMuted) {
                            onUpdateEv(v.config.copy(garage = meta.copy(parkedLat = null, parkedLon = null, parkedAtMs = 0L, parkedNote = "")))
                        }
                    }
                }
                if (canEdit && deviceLoc != null) {
                    GaragePillButton("Pin Here Now", "crosshairs-gps", Color(0xFF119B67)) {
                        onUpdateEv(
                            v.config.copy(
                                garage = meta.copy(
                                    parkedLat = deviceLoc.first,
                                    parkedLon = deviceLoc.second,
                                    parkedAtMs = System.currentTimeMillis(),
                                ),
                            ),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // Service / Rego / Insurance Reminders
        if (reminders.isEmpty()) {
            Text(
                "No service, registration, or insurance reminders set yet.",
                style = WcType.bodySm,
                color = t.inkMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                reminders.forEach { item ->
                    val col = when (item.urgency) {
                        ReminderUrgency.OVERDUE -> Color(0xFFD93832)
                        ReminderUrgency.DUE_SOON -> Color(0xFFDF840C)
                        ReminderUrgency.OK -> Color(0xFF119B67)
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(col.copy(alpha = if (t.dark) 0.14f else 0.10f))
                            .border(1.dp, col.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(item.label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(item.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = col)
                        }
                    }
                }
            }
        }

        if (canEdit) {
            Spacer(Modifier.height(10.dp))
            GaragePillButton("Edit Reminders & Car Info", "pencil", t.accent) { editOpen = true }
        }
    }

    if (editOpen) {
        EditGarageMetaDialog(
            vehicleName = v.name,
            initial = meta,
            onSave = { updatedMeta ->
                onUpdateEv(v.config.copy(garage = updatedMeta))
                editOpen = false
            },
            onDismiss = { editOpen = false },
        )
    }
}

@Composable
private fun GaragePillButton(label: String, icon: String, accent: Color, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f))
            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, accent, Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = accent)
    }
}

@Composable
private fun EditGarageMetaDialog(
    vehicleName: String,
    initial: EvGarageMeta,
    onSave: (EvGarageMeta) -> Unit,
    onDismiss: () -> Unit,
) {
    var powertrain by remember { mutableStateOf(initial.powertrain.ifBlank { "ev" }) }
    var plate by remember { mutableStateOf(initial.licensePlate) }
    var btName by remember { mutableStateOf(initial.bluetoothDeviceName) }
    var parkNote by remember { mutableStateOf(initial.parkedNote) }
    var odoText by remember { mutableStateOf(initial.manualOdometerKm?.roundToInt()?.toString().orEmpty()) }
    var svcDate by remember { mutableStateOf(initial.serviceDueDateIso) }
    var svcKm by remember { mutableStateOf(initial.serviceDueOdometerKm?.roundToInt()?.toString().orEmpty()) }
    var regoDate by remember { mutableStateOf(initial.regoDueDateIso) }
    var insDate by remember { mutableStateOf(initial.insuranceDueDateIso) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("$vehicleName · Care & Parking") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PowertrainPickerRow(powertrain) { powertrain = it }
                OutlinedTextField(plate, { plate = it }, label = { Text("License Plate") }, singleLine = true)
                OutlinedTextField(btName, { btName = it }, label = { Text("Car Bluetooth Name (auto-pin)") }, singleLine = true)
                OutlinedTextField(parkNote, { parkNote = it }, label = { Text("Parked Spot Note (e.g. Level B2)") }, singleLine = true)
                OutlinedTextField(odoText, { odoText = it }, label = { Text("Manual Odometer (km)") }, singleLine = true)
                OutlinedTextField(svcDate, { svcDate = it }, label = { Text("Next Service Date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(svcKm, { svcKm = it }, label = { Text("Next Service Odometer (km)") }, singleLine = true)
                OutlinedTextField(regoDate, { regoDate = it }, label = { Text("Registration Due (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(insDate, { insDate = it }, label = { Text("Insurance Due (YYYY-MM-DD)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    initial.copy(
                        powertrain = powertrain,
                        licensePlate = plate.trim(),
                        bluetoothDeviceName = btName.trim(),
                        parkedNote = parkNote.trim(),
                        manualOdometerKm = odoText.trim().toDoubleOrNull(),
                        serviceDueDateIso = svcDate.trim(),
                        serviceDueOdometerKm = svcKm.trim().toDoubleOrNull(),
                        regoDueDateIso = regoDate.trim(),
                        insuranceDueDateIso = insDate.trim(),
                    ),
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PowertrainPickerRow(selected: String, onSelect: (String) -> Unit) {
    val t = LocalWc.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("ev" to "EV", "phev" to "Hybrid", "ice" to "Gas").forEach { (id, lbl) ->
            val act = selected == id
            Box(
                Modifier.clip(RoundedCornerShape(50))
                    .background(if (act) t.accent else t.sunken)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (act) Color.White else t.ink)
            }
        }
    }
}

/** Modal dialog to add a manually tracked car (no Home Assistant integration required). */
@Composable
internal fun AddManualVehicleDialog(
    onAdd: (EvConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var subtitle by remember { mutableStateOf("") }
    var powertrain by remember { mutableStateOf("ice") }
    var plate by remember { mutableStateOf("") }
    var btName by remember { mutableStateOf("") }
    var odoText by remember { mutableStateOf("") }
    var svcDate by remember { mutableStateOf("") }
    var regoDate by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Manual Car") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Car Name (e.g. Family SUV)") }, singleLine = true)
                OutlinedTextField(subtitle, { subtitle = it }, label = { Text("Make / Model (optional)") }, singleLine = true)
                PowertrainPickerRow(powertrain) { powertrain = it }
                OutlinedTextField(plate, { plate = it }, label = { Text("License Plate") }, singleLine = true)
                OutlinedTextField(btName, { btName = it }, label = { Text("Car Bluetooth Name (auto-pin)") }, singleLine = true)
                OutlinedTextField(odoText, { odoText = it }, label = { Text("Current Odometer (km)") }, singleLine = true)
                OutlinedTextField(svcDate, { svcDate = it }, label = { Text("Next Service Date (YYYY-MM-DD)") }, singleLine = true)
                OutlinedTextField(regoDate, { regoDate = it }, label = { Text("Registration Due (YYYY-MM-DD)") }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = {
                    onAdd(
                        EvConfig(
                            name = name.trim(),
                            subtitle = subtitle.trim(),
                            garage = EvGarageMeta(
                                powertrain = powertrain,
                                manualOnly = true,
                                licensePlate = plate.trim(),
                                bluetoothDeviceName = btName.trim(),
                                manualOdometerKm = odoText.trim().toDoubleOrNull(),
                                serviceDueDateIso = svcDate.trim(),
                                regoDueDateIso = regoDate.trim(),
                            ),
                        ),
                    )
                },
            ) { Text("Add Car") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

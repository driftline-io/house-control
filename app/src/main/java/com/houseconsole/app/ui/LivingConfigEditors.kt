package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.houseconsole.app.core.ChoreographyConfig
import com.houseconsole.app.core.DepartureArrivalConfig
import com.houseconsole.app.core.FridgeBoardConfig
import com.houseconsole.app.core.KidRoutine
import com.houseconsole.app.core.KidRoutineStep
import com.houseconsole.app.core.LifeEventModesConfig
import com.houseconsole.app.core.PetGuardianConfig
import com.houseconsole.app.core.RenterConfig
import com.houseconsole.app.core.SafetyPlugRule
import com.houseconsole.app.core.SharedLivingConfig
import com.houseconsole.app.core.SubMeterGroup
import com.houseconsole.app.core.TariffClimateConfig
import com.houseconsole.app.core.VirtualThermostatConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket.HaAccount
import java.util.Locale
import kotlin.math.roundToInt

/* ========================================================================== */
/* VISUAL CONFIG EDITORS (ELIMINATING JSON-ONLY HOUSEHOLD & MODE SETTINGS)    */
/* ========================================================================== */

@Composable
internal fun ConfigEditorModal(
    title: String,
    subtitle: String,
    onDismiss: () -> Unit,
    saveLabel: String = "Save",
    onSave: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 760.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = t.ink)
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = WcType.bodySm, color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("close", t.ink, Modifier.size(18.dp)) }
            }
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            if (onSave != null) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .clickable(onClick = onDismiss)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Cancel", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink) }
                    Box(
                        Modifier
                            .weight(1.4f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.accent)
                            .clickable(onClick = onSave)
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(saveLabel, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                }
            }
        }
    }
}

@Composable
internal fun ConfigSectionHeader(label: String) {
    Text(
        label.uppercase(),
        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.1.sp),
        color = LocalWc.current.inkMuted,
    )
}

@Composable
internal fun ConfigToggleRow(
    title: String,
    subtitle: String = "",
    checked: Boolean,
    accent: Color = LocalWc.current.accent,
    onCheckedChange: (Boolean) -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
            }
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White),
        )
    }
}

@Composable
internal fun ConfigStepperRow(
    label: String,
    valueText: String,
    subtitle: String = "",
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onMinus),
                contentAlignment = Alignment.Center,
            ) { MdiIcon("minus", t.ink, Modifier.size(16.dp)) }
            Text(
                valueText,
                style = WcType.bodySm.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                color = t.accent,
                maxLines = 1,
                softWrap = false,
            )
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(t.surface).border(1.dp, t.border, CircleShape).clickable(onClick = onPlus),
                contentAlignment = Alignment.Center,
            ) { MdiIcon("plus", t.ink, Modifier.size(16.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConfigSingleEntityPicker(
    label: String,
    selectedId: String,
    candidates: List<Entity>,
    emptyLabel: String = "Auto-detect / None",
    onPick: (String) -> Unit,
) {
    val t = LocalWc.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
        if (candidates.isEmpty()) {
            Text("No matching entities available", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val noneSel = selectedId.isBlank()
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (noneSel) t.accent.copy(alpha = 0.16f) else t.sunken)
                        .border(1.dp, if (noneSel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable { onPick("") }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(emptyLabel, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (noneSel) t.accent else t.inkMuted)
                }
                candidates.take(24).forEach { ent ->
                    val sel = selectedId == ent.id
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                            .clickable { onPick(ent.id) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(ent.name, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConfigMultiEntityPicker(
    label: String,
    selectedIds: List<String>,
    candidates: List<Entity>,
    onChange: (List<String>) -> Unit,
) {
    val t = LocalWc.current
    val selectedSet = remember(selectedIds) { selectedIds.toSet() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("$label (${selectedSet.size} selected)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
        if (candidates.isEmpty()) {
            Text("No matching entities available", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                candidates.take(32).forEach { ent ->
                    val sel = ent.id in selectedSet
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                            .clickable {
                                val next = if (sel) selectedIds.filterNot { it == ent.id } else (selectedIds + ent.id).distinct()
                                onChange(next)
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(ent.name, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 1. TARIFF & SOLAR CLIMATE THRESHOLDS                                       */
/* -------------------------------------------------------------------------- */

@Composable
fun TariffClimateConfigDialog(
    initial: TariffClimateConfig,
    onSave: (TariffClimateConfig) -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    ConfigEditorModal(
        title = "Tariff & Solar Climate Advisor",
        subtitle = "Adjust automated peak shift & solar/free pre-conditioning thresholds.",
        onDismiss = onClose,
        onSave = { onSave(draft); onClose() },
    ) {
        ConfigToggleRow(
            title = "Auto-shift during Peak tariffs",
            subtitle = "Temporarily soften cooling/heating setpoints during expensive windows",
            checked = draft.autoPeakShift,
            accent = WcTokens.Amber,
            onCheckedChange = { draft = draft.copy(autoPeakShift = it) },
        )
        val unitPrefs = LocalUnitPrefs.current
        ConfigStepperRow(
            label = "Peak shift offset",
            subtitle = "How many degrees to ease off during Peak pricing",
            valueText = com.houseconsole.app.core.HouseUnits.formatDeltaC(draft.peakShiftDeltaC, unitPrefs.isFahrenheit),
            onMinus = { draft = draft.copy(peakShiftDeltaC = (draft.peakShiftDeltaC - 0.5).coerceAtLeast(0.5)) },
            onPlus = { draft = draft.copy(peakShiftDeltaC = (draft.peakShiftDeltaC + 0.5).coerceAtMost(4.0)) },
        )
        ConfigToggleRow(
            title = "Auto pre-condition on solar / free power",
            subtitle = "Cool or warm home before expensive evening rates begin",
            checked = draft.autoPrecondition,
            accent = Color(0xFF119B67),
            onCheckedChange = { draft = draft.copy(autoPrecondition = it) },
        )
        ConfigStepperRow(
            label = "Pre-cool target",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.preCoolTargetC, unitPrefs, decimals = 1),
            onMinus = { draft = draft.copy(preCoolTargetC = (draft.preCoolTargetC - 0.5).coerceAtLeast(17.0)) },
            onPlus = { draft = draft.copy(preCoolTargetC = (draft.preCoolTargetC + 0.5).coerceAtMost(26.0)) },
        )
        ConfigStepperRow(
            label = "Pre-cool outdoor trigger",
            subtitle = "Suggest/run pre-cool when outside temp >= threshold",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.preCoolOutsideThresholdC, unitPrefs, decimals = 0),
            onMinus = { draft = draft.copy(preCoolOutsideThresholdC = (draft.preCoolOutsideThresholdC - 1.0).coerceAtLeast(20.0)) },
            onPlus = { draft = draft.copy(preCoolOutsideThresholdC = (draft.preCoolOutsideThresholdC + 1.0).coerceAtMost(38.0)) },
        )
        ConfigStepperRow(
            label = "Pre-heat target",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.preHeatTargetC, unitPrefs, decimals = 1),
            onMinus = { draft = draft.copy(preHeatTargetC = (draft.preHeatTargetC - 0.5).coerceAtLeast(18.0)) },
            onPlus = { draft = draft.copy(preHeatTargetC = (draft.preHeatTargetC + 0.5).coerceAtMost(26.0)) },
        )
        ConfigStepperRow(
            label = "Pre-heat outdoor trigger",
            subtitle = "Suggest/run pre-heat when outside temp <= threshold",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.preHeatOutsideThresholdC, unitPrefs, decimals = 0),
            onMinus = { draft = draft.copy(preHeatOutsideThresholdC = (draft.preHeatOutsideThresholdC - 1.0).coerceAtLeast(0.0)) },
            onPlus = { draft = draft.copy(preHeatOutsideThresholdC = (draft.preHeatOutsideThresholdC + 1.0).coerceAtMost(22.0)) },
        )
    }
}

/* -------------------------------------------------------------------------- */
/* 2. PRE-FLIGHT DEPARTURE & SPLIT-ARRIVAL CHOREOGRAPHY                       */
/* -------------------------------------------------------------------------- */

@Composable
fun DepartureArrivalConfigDialog(
    initial: DepartureArrivalConfig,
    entities: Map<String, Entity>,
    onSave: (DepartureArrivalConfig) -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember(initial) { mutableStateOf(initial) }
    val unitPrefs = LocalUnitPrefs.current
    val lights = remember(entities) { entities.values.filter { it.domain == "light" }.sortedBy { it.name.lowercase() } }

    ConfigEditorModal(
        title = "Pre-Flight & Arrival Rules",
        subtitle = "Customize leaving safety checks and quiet late-night welcome lights.",
        onDismiss = onClose,
        onSave = { onSave(draft); onClose() },
    ) {
        ConfigSectionHeader("Pre-Flight Checks")
        ConfigToggleRow("Open doors, locks & garage", checked = draft.checkOpenDoors) { draft = draft.copy(checkOpenDoors = it) }
        ConfigToggleRow("Safety plugs (heaters, irons)", checked = draft.checkSafetyPlugs) { draft = draft.copy(checkSafetyPlugs = it) }
        ConfigToggleRow("Active climate zones", checked = draft.checkActiveClimate) { draft = draft.copy(checkActiveClimate = it) }
        ConfigToggleRow("Rain & wet-weather warning", checked = draft.checkRainForecast) { draft = draft.copy(checkRainForecast = it) }
        ConfigToggleRow("Low EV range alert", checked = draft.checkEvRange) { draft = draft.copy(checkEvRange = it) }
        if (draft.checkEvRange) {
            ConfigStepperRow(
                label = "Minimum comfortable EV range",
                valueText = com.houseconsole.app.core.HouseUnits.formatDistanceKm(draft.minEvRangeKm.toDouble(), imperial = unitPrefs.isImperialDistance),
                onMinus = { draft = draft.copy(minEvRangeKm = (draft.minEvRangeKm - 10).coerceAtLeast(20)) },
                onPlus = { draft = draft.copy(minEvRangeKm = (draft.minEvRangeKm + 10).coerceAtMost(300)) },
            )
        }
        ConfigSectionHeader("Split-Arrival Lighting")
        ConfigToggleRow(
            title = "Quiet hallway pathway on late arrival",
            subtitle = "Use gentle pathway lights when others are sleeping",
            checked = draft.autoLatePathway,
            onCheckedChange = { draft = draft.copy(autoLatePathway = it) },
        )
        ConfigStepperRow(
            label = "Late-arrival window start",
            valueText = com.houseconsole.app.core.HouseUnits.formatClockString("%02d:00".format(draft.lateArrivalStartHour), unitPrefs.use12HourClock),
            onMinus = { draft = draft.copy(lateArrivalStartHour = (draft.lateArrivalStartHour + 23) % 24) },
            onPlus = { draft = draft.copy(lateArrivalStartHour = (draft.lateArrivalStartHour + 1) % 24) },
        )
        ConfigStepperRow(
            label = "Late-arrival window end",
            valueText = com.houseconsole.app.core.HouseUnits.formatClockString("%02d:00".format(draft.lateArrivalEndHour), unitPrefs.use12HourClock),
            onMinus = { draft = draft.copy(lateArrivalEndHour = (draft.lateArrivalEndHour + 23) % 24) },
            onPlus = { draft = draft.copy(lateArrivalEndHour = (draft.lateArrivalEndHour + 1) % 24) },
        )
        ConfigMultiEntityPicker("Quiet Late-Arrival Pathway Lights", draft.pathwayLightIds, lights) {
            draft = draft.copy(pathwayLightIds = it)
        }
        ConfigMultiEntityPicker("Standard Welcome Lights (first home)", draft.welcomeLightIds, lights) {
            draft = draft.copy(welcomeLightIds = it)
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 3. PET GUARDIAN EDITOR                                                     */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PetGuardianConfigDialog(
    initial: PetGuardianConfig,
    entities: Map<String, Entity>,
    areas: List<Area>,
    onSave: (PetGuardianConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var draft by remember(initial) { mutableStateOf(initial) }
    val lights = remember(entities) { entities.values.filter { it.domain == "light" }.sortedBy { it.name.lowercase() } }
    val cameras = remember(entities) { entities.values.filter { it.domain == "camera" }.sortedBy { it.name.lowercase() } }

    ConfigEditorModal(
        title = "Pet Guardian Settings",
        subtitle = "Keep pets safe with thermal bounds, dusk lighting, and live camera checks.",
        onDismiss = onClose,
        onSave = { onSave(draft); onClose() },
    ) {
        ConfigToggleRow("Enable Pet Guardian", checked = draft.enabled, accent = Color(0xFF119B67)) {
            draft = draft.copy(enabled = it)
        }
        OutlinedTextField(
            value = draft.petNames,
            onValueChange = { draft = draft.copy(petNames = it.take(40)) },
            label = { Text("Pet names (e.g. Milo & Bella)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ConfigToggleRow(
            title = "Auto-arm when everyone leaves",
            checked = draft.autoArmWhenAway,
            onCheckedChange = { draft = draft.copy(autoArmWhenAway = it) },
        )
        val unitPrefs = LocalUnitPrefs.current
        ConfigStepperRow(
            label = "Max safe room temp",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.maxSafeTempC, unitPrefs, decimals = 0),
            onMinus = { draft = draft.copy(maxSafeTempC = (draft.maxSafeTempC - 1.0).coerceAtLeast(draft.minSafeTempC + 2.0)) },
            onPlus = { draft = draft.copy(maxSafeTempC = (draft.maxSafeTempC + 1.0).coerceAtMost(36.0)) },
        )
        ConfigStepperRow(
            label = "Min safe room temp",
            valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.minSafeTempC, unitPrefs, decimals = 0),
            onMinus = { draft = draft.copy(minSafeTempC = (draft.minSafeTempC - 1.0).coerceAtLeast(8.0)) },
            onPlus = { draft = draft.copy(minSafeTempC = (draft.minSafeTempC + 1.0).coerceAtMost(draft.maxSafeTempC - 2.0)) },
        )
        ConfigToggleRow(
            title = "Auto-recover HVAC on thermal alert",
            subtitle = "Turn on cooling/heating automatically if room breaches bounds while away",
            checked = draft.autoRecoverClimate,
            accent = WcTokens.Amber,
            onCheckedChange = { draft = draft.copy(autoRecoverClimate = it) },
        )
        if (draft.autoRecoverClimate) {
            ConfigStepperRow(
                label = "Recovery cool target",
                valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.recoveryCoolTargetC, unitPrefs, decimals = 0),
                onMinus = { draft = draft.copy(recoveryCoolTargetC = (draft.recoveryCoolTargetC - 1.0).coerceAtLeast(18.0)) },
                onPlus = { draft = draft.copy(recoveryCoolTargetC = (draft.recoveryCoolTargetC + 1.0).coerceAtMost(28.0)) },
            )
            ConfigStepperRow(
                label = "Recovery heat target",
                valueText = com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(draft.recoveryHeatTargetC, unitPrefs, decimals = 0),
                onMinus = { draft = draft.copy(recoveryHeatTargetC = (draft.recoveryHeatTargetC - 1.0).coerceAtLeast(14.0)) },
                onPlus = { draft = draft.copy(recoveryHeatTargetC = (draft.recoveryHeatTargetC + 1.0).coerceAtMost(24.0)) },
            )
        }
        ConfigSingleEntityPicker("Sunset comfort light (auto after dusk)", draft.sunsetLightEntityId, lights) {
            draft = draft.copy(sunsetLightEntityId = it)
        }
        ConfigSingleEntityPicker("Pet monitoring camera", draft.petCameraId, cameras) {
            draft = draft.copy(petCameraId = it)
        }
        if (areas.isNotEmpty()) {
            Text("Pet room / area", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                areas.take(20).forEach { area ->
                    val sel = draft.petAreaId == area.id
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                            .clickable { draft = draft.copy(petAreaId = if (sel) "" else area.id) }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text(area.name, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* 4. KIDS ROUTINE BUILDER                                                    */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KidRoutinesConfigDialog(
    initial: List<KidRoutine>,
    entities: Map<String, Entity>,
    haAccounts: List<HaAccount>,
    onSave: (List<KidRoutine>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var routines by remember(initial) { mutableStateOf(initial) }
    var editing by remember { mutableStateOf<KidRoutine?>(null) }

    if (editing != null) {
        val current = editing!!
        var name by remember(current.id) { mutableStateOf(current.name) }
        var kind by remember(current.id) { mutableStateOf(current.kind) }
        var windowStart by remember(current.id) { mutableStateOf(current.windowStartHhMm) }
        var targetTime by remember(current.id) { mutableStateOf(current.targetTimeHhMm) }
        var weekdays by remember(current.id) { mutableStateOf(current.weekdays.toSet()) }
        var assignedUsers by remember(current.id) { mutableStateOf(current.assignedUserIds.toSet()) }
        var steps by remember(current.id) { mutableStateOf(current.steps) }
        var newStepTitle by remember(current.id) { mutableStateOf("") }
        var newStepIcon by remember(current.id) { mutableStateOf("check") }
        var newStepEntity by remember(current.id) { mutableStateOf("") }
        var newStepTarget by remember(current.id) { mutableStateOf("off") }
        var rewardTitle by remember(current.id) { mutableStateOf(current.rewardTitle) }
        var rewardEntity by remember(current.id) { mutableStateOf(current.rewardEntityId) }
        val controllable = remember(entities) {
            entities.values.filter { it.domain in setOf("light", "switch", "fan", "media_player", "cover") }.sortedBy { it.name.lowercase() }
        }

        ConfigEditorModal(
            title = if (routines.any { it.id == current.id }) "Edit Kid Routine" else "New Kid Routine",
            subtitle = "Visual checklist with optional automatic lights or media reward.",
            onDismiss = { editing = null },
            onSave = {
                val updated = current.copy(
                    name = name.trim().ifBlank { if (kind == "bedtime") "Bedtime Wind-Down" else "Morning Launch" },
                    kind = kind,
                    windowStartHhMm = windowStart.trim().ifBlank { "06:45" },
                    targetTimeHhMm = targetTime.trim().ifBlank { "08:15" },
                    weekdays = weekdays.sorted(),
                    assignedUserIds = assignedUsers.toList(),
                    steps = steps,
                    rewardTitle = rewardTitle.trim(),
                    rewardEntityId = rewardEntity,
                )
                routines = routines.filterNot { it.id == updated.id } + updated
                editing = null
            },
        ) {
            OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, label = { Text("Routine title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("morning" to "Morning", "bedtime" to "Bedtime").forEach { (k, lbl) ->
                    val sel = kind == k
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(12.dp))
                            .clickable { kind = k }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) t.accent else t.ink) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = windowStart, onValueChange = { windowStart = it.take(5) }, label = { Text("Window start (HH:MM)") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = targetTime, onValueChange = { targetTime = it.take(5) }, label = { Text("Target finish (HH:MM)") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Text("ACTIVE DAYS", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S").forEach { (d, lbl) ->
                    val sel = d in weekdays
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(9.dp))
                            .background(if (sel) t.accent else t.sunken)
                            .clickable { weekdays = if (sel) weekdays - d else weekdays + d }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = if (sel) Color.White else t.ink) }
                }
            }
            if (haAccounts.isNotEmpty()) {
                Text("ASSIGN TO ACCOUNTS (OPTIONAL)", style = WcType.label.copy(fontSize = 10.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    haAccounts.filter { it.isActive }.forEach { acc ->
                        val sel = acc.id in assignedUsers
                        Box(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (sel) t.accent else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                .clickable { assignedUsers = if (sel) assignedUsers - acc.id else assignedUsers + acc.id }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text(acc.name, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                    }
                }
            }
            ConfigSectionHeader("Checklist Steps (${steps.size})")
            steps.forEachIndexed { idx, st ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(st.icon.ifBlank { "check" }, t.accent, Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(st.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        if (st.autoEntityId.isNotBlank()) {
                            Text("Auto: ${st.autoEntityId} → ${st.autoTargetState}", style = WcType.bodySm.copy(fontSize = 10.5.sp), color = t.inkMuted)
                        }
                    }
                    Box(Modifier.size(28.dp).clip(CircleShape).clickable { steps = steps.filterIndexed { i, _ -> i != idx } }, contentAlignment = Alignment.Center) {
                        MdiIcon("close", t.inkMuted, Modifier.size(14.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = newStepTitle, onValueChange = { newStepTitle = it.take(40) }, label = { Text("Add step (e.g. Brush teeth)") }, singleLine = true, modifier = Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(t.accent)
                        .clickable {
                            val titleTrim = newStepTitle.trim()
                            if (titleTrim.isNotEmpty()) {
                                steps = steps + KidRoutineStep(
                                    id = "step_${System.currentTimeMillis()}",
                                    title = titleTrim,
                                    icon = newStepIcon,
                                    autoEntityId = newStepEntity,
                                    autoTargetState = newStepTarget,
                                )
                                newStepTitle = ""; newStepEntity = ""
                            }
                        }.padding(horizontal = 12.dp, vertical = 14.dp),
                ) { Text("Add", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("check", "toothbrush", "tshirt-crew", "bag-personal", "shoe-sneaker", "bed", "book-open-variant").forEach { ic ->
                    val sel = newStepIcon == ic
                    Box(
                        Modifier.size(32.dp).clip(CircleShape)
                            .background(if (sel) t.accent else t.sunken)
                            .clickable { newStepIcon = ic },
                        contentAlignment = Alignment.Center,
                    ) { MdiIcon(ic, if (sel) Color.White else t.ink, Modifier.size(16.dp)) }
                }
                listOf("on", "off").forEach { tgt ->
                    val sel = newStepTarget == tgt
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent.copy(alpha = 0.2f) else t.sunken)
                            .clickable { newStepTarget = tgt }
                            .padding(horizontal = 9.dp, vertical = 6.dp),
                    ) { Text("Auto: $tgt", style = WcType.bodySm.copy(fontSize = 11.sp), color = if (sel) t.accent else t.inkMuted) }
                }
            }
            ConfigSingleEntityPicker("Optional device triggered when step finishes", newStepEntity, controllable, "None") {
                newStepEntity = it
            }
            ConfigSectionHeader("Completion Reward (Optional)")
            OutlinedTextField(value = rewardTitle, onValueChange = { rewardTitle = it.take(40) }, label = { Text("Reward label (e.g. Story audio on)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ConfigSingleEntityPicker("Reward device to turn on when finished", rewardEntity, controllable, "None") {
                rewardEntity = it
            }
        }
        return
    }

    ConfigEditorModal(
        title = "Kids' Launchpad Routines",
        subtitle = "Build morning/bedtime step checklists that optionally trigger room lights or switches.",
        onDismiss = onClose,
        onSave = { onSave(routines); onClose() },
    ) {
        if (routines.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp)).padding(14.dp),
            ) {
                Text("No routines configured yet. Tap + Add Routine below.", style = WcType.bodySm, color = t.inkMuted)
            }
        }
        routines.forEach { rt ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .clickable { editing = rt }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MdiIcon(if (rt.kind == "bedtime") "weather-night" else "white-balance-sunny", t.accent, Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(rt.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text("${rt.windowStartHhMm}–${rt.targetTimeHhMm} · ${rt.steps.size} steps", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                }
                Switch(
                    checked = rt.enabled,
                    onCheckedChange = { en -> routines = routines.map { if (it.id == rt.id) it.copy(enabled = en) else it } },
                )
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { routines = routines.filterNot { it.id == rt.id } }, contentAlignment = Alignment.Center) {
                    MdiIcon("delete-outline", Color(0xFFD93832), Modifier.size(16.dp))
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.14f)).border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .clickable {
                    editing = KidRoutine(
                        id = "kid_${System.currentTimeMillis()}",
                        name = "Morning Launch",
                        kind = "morning",
                        steps = listOf(KidRoutineStep("s1", "Get Dressed", "tshirt-crew"), KidRoutineStep("s2", "Brush Teeth", "toothbrush")),
                    )
                }.padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) { Text("+ Add Kid Routine", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
    }
}

/* -------------------------------------------------------------------------- */
/* 5. RENTER SAFETY PLUGS & VIRTUAL THERMOSTATS                               */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RenterConfigDialog(
    initial: RenterConfig,
    entities: Map<String, Entity>,
    areas: List<Area>,
    onSave: (RenterConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var draft by remember(initial) { mutableStateOf(initial) }
    var editingPlug by remember { mutableStateOf<SafetyPlugRule?>(null) }
    var editingVTherm by remember { mutableStateOf<VirtualThermostatConfig?>(null) }
    val switches = remember(entities) { entities.values.filter { it.domain == "switch" }.sortedBy { it.name.lowercase() } }
    val tempSensors = remember(entities) {
        entities.values.filter { it.domain == "sensor" && (it.str("device_class") == "temperature" || "temp" in it.id.lowercase()) }
            .sortedBy { it.name.lowercase() }
    }

    if (editingPlug != null) {
        val rule = editingPlug!!
        var entityId by remember(rule.entityId) { mutableStateOf(rule.entityId) }
        var label by remember(rule.entityId) { mutableStateOf(rule.label) }
        var kind by remember(rule.entityId) { mutableStateOf(rule.kind) }
        var maxMins by remember(rule.entityId) { mutableIntStateOf(rule.maxMinutesOn) }
        var powerW by remember(rule.entityId) { mutableDoubleStateOf(rule.powerThresholdW) }
        var shutoffAway by remember(rule.entityId) { mutableStateOf(rule.shutoffWhenAway) }
        var autoShutoff by remember(rule.entityId) { mutableStateOf(rule.autoShutoff) }

        ConfigEditorModal(
            title = "Safety Plug Guardrail",
            subtitle = "Auto-flag or shut off space heaters, irons, or high-draw plugs.",
            onDismiss = { editingPlug = null },
            onSave = if (entityId.isNotBlank()) ({
                val next = SafetyPlugRule(
                    entityId = entityId,
                    label = label.trim().ifBlank { entities[entityId]?.name ?: entityId },
                    kind = kind,
                    maxMinutesOn = maxMins,
                    shutoffWhenAway = shutoffAway,
                    powerThresholdW = powerW,
                    autoShutoff = autoShutoff,
                )
                draft = draft.copy(safetyPlugs = draft.safetyPlugs.filterNot { it.entityId == next.entityId } + next)
                editingPlug = null
            }) else null,
        ) {
            ConfigSingleEntityPicker("Smart plug switch entity", entityId, switches, "Select a switch") {
                entityId = it
                if (label.isBlank()) label = entities[it]?.name.orEmpty()
            }
            OutlinedTextField(value = label, onValueChange = { label = it.take(40) }, label = { Text("Display label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("heater" to "Heater", "iron" to "Iron", "hair_tool" to "Hair Tool", "dehumidifier" to "Dehumidifier", "other" to "Other").forEach { (k, lbl) ->
                    val sel = kind == k
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).clickable { kind = k }.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                }
            }
            ConfigStepperRow("Alert after runtime", "$maxMins min", onMinus = { maxMins = (maxMins - 15).coerceAtLeast(15) }, onPlus = { maxMins = (maxMins + 15).coerceAtMost(480) })
            ConfigStepperRow("Active wattage threshold", "${powerW.roundToInt()} W", onMinus = { powerW = (powerW - 5.0).coerceAtLeast(1.0) }, onPlus = { powerW = (powerW + 10.0).coerceAtMost(2000.0) })
            ConfigToggleRow("Shut off / warn when household leaves", checked = shutoffAway) { shutoffAway = it }
            ConfigToggleRow("Auto-shutoff when timer expires", checked = autoShutoff, accent = Color(0xFFD93832)) { autoShutoff = it }
        }
        return
    }

    if (editingVTherm != null) {
        val vt = editingVTherm!!
        var name by remember(vt.id) { mutableStateOf(vt.name) }
        var areaId by remember(vt.id) { mutableStateOf(vt.areaId) }
        var switchId by remember(vt.id) { mutableStateOf(vt.switchEntityId) }
        var sensorId by remember(vt.id) { mutableStateOf(vt.tempSensorEntityId) }
        var mode by remember(vt.id) { mutableStateOf(vt.mode) }
        var target by remember(vt.id) { mutableDoubleStateOf(vt.targetTempC) }
        var hyst by remember(vt.id) { mutableDoubleStateOf(vt.hysteresisC) }
        var enabled by remember(vt.id) { mutableStateOf(vt.enabled) }

        ConfigEditorModal(
            title = "Virtual Thermostat",
            subtitle = "Pair any smart plug heater/fan with any room temperature sensor.",
            onDismiss = { editingVTherm = null },
            onSave = if (switchId.isNotBlank() && sensorId.isNotBlank()) ({
                val next = vt.copy(
                    name = name.trim().ifBlank { "Room Thermostat" },
                    areaId = areaId,
                    switchEntityId = switchId,
                    tempSensorEntityId = sensorId,
                    mode = mode,
                    targetTempC = target,
                    hysteresisC = hyst,
                    enabled = enabled,
                )
                draft = draft.copy(virtualThermostats = draft.virtualThermostats.filterNot { it.id == next.id } + next)
                editingVTherm = null
            }) else null,
        ) {
            ConfigToggleRow("Enabled", checked = enabled) { enabled = it }
            OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, label = { Text("Thermostat name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("heat" to "Heating (e.g. Plug Heater)", "cool" to "Cooling (e.g. Fan/Portable AC)").forEach { (m, lbl) ->
                    val sel = mode == m
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(12.dp))
                            .clickable { mode = m }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.accent else t.ink) }
                }
            }
            val unitPrefs = LocalUnitPrefs.current
            ConfigStepperRow("Target temperature", com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(target, unitPrefs, decimals = 1), onMinus = { target = (target - 0.5).coerceAtLeast(15.0) }, onPlus = { target = (target + 0.5).coerceAtMost(28.0) })
            ConfigStepperRow("Temperature buffer", "±${com.houseconsole.app.core.HouseUnits.formatDeltaC(hyst, unitPrefs.isFahrenheit)}", onMinus = { hyst = (hyst - 0.1).coerceAtLeast(0.2) }, onPlus = { hyst = (hyst + 0.1).coerceAtMost(2.0) })
            ConfigSingleEntityPicker("Plug switch entity", switchId, switches, "Pick switch") { switchId = it }
            ConfigSingleEntityPicker("Room temperature sensor", sensorId, tempSensors, "Pick temp sensor") { sensorId = it }
            if (areas.isNotEmpty()) {
                Text("Room / Area", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    areas.take(18).forEach { a ->
                        val sel = areaId == a.id
                        Box(
                            Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).clickable { areaId = if (sel) "" else a.id }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) { Text(a.name, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                    }
                }
            }
        }
        return
    }

    ConfigEditorModal(
        title = "Renter Plugs & Virtual Thermostats",
        subtitle = "Zero-YAML appliance safety limits, ¢/hr costs & smart-plug climate loops.",
        onDismiss = onClose,
        onSave = { onSave(draft); onClose() },
    ) {
        ConfigToggleRow("Show live running cost per plug", checked = draft.showPlugCosts) {
            draft = draft.copy(showPlugCosts = it)
        }
        ConfigSectionHeader("Safety Plug Rules (${draft.safetyPlugs.size})")
        draft.safetyPlugs.forEach { sp ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                    .clickable { editingPlug = sp }.padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(sp.label.ifBlank { sp.entityId }, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text("${sp.kind} · max ${sp.maxMinutesOn}m" + if (sp.autoShutoff) " · Auto-off" else "", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { draft = draft.copy(safetyPlugs = draft.safetyPlugs.filterNot { it.entityId == sp.entityId }) }, contentAlignment = Alignment.Center) {
                    MdiIcon("delete-outline", Color(0xFFD93832), Modifier.size(16.dp))
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(WcTokens.Amber.copy(alpha = 0.14f)).clickable {
                editingPlug = SafetyPlugRule(entityId = switches.firstOrNull()?.id.orEmpty(), label = switches.firstOrNull()?.name.orEmpty())
            }.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text("+ Add Safety Plug Rule", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = WcTokens.Amber) }

        ConfigSectionHeader("Virtual Thermostats (${draft.virtualThermostats.size})")
        val unitPrefs = LocalUnitPrefs.current
        draft.virtualThermostats.forEach { vt ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                    .clickable { editingVTherm = vt }.padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(vt.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text("${vt.mode} ${com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(vt.targetTempC, unitPrefs, decimals = 1)} · ${vt.switchEntityId}", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { draft = draft.copy(virtualThermostats = draft.virtualThermostats.filterNot { it.id == vt.id }) }, contentAlignment = Alignment.Center) {
                    MdiIcon("delete-outline", Color(0xFFD93832), Modifier.size(16.dp))
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.14f)).clickable {
                editingVTherm = VirtualThermostatConfig(
                    id = "vt_${System.currentTimeMillis()}",
                    name = "Bedroom Heater",
                    switchEntityId = switches.firstOrNull()?.id.orEmpty(),
                    tempSensorEntityId = tempSensors.firstOrNull()?.id.orEmpty(),
                )
            }.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text("+ Add Virtual Thermostat", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
    }
}

/* -------------------------------------------------------------------------- */
/* 6. SHARE-HOUSE & GRANNY-FLAT SUB-METER GROUPS                              */
/* -------------------------------------------------------------------------- */

@Composable
fun SubMetersConfigDialog(
    initial: SharedLivingConfig,
    entities: Map<String, Entity>,
    onSave: (SharedLivingConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var draft by remember(initial) { mutableStateOf(initial) }
    var editingGroup by remember { mutableStateOf<SubMeterGroup?>(null) }
    val energySensors = remember(entities) {
        entities.values.filter {
            it.domain == "sensor" && it.str("device_class") in setOf("energy", "power")
        }.sortedBy { it.name.lowercase() }
    }

    if (editingGroup != null) {
        val g = editingGroup!!
        var name by remember(g.id) { mutableStateOf(g.name) }
        var budget by remember(g.id) { mutableDoubleStateOf(g.dailyBudget) }
        var entityIds by remember(g.id) { mutableStateOf(g.entityIds) }

        ConfigEditorModal(
            title = "Sub-Meter Cost Group",
            subtitle = "Track energy or power draw for a flat, EV, studio, or workshop.",
            onDismiss = { editingGroup = null },
            onSave = {
                val next = g.copy(name = name.trim().ifBlank { "Suite / Zone" }, dailyBudget = budget, entityIds = entityIds)
                draft = draft.copy(enabled = true, subMeters = draft.subMeters.filterNot { it.id == next.id } + next)
                editingGroup = null
            },
        ) {
            OutlinedTextField(value = name, onValueChange = { name = it.take(36) }, label = { Text("Zone / Suite name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ConfigStepperRow(
                label = "Daily energy budget alert",
                valueText = if (budget <= 0.0) "Off" else String.format(Locale.US, "%.1f kWh/d", budget),
                onMinus = { budget = (budget - 1.0).coerceAtLeast(0.0) },
                onPlus = { budget = (budget + 1.0).coerceAtMost(100.0) },
            )
            ConfigMultiEntityPicker("Energy / Power sensors", entityIds, energySensors) { entityIds = it }
        }
        return
    }

    ConfigEditorModal(
        title = "Share-House & Sub-Meter Split",
        subtitle = "Shared laundry queues & per-zone daily kWh / cost tracking.",
        onDismiss = onClose,
        onSave = { onSave(draft); onClose() },
    ) {
        ConfigToggleRow("Enable shared-living queues & split", checked = draft.enabled) {
            draft = draft.copy(enabled = it)
        }
        ConfigSectionHeader("Sub-Meter Groups (${draft.subMeters.size})")
        draft.subMeters.forEach { grp ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                    .clickable { editingGroup = grp }.padding(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(grp.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text("${grp.entityIds.size} sensors · budget ${if (grp.dailyBudget > 0) "${grp.dailyBudget} kWh/d" else "Off"}", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                }
                Box(Modifier.size(30.dp).clip(CircleShape).clickable { draft = draft.copy(subMeters = draft.subMeters.filterNot { it.id == grp.id }) }, contentAlignment = Alignment.Center) {
                    MdiIcon("delete-outline", Color(0xFFD93832), Modifier.size(16.dp))
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.14f)).clickable {
                editingGroup = SubMeterGroup(id = "sub_${System.currentTimeMillis()}", name = "Granny Flat")
            }.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text("+ Add Sub-Meter Group", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.accent) }
    }
}

/* -------------------------------------------------------------------------- */
/* 7. CHOREOGRAPHY, LIFE EVENTS & FRIDGE BOARD TODO CONFIG                    */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChoreographyAndLivingEditorDialog(
    initialChoreography: ChoreographyConfig,
    initialLifeEvents: LifeEventModesConfig,
    initialFridge: FridgeBoardConfig,
    entities: Map<String, Entity>,
    areas: List<Area>,
    onSave: (ChoreographyConfig, LifeEventModesConfig, FridgeBoardConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var choreo by remember(initialChoreography) { mutableStateOf(initialChoreography) }
    var life by remember(initialLifeEvents) { mutableStateOf(initialLifeEvents) }
    var fridge by remember(initialFridge) { mutableStateOf(initialFridge) }

    val players = remember(entities) { entities.values.filter { it.domain == "media_player" }.sortedBy { it.name.lowercase() } }
    val lights = remember(entities) { entities.values.filter { it.domain == "light" }.sortedBy { it.name.lowercase() } }
    val switches = remember(entities) { entities.values.filter { it.domain == "switch" || it.domain == "light" }.sortedBy { it.name.lowercase() } }
    val cameras = remember(entities) { entities.values.filter { it.domain == "camera" }.sortedBy { it.name.lowercase() } }
    val sensors = remember(entities) {
        entities.values.filter { it.domain in setOf("binary_sensor", "event", "button") }.sortedBy { it.name.lowercase() }
    }
    val todos = remember(entities) { entities.values.filter { it.domain == "todo" }.sortedBy { it.name.lowercase() } }

    ConfigEditorModal(
        title = "Choreography & Scene Entities",
        subtitle = "Movie lighting, TV doorbell PiP, Focus Call, and Kitchen Fridge todo list.",
        onDismiss = onClose,
        onSave = { onSave(choreo, life, fridge); onClose() },
    ) {
        ConfigSectionHeader("Movie Night Dim & Pause Glow")
        ConfigToggleRow("Enable automatic Movie Dim & Pause pathway", checked = choreo.movieDimEnabled) {
            choreo = choreo.copy(movieDimEnabled = it)
        }
        ConfigSingleEntityPicker("Living room / theatre TV or player", choreo.movieMediaPlayerId, players, "Auto-detect first active TV") {
            choreo = choreo.copy(movieMediaPlayerId = it)
        }
        if (areas.isNotEmpty()) {
            Text("Room to dim during playback", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                areas.take(16).forEach { area ->
                    val sel = choreo.movieAreaId == area.id
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).clickable { choreo = choreo.copy(movieAreaId = if (sel) "" else area.id) }.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) { Text(area.name, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = if (sel) Color.White else t.ink) }
                }
            }
        }
        ConfigStepperRow(
            label = "Playback dim brightness",
            valueText = "${choreo.movieDimBrightnessPct}%",
            onMinus = { choreo = choreo.copy(movieDimBrightnessPct = (choreo.movieDimBrightnessPct - 5).coerceAtLeast(5)) },
            onPlus = { choreo = choreo.copy(movieDimBrightnessPct = (choreo.movieDimBrightnessPct + 5).coerceAtMost(60)) },
        )
        ConfigStepperRow(
            label = "Pause pathway brightness",
            valueText = "${choreo.pausePathwayBrightnessPct}%",
            onMinus = { choreo = choreo.copy(pausePathwayBrightnessPct = (choreo.pausePathwayBrightnessPct - 5).coerceAtLeast(10)) },
            onPlus = { choreo = choreo.copy(pausePathwayBrightnessPct = (choreo.pausePathwayBrightnessPct + 5).coerceAtMost(80)) },
        )

        ConfigSectionHeader("Google TV Doorbell PiP")
        ConfigToggleRow("Show Doorbell Picture-in-Picture on Android/Google TV", checked = choreo.tvDoorbellPipEnabled) {
            choreo = choreo.copy(tvDoorbellPipEnabled = it)
        }
        ConfigSingleEntityPicker("TV PiP Doorbell camera", choreo.tvPipCameraEntityId, cameras, "Use default doorbell camera") {
            choreo = choreo.copy(tvPipCameraEntityId = it)
        }
        ConfigMultiEntityPicker("TV PiP trigger sensors / buttons", choreo.tvPipTriggerEntityIds, sensors) {
            choreo = choreo.copy(tvPipTriggerEntityIds = it)
        }

        ConfigSectionHeader("Life Events & Focus Mode")
        ConfigToggleRow("Auto-detect severe weather / storm mode", checked = life.stormAutoDetect) {
            life = life.copy(stormAutoDetect = it)
        }
        ConfigSingleEntityPicker("Focus / Work Call desk plug", life.focusOfficePlugId, switches, "Optional desk switch") {
            life = life.copy(focusOfficePlugId = it)
        }
        ConfigSingleEntityPicker("On-Air hallway/desk light", life.focusOnAirLightId, lights, "Optional status light") {
            life = life.copy(focusOnAirLightId = it)
        }

        ConfigSectionHeader("Kitchen Fridge Board")
        ConfigSingleEntityPicker("Shopping list", fridge.todoEntityId, todos, "Auto-detect shopping/grocery list") {
            fridge = fridge.copy(todoEntityId = it)
        }
    }
}

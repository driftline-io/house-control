package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.BatonConfig
import com.houseconsole.app.core.ClimateIntelligence
import com.houseconsole.app.core.HouseholdBaton
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.KidRoutine
import com.houseconsole.app.core.PetGuardianConfig
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import kotlin.math.roundToInt

private val HL_EMERALD = Color(0xFF119B67)
private val HL_CORAL = Color(0xFFD93832)
private val HL_COOL = Color(0xFF5B8DEF)
private val HL_TEAL = Color(0xFF14B8A6)
private val HL_INDIGO = Color(0xFF6366F1)

/* -------------------------------------------------------------------------- */
/* #2 PASS THE BATON — SHARED HOUSEHOLD MICRO-STATES                          */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PassTheBatonCard(
    statuses: List<HouseholdLivingEngine.BatonStatus>,
    nudgesSnoozedUntilMs: Long,
    nowMs: Long = clockMinute(),
    onToggleBaton: (HouseholdLivingEngine.BatonStatus) -> Unit,
    onSnoozeNudges: () -> Unit,
    onManage: (() -> Unit)? = null,
) {
    if (statuses.isEmpty()) return
    val t = LocalWc.current
    val overdueCount = statuses.count { it.isOverdue }; val doneCount = statuses.count { it.isDone }
    val snoozed = nudgesSnoozedUntilMs > nowMs; val tint = if (overdueCount > 0) WcTokens.Amber else HL_EMERALD
    var showCareLog by remember { mutableStateOf(false) }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = if (t.dark) 0.18f else 0.12f)), contentAlignment = Alignment.Center) {
                MdiIcon("check-circle", tint, Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "HOUSEHOLD CHECK-OFFS",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = tint,
                )
                Text(
                    "$doneCount of ${statuses.size} done" + if (snoozed) " · Nudges snoozed" else "",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = t.inkMuted,
                )
            }
            if (overdueCount > 0 || snoozed) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(onClick = onSnoozeNudges)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        if (snoozed) "Unsnooze" else "Snooze 1h",
                        style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).clickable { showCareLog = true }.padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text("Log", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted)
            }
            if (onManage != null) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).clickable(onClick = onManage).padding(horizontal = 10.dp, vertical = 5.dp)) {
                    Text("Edit", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted)
                }
            }
        }
        if (showCareLog) CareLogDialog(remember(statuses, nowMs) { com.houseconsole.app.core.HouseholdDFeatures.buildCareLog(statuses.map { it.baton }, nowMs) }) { showCareLog = false }
        Spacer(Modifier.height(12.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            statuses.forEach { st ->
                val accent = when {
                    st.isDone -> HL_EMERALD
                    st.isOverdue -> WcTokens.Amber
                    else -> t.inkMuted
                }
                val bg = when {
                    st.isDone -> HL_EMERALD.copy(alpha = if (t.dark) 0.16f else 0.11f)
                    st.isOverdue -> WcTokens.Amber.copy(alpha = if (t.dark) 0.18f else 0.12f)
                    else -> t.sunken
                }
                val bd = when {
                    st.isDone -> HL_EMERALD.copy(alpha = 0.36f)
                    st.isOverdue -> WcTokens.Amber.copy(alpha = 0.42f)
                    else -> t.border
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(bg)
                        .border(1.dp, bd, RoundedCornerShape(14.dp))
                        .clickable { onToggleBaton(st) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(
                        if (st.isDone) "check-circle" else st.baton.icon.ifBlank { "check-circle" },
                        accent,
                        Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(
                            st.baton.title,
                            style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                        )
                        Text(
                            st.subtitle,
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = if (st.isOverdue || st.isDone) accent else t.inkMuted,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BatonManagerDialog(
    config: BatonConfig,
    onSave: (BatonConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var batons by remember(config) { mutableStateOf(config.batons) }
    var newTitle by remember { mutableStateOf("") }
    var newSchedule by remember { mutableStateOf("daily") }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Pass the Baton · Check-Offs", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text("Shared auto-resetting check-offs synced across every phone, tablet & watch.", style = WcType.bodySm, color = t.inkMuted)
            Spacer(Modifier.height(12.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (batons.isEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(HL_EMERALD.copy(alpha = if (t.dark) 0.16f else 0.10f))
                            .border(1.dp, HL_EMERALD.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                            .clickable { batons = HouseholdLivingEngine.starterBatons() }
                            .padding(14.dp),
                    ) {
                        Text(
                            "+ Add Starter Pack (Feed Pets, Dishwasher, Meds, Bins, Plants)",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = HL_EMERALD,
                        )
                    }
                }
                batons.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(13.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(b.icon.ifBlank { "check-circle" }, t.accent, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(b.title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Resets: ${b.resetSchedule.replace('_', ' ')}",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).clickable { batons = batons.filterNot { it.id == b.id } },
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("delete-outline", HL_CORAL, Modifier.size(17.dp)) }
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    label = { Text("New check-off (e.g. Feed Cat, Lock Shed)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("daily" to "Daily", "twice_daily" to "2× Day", "weekly" to "Weekly", "manual" to "Manual").forEach { (k, lbl) ->
                        val sel = newSchedule == k
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(10.dp))
                                .clickable { newSchedule = k }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.accent else t.inkMuted)
                        }
                    }
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .clickable {
                            val clean = newTitle.trim()
                            if (clean.isNotBlank()) {
                                batons = batons + HouseholdBaton(
                                    id = "baton_${System.currentTimeMillis()}",
                                    title = clean,
                                    icon = "check-circle",
                                    resetSchedule = newSchedule,
                                )
                                newTitle = ""
                            }
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+ Add Check-Off", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.accent)
                    .clickable {
                        onSave(config.copy(batons = batons))
                        onClose()
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Save Check-Offs", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #3 PRE-FLIGHT LEAVING CHECK & SPLIT-ARRIVAL DIALOG                         */
/* -------------------------------------------------------------------------- */

@Composable
fun PreFlightLeavingDialog(
    report: HouseholdLivingEngine.PreFlightReport,
    arrivalPlan: HouseholdLivingEngine.ArrivalPlan,
    onFixItem: (HouseholdLivingEngine.PreFlightItem) -> Unit,
    onFixAll: () -> Unit,
    onTestArrival: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                        .background((if (report.allClear) HL_EMERALD else WcTokens.Amber).copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon(if (report.allClear) "check-circle" else "rocket-launch", if (report.allClear) HL_EMERALD else WcTokens.Amber, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("PRE-FLIGHT CHECK", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                    Text(report.headline, style = WcType.headlineSm.copy(fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                    MdiIcon("close", t.ink, Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.height(14.dp))

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (report.allClear) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(HL_EMERALD.copy(alpha = if (t.dark) 0.16f else 0.10f))
                            .border(1.dp, HL_EMERALD.copy(alpha = 0.32f), RoundedCornerShape(16.dp))
                            .padding(16.dp),
                    ) {
                        Text(
                            "Doors locked, heat plugs safe, no forgotten lights or climate zones. You're good to head out.",
                            style = WcType.bodySm,
                            color = t.ink,
                        )
                    }
                } else {
                    report.items.forEach { item ->
                        val col = if (item.severity == "warn") WcTokens.Amber else HL_COOL
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(t.sunken)
                                .border(1.dp, t.border, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon(item.icon, col, Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.title, style = WcType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text(item.detail, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (item.fixLabel != null && item.fixCalls.isNotEmpty()) {
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(col.copy(alpha = if (t.dark) 0.22f else 0.14f))
                                        .border(1.dp, col.copy(alpha = 0.45f), RoundedCornerShape(50))
                                        .clickable { onFixItem(item) }
                                        .padding(horizontal = 11.dp, vertical = 6.dp),
                                ) {
                                    Text(item.fixLabel, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = col)
                                }
                            }
                        }
                    }
                }

                if (arrivalPlan.calls.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .clickable(onClick = onTestArrival)
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(if (arrivalPlan.isQuietLateArrival) "weather-night" else "home-variant", HL_INDIGO, Modifier.size(19.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Split-Arrival Lighting Ready", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(arrivalPlan.label, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Text("Run", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = HL_INDIGO)
                    }
                }
            }

            if (report.allFixCalls.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(WcTokens.Amber)
                        .clickable {
                            onFixAll()
                            onClose()
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "Fix All & Lock Up (${report.allFixCalls.size} actions)",
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #4 PET THERMAL & ALONE-AT-HOME SAFETY GUARDIAN CARD                        */
/* -------------------------------------------------------------------------- */

@Composable
fun PetGuardianCard(
    status: HouseholdLivingEngine.PetGuardianStatus,
    onRecover: () -> Unit,
    onToggleManualArm: () -> Unit,
    onPeekCamera: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val isAlert = status.alertState == HouseholdLivingEngine.PetAlertState.TOO_HOT ||
        status.alertState == HouseholdLivingEngine.PetAlertState.TOO_COLD
    val accent = when (status.alertState) {
        HouseholdLivingEngine.PetAlertState.TOO_HOT -> HL_CORAL
        HouseholdLivingEngine.PetAlertState.TOO_COLD -> HL_COOL
        HouseholdLivingEngine.PetAlertState.NEEDS_SUNSET_LIGHT -> WcTokens.Amber
        HouseholdLivingEngine.PetAlertState.SAFE -> if (status.armed) HL_EMERALD else t.inkMuted
    }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (isAlert) "shield-alert" else "shield-home", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (status.armed) "PET GUARDIAN · ARMED" else "PET GUARDIAN",
                    style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                )
                Text(status.headline, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                Text(status.detail, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted, maxLines = 2)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (status.recoveryLabel != null && status.recoveryCalls.isNotEmpty()) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(accent)
                            .clickable(onClick = onRecover)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(status.recoveryLabel, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                } else {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(onClick = onToggleManualArm)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (status.armed) "Disarm" else "Arm Now",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (status.cameraEntityId != null && onPeekCamera != null) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { onPeekCamera(status.cameraEntityId) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            MdiIcon("cctv", t.inkMuted, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Peek", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #7 KIDS' VISUAL MORNING & BEDTIME LAUNCHPAD CARD                           */
/* -------------------------------------------------------------------------- */

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KidRoutineCard(
    status: HouseholdLivingEngine.KidRoutineStatus,
    onToggleStep: (stepId: String) -> Unit,
    onTriggerReward: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val isMorning = status.routine.kind == "morning"
    val accent = when {
        status.allDone -> HL_EMERALD
        isMorning -> WcTokens.Amber
        else -> HL_INDIGO
    }

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (t.dark) 0.18f else 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                MdiIcon(if (isMorning) "weather-sunny" else "weather-night", accent, Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    status.routine.name.uppercase(),
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                    color = accent,
                )
                val timeDesc = when {
                    status.allDone -> status.routine.rewardTitle.ifBlank { "All done!" }
                    status.minutesToTarget > 0 -> "${status.minutesToTarget}m until ${status.routine.targetTimeHhMm}"
                    else -> "Target time ${status.routine.targetTimeHhMm}"
                }
                Text(
                    timeDesc + (status.weatherHint?.let { " · $it" }.orEmpty()),
                    style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                    color = t.ink,
                )
            }
            if (status.routine.streakDays > 0) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.16f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text("${status.routine.streakDays}d streak", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold), color = accent)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        // Visual progress bar
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(t.sunken)) {
            Box(
                Modifier
                    .fillMaxWidth(status.progress.coerceIn(0f, 1f))
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(accent),
            )
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            status.steps.forEach { st ->
                val bg = if (st.isDone) HL_EMERALD.copy(alpha = if (t.dark) 0.18f else 0.12f) else t.sunken
                val bd = if (st.isDone) HL_EMERALD.copy(alpha = 0.40f) else t.border
                Row(
                    Modifier
                        .clip(RoundedCornerShape(13.dp))
                        .background(bg)
                        .border(1.dp, bd, RoundedCornerShape(13.dp))
                        .clickable { onToggleStep(st.step.id) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(if (st.isDone) "check-circle" else st.step.icon.ifBlank { "check-circle" }, if (st.isDone) HL_EMERALD else t.inkMuted, Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        st.step.title + if (st.autoTicked) " · Auto" else "",
                        style = WcType.bodySm.copy(fontSize = 13.sp, fontWeight = if (st.isDone) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (st.isDone) HL_EMERALD else t.ink,
                    )
                }
            }
        }
        if (status.allDone && status.routine.rewardEntityId.isNotBlank() && onTriggerReward != null) {
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(HL_EMERALD)
                    .clickable(onClick = onTriggerReward)
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Unlock Reward: ${status.routine.rewardTitle.ifBlank { "Trigger" }}",
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                )
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* #5 ADAPTIVE INTERFACE MODES (SIMPLE COMPANION & SENIOR HIGH-CONTRAST)      */
/* -------------------------------------------------------------------------- */

@Composable
fun AdaptiveHomeScreen(
    mode: String, // "simple" | "senior"
    homeName: String,
    weatherCond: String?,
    weatherTemp: Double?,
    summaries: List<AreaSummary>,
    entities: Map<String, Entity>,
    batonStatuses: List<HouseholdLivingEngine.BatonStatus>,
    canSwitchBackToStandard: Boolean,
    onSwitchToStandard: () -> Unit,
    onToggleLightGroup: (AreaSummary) -> Unit,
    onAllLightsOff: () -> Unit,
    onAllClimateOff: () -> Unit,
    onOpenArea: (String) -> Unit,
    onOpenClimate: (String) -> Unit,
    onAdjustClimateTemp: (String, Double) -> Unit,
    onToggleBaton: (HouseholdLivingEngine.BatonStatus) -> Unit,
    onOpenPreFlight: () -> Unit,
    onOpenGuestGuide: () -> Unit,
    onCallFamily: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val t = LocalWc.current
    val isSenior = mode == AppConfig.UI_MODE_SENIOR
    val climates = remember(entities) {
        entities.values.filter { it.domain == "climate" && it.available && !ClimateRules.isVehicle(it.id) }.sortedBy { it.name.lowercase() }
    }
    val playing = remember(entities) {
        entities.values.firstOrNull { it.domain == "media_player" && it.state == "playing" }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(t.canvas)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (isSenior) 16.dp else 14.dp),
    ) {
        item(key = "adapt_hdr") {
            Row(Modifier.rise().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        homeName,
                        style = WcType.headlineMd.copy(
                            fontSize = if (isSenior) 28.sp else 24.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val tempStr = weatherTemp?.let { "${it.roundToInt()}°" } ?: ""
                    val sub = listOfNotNull(
                        if (isSenior) "Senior Large Mode" else "Simple Companion",
                        tempStr.takeIf { it.isNotBlank() },
                        weatherCond?.takeIf { it.isNotBlank() && it !in setOf("unknown", "unavailable") }?.replaceFirstChar(Char::uppercase),
                    ).joinToString(" · ")
                    Text(
                        sub,
                        style = WcType.body.copy(fontSize = if (isSenior) 16.sp else 13.5.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (canSwitchBackToStandard) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface)
                            .border(1.5.dp, t.border, RoundedCornerShape(50))
                            .clickable(onClick = onSwitchToStandard)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            "Full View",
                            style = WcType.bodySm.copy(fontSize = if (isSenior) 14.sp else 12.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                } else {
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier
                        .size(if (isSenior) 50.dp else 42.dp)
                        .clip(CircleShape)
                        .background(t.surface)
                        .border(1.5.dp, t.border, CircleShape)
                        .clickable(onClick = onOpenSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("cog", t.ink, Modifier.size(if (isSenior) 24.dp else 20.dp))
                }
            }
        }

        // Senior Mode prominent 1-tap Call Family / Intercom SOS button
        if (isSenior) {
            item(key = "senior_call_family") {
                Row(
                    Modifier
                        .rise()
                        .fillMaxWidth()
                        .height(84.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(HL_CORAL)
                        .clickable(onClick = onCallFamily)
                        .padding(horizontal = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("bullhorn", Color.White, Modifier.size(34.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Call Family", style = WcType.headlineSm.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold), color = Color.White)
                        Text("Send voice alert to family devices", style = WcType.body.copy(fontSize = 15.sp), color = Color.White.copy(alpha = 0.9f))
                    }
                }
            }
        }

        // Quick Actions Row
        item(key = "adapt_quick") {
            val h = if (isSenior) 76.dp else 56.dp
            val txtSp = if (isSenior) 17.sp else 13.5.sp
            Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.weight(1f).height(h).clip(RoundedCornerShape(18.dp))
                        .background(WcTokens.Amber.copy(alpha = if (t.dark) 0.22f else 0.14f))
                        .border(if (isSenior) 2.dp else 1.dp, WcTokens.Amber.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                        .clickable(onClick = onAllLightsOff)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("All Lights OFF", style = WcType.body.copy(fontSize = txtSp, fontWeight = FontWeight.Bold), color = if (t.dark) WcTokens.Amber else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier.weight(1f).height(h).clip(RoundedCornerShape(18.dp))
                        .background(HL_COOL.copy(alpha = if (t.dark) 0.22f else 0.14f))
                        .border(if (isSenior) 2.dp else 1.dp, HL_COOL.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                        .clickable(onClick = onAllClimateOff)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("All AC OFF", style = WcType.body.copy(fontSize = txtSp, fontWeight = FontWeight.Bold), color = if (t.dark) HL_COOL else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!isSenior) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.rise().fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(16.dp))
                            .background(t.surface).border(1.dp, t.border, RoundedCornerShape(16.dp))
                            .clickable(onClick = onOpenPreFlight)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Leaving Check", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(
                        Modifier.weight(1f).heightIn(min = 50.dp).clip(RoundedCornerShape(16.dp))
                            .background(t.surface).border(1.dp, t.border, RoundedCornerShape(16.dp))
                            .clickable(onClick = onOpenGuestGuide)
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("House Guide & Wi-Fi", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        // Daily Meds / Check-Offs in Large Print
        if (batonStatuses.isNotEmpty()) {
            item(key = "adapt_batons") {
                Column(Modifier.rise(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        if (isSenior) "DAILY CHECK-IN & MEDS" else "CHECK-OFFS",
                        style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                        color = t.inkMuted,
                    )
                    batonStatuses.take(if (isSenior) 3 else 6).forEach { st ->
                        val col = if (st.isDone) HL_EMERALD else WcTokens.Amber
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = if (isSenior) 78.dp else 56.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(col.copy(alpha = if (t.dark) 0.18f else 0.11f))
                                .border(if (isSenior) 2.dp else 1.dp, col.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                                .clickable { onToggleBaton(st) }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon(if (st.isDone) "check-circle" else st.baton.icon.ifBlank { "check-circle" }, col, Modifier.size(if (isSenior) 30.dp else 22.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(st.baton.title, style = WcType.body.copy(fontSize = if (isSenior) 19.sp else 15.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(st.subtitle, style = WcType.bodySm.copy(fontSize = if (isSenior) 14.sp else 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (st.isDone) "DONE" else "TAP TO MARK",
                                style = WcType.label.copy(fontSize = if (isSenior) 13.sp else 11.sp, fontWeight = FontWeight.Bold),
                                color = col,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        // Rooms — Big Plain-English ON/OFF Light Tiles
        val lightRooms = summaries.filter { it.lights > 0 }
        if (lightRooms.isNotEmpty()) {
            item(key = "adapt_rooms_hdr") {
                Text(
                    "ROOMS & LIGHTS",
                    style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                    color = t.inkMuted,
                    modifier = Modifier.rise(),
                )
            }
            items(lightRooms.take(if (isSenior) 6 else 12), key = { "ar_${it.area.id}" }) { s ->
                val isOn = s.lightsOn > 0
                Row(
                    Modifier
                        .rise()
                        .fillMaxWidth()
                        .heightIn(min = if (isSenior) 82.dp else 64.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(t.surface)
                        .border(if (isSenior) 2.dp else 1.dp, if (isOn) WcTokens.Amber.copy(alpha = 0.55f) else t.border, RoundedCornerShape(20.dp))
                        .clickable { if (isSenior) onToggleLightGroup(s) else onOpenArea(s.area.id) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(if (isOn) "lightbulb-on" else "lightbulb-outline", if (isOn) WcTokens.Amber else t.inkMuted, Modifier.size(if (isSenior) 30.dp else 22.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.area.name, style = WcType.body.copy(fontSize = if (isSenior) 19.sp else 16.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (isOn) "${s.lightsOn} of ${s.lights} lights ON" else "Lights OFF",
                            style = WcType.bodySm.copy(fontSize = if (isSenior) 14.sp else 12.5.sp),
                            color = if (isOn) WcTokens.Amber else t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isOn) WcTokens.Amber else t.sunken)
                            .border(1.5.dp, if (isOn) Color.Transparent else t.border, RoundedCornerShape(14.dp))
                            .clickable { onToggleLightGroup(s) }
                            .padding(horizontal = if (isSenior) 16.dp else 14.dp, vertical = if (isSenior) 12.dp else 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isOn) "Turn OFF" else "Turn ON",
                            style = WcType.body.copy(fontSize = if (isSenior) 16.sp else 13.sp, fontWeight = FontWeight.Bold),
                            color = if (isOn) t.onLights else t.ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        // Climate — Large Plain-English +/- Controls
        if (climates.isNotEmpty()) {
            item(key = "adapt_clim_hdr") {
                Text(
                    "HEATING & COOLING",
                    style = WcType.label.copy(fontSize = if (isSenior) 14.sp else 11.5.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Bold),
                    color = t.inkMuted,
                    modifier = Modifier.rise(),
                )
            }
            items(climates.take(if (isSenior) 4 else 8), key = { "ac_${it.id}" }) { c ->
                val unitPrefs = LocalUnitPrefs.current
                val (minRaw, maxRaw, stepRaw) = com.houseconsole.app.core.HouseUnits.climateMinMaxStep(c, unitPrefs.haIsFahrenheit)
                val entityUnit = c.str("temperature_unit") ?: c.str("unit_of_measurement")
                val isEntityF = com.houseconsole.app.core.HouseUnits.isEntityFahrenheit(c, unitPrefs.haIsFahrenheit) || minRaw > 40.0 || maxRaw > 45.0
                val btnStep = if (isEntityF) stepRaw.coerceAtLeast(1.0) else stepRaw.coerceAtLeast(0.5)
                val cur = c.double("current_temperature")
                val target = c.double("temperature") ?: if (isEntityF) 72.0 else 22.0
                val targetDisplay = com.houseconsole.app.core.HouseUnits.formatEntityTemp(target, if (isEntityF) "°F" else entityUnit, unitPrefs, decimals = 0, includeUnit = true)
                val curDisplay = cur?.let {
                    com.houseconsole.app.core.HouseUnits.formatEntityTemp(it, if (isEntityF) "°F" else entityUnit, unitPrefs, decimals = 1, includeUnit = true)
                }
                val on = c.state != "off"
                Row(
                    Modifier
                        .rise()
                        .fillMaxWidth()
                        .heightIn(min = if (isSenior) 84.dp else 66.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(t.surface)
                        .border(if (isSenior) 2.dp else 1.dp, if (on) HL_COOL.copy(alpha = 0.55f) else t.border, RoundedCornerShape(20.dp))
                        .clickable { onOpenClimate(c.id) }
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(c.name, style = WcType.body.copy(fontSize = if (isSenior) 19.sp else 16.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${ClimateRules.label(c.state)} · Target $targetDisplay" + (curDisplay?.let { " (Now $it)" }.orEmpty()),
                            style = WcType.bodySm.copy(fontSize = if (isSenior) 14.sp else 12.5.sp),
                            color = if (on) HL_COOL else t.inkMuted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(if (isSenior) 48.dp else 40.dp).clip(CircleShape).background(t.sunken).border(1.5.dp, t.border, CircleShape)
                                .clickable { onAdjustClimateTemp(c.id, (target - btnStep).coerceAtLeast(minRaw)) },
                            contentAlignment = Alignment.Center,
                        ) { Text("−", style = WcType.headlineSm.copy(fontSize = if (isSenior) 24.sp else 20.sp), color = t.ink) }
                        Box(
                            Modifier.size(if (isSenior) 48.dp else 40.dp).clip(CircleShape).background(t.sunken).border(1.5.dp, t.border, CircleShape)
                                .clickable { onAdjustClimateTemp(c.id, (target + btnStep).coerceAtMost(maxRaw)) },
                            contentAlignment = Alignment.Center,
                        ) { Text("+", style = WcType.headlineSm.copy(fontSize = if (isSenior) 24.sp else 20.sp), color = t.ink) }
                    }
                }
            }
        }

        if (lightRooms.isEmpty() && climates.isEmpty() && batonStatuses.isEmpty() && playing == null) {
            item(key = "adapt_empty") {
                WcCard(padding = 24.dp) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        MdiIcon("home-outline", t.inkDim, Modifier.size(32.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("Nothing to control yet", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Rooms, lights, climate zones, and check-offs will appear here as soon as Home Assistant syncs.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (playing != null) {
            item(key = "adapt_media") {
                Row(
                    Modifier
                        .rise()
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(t.surface)
                        .border(1.5.dp, t.border, RoundedCornerShape(20.dp))
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("music-note", t.accent, Modifier.size(if (isSenior) 30.dp else 22.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(playing.str("media_title") ?: playing.name, style = WcType.body.copy(fontSize = if (isSenior) 19.sp else 15.sp, fontWeight = FontWeight.Bold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(playing.str("media_artist") ?: "Now Playing", style = WcType.bodySm.copy(fontSize = if (isSenior) 15.sp else 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

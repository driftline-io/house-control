package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.ActionableAlert
import com.houseconsole.app.core.AlertActionKind
import com.houseconsole.app.core.BatteryWatchEntry
import com.houseconsole.app.core.CapabilityStatus
import com.houseconsole.app.core.FrontDoorVisit
import com.houseconsole.app.core.GlanceAlertItem
import com.houseconsole.app.core.GlanceSeverity
import com.houseconsole.app.core.PowerBreakdownSummary
import com.houseconsole.app.core.PresenceRoutinePrompt
import com.houseconsole.app.core.SecurityReadinessReport
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.UpkeepTask
import com.houseconsole.app.core.WasteBin

/**
 * #4.3 Glanceable "Attention Needed" strip: shows only active exceptions so Overview stays calm.
 */
@Composable
fun AttentionNeededStrip(
    items: List<GlanceAlertItem>,
    onTapItem: (GlanceAlertItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val reduced = LocalReducedMotion.current
    AnimatedVisibility(
        visible = items.isNotEmpty(),
        enter = fadeIn(androidx.compose.animation.core.tween(if (reduced) Motion.MICRO_MS else Motion.BASE_MS)),
        exit = fadeOut(androidx.compose.animation.core.tween(Motion.MICRO_MS)),
        modifier = modifier,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { item ->
                val tone = when (item.severity) {
                    GlanceSeverity.CRITICAL -> Color(0xFFEF4444)
                    GlanceSeverity.WARNING -> Color(0xFFF59E0B)
                    GlanceSeverity.INFO -> t.accent
                    GlanceSeverity.CLEAR -> Color(0xFF22C55E)
                }
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(tone.copy(alpha = 0.14f))
                        .border(1.dp, tone.copy(alpha = 0.45f), RoundedCornerShape(50))
                        .clickable { onTapItem(item) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(item.icon, tone, Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${item.title} · ${item.subtitle}",
                        style = WcType.label.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                        color = t.ink,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * #3.1 / #4.1 / #7.1 Unified "Home Today" Household Health surface combining Security Readiness,
 * Waste Collection, Low-Battery Watch, Maintenance Log, and Front Door Visits.
 */
@Composable
fun HouseholdReadyCheckSection(
    securityReport: SecurityReadinessReport,
    wasteBins: List<WasteBin>,
    lowBatteries: List<BatteryWatchEntry>,
    upkeepTasks: List<UpkeepTask>,
    visits: List<FrontDoorVisit>,
    onUpdateUpkeep: (List<UpkeepTask>) -> Unit,
    onActionSecurity: ((SecuritySensorSnapshot) -> Unit)? = null,
    onMapWasteSensors: (() -> Unit)? = null,
    alerts: List<ActionableAlert> = emptyList(),
    onAlertAction: (ActionableAlert, AlertActionKind) -> Unit = { _, _ -> },
    energySummary: PowerBreakdownSummary? = null,
    energyRatePerKwh: Double = 0.30,
    routinePrompts: List<PresenceRoutinePrompt> = emptyList(),
    onAcceptRoutine: (PresenceRoutinePrompt) -> Unit = {},
    onDismissRoutine: (PresenceRoutinePrompt) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PresenceRoutinePromptCard(routinePrompts, onAcceptRoutine, onDismissRoutine)
        ActionableAlertCenterCard(alerts, onAlertAction)
        SecurityReadinessCard(report = securityReport, onActionItem = onActionSecurity)
        if (energySummary != null) {
            RoomEnergyInsightsCard(energySummary, ratePerKwh = energyRatePerKwh)
        }
        if (wasteBins.isNotEmpty() || onMapWasteSensors != null) {
            WasteCollectionCard(bins = wasteBins, onMapSensors = onMapWasteSensors)
        }
        if (lowBatteries.isNotEmpty()) {
            LowBatteryWatchCard(entries = lowBatteries)
        }
        MaintenanceLogCard(tasks = upkeepTasks, onUpdateTasks = onUpdateUpkeep)
        if (visits.isNotEmpty()) {
            FrontDoorVisitsCard(visits = visits)
        }
    }
}

/** #2.5 Compact diagnostics card showing live Runtime Capability Registry statuses. */
@Composable
fun RuntimeCapabilitiesCard(items: List<CapabilityStatus>) {
    val t = LocalWc.current
    WcCard(padding = 18.dp) {
        Text("SYSTEM CAPABILITIES", style = WcType.label.copy(fontSize = 12.sp), color = t.inkMuted)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { cap ->
                val tone = if (cap.enabled) Color(0xFF22C55E) else t.inkDim
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (cap.enabled) "●" else "○",
                        color = tone,
                        fontSize = 11.sp,
                        modifier = Modifier.width(16.dp),
                    )
                    Text(
                        cap.label,
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                        color = t.ink,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        cap.summary,
                        style = WcType.label.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum"),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
            }
        }
    }
}

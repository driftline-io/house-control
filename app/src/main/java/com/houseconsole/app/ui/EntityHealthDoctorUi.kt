package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityDoctorAdapter
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.EntityHealthDoctor

/**
 * Read-only Entity Health & Setup Doctor presentation + explicit per-fix confirmation prompt.
 * Never mutates config automatically.
 */
@Composable
fun EntityHealthDoctorSection(
    report: EntityHealthDoctor.HealthDoctorReport,
    onConfirmApplyPatch: ((EntityHealthDoctor.DoctorPatch) -> Unit)? = null,
) {
    val t = LocalWc.current
    var pendingPatch by remember { mutableStateOf<EntityHealthDoctor.DoctorPatch?>(null) }

    pendingPatch?.let { patch ->
        AlertDialog(
            onDismissRequest = { pendingPatch = null },
            title = { Text("Apply Entity Replacement?") },
            text = {
                Text(
                    "Replace missing '${patch.fromEntityId}' in ${patch.slotLabel} with '${patch.toEntityId}' (${patch.candidateName})? (${patch.reason})",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onConfirmApplyPatch?.invoke(patch)
                        pendingPatch = null
                    },
                ) { Text("Apply Fix") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPatch = null }) { Text("Cancel") }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Build, null, tint = t.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "SETUP DOCTOR (${report.scannedRefs} ${if (report.scannedRefs == 1) "ENTITY" else "ENTITIES"} CHECKED)",
                style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.8.sp),
                color = t.accent,
            )
        }
        if (report.totalIssues == 0) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF119B67), modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("All ${report.scannedRefs} configured entity mappings are live and healthy.", style = WcType.bodySm, color = t.ink)
            }
        }
        if (report.missingIssues.isNotEmpty()) {
            report.missingIssues.forEach { issue ->
                DoctorIssueCard(
                    issue = issue,
                    icon = Icons.Filled.LinkOff,
                    tint = t.alert,
                    onReviewFix = issue.patch?.takeIf { onConfirmApplyPatch != null }?.let { p -> { pendingPatch = p } },
                )
            }
        }
        if (report.unavailableIssues.isNotEmpty()) {
            report.unavailableIssues.take(10).forEach { issue ->
                DoctorIssueCard(issue = issue, icon = Icons.Filled.WifiOff, tint = WcTokens.Amber, onReviewFix = null)
            }
        }
        if (report.unassignedAreaIssues.isNotEmpty()) {
            report.unassignedAreaIssues.take(8).forEach { issue ->
                DoctorIssueCard(issue = issue, icon = Icons.Filled.LocationOff, tint = t.inkMuted, onReviewFix = null)
            }
        }
    }
}

@Composable
private fun DoctorIssueCard(
    issue: EntityHealthDoctor.DoctorIssue,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onReviewFix: (() -> Unit)?,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(t.sunken)
            .border(1.dp, tint.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${issue.friendlyName} (${issue.category})", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(issue.detail, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (onReviewFix != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(50))
                    .background(t.accent)
                    .clickable(onClick = onReviewFix)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Review Fix", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.onAccent, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
fun SetupDoctorDialog(
    report: EntityHealthDoctor.HealthDoctorReport,
    onApplyPatch: (EntityHealthDoctor.DoctorPatch) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Setup Doctor", style = WcType.headlineSm, color = t.ink)
                        Text("Read-only scan of configured entities, rooms & rules", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp))
                    }
                }
                EntityHealthDoctorSection(report = report, onConfirmApplyPatch = onApplyPatch)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Done") }
                }
            }
        }
    }
}

@Composable
fun SetupDoctorIconAndModal(
    config: EntityConfig,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    onApplyConfig: (EntityConfig) -> Unit,
) {
    val t = LocalWc.current
    var open by remember { mutableStateOf(false) }
    val report = remember(config, entities, areaOf) {
        EntityDoctorAdapter.scan(config, entities, areaOf)
    }
    Box(
        Modifier.size(48.dp).clip(CircleShape).background(t.sunken).clickable { open = true },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Build, "Setup Doctor", tint = t.ink, modifier = Modifier.size(19.dp))
        if (report.totalIssues > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .clip(CircleShape)
                    .background(if (report.missingIssues.isNotEmpty()) t.alert else WcTokens.Amber)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    report.totalIssues.coerceAtMost(99).toString(),
                    style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
            }
        }
    }
    if (open) {
        SetupDoctorDialog(
            report = report,
            onApplyPatch = { patch -> onApplyConfig(EntityDoctorAdapter.applyPatch(config, patch)) },
            onClose = { open = false },
        )
    }
}

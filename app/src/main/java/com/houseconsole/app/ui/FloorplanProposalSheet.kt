package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import com.houseconsole.app.house
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.FloorplanProposalEngine
import com.houseconsole.app.core.FloorplanProposalEngine.FloorplanProposal
import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import java.io.File

/** Compact review bar shown above 2D floorplans when an AI/MCP draft proposal awaits review. */
@Composable
fun FloorplanProposalReviewBar(
    filesDir: File,
    onApplyPins: (List<com.houseconsole.app.core.FloorplanLayoutEngine.FloorplanPin>) -> Unit,
) {
    val t = LocalWc.current
    val ha = LocalContext.current.house.ha
    val isAdmin by ha.isAdmin.collectAsStateWithLifecycle()
    if (!isAdmin || ha.isRestrictedOrChildSession()) return
    val rev by FloorplanProposalEngine.revision.collectAsStateWithLifecycle()
    var proposal by remember(filesDir, rev) { mutableStateOf(FloorplanProposalEngine.loadProposal(filesDir)) }
    var open by remember { mutableStateOf(false) }
    val p = proposal ?: return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(t.accent.copy(alpha = if (t.dark) 0.18f else 0.10f))
            .border(1.dp, t.accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.WarningAmber, null, tint = t.accent, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(8.dp))
        Text("Review AI Floorplan Proposal (${p.rooms.size} rooms)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
        Text("Open", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent)
    }
    if (open) {
        FloorplanProposalSheet(
            proposal = p,
            onAccept = {
                onApplyPins(FloorplanProposalEngine.proposalToPins(p))
                FloorplanProposalEngine.clearProposal(filesDir)
                proposal = null
                open = false
            },
            onReject = {
                FloorplanProposalEngine.clearProposal(filesDir)
                proposal = null
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

/** Review sheet for draft AI/MCP floorplan proposals before mutating any live layout pins. */
@Composable
fun FloorplanProposalSheet(
    proposal: FloorplanProposal,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review Floorplan Proposal", style = WcType.headlineSm) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(proposal.summary.ifBlank { "Proposed room & device layout" }, style = WcType.bodySm, color = t.ink)
                Text("${proposal.rooms.size} rooms · ${proposal.deviceLinks.size} device links", style = WcType.label, color = t.inkMuted)
                if (proposal.uncertaintyNotes.isNotEmpty()) {
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.alert.copy(alpha = 0.12f)).border(1.dp, t.alert.copy(alpha = 0.3f), RoundedCornerShape(10.dp)).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.WarningAmber, null, tint = t.alert, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                            Text("Uncertainties to verify", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.alert)
                        }
                        proposal.uncertaintyNotes.forEach { n ->
                            Text("• $n", style = WcType.label.copy(fontSize = 10.5.sp), color = t.ink)
                        }
                    }
                }
                proposal.rooms.take(8).forEach { r ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(r.name.ifBlank { r.areaId }, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                        Text("${r.confidencePct}%", style = WcType.label, color = t.inkMuted)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text("Accept & Apply") } },
        dismissButton = { TextButton(onClick = onReject) { Text("Reject") } },
    )
}

/** Top-level TOFU TLS certificate review host (works during Setup Wizard and gates non-admins). */
@Composable
fun TlsPinHost(
    app: com.houseconsole.app.HouseApp,
    allowUnauthenticatedPin: Boolean,
    isHaAdmin: Boolean,
) {
    val pendingCert by app.tlsManager.pendingReview.collectAsStateWithLifecycle()
    val pins by app.tlsManager.pinStore.pins.collectAsStateWithLifecycle()
    val cert = pendingCert ?: return
    val canPin = allowUnauthenticatedPin || isHaAdmin
    if (!canPin) {
        AlertDialog(
            onDismissRequest = { app.tlsManager.dismissPendingPin() },
            title = { Text("Untrusted Server Certificate", style = WcType.headlineSm) },
            text = { Text("Ask a household admin to verify the certificate for ${cert.hostPort}.", style = WcType.bodySm) },
            confirmButton = { TextButton(onClick = { app.tlsManager.dismissPendingPin() }) { Text("Dismiss") } },
        )
        return
    }
    TlsPinReviewDialog(
        cert = cert,
        onTrustPin = {
            app.tlsManager.approvePendingPin(cert)
            app.ha.reconnect()
            val cfg = app.config.current
            if (cfg.musicAssistantEnabled && cfg.musicAssistantUrl.isNotBlank()) {
                app.musicAssistant.connectIfEnabled(true, cfg.musicAssistantUrl, cfg.partyJukeboxEnabled)
            }
        },
        onReject = { app.tlsManager.dismissPendingPin() },
        existingPin = pins[cert.hostPort],
    )
}

/** Explicit TOFU TLS certificate review & pinning dialog for self-signed/local HTTPS servers. */
@Composable
fun TlsPinReviewDialog(
    cert: TlsCertPin,
    onTrustPin: () -> Unit,
    onReject: () -> Unit,
    existingPin: TlsCertPin? = null,
) {
    val t = LocalWc.current
    val fp = CoreReliabilityAndRules.formatSha256Fingerprint(cert.sha256Hex)
    val changed = existingPin != null && !existingPin.sha256Hex.equals(cert.sha256Hex, ignoreCase = true)
    AlertDialog(
        onDismissRequest = onReject,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Security, null, tint = if (changed) t.alert else t.accent, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
                Text(if (changed) "Certificate Changed!" else "Trust Server Certificate?", style = WcType.headlineSm)
            }
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (changed) Text("WARNING: A different certificate was previously pinned for ${cert.hostPort}. Only re-pin if you intentionally renewed it.", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.alert)
                Text("Host: ${cert.hostPort}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                if (cert.subjectCn.isNotBlank()) Text("CN: ${cert.subjectCn}", style = WcType.bodySm, color = t.inkMuted)
                if (cert.issuerCn.isNotBlank()) Text("Issuer: ${cert.issuerCn}", style = WcType.bodySm, color = t.inkMuted)
                if (cert.sans.isNotEmpty()) Text("SANs: ${cert.sans.joinToString(", ")}", style = WcType.label, color = t.inkMuted)
                Text("SHA-256 fingerprint:", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.ink)
                Text(fp, style = WcType.label.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp), color = t.accent)
                Text("Pinning accepts ONLY this exact certificate for ${cert.hostPort}. If it ever changes, House Control blocks the connection and asks again.", style = WcType.label, color = t.inkDim)
            }
        },
        confirmButton = { TextButton(onClick = onTrustPin) { Text("Pin Certificate") } },
        dismissButton = { TextButton(onClick = onReject) { Text("Cancel") } },
    )
}

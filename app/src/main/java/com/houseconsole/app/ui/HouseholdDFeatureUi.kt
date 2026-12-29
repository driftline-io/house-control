package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.house

/** #22 Huge "Someone is coming" banner for Senior / Adaptive / Main screen. */
@Composable
fun SomeoneIsComingBanner(
    responderName: String,
    onDismiss: () -> Unit,
) {
    val emerald = Color(0xFF13A46D)
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(emerald)
            .clickable(onClick = onDismiss)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon("account-heart", Color.White, Modifier.size(28.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                "$responderName is coming!",
                style = WcType.headlineSm.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold),
                color = Color.White,
            )
            Text("Tap to dismiss", style = WcType.bodySm, color = Color.White.copy(alpha = 0.85f))
        }
    }
}

/** #23 "Why did this happen?" provenance dialog with optional HA causal chain & 1-tap rule stop. */
@Composable
fun WhyDidThisHappenDialog(
    explanation: HouseholdDFeatures.EntityExplanation,
    onStopFlow: ((String) -> Unit)?,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var remoteChain by androidx.compose.runtime.remember(explanation.entityId) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(explanation.entityId) {
        val ha = runCatching { with(ctx) { ctx.house }.ha }.getOrNull() ?: return@LaunchedEffect
        runCatching {
            ha.call(
                "house_control/explain_entity",
                kotlinx.serialization.json.JsonObject(
                    mapOf("entity_id" to kotlinx.serialization.json.JsonPrimitive(explanation.entityId)),
                ),
            )
        }.onSuccess { res ->
            val sum = ((res as? kotlinx.serialization.json.JsonObject)?.get("summary") as? kotlinx.serialization.json.JsonPrimitive)?.content
            if (!sum.isNullOrBlank() && sum != "No recorded cause chain yet." && sum != "Ledger unavailable") {
                remoteChain = sum
            }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Why is ${explanation.entityName} like this?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(explanation.summary, style = WcType.body, color = t.ink)
                remoteChain?.let { chain ->
                    Text("Causal chain: $chain", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        },
        confirmButton = {
            if (explanation.stopFlowId != null && onStopFlow != null) {
                TextButton(onClick = { onStopFlow(explanation.stopFlowId); onClose() }) {
                    Text("Stop \"${explanation.stopFlowName ?: "rule"}\"")
                }
            }
            TextButton(onClick = onClose) { Text("Close") }
        },
    )
}

/** #24 Double-dose warning dialog when logging meds/pet feeding within 4 hours. */
@Composable
fun CareLogDoubleDoseDialog(
    warning: HouseholdDFeatures.DoubleDoseWarning,
    onConfirmAnyway: () -> Unit,
    onCancel: () -> Unit,
) {
    val t = LocalWc.current
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Already done recently") },
        text = {
            Text(
                "${warning.lastActor} marked \"${warning.itemTitle}\" done ${warning.minutesAgo} min ago. Log it again anyway?",
                style = WcType.body,
                color = t.ink,
            )
        },
        confirmButton = { TextButton(onClick = onConfirmAnyway) { Text("Log Anyway") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** #27 "Who can see me" privacy summary dialog with 1-tap Stop Sharing button. */
@Composable
fun WhoCanSeeMeDialog(
    summary: HouseholdDFeatures.PrivacyVisibilitySummary,
    onStopSharingLocation: () -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Who Can See Me") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (summary.isLocationPaused) "Location sharing is paused."
                    else if (summary.locationSharedWith.isEmpty()) "No other family members can see your location."
                    else "Location visible to: ${summary.locationSharedWith.joinToString(", ")}",
                    style = WcType.bodySm,
                    color = t.ink,
                )
                Text(
                    if (summary.externalMapLookupsOn) "Public map lookups (road ETA / street names): Enabled"
                    else "Public map lookups: Off (stays inside Home Assistant)",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Text(
                    if (summary.aiGatewayOn) "Local MCP AI Gateway: Enabled" else "Local MCP AI Gateway: Off",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
        },
        confirmButton = {
            if (!summary.isLocationPaused) {
                TextButton(onClick = { onStopSharingLocation(); onClose() }) { Text("Stop Sharing Location") }
            }
            TextButton(onClick = onClose) { Text("Done") }
        },
    )
}

/** #30 Calm wall moment chip for Overview / Wall Tablet. */
@Composable
fun WallMomentStrip(
    moments: List<HouseholdDFeatures.WallMoment>,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val first = moments.firstOrNull() ?: return
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.accent.copy(alpha = 0.10f))
            .border(1.dp, t.accent.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(first.icon, t.accent, Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(first.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(first.subtitle, style = WcType.label, color = t.inkMuted)
        }
    }
}

@Composable
fun PartDOverlayDialogs(
    comingResponder: String?,
    onDismissComing: () -> Unit,
    sweepReceipt: com.houseconsole.app.core.SafetyAndTruthHelpers.SweepReceipt?,
    retryingSweep: Boolean = false,
    onRetrySweep: (List<com.houseconsole.app.core.ServiceCallSpec>) -> Unit,
    onDismissSweep: () -> Unit,
    explainEntityId: String?,
    entities: Map<String, com.houseconsole.app.ha.Entity>,
    brainLogs: List<com.houseconsole.app.assistant.AssistantLogEntry>,
    flows: List<com.houseconsole.app.core.HouseFlow>,
    onStopFlow: (String) -> Unit,
    onDismissExplain: () -> Unit,
    pendingDoubleDoseBaton: com.houseconsole.app.core.HouseholdLivingEngine.BatonStatus?,
    onConfirmDoubleDose: (com.houseconsole.app.core.HouseholdLivingEngine.BatonStatus) -> Unit,
    onDismissDoubleDose: () -> Unit,
) {
    if (comingResponder != null) SomeoneIsComingBanner(comingResponder, onDismissComing)
    sweepReceipt?.let { rec -> SweepReceiptDialog(rec, retryingSweep, onRetrySweep, onDismissSweep) }
    explainEntityId?.let { eid ->
        val exp = HouseholdDFeatures.explainEntityState(eid, entities, brainLogs, flows)
        WhyDidThisHappenDialog(exp, onStopFlow, onDismissExplain)
    }
    pendingDoubleDoseBaton?.let { bs ->
        HouseholdDFeatures.evaluateDoubleDose(bs.baton)?.let { warn ->
            CareLogDoubleDoseDialog(warn, { onConfirmDoubleDose(bs) }, onDismissDoubleDose)
        }
    }
}

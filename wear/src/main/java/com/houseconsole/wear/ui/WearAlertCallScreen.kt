package com.houseconsole.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.Text
import com.houseconsole.core.ha.CoreAlertCallsAndPairing
import com.houseconsole.core.ha.CoreAlertCallsAndPairing.AlertCallState
import com.houseconsole.wear.WearHouseApp
import com.houseconsole.wear.core.WearLiveState
import kotlinx.coroutines.launch

/** Compact wrist glance pill line (locks, timers, open doors — zero clutter). */
@Composable
fun WearWristGlanceStrip(locksUnlocked: Int, activeTimers: Int, onOpenSecurity: () -> Unit) {
    if (locksUnlocked <= 0 && activeTimers <= 0) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        if (locksUnlocked > 0) {
            CompactChip(
                onClick = onOpenSecurity,
                colors = ChipDefaults.chipColors(backgroundColor = WearColors.Coral.copy(alpha = 0.22f)),
                label = { Text("$locksUnlocked unlocked", fontSize = 9.5.sp, color = WearColors.Coral, maxLines = 1) },
            )
        }
        if (activeTimers > 0) {
            CompactChip(
                onClick = {},
                colors = ChipDefaults.chipColors(backgroundColor = WearColors.Gold.copy(alpha = 0.20f)),
                label = { Text("$activeTimers timer${if (activeTimers == 1) "" else "s"}", fontSize = 9.5.sp, color = WearColors.Gold, maxLines = 1) },
            )
        }
    }
}

/** Displays either an active coordinated HA Brain Alert Call or a legacy doorbell alert banner. */
@Composable
fun WearActiveAlertBanner(
    activeCall: CoreAlertCallsAndPairing.AlertCallSnapshot?,
    fallbackDoorbellLabel: String?,
    onOpenCall: (String) -> Unit,
    onOpenDoorbell: () -> Unit,
) {
    if (activeCall != null) {
        val status = if (activeCall.state == AlertCallState.RINGING) "Tap to answer"
        else CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(activeCall.state, activeCall.answeredByName)
        WearNavChip(
            label = activeCall.title,
            secondary = status,
            icon = Icons.Filled.Notifications,
            tint = if (activeCall.state == AlertCallState.ANSWERED) WearColors.Emerald else WearColors.Coral,
            onClick = { onOpenCall(activeCall.callId) },
        )
    } else if (fallbackDoorbellLabel != null) {
        WearNavChip(
            label = "Doorbell: $fallbackDoorbellLabel",
            secondary = "Tap for Quick Reply / Porch",
            icon = Icons.Filled.Notifications,
            tint = WearColors.Coral,
            onClick = onOpenDoorbell,
        )
    }
}

/** Full round-screen Coordinated Alert Call view for Wear OS. */
@Composable
fun WearAlertCallDetailScreen(
    app: WearHouseApp,
    live: WearLiveState,
    callId: String,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val call = live.haBrainState?.alertCalls?.active?.firstOrNull { it.callId == callId }

    WearListScaffold {
        if (call == null) {
            item { Text("Alert ended", color = WearColors.InkMuted, fontSize = 12.sp) }
            item { CompactChip(onClick = onBack, label = { Text("Back", fontSize = 11.sp) }) }
            return@WearListScaffold
        }
        item {
            Text(call.title, color = WearColors.Ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        item {
            val subtitle = if (call.state == AlertCallState.RINGING) call.body
            else CoreAlertCallsAndPairing.formatAnsweredElsewhereNotice(call.state, call.answeredByName)
            Text(subtitle, color = if (call.state == AlertCallState.ANSWERED) WearColors.Emerald else WearColors.InkMuted, fontSize = 11.sp, textAlign = TextAlign.Center, maxLines = 3)
        }
        if (call.state == AlertCallState.RINGING) {
            item {
                Chip(
                    onClick = {
                        scope.launch {
                            app.ha.answerAlertCall(call.callId).onSuccess { onToast("Answered") }.onFailure { onToast(it.message ?: "Failed") }
                        }
                    },
                    label = { Text("Answer", fontWeight = FontWeight.SemiBold) },
                    icon = { Icon(Icons.Filled.Call, null, modifier = Modifier.size(16.dp)) },
                    colors = ChipDefaults.chipColors(backgroundColor = WearColors.Emerald.copy(alpha = 0.25f), contentColor = WearColors.Ink),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = {
                        scope.launch {
                            app.ha.declineAlertCall(call.callId).onSuccess { onToast("Declined") }
                            onBack()
                        }
                    },
                    label = { Text("Decline") },
                    icon = { Icon(Icons.Filled.CallEnd, null, modifier = Modifier.size(16.dp)) },
                    colors = ChipDefaults.chipColors(backgroundColor = WearColors.Coral.copy(alpha = 0.25f), contentColor = WearColors.Ink),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            item {
                Chip(
                    onClick = {
                        scope.launch {
                            app.ha.hangupAlertCall(call.callId).onSuccess { onToast("Ended") }
                            onBack()
                        }
                    },
                    label = { Text("End Call") },
                    icon = { Icon(Icons.Filled.CallEnd, null, modifier = Modifier.size(16.dp)) },
                    colors = ChipDefaults.chipColors(backgroundColor = WearColors.Coral.copy(alpha = 0.25f), contentColor = WearColors.Ink),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (!live.isLockedDown && call.actions.isNotEmpty()) {
            call.actions.take(4).forEach { act ->
                item(key = "act_${act.id}") {
                    if (CoreAlertCallsAndPairing.isSensitiveAlertAction(act)) {
                        HoldToConfirmChip(
                            label = act.label,
                            secondaryLabel = "Hold to confirm",
                            icon = Icons.Filled.Notifications,
                            accent = WearColors.Gold,
                            onConfirmed = {
                                scope.launch {
                                    app.ha.runAlertAction(call.callId, act.id).onSuccess { onToast(act.label) }.onFailure { onToast(it.message ?: "Failed") }
                                }
                            },
                        )
                    } else {
                        WearNavChip(
                            label = act.label,
                            secondary = "Quick action",
                            icon = Icons.Filled.Notifications,
                            tint = WearColors.Sky,
                            onClick = {
                                scope.launch {
                                    app.ha.runAlertAction(call.callId, act.id).onSuccess { onToast(act.label) }.onFailure { onToast(it.message ?: "Failed") }
                                }
                            },
                        )
                    }
                }
            }
        }
        item {
            Spacer(Modifier.height(2.dp))
            CompactChip(onClick = onBack, label = { Text("Close", fontSize = 10.sp) })
        }
    }
}

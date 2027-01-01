package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.house
import com.houseconsole.app.kiosk.BoundedKeySet
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** #4 Dual-state connectivity banner: HA link loss vs WAN Internet outage while HA stays online. */
@Composable
internal fun WanAndHaStatusBanner(
    link: HaSocket.Link,
    hasEntities: Boolean,
    wanSnapshot: CoreVoiceAndProviderPolicy.WanSnapshot,
    wanMonitorEnabled: Boolean,
    onRetryHa: () -> Unit,
    modifier: Modifier = Modifier,
    haConnectedLocally: Boolean = true,
) {
    var haGraceElapsed by remember { mutableStateOf(false) }
    var lastOnlineAtMs by remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    val haDisconnected = link != HaSocket.Link.Online
    LaunchedEffect(haDisconnected, hasEntities) {
        if (!haDisconnected) {
            lastOnlineAtMs = System.currentTimeMillis()
            haGraceElapsed = false
        } else {
            delay(10_000L)
            haGraceElapsed = true
        }
    }
    val asOfClock = remember(lastOnlineAtMs) { SafetyAndTruthHelpers.formatClockHm(lastOnlineAtMs) }
    val banner = CoreVoiceAndProviderPolicy.formatLinkBanner(
        haOnline = !haDisconnected || !haGraceElapsed,
        haConnecting = link == HaSocket.Link.Connecting,
        wanState = wanSnapshot.state,
        wanMonitorEnabled = wanMonitorEnabled,
        dataAsOfClock = asOfClock,
        haConnectedLocally = haConnectedLocally,
    )
    var dismissedInfoText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(banner?.text, banner?.isWarning) {
        if (banner == null || banner.isWarning) dismissedInfoText = null
    }
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val visible = banner != null && hasEntities && (banner.isWarning || dismissedInfoText != banner.text)
    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxWidth(),
        enter = if (isStill) EnterTransition.None else fadeIn(tween(Motion.FAST_MS)) + expandVertically(tween(Motion.FAST_MS)),
        exit = if (isStill) ExitTransition.None else fadeOut(tween(Motion.LEAVE_MS)) + shrinkVertically(tween(Motion.LEAVE_MS)),
    ) {
        val b = banner ?: return@AnimatedVisibility
        val pillShape = RoundedCornerShape(50)
        val tint = if (b.isWarning) WcTokens.Amber else Color(0xFF0284C7)
        val bg = if (LocalWc.current.dark) Color(0xF022262E) else Color(0xF7FFFBEB)
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier
                    .shadow(8.dp, pillShape)
                    .clip(pillShape)
                    .background(bg)
                    .border(1.dp, tint.copy(alpha = 0.55f), pillShape)
                    .then(if (b.canRetryHa) Modifier.clickable(onClick = onRetryHa) else Modifier)
                    .padding(start = 16.dp, end = if (!b.canRetryHa && !b.isWarning) 8.dp else 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(b.text, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = tint)
                if (b.canRetryHa) {
                    Spacer(Modifier.width(10.dp))
                    Text("Retry", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = tint)
                } else if (!b.isWarning) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable { dismissedInfoText = b.text },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Dismiss connectivity notice", tint = tint, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }
}

/** #5 Watches new Sentinel Grafana transitions for admins: posts concise toast + optional device TTS. */
@Composable
internal fun SentinelNotificationEffect(
    isAdmin: Boolean,
    haBrainState: HouseControlProtocol.StateSnapshot?,
    sentinelAudioAlerts: Boolean,
    quietHoursActive: Boolean,
    intercomPlayer: IntercomPlaybackEngine,
    onActionInfo: (String) -> Unit,
) {
    val announcedKeys = remember { BoundedKeySet(maxSize = 128) }
    var seeded by remember { mutableStateOf(false) }
    val incidents = haBrainState?.sentinelIncidents.orEmpty()
    LaunchedEffect(isAdmin, incidents) {
        if (!isAdmin) return@LaunchedEffect
        if (!seeded) {
            incidents.forEach { announcedKeys.add("${it.id}:${it.status}:${it.updatedAtMs}") }
            seeded = true
            return@LaunchedEffect
        }
        val newest = incidents.firstOrNull { !it.acknowledged && announcedKeys.add("${it.id}:${it.status}:${it.updatedAtMs}") }
            ?: return@LaunchedEffect
        val line = CoreVoiceAndProviderPolicy.shortSpokenSummaryForSentinel(newest)
        onActionInfo(line)
        if (sentinelAudioAlerts && !quietHoursActive) {
            intercomPlayer.speakText(line)
        }
    }
}

/** #5 Read-only Grafana / Homelab Sentinel Incident card for Security -> Network tab (admin only). */
@Composable
internal fun SentinelIncidentDeck(
    haBrainState: HouseControlProtocol.StateSnapshot?,
    onAck: (incidentId: String, dismiss: Boolean, clearResolved: Boolean) -> Unit,
) {
    val t = LocalWc.current
    val incidents = haBrainState?.sentinelIncidents.orEmpty()
    val configured = haBrainState?.sentinelConfigured == true
    if (incidents.isEmpty() && !configured) return

    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Security, null, tint = t.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("SENTINEL HOMELAB ALERTS", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.1.sp), color = t.inkMuted)
                Text(
                    if (incidents.isEmpty()) "Grafana webhook ready · no active incidents"
                    else "${incidents.count { it.status == "firing" }} firing · ${incidents.count { it.status == "resolved" }} resolved · read-only",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
            }
            if (incidents.any { it.status == "resolved" }) {
                SentinelPillButton("Clear resolved", t.accent) { onAck("", false, true) }
            }
        }
        incidents.take(8).forEach { inc ->
            Spacer(Modifier.height(10.dp))
            val isFiring = inc.status.equals("firing", ignoreCase = true)
            val badgeColor = when {
                !isFiring -> Color(0xFF119B67)
                inc.severity == "critical" -> Color(0xFFD93832)
                else -> Color(0xFFDF840C)
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(t.sunken)
                    .border(1.dp, badgeColor.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (isFiring) Icons.Filled.Warning else Icons.Filled.CheckCircle,
                        null,
                        tint = badgeColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        inc.title,
                        style = WcType.body.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(badgeColor.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            if (isFiring) inc.severity.uppercase() else "RESOLVED",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = badgeColor,
                        )
                    }
                }
                inc.rows.forEach { row ->
                    val statusTint = when (CoreVoiceAndProviderPolicy.normalizeSentinelRowStatus(row.status)) {
                        CoreVoiceAndProviderPolicy.SENTINEL_STATUS_VERIFIED -> Color(0xFF119B67)
                        CoreVoiceAndProviderPolicy.SENTINEL_STATUS_CAUTION -> Color(0xFFDF840C)
                        CoreVoiceAndProviderPolicy.SENTINEL_STATUS_RECOMMENDED -> t.accent
                        else -> t.inkMuted
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(row.label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.inkMuted, modifier = Modifier.width(96.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(row.value, style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                        Text(row.status.replace('_', ' '), style = WcType.label.copy(fontSize = 9.5.sp), color = statusTint)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!inc.acknowledged) {
                        SentinelPillButton("Acknowledge", t.accent) { onAck(inc.id, false, false) }
                    }
                    SentinelPillButton("Dismiss", t.inkMuted) { onAck(inc.id, true, false) }
                }
            }
        }
    }
}

/** #4 WAN Probe & #5 Sentinel Grafana Webhook Setup inside Settings -> Advanced & Developer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SentinelAndConnectivitySettingsCard(
    onRunProtected: (() -> Unit) -> Unit,
    onCopyText: (String) -> Unit,
) {
    val t = LocalWc.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = ctx.house
    val scope = rememberCoroutineScope()
    val haBrainActive by app.ha.haBrainActive.collectAsStateWithLifecycle()
    val haBrainState by app.ha.haBrainState.collectAsStateWithLifecycle()
    val wanEnabled by app.kioskPrefs.wanMonitorEnabled.collectAsStateWithLifecycle()
    val sentinelAudio by app.kioskPrefs.sentinelAudioAlerts.collectAsStateWithLifecycle()
    var mintedToken by remember { mutableStateOf<String?>(null) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    WcCard(padding = 18.dp) {
        Text("Connectivity & Sentinel Alerts", style = WcType.headlineSm, color = t.ink)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Dual-Probe Internet Monitor", style = WcType.body, color = t.ink)
                Text("Separates \"HA Local OK · Internet Offline\" from Home Assistant loss", style = WcType.bodySm, color = t.inkMuted)
            }
            Switch(
                checked = wanEnabled,
                onCheckedChange = { app.kioskPrefs.setWanMonitorEnabled(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.NotificationsActive, null, tint = t.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text("Speak Sentinel Alerts on This Device", style = WcType.body, color = t.ink)
                Text("Per-device opt-in; reads short incident title only (respects Quiet Hours)", style = WcType.bodySm, color = t.inkMuted)
            }
            Switch(
                checked = sentinelAudio,
                onCheckedChange = { app.kioskPrefs.setSentinelAudioAlerts(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
            )
        }
        Spacer(Modifier.height(12.dp))
        val configured = haBrainState?.sentinelConfigured == true
        Text(
            when {
                !haBrainActive -> "Sentinel Webhook requires the House Control HA integration (`house_control`)."
                configured -> "Grafana Webhook active at `/api/house_control/sentinel/grafana` · ${haBrainState?.sentinelIncidents?.size ?: 0} incident(s)"
                else -> "Grafana Webhook disabled — generate a one-time Bearer secret to receive read-only homelab alerts."
            },
            style = WcType.bodySm,
            color = t.inkMuted,
        )
        if (haBrainActive) {
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SentinelPillButton(if (configured) "Rotate Webhook Token" else "Enable Grafana Webhook", t.accent) {
                    onRunProtected {
                        scope.launch {
                            val res = app.ha.configureSentinel("generate")
                            val tok = (res?.get("token") as? JsonPrimitive)?.content
                            if (!tok.isNullOrBlank()) {
                                mintedToken = tok
                                onCopyText(tok)
                                statusNote = "Bearer token minted & copied (shown once below)."
                            } else {
                                statusNote = "Could not configure Sentinel webhook."
                            }
                        }
                    }
                }
                if (configured) {
                    SentinelPillButton("Disable Webhook", t.alert) {
                        onRunProtected {
                            scope.launch {
                                val res = app.ha.configureSentinel("disable")
                                mintedToken = null
                                val off = (res?.get("configured") as? JsonPrimitive)?.booleanOrNull == false
                                statusNote = if (off) "Sentinel webhook disabled." else "Update failed."
                            }
                        }
                    }
                }
                SentinelPillButton("Send Test Alert", t.accent2) {
                    onRunProtected {
                        scope.launch {
                            val res = app.ha.configureSentinel("test")
                            statusNote = if (res != null) "Synthetic test alert published to Security -> Network." else "Failed to send test alert."
                        }
                    }
                }
            }
            mintedToken?.let { tok ->
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.sunken)
                        .border(1.dp, t.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                ) {
                    Text("Grafana Contact Point Bearer Token (copy now — stored as SHA-256 hash in HA):", style = WcType.label, color = t.accent)
                    Spacer(Modifier.height(4.dp))
                    Text(tok, style = WcType.bodySm, color = t.ink)
                }
            }
            statusNote?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = WcType.bodySm, color = t.inkMuted)
            }
        }
    }
}

@Composable
private fun SentinelPillButton(label: String, tint: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tint.copy(alpha = 0.14f))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(label, style = WcType.label, color = tint)
    }
}

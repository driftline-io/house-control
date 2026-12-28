package com.houseconsole.app.ui

import android.media.AudioManager
import android.media.ToneGenerator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay

@Composable
fun EmergencyAlarmToneEffect(emergencyId: String, active: Boolean) {
    LaunchedEffect(emergencyId, active) {
        if (!active) return@LaunchedEffect
        val tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull() ?: return@LaunchedEffect
        var elapsed = 0L
        var nagCount = 0
        val startedAt = System.currentTimeMillis()
        var lastNagAt = startedAt
        try {
            while (true) {
                val roomsSilenced = com.houseconsole.app.core.LenaSafetiesRuntime.emergencyRoomsSilenced.value
                val phase = com.houseconsole.core.ha.RingPauseCadence.phaseAt(elapsed)
                val now = System.currentTimeMillis()
                val renagDue = com.houseconsole.core.ha.EmergencyEscalationPolicy.isRenagDue(startedAt, lastNagAt, nagCount, now)
                if (!roomsSilenced && phase.isRingingBurst) {
                    runCatching { tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900) }
                } else if (renagDue && !roomsSilenced) {
                    lastNagAt = now
                    nagCount++
                    runCatching { tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1000) }
                }
                delay(1_000L)
                elapsed += 1_000L
            }
        } finally {
            runCatching { tone.release() }
        }
    }
}

@Composable
fun OverlayStatusBanner(
    actionError: String?,
    offline: Boolean,
    actionInfo: String? = null,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val (bannerText, bg, fg) = when {
        actionError != null -> Triple(actionError, t.alert, t.onAlert)
        actionInfo != null -> Triple(actionInfo, t.accent2, t.onBattery)
        offline -> Triple("Offline — changes may not reach Home Assistant", t.alert, t.onAlert)
        else -> return
    }
    val hasMsg = actionError != null || actionInfo != null
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(bg)
                .clickable(onClick = onDismiss)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                bannerText,
                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
                modifier = Modifier.weight(1f),
            )
            if (hasMsg) {
                Spacer(Modifier.width(8.dp))
                Text("Dismiss", style = WcType.label, color = fg)
            }
        }
    }
}

@Composable
fun TopActionStatusRow(
    actionError: String?,
    actionInfo: String?,
    onDismissError: () -> Unit,
    onDismissInfo: () -> Unit,
) {
    val t = LocalWc.current
    val msg = actionError ?: actionInfo ?: return
    val isInfo = actionError == null
    val fg = if (isInfo) Color(0xFF13A46D) else t.alert
    Row(
        Modifier
            .fillMaxWidth()
            .background(fg.copy(alpha = 0.16f))
            .clickable { if (isInfo) onDismissInfo() else onDismissError() }
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(msg, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = fg, modifier = Modifier.weight(1f))
        Text("Dismiss", style = WcType.label, color = fg)
    }
}

@Composable
fun ConnectingFallbackView(
    link: com.houseconsole.app.ha.HaSocket.Link,
    onRetry: () -> Unit,
    onSetup: () -> Unit,
    onSignOut: () -> Unit,
) {
    val t = LocalWc.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), color = t.accent, strokeWidth = 2.6.dp)
            Text(
                if (link == com.houseconsole.app.ha.HaSocket.Link.Offline) "Home Assistant offline — retrying…" else "Connecting to Home Assistant…",
                style = WcType.body,
                color = t.inkMuted,
            )
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRetry) { Text("Retry now") }
                OutlinedButton(onClick = onSetup) { Text("Setup") }
                TextButton(onClick = onSignOut) { Text("Sign out", color = t.alert) }
            }
        }
    }
}

data class BedtimeCheckRow(
    val status: String,
    val icon: String,
    val text: String,
    val tab: Tab?,
    val subView: String? = null,
)

fun buildBedtimeCheckRows(
    cfg: AppConfig,
    entities: Map<String, Entity>,
    lightIds: List<String>,
): List<BedtimeCheckRow> {
    val bad = setOf("unavailable", "unknown")
    return buildList {
        EntityResolver.houseLocks(cfg, entities).forEach { l ->
            when {
                !l.available || l.state in bad -> add(BedtimeCheckRow("warn", "lock-alert", "${l.name} unavailable (cannot verify)", Tab.Security, "security"))
                l.state == "locked" -> add(BedtimeCheckRow("ok", "lock", "${l.name} locked", Tab.Security, "security"))
                else -> add(BedtimeCheckRow("warn", "lock-open-variant", "${l.name} unlocked", Tab.Security, "security"))
            }
        }
        entities.values.filter { !EntityResolver.isEvEntity(cfg, it.id) && SafetyAndTruthHelpers.isGarageOrGateCover(it) }.forEach { g ->
            when {
                !g.available || g.state in bad -> add(BedtimeCheckRow("warn", "garage-alert", "${g.name} unavailable (cannot verify)", Tab.Security, "security"))
                g.state in setOf("open", "opening") -> add(BedtimeCheckRow("warn", "garage-open", "${g.name} open", Tab.Areas, "covers"))
                else -> add(BedtimeCheckRow("ok", "garage", "${g.name} closed", Tab.Areas, "covers"))
            }
        }
        EntityResolver.primaryAlarm(entities)?.let { a ->
            if (!a.available || a.state in bad) add(BedtimeCheckRow("warn", "shield-alert", "Alarm unavailable (cannot verify)", Tab.Security, "security"))
            else {
                val armed = a.state.startsWith("armed"); val arming = a.state == "arming"
                add(BedtimeCheckRow(if (armed) "ok" else if (arming) "info" else "warn", "shield-home", if (armed) "Alarm armed" else if (arming) "Alarm arming" else "Alarm not armed", Tab.Security, "security"))
            }
        }
        val lit = lightIds.mapNotNull { entities[it] }.filter { it.on }
        if (lightIds.isNotEmpty()) {
            if (lit.isEmpty()) add(BedtimeCheckRow("ok", "lightbulb-off-outline", "All lights off", Tab.Areas, "lights"))
            else add(BedtimeCheckRow("warn", "lightbulb-on", "${lit.size} light${if (lit.size == 1) "" else "s"} on: ${lit.take(3).joinToString(", ") { it.name }}${if (lit.size > 3) " +${lit.size - 3} more" else ""}", Tab.Areas, "lights"))
        }
        entities.values.filter { it.domain == "media_player" && it.state == "playing" && !EntityResolver.isEvEntity(cfg, it.id) }.map { it.name }.distinct().takeIf { it.isNotEmpty() }?.let { add(BedtimeCheckRow("warn", "television-play", "${it.joinToString(", ")} playing", Tab.Devices, "media")) }
        entities.values.count { it.domain == "climate" && it.state !in bad && it.state != "off" }.takeIf { it > 0 }?.let { add(BedtimeCheckRow("info", "air-conditioner", "$it heating/cooling running", Tab.Climate, "climate")) }
        entities.values.count { it.domain == "cover" && it.state in setOf("open", "opening") }.takeIf { it > 0 }?.let { add(BedtimeCheckRow("info", "blinds-open", "$it blind${if (it == 1) "" else "s"} open", Tab.Areas, "covers")) }
    }
}

@Composable
fun SweepReceiptDialog(
    receipt: SafetyAndTruthHelpers.SweepReceipt,
    retrying: Boolean = false,
    onRetryFailed: (List<ServiceCallSpec>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${receipt.title} (${receipt.clock})") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                receipt.succeeded.forEach { line ->
                    Text("✓ $line", style = WcType.bodySm, color = Color(0xFF13A46D))
                }
                if (receipt.failed.isNotEmpty()) {
                    if (receipt.succeeded.isNotEmpty()) Spacer(Modifier.height(6.dp))
                    receipt.failed.forEach { (msg, _) ->
                        Text("✕ $msg", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert)
                    }
                }
                if (receipt.succeeded.isEmpty() && receipt.failed.isEmpty()) {
                    Text("Everything was already locked and off.", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        },
        confirmButton = {
            if (receipt.failed.isNotEmpty()) {
                TextButton(enabled = !retrying, onClick = { onRetryFailed(receipt.failed.map { it.second }) }) {
                    Text(if (retrying) "Retrying…" else "Retry Failed")
                }
            }
            TextButton(onClick = onClose) { Text("Done") }
        },
    )
}

@Composable
fun EasyJoinQuickChoices(
    doorbell: Boolean,
    onDoorbell: (Boolean) -> Unit,
    location: Boolean,
    onLocation: (Boolean) -> Unit,
    bigText: Boolean,
    onBigText: (Boolean) -> Unit,
) {
    val t = LocalWc.current
    Text("Quick Setup (3 choices)", style = WcType.label, color = t.inkMuted)
    Spacer(Modifier.height(6.dp))
    @Composable
    fun Item(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
    Item("Doorbell alerts on this device", doorbell, onDoorbell)
    Item("Share my location with family", location, onLocation)
    Item("Big, high-contrast text", bigText, onBigText)
}

@Composable
fun HaBrainRulesSyncEffect(
    online: Boolean,
    isAdmin: Boolean,
    useHaBrain: Boolean,
    ha: com.houseconsole.app.ha.HaSocket,
    promises: List<com.houseconsole.app.core.HousePromise>,
    thermostats: List<com.houseconsole.app.core.VirtualThermostatConfig>,
    lightSchedules: List<com.houseconsole.core.ha.LightScheduleRule> = emptyList(),
    energyWatch: com.houseconsole.app.core.EnergyWatchConfig = com.houseconsole.app.core.EnergyWatchConfig(),
    lightRuntime: com.houseconsole.app.core.LightScheduleRuntime? = null,
) {
    LaunchedEffect(online, isAdmin, useHaBrain, promises, thermostats, lightSchedules, energyWatch) {
        if (!online || !isAdmin || !useHaBrain) return@LaunchedEffect
        SafetyAndTruthHelpers.syncHaBrainRules(ha, promises, thermostats, lightSchedules, energyWatch, lightRuntime)
    }
}

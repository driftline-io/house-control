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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
        try {
            while (true) {
                runCatching { tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 900) }
                delay(1400L)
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
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val bannerText = actionError ?: if (offline) "Offline — changes may not reach Home Assistant" else return
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(t.alert)
                .clickable(onClick = onDismiss)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                bannerText,
                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            if (actionError != null) {
                Spacer(Modifier.width(8.dp))
                Text("Dismiss", style = WcType.label, color = Color.White)
            }
        }
    }
}

data class BedtimeCheckRow(val status: String, val icon: String, val text: String, val tab: Tab?)

fun buildBedtimeCheckRows(
    cfg: AppConfig,
    entities: Map<String, Entity>,
    lightIds: List<String>,
): List<BedtimeCheckRow> {
    val bad = setOf("unavailable", "unknown")
    return buildList {
        EntityResolver.houseLocks(cfg, entities).forEach { l ->
            when {
                !l.available || l.state in bad -> add(BedtimeCheckRow("warn", "lock-alert", "${l.name} unavailable (cannot verify)", Tab.Security))
                l.state == "locked" -> add(BedtimeCheckRow("ok", "lock", "${l.name} locked", Tab.Security))
                else -> add(BedtimeCheckRow("warn", "lock-open-variant", "${l.name} unlocked", Tab.Security))
            }
        }
        entities.values.filter { !EntityResolver.isEvEntity(cfg, it.id) && SafetyAndTruthHelpers.isGarageOrGateCover(it) }.forEach { g ->
            when {
                !g.available || g.state in bad -> add(BedtimeCheckRow("warn", "garage-alert", "${g.name} unavailable (cannot verify)", Tab.Security))
                g.state in setOf("open", "opening") -> add(BedtimeCheckRow("warn", "garage-open", "${g.name} open", Tab.Covers))
                else -> add(BedtimeCheckRow("ok", "garage", "${g.name} closed", Tab.Covers))
            }
        }
        EntityResolver.primaryAlarm(entities)?.let { a ->
            if (!a.available || a.state in bad) add(BedtimeCheckRow("warn", "shield-alert", "Alarm unavailable (cannot verify)", Tab.Security))
            else {
                val armed = a.state.startsWith("armed"); val arming = a.state == "arming"
                add(BedtimeCheckRow(if (armed) "ok" else if (arming) "info" else "warn", "shield-home", if (armed) "Alarm armed" else if (arming) "Alarm arming" else "Alarm not armed", Tab.Security))
            }
        }
        val lit = lightIds.mapNotNull { entities[it] }.filter { it.on }
        if (lightIds.isNotEmpty()) {
            if (lit.isEmpty()) add(BedtimeCheckRow("ok", "lightbulb-off-outline", "All lights off", Tab.Lights))
            else add(BedtimeCheckRow("warn", "lightbulb-on", "${lit.size} light${if (lit.size == 1) "" else "s"} on: ${lit.take(3).joinToString(", ") { it.name }}${if (lit.size > 3) " +${lit.size - 3} more" else ""}", Tab.Lights))
        }
        entities.values.filter { it.domain == "media_player" && it.state == "playing" && !EntityResolver.isEvEntity(cfg, it.id) }.map { it.name }.distinct().takeIf { it.isNotEmpty() }?.let { add(BedtimeCheckRow("warn", "television-play", "${it.joinToString(", ")} playing", Tab.Media)) }
        entities.values.count { it.domain == "climate" && it.state !in bad && it.state != "off" }.takeIf { it > 0 }?.let { add(BedtimeCheckRow("info", "air-conditioner", "$it heating/cooling running", Tab.Climate)) }
        entities.values.count { it.domain == "cover" && it.state in setOf("open", "opening") }.takeIf { it > 0 }?.let { add(BedtimeCheckRow("info", "blinds-open", "$it blind${if (it == 1) "" else "s"} open", Tab.Covers)) }
    }
}

@Composable
fun SweepReceiptDialog(
    receipt: SafetyAndTruthHelpers.SweepReceipt,
    onRetryFailed: (List<ServiceCallSpec>) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${receipt.title} (${receipt.clock})") },
        text = {
            Column {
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
                TextButton(onClick = { onRetryFailed(receipt.failed.map { it.second }) }) { Text("Retry Failed") }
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

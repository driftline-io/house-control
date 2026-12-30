package com.houseconsole.app.ui

import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.houseconsole.app.core.HaDossierAndFloorplanClient
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Rate-limited, secret-scrubbed "Flag for Admin" limiter (1 per entity per 10 min, max 5 per hour).
 */
object TroubleshootFlagLimiter {
    private const val ENTITY_COOLDOWN_MS = 10L * 60_000L
    private const val HOUR_MS = 60L * 60_000L
    private const val MAX_PER_HOUR = 5

    private val perEntityTs = HashMap<String, Long>()
    private val recentTs = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(entityKey: String, nowMs: Long = System.currentTimeMillis()): String? {
        while (recentTs.isNotEmpty() && nowMs - recentTs.first() > HOUR_MS) recentTs.removeFirst()
        val lastForEntity = perEntityTs[entityKey]
        if (lastForEntity != null && nowMs - lastForEntity < ENTITY_COOLDOWN_MS) {
            return "Already flagged recently — please wait a few minutes."
        }
        if (recentTs.size >= MAX_PER_HOUR) {
            return "Flag limit reached (5 per hour)."
        }
        perEntityTs[entityKey] = nowMs
        recentTs.addLast(nowMs)
        return null
    }

    fun scrubNote(raw: String): String =
        raw.replace(Regex("(?i)(bearer\\s+\\S+|hc1\\.\\S+|hcsec_\\S+|https?://\\S+|password\\s*[:=]\\s*\\S+|pin\\s*[:=]\\s*\\S+)"), "[redacted]")
            .trim()
            .take(240)
}

/**
 * Plain-English "Something's Not Working" sheet accessible to all household members.
 * Translates raw entity/link diagnostics and provides a rate-limited, secret-scrubbed "Flag for Admin".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TroubleshootSheet(
    link: HaSocket.Link,
    entities: Map<String, Entity>,
    ha: HaSocket,
    senderName: String,
    initialEntityId: String? = null,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val offlineEntities = remember(entities) {
        entities.values.filter { !it.available || it.state in setOf("unavailable", "unknown") }
            .filter { it.domain in setOf("light", "climate", "lock", "cover", "media_player", "switch", "camera") }
            .sortedBy { it.name }
            .take(12)
    }
    var selectedEntityId by remember(initialEntityId) { mutableStateOf(initialEntityId ?: offlineEntities.firstOrNull()?.id.orEmpty()) }
    var symptom by remember { mutableStateOf("Not responding") }
    var note by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Something's Not Working", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val linkText = when (link) {
                    HaSocket.Link.Online -> "Home Assistant connection: Connected"
                    HaSocket.Link.Connecting -> "Home Assistant connection: Connecting…"
                    else -> "Home Assistant connection: Offline — check home Wi-Fi or power"
                }
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (link == HaSocket.Link.Online) t.battery.copy(alpha = 0.14f) else WcTokens.Amber.copy(alpha = 0.14f)).padding(10.dp)) {
                    Text(linkText, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                if (offlineEntities.isEmpty()) {
                    Text("All lights, AC units, locks, and cameras look reachable.", style = WcType.bodySm, color = t.inkMuted)
                } else {
                    Text("OFFLINE OR WAITING DEVICES", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
                    offlineEntities.take(6).forEach { e ->
                        val sel = selectedEntityId == e.id
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.14f) else t.sunken)
                                .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(10.dp))
                                .clickable { selectedEntityId = e.id }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(e.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val hint = when (e.domain) {
                                    "climate" -> "Not responding — try checking the wall switch or power."
                                    "lock" -> "Offline — check battery and door hub."
                                    "camera" -> "No feed — check camera power or Wi-Fi."
                                    else -> "Currently unreachable — check switch or Wi-Fi."
                                }
                                Text(hint, style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                            }
                        }
                    }
                }
                Text("SYMPTOM", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("Not responding", "Wrong temperature", "Stuck state", "Other").forEach { s ->
                        val sel = symptom == s
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).clickable { symptom = s }.padding(horizontal = 10.dp, vertical = 5.dp)) {
                            Text(s, style = WcType.label.copy(fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink)
                        }
                    }
                }
                OutlinedTextField(value = note, onValueChange = { note = it.take(200) }, label = { Text("Short note (optional, no passwords)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                statusMsg?.let { Text(it, style = WcType.label, color = t.battery) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val targetName = entities[selectedEntityId]?.name ?: "General Home Issue"
                val rateErr = TroubleshootFlagLimiter.tryAcquire(selectedEntityId.ifBlank { "general" })
                if (rateErr != null) { statusMsg = rateErr; return@TextButton }
                val cleanNote = TroubleshootFlagLimiter.scrubNote(note)
                val msg = buildString {
                    append("${senderName.ifBlank { "Household member" }} flagged: $targetName ($symptom).")
                    if (cleanNote.isNotEmpty()) append(" Note: $cleanNote")
                }
                scope.launch {
                    runCatching {
                        ha.service("persistent_notification", "create", buildJsonObject {
                            put("title", JsonPrimitive("House Control Issue Flag"))
                            put("message", JsonPrimitive(msg))
                        })
                    }.onSuccess { statusMsg = "Flagged for household admin." }
                        .onFailure { statusMsg = "Could not send flag while offline." }
                }
            }) { Text("Flag for Admin") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Hub-synced, 100% offline-readable Emergency Manual merging `handover_packet` + `home_dossier`.
 * Strictly forbids PINs, passwords, alarm codes, or tokens.
 */
@Composable
fun EmergencyManualSheet(
    ha: HaSocket?,
    guestWifiSsid: String,
    emergencyContacts: String,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val dossierPrefs = remember(ctx) { ctx.getSharedPreferences("home_dossier", Context.MODE_PRIVATE) }
    val handoverPrefs = remember(ctx) { ctx.getSharedPreferences("handover_packet", Context.MODE_PRIVATE) }
    var waterNote by remember { mutableStateOf(dossierPrefs.getString("water_note", "").orEmpty()) }
    var filterNote by remember { mutableStateOf(dossierPrefs.getString("filter_note", "").orEmpty()) }
    var breakerNote by remember { mutableStateOf(dossierPrefs.getString("breaker_note", "").orEmpty()) }
    var gasNote by remember { mutableStateOf(handoverPrefs.getString("gas_shutoff", "").orEmpty()) }

    LaunchedEffect(ha) {
        val client = ha ?: return@LaunchedEffect
        HaDossierAndFloorplanClient.getHomeDossier(client).onSuccess { remote ->
            val safe = HaDossierAndFloorplanClient.sanitizeFields(remote)
            safe["water_note"]?.let { waterNote = it; dossierPrefs.edit { putString("water_note", it) } }
            safe["filter_note"]?.let { filterNote = it; dossierPrefs.edit { putString("filter_note", it) } }
            safe["breaker_note"]?.let { breakerNote = it; dossierPrefs.edit { putString("breaker_note", it) } }
            safe["gas_note"]?.let { gasNote = it; handoverPrefs.edit { putString("gas_shutoff", it) } }
        }
    }

    val rows = remember(waterNote, breakerNote, gasNote, filterNote, guestWifiSsid, emergencyContacts) {
        listOf(
            "Water Shutoff" to waterNote,
            "Main Breaker Panel" to breakerNote,
            "Gas Valve" to gasNote,
            "HVAC / Filter Notes" to filterNote,
            "Emergency Contacts" to emergencyContacts,
            "Guest Wi-Fi Name" to guestWifiSsid,
        ).filter { it.second.isNotBlank() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Emergency Manual (Offline Ready)", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Cached locally for outages. PINs, alarm codes, and passwords are never stored here.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                if (rows.isEmpty()) {
                    Text("No manual entries yet. Admins can fill shutoffs & notes inside Security -> Home Dossier.", style = WcType.bodySm, color = t.inkMuted)
                } else {
                    rows.forEach { (label, valText) ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.sunken).padding(10.dp)) {
                            Text(label.uppercase(), style = WcType.label.copy(fontSize = 9.5.sp, letterSpacing = 1.sp), color = t.accent)
                            Spacer(Modifier.height(2.dp))
                            Text(valText, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

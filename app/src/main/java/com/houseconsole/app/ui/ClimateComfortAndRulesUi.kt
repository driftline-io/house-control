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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreEnergyArbiterAndPvHealth
import com.houseconsole.core.ha.CoreEnergyProtection
import com.houseconsole.core.ha.CoreEnergyProtection.OpenWindowRule
import com.houseconsole.core.ha.CoreEnergyProtection.ShedHold
import com.houseconsole.core.ha.CoreReliabilityAndRules.ComfortProfile
import com.houseconsole.core.ha.CoreReliabilityAndRules.OrderOutcomeStatus
import com.houseconsole.core.ha.CoreReliabilityAndRules.RuleConflict
import com.houseconsole.core.ha.CoreReliabilityAndRules.TrackedOrder
import com.houseconsole.core.ha.CoreReliabilityAndRules.defaultComfortProfiles
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/**
 * Clean-room Climate & Reliability UI components:
 * - #3.3 Named Comfort Profiles (Home | Eco | Night | Away) + generalized rule conflict banner
 * - #3.2 Open-window HVAC hold banner
 * - #1.4 OrderOutcomeBanner + restart-safe TimedCommandDialog
 * - #1.3 Metered-plug detail sheet (prevents stray taps from cutting freezers/NAS)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComfortProfilesCard(
    profiles: List<ComfortProfile> = defaultComfortProfiles(),
    activeProfileId: String? = null,
    onApplyProfile: (ComfortProfile) -> Unit,
) {
    val t = LocalWc.current
    val items = profiles.ifEmpty { defaultComfortProfiles() }
    WcCard(padding = 16.dp) {
        Text("COMFORT PROFILES", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.forEach { p ->
                val accent = runCatching { Color(android.graphics.Color.parseColor(p.colorHex)) }.getOrDefault(t.accent)
                val sel = activeProfileId == p.id
                Row(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (sel) accent else accent.copy(alpha = if (t.dark) 0.16f else 0.10f))
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(50))
                        .clickable { onApplyProfile(p) }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(p.icon, if (sel) Color.White else accent, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(p.name, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else accent, maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // Compact 3-day schedule frieze
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Today", "Tomorrow", "+2d").forEach { day ->
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(day, style = WcType.label.copy(fontSize = 9.5.sp), color = t.inkDim)
                    Row(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp))) {
                        Box(Modifier.weight(0.28f).height(6.dp).background(Color(0xFF6366F1)))
                        Box(Modifier.weight(0.42f).height(6.dp).background(Color(0xFF16A34A)))
                        Box(Modifier.weight(0.30f).height(6.dp).background(Color(0xFF0EA5E9)))
                    }
                }
            }
        }
    }
}

@Composable
fun OpenWindowHoldBanner(holds: List<ShedHold>, onRelease: (String) -> Unit = {}) {
    val windowHolds = holds.filter { it.reason == "window" }
    if (windowHolds.isEmpty()) return
    val t = LocalWc.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF59E0B).copy(alpha = if (t.dark) 0.18f else 0.10f))
            .border(1.dp, Color(0xFFF59E0B).copy(alpha = 0.4f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Open-window HVAC hold active", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFFF59E0B))
        windowHolds.forEach { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${h.entityId.substringAfter('.')} paused (restores ${h.previousMode.ifBlank { "auto" }})", style = WcType.label, color = t.ink, modifier = Modifier.weight(1f))
                Text("Resume", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable { onRelease(h.entityId) })
            }
        }
    }
}

@Composable
fun RuleConflictBanner(conflicts: List<RuleConflict>) {
    if (conflicts.isEmpty()) return
    val t = LocalWc.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(t.alert.copy(alpha = if (t.dark) 0.16f else 0.08f))
            .border(1.dp, t.alert.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.WarningAmber, null, tint = t.alert, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text("${conflicts.size} cross-rule conflict${if (conflicts.size == 1) "" else "s"}", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.alert)
        }
        conflicts.take(3).forEach { c ->
            Text("• ${c.ruleAName} vs ${c.ruleBName} on ${c.entityId.substringAfter('.')}: ${c.detail}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun OrderOutcomeBanner(outcomes: List<TrackedOrder>, onDismiss: (String) -> Unit) {
    val warnings = outcomes.filter { it.status == OrderOutcomeStatus.NO_CONFIRMATION || it.status == OrderOutcomeStatus.FAILED }
    if (warnings.isEmpty()) return
    val t = LocalWc.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        warnings.take(2).forEach { ord ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(t.alert.copy(alpha = if (t.dark) 0.18f else 0.10f))
                    .border(1.dp, t.alert.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.WarningAmber, null, tint = t.alert, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(ord.entityId.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() }, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(ord.note.ifBlank { "No confirmation — check visually before retrying" }, style = WcType.label, color = t.alert)
                }
                Text("OK", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.inkMuted, modifier = Modifier.clickable { onDismiss(ord.id) }.padding(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimedCommandDialog(
    entity: Entity,
    onArm: (durationSec: Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var mins by remember { mutableIntStateOf(15) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Timed Action · ${entity.name}", style = WcType.headlineSm) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Turn on now and revert automatically after the timer (persisted in HA Brain across restarts).", style = WcType.bodySm, color = t.inkMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 15, 30, 60, 120).forEach { m ->
                        val sel = mins == m
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).clickable { mins = m }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            Text(if (m >= 60) "${m / 60}h" else "${m}m", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onArm(mins * 60); onDismiss() }) { Text("Arm ${mins}m Timer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun MeteredPlugDetailSheet(
    entity: Entity,
    wattsText: String?,
    stale: Boolean,
    onToggle: () -> Unit,
    onTimedAction: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val isOn = entity.state.equals("on", ignoreCase = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entity.name, style = WcType.headlineSm) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (!entity.available) "Disconnected — commands disabled"
                    else "State: ${if (isOn) "ON" else "OFF"}${wattsText?.let { " · $it" }.orEmpty()}${if (stale) " (reading outdated)" else ""}",
                    style = WcType.bodySm,
                    color = if (!entity.available || stale) t.alert else t.inkMuted,
                )
                Text("Safety guard: metered plugs open this confirmation sheet on phones so a stray tap never switches off an appliance.", style = WcType.label, color = t.inkDim)
                if (onTimedAction != null && entity.available) {
                    Row(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { onDismiss(); onTimedAction() }.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Schedule, null, tint = t.accent, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                        Text("Run with timer…", style = WcType.bodySm, color = t.ink)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = entity.available, onClick = { onToggle(); onDismiss() }) {
                Icon(Icons.Filled.PowerSettingsNew, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                Text(if (isOn) "Turn Off" else "Turn On")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/** Stateful Climate Tab section wiring Comfort Profiles (with 3-day frieze) & Open-Window HVAC Holds. */
@Composable
fun ClimateProfilesAndWindowSection(
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    areas: List<Area>,
    onSetModeTemp: (Entity, String, Double) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember(ctx) { ctx.getSharedPreferences("comfort_profiles_prefs", Context.MODE_PRIVATE) }
    val json = remember { Json { ignoreUnknownKeys = true; encodeDefaults = true } }
    var activeProfileId by remember { mutableStateOf(prefs.getString("active_profile", "home")) }
    var dismissedHolds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val profiles = remember { defaultComfortProfiles() }
    val openSinceByContact = remember(entities) {
        val now = System.currentTimeMillis()
        entities.values.filter { e ->
            e.domain == "binary_sensor" && e.str("device_class") in setOf("window", "door", "opening") && e.state == "on"
        }.associate { it.id to (if (it.lastChanged > 1_000_000_000.0) (it.lastChanged * 1000.0).toLong() else now - 180_000L) }
    }
    val holds = remember(entities, areaOf, areas, openSinceByContact, dismissedHolds) {
        val rules = areas.mapNotNull { a ->
            val contacts = openSinceByContact.keys.filter { areaOf[it] == a.id }
            val hvacs = entities.values.filter { it.domain == "climate" && areaOf[it.id] == a.id && it.id !in dismissedHolds }.map { it.id }
            if (contacts.isEmpty() || hvacs.isEmpty()) null else OpenWindowRule(a.id, a.name, contacts, hvacs, delaySec = 60)
        }
        CoreEnergyProtection.evaluateOpenWindowHolds(
            rules, openSinceByContact, System.currentTimeMillis(), emptyMap(),
            entities.mapValues { it.value.state }, entities.mapValues { it.value.double("temperature") },
        ).first.values.toList()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ComfortProfilesCard(profiles, activeProfileId) { p ->
            activeProfileId = p.id
            prefs.edit().putString("active_profile", p.id).apply()
            entities.values.filter { it.domain == "climate" && it.available && !ClimateRules.isVehicle(it.id) }.forEach { c ->
                val zt = p.targets[c.id] ?: p.targets["default"]
                val mode = zt?.hvacMode ?: if (p.id == "away") "off" else if (c.state == "off") "auto" else c.state
                val targetC = zt?.targetTempC ?: when (p.id) { "eco" -> 20.0; "night" -> 19.0; else -> 21.5 }
                onSetModeTemp(c, mode, targetC)
            }
            scope.launch {
                runCatching {
                    ctx.house.ha.call(CoreEnergyArbiterAndPvHealth.CMD_CONFIGURE_COMFORT_PROFILES, buildJsonObject { put("profiles", json.encodeToJsonElement(profiles)) })
                }
            }
        }
        OpenWindowHoldBanner(holds) { eid -> dismissedHolds = dismissedHolds + eid }
    }
}

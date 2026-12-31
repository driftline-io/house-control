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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import com.houseconsole.app.ha.CommandReceipt
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.ReceiptStatus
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
import androidx.core.content.edit
import androidx.core.graphics.toColorInt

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
                val accent = runCatching { Color(p.colorHex.toColorInt()) }.getOrDefault(t.accent)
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
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
fun OpenWindowHoldBanner(
    holds: List<ShedHold>,
    openClimates: List<Pair<String, String>> = emptyList(),
    onPause: ((String) -> Unit)? = null,
    onRelease: (String) -> Unit = {},
) {
    val windowHolds = holds.filter { it.reason == "window" }
    if (windowHolds.isEmpty() && openClimates.isEmpty()) return
    val t = LocalWc.current
    val amber = if (t.dark) Color(0xFFF59E0B) else Color(0xFFB45309)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Color(0xFFF59E0B).copy(alpha = if (t.dark) 0.18f else 0.10f))
            .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (windowHolds.isNotEmpty()) "Open-window HVAC hold active" else "Window open while climate is running",
            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
            color = amber,
        )
        windowHolds.forEach { h ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${h.entityId.substringAfter('.')} paused (restores ${h.previousMode.ifBlank { "auto" }})", style = WcType.label, color = t.ink, modifier = Modifier.weight(1f))
                Text("Resume", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.accent, modifier = Modifier.clickable { onRelease(h.entityId) }.padding(4.dp))
            }
        }
        openClimates.forEach { (eid, areaLabel) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${eid.substringAfter('.')} running ($areaLabel window open)", style = WcType.label, color = t.ink, modifier = Modifier.weight(1f))
                if (onPause != null) {
                    Text("Pause", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = amber, modifier = Modifier.clickable { onPause(eid) }.padding(4.dp))
                }
            }
        }
        val ownKey = windowHolds.firstOrNull()?.entityId ?: openClimates.firstOrNull()?.first
        if (ownKey != null) {
            AlertOwnershipRow(alertKey = "window_$ownKey", alertTitle = "Open window HVAC hold ($ownKey)")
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

internal const val RECEIPT_TRAY_AUTO_HIDE_MS = 8_000L

internal fun shouldShowReceiptTray(
    receipts: List<CommandReceipt>,
    expanded: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): Boolean {
    if (receipts.isEmpty()) return false
    if (expanded) return true
    if (receipts.any { it.status == ReceiptStatus.WAITING || it.status == ReceiptStatus.FAILED }) return true
    val latestMs = receipts.maxOfOrNull { it.timestampMs } ?: return false
    return nowMs - latestMs < RECEIPT_TRAY_AUTO_HIDE_MS
}

/** Top-level host rendering critical banners below the status bar and the receipt tray above the bottom nav. */
@Composable
fun OrderOutcomeHost(app: com.houseconsole.app.HouseApp) {
    val overlay = app.optimisticOverlay
    val activeOutcomes by overlay.activeOutcomes.collectAsStateWithLifecycle()
    val recentReceipts by overlay.recentReceipts.collectAsStateWithLifecycle()
    val readOnlyReason by app.ha.protocolReadOnlyReason.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var trayExpanded by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recentReceipts) {
        nowMs = System.currentTimeMillis()
        if (recentReceipts.isEmpty()) {
            trayExpanded = false
            return@LaunchedEffect
        }
        val latestMs = recentReceipts.maxOf { it.timestampMs }
        val remaining = RECEIPT_TRAY_AUTO_HIDE_MS - (nowMs - latestMs)
        if (remaining > 0L && recentReceipts.all { it.status == ReceiptStatus.CONFIRMED }) {
            kotlinx.coroutines.delay(remaining + 50L)
            nowMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(activeOutcomes.isNotEmpty()) {
        while (activeOutcomes.isNotEmpty()) {
            kotlinx.coroutines.delay(2_000L)
            overlay.sweepTimeouts()
        }
    }
    val hasWarnings = activeOutcomes.any { it.status == OrderOutcomeStatus.NO_CONFIRMATION || it.status == OrderOutcomeStatus.FAILED }
    val showTop = !readOnlyReason.isNullOrBlank() || hasWarnings
    val showTray = shouldShowReceiptTray(recentReceipts, trayExpanded, nowMs)
    if (!showTop && !showTray) return
    Box(Modifier.fillMaxSize()) {
        if (showTop) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                com.houseconsole.app.ProtocolReadOnlyBanner(readOnlyReason)
                if (hasWarnings) OrderOutcomeBanner(activeOutcomes) { overlay.dismissOutcome(it) }
            }
        }
        if (showTray) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 86.dp),
            ) {
                CommandReceiptTray(
                    receipts = recentReceipts,
                    onUndo = { r ->
                        val undo = r.undoService ?: return@CommandReceiptTray
                        scope.launch { runCatching { app.ha.callService(r.domain, undo, r.entityId) } }
                    },
                    onRetry = { r ->
                        scope.launch { runCatching { app.ha.callService(r.domain, r.service, r.entityId) } }
                    },
                    onDismiss = { overlay.dismissReceipt(it) },
                    onClearAll = { recentReceipts.forEach { overlay.dismissReceipt(it.id) } },
                    expandedOverride = trayExpanded,
                    onExpandedChange = { trayExpanded = it },
                )
            }
        }
    }
}

/** Stateful Climate Tab section wiring Comfort Profiles (with Undo & Feel Pulse) & Open-Window HVAC Pause/Resume controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClimateProfilesAndWindowSection(
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    areas: List<Area>,
    canBulkControl: Boolean = false,
    onSetModeTemp: (Entity, String, Double) -> Unit,
) {
    val ctx = LocalContext.current
    val t = LocalWc.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("comfort_profiles_prefs", Context.MODE_PRIVATE) }
    var activeProfileId by remember { mutableStateOf(prefs.getString("active_profile", "home")) }
    var pausedSnapshot by remember { mutableStateOf<Map<String, Pair<String, Double?>>>(emptyMap()) }
    var undoSnapshot by remember { mutableStateOf<Pair<String, List<Triple<String, String, Double?>>>?>(null) }
    var feelPulse by remember { mutableStateOf(com.houseconsole.app.core.FeelPulseTracker.load(ctx)) }
    var profiles by remember { mutableStateOf(defaultComfortProfiles()) }
    val ha = ctx.house.ha
    val brainActive by ha.haBrainActive.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    androidx.compose.runtime.LaunchedEffect(brainActive) {
        if (!brainActive) return@LaunchedEffect
        val raw = runCatching { ha.call(com.houseconsole.core.ha.HouseControlProtocol.CMD_GET_STATE) }.getOrNull() as? kotlinx.serialization.json.JsonObject ?: return@LaunchedEffect
        val loaded = CoreEnergyProtection.parseComfortProfilesFromHa(raw["comfort_profiles"])
        if (loaded.isNotEmpty()) profiles = loaded
        val remoteActive = (raw["active_comfort_profile"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
        if (remoteActive != null) {
            activeProfileId = remoteActive
            prefs.edit { putString("active_profile", remoteActive) }
        }
    }
    val nowMs = clockMinute()
    val openSinceByContact = remember(entities, nowMs) {
        entities.values.filter { e ->
            e.domain == "binary_sensor" && e.str("device_class") in setOf("window", "door", "opening") && e.state == "on"
        }.associate { it.id to (if (it.lastChanged > 1_000_000_000.0) (it.lastChanged * 1000.0).toLong() else nowMs - 180_000L) }
    }
    val openClimates = remember(entities, areaOf, areas, openSinceByContact, nowMs) {
        areas.flatMap { a ->
            val openLong = openSinceByContact.entries.any { (cid, ts) -> areaOf[cid] == a.id && nowMs - ts >= 60_000L }
            if (!openLong) emptyList()
            else entities.values.filter { it.domain == "climate" && it.available && it.state != "off" && areaOf[it.id] == a.id }.map { it.id to a.name }
        }
    }
    val pausedHolds = remember(pausedSnapshot) {
        pausedSnapshot.map { (eid, prev) -> ShedHold(eid, "window", prev.first, prev.second, nowMs) }
    }
    val applyProfileAction: (ComfortProfile) -> Unit = { p ->
        val eligible = entities.values.filter { it.domain == "climate" && it.available && !ClimateRules.isVehicle(it.id) }
        undoSnapshot = p.name to eligible.map { Triple(it.id, it.state, it.double("temperature")) }
        activeProfileId = p.id
        prefs.edit { putString("active_profile", p.id) }
        if (brainActive) {
            scope.launch {
                runCatching {
                    ha.call(
                        com.houseconsole.core.ha.HouseControlProtocol.CMD_SET_ACTIVE_COMFORT_PROFILE,
                        buildJsonObject { put("profile_id", p.id) },
                    )
                }
            }
        }
        eligible.forEach { c ->
            val zt = p.targets[c.id] ?: p.targets["default"]
            val supported = c.strings("hvac_modes").filter { it != "off" }
            val fallbackMode = listOf("heat_cool", "auto", "heat", "cool").firstOrNull { it in supported } ?: supported.firstOrNull() ?: "auto"
            val mode = zt?.hvacMode ?: if (p.id == "away") "off" else if (c.state == "off") fallbackMode else c.state
            val isCooling = mode == "cool"
            val targetC = zt?.targetTempC ?: when (p.id) {
                "eco" -> if (isCooling) 25.0 else 19.5
                "night" -> if (isCooling) 24.0 else 18.5
                else -> 21.5
            }
            onSetModeTemp(c, mode, targetC)
        }
    }
    val feelPulseCard: @Composable () -> Unit = {
        WcCard(padding = 16.dp) {
            Text("HOW DOES IT FEEL?", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold), color = t.inkMuted)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("too_warm" to "Too warm", "just_right" to "Just right", "too_cold" to "Too cold").forEach { (id, lbl) ->
                    val sel = feelPulse.lastVote == id
                    Box(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(if (sel) t.accent.copy(alpha = 0.18f) else t.sunken)
                            .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                            .clickable {
                                val next = com.houseconsole.app.core.FeelPulseTracker.recordVote(feelPulse, id)
                                feelPulse = next
                                com.houseconsole.app.core.FeelPulseTracker.save(ctx, next)
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) { Text(lbl, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) t.accent else t.ink) }
                }
            }
            feelPulse.suggestedDeltaC?.let { delta ->
                Spacer(Modifier.height(8.dp))
                val sign = if (delta > 0) "+${delta}" else "$delta"
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.10f)).padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("3 votes in a row — nudge active rooms by ${sign}°C?", style = WcType.label, color = t.ink, modifier = Modifier.weight(1f))
                    Text(
                        "Apply",
                        style = WcType.label.copy(fontWeight = FontWeight.Bold),
                        color = t.accent,
                        modifier = Modifier.clickable {
                            entities.values.filter { it.domain == "climate" && it.available && it.state != "off" && !ClimateRules.isVehicle(it.id) }.forEach { c ->
                                val cur = c.double("temperature") ?: 21.5
                                onSetModeTemp(c, c.state, (cur + delta).coerceIn(16.0, 29.0))
                            }
                            val cleared = com.houseconsole.app.core.FeelPulseTracker.recordVote(feelPulse, "just_right")
                            feelPulse = cleared
                            com.houseconsole.app.core.FeelPulseTracker.save(ctx, cleared)
                        }.padding(4.dp),
                    )
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (canBulkControl) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 600.dp) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.weight(1f)) { ComfortProfilesCard(profiles, activeProfileId, applyProfileAction) }
                        Box(Modifier.weight(1f)) { feelPulseCard() }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        ComfortProfilesCard(profiles, activeProfileId, applyProfileAction)
                        feelPulseCard()
                    }
                }
            }
            undoSnapshot?.let { (appliedName, prevList) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Applied $appliedName to ${prevList.size} room(s)", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                    Text(
                        "Undo",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                        color = t.accent,
                        modifier = Modifier.clickable {
                            prevList.forEach { (eid, prevMode, prevTemp) ->
                                entities[eid]?.let { c -> onSetModeTemp(c, prevMode, prevTemp ?: 21.0) }
                            }
                            undoSnapshot = null
                        }.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        } else {
            feelPulseCard()
        }
        OpenWindowHoldBanner(
            holds = pausedHolds,
            openClimates = openClimates,
            onPause = { eid ->
                val c = entities[eid] ?: return@OpenWindowHoldBanner
                pausedSnapshot = pausedSnapshot + (eid to (c.state to c.double("temperature")))
                onSetModeTemp(c, "off", c.double("temperature") ?: 21.0)
            },
            onRelease = { eid ->
                val prev = pausedSnapshot[eid]
                val c = entities[eid]
                pausedSnapshot = pausedSnapshot - eid
                if (c != null && prev != null) onSetModeTemp(c, prev.first, prev.second ?: 21.0)
            },
        )
    }
}

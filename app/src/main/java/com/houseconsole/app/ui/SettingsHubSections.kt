package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.ThemeSchedulePolicy

/**
 * #1.2 / #2.2 / #4.2 / #5.2 Extracted Settings Hub catalog & row UI from Settings.kt.
 */
object SettingsCategoryCatalog {
    fun titleFor(categoryId: String): String = when (categoryId) {
        "appearance" -> "Appearance"
        "intercom" -> "Doorbell & Intercom"
        "rooms" -> "Rooms & Sync"
        "ai" -> "Assistant & Intelligence"
        "household" -> "Household"
        "kiosk" -> "Wall & Kiosk"
        "advanced" -> "Advanced & Developer"
        "all" -> "All Settings"
        else -> "Settings"
    }

    val chipItems: List<Triple<String, String, String>> = listOf(
        Triple("appearance", "Appearance", "palette"),
        Triple("intercom", "Intercom", "doorbell-video"),
        Triple("rooms", "Rooms & Sync", "home-edit-outline"),
        Triple("ai", "AI & Brain", "brain"),
        Triple("household", "Household", "account-group"),
        Triple("kiosk", "Wall & Kiosk", "tablet-dashboard"),
        Triple("advanced", "Advanced", "code-braces"),
        Triple("all", "Show All", "format-list-bulleted"),
    )

    fun visibleChipItems(forcedKidMode: Boolean, isRestrictedSession: Boolean): List<Triple<String, String, String>> =
        when {
            forcedKidMode -> chipItems.filter { it.first in setOf("appearance", "rooms") }
            isRestrictedSession -> chipItems.filter { it.first in setOf("appearance", "rooms", "household") }
            else -> chipItems
        }

    fun visibleHubCategories(readyCount: Int, forcedKidMode: Boolean, isRestrictedSession: Boolean): List<Triple<String, String, String>> {
        val all = listOf(
            Triple("appearance", "Appearance & Layout", "Theme, Living Modes, Overview & Menu customization"),
            Triple("intercom", "Doorbell, Intercom & Quiet Hours", "Doorbell calls, Quiet Hours & privacy"),
            Triple("rooms", "Rooms, Entities & Network", "Connection, Entities, Wi-Fi SSID & HA Sync"),
            Triple("ai", "Assistant & Intelligence", "House Brain, Choreography, Gemma AI, Learning & Activity Log"),
            Triple("household", "Household, Kids & Access", if (readyCount > 0) "User Permissions, Guest Mode · $readyCount upkeep due" else "User Permissions, Guest Mode, Watch Companion & Updates"),
            Triple("kiosk", "Wall Tablet & Kiosk", "Room Positioning, Ambient Photo Clock & Kiosk Admin PIN"),
            Triple("advanced", "Advanced & Developer", "Local MCP Gateway, Entity JSON, OTA URL, Diagnostics & In-Car"),
        )
        return when {
            forcedKidMode -> all.filter { it.first in setOf("appearance", "rooms") }
            isRestrictedSession -> all.filter { it.first in setOf("appearance", "rooms", "household") }
            else -> all
        }
    }

    val iconsByCategory: Map<String, String> = mapOf(
        "appearance" to "palette",
        "intercom" to "doorbell-video",
        "rooms" to "home-edit-outline",
        "ai" to "brain",
        "household" to "account-group",
        "kiosk" to "tablet-dashboard",
        "advanced" to "code-braces",
    )
}

@Composable
fun SettingsCategoryRow(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, t.accent, Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(subtitle, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MdiIcon("chevron-right", t.inkDim, Modifier.size(18.dp))
    }
}

/**
 * Clean-room Motion Level (`Full / Reduced / Still`) and scheduled Light/Dark & Dim controls.
 * Kept outside `Settings.kt` so the legacy monolith stays under its ratcheted file-size cap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MotionAndScheduleSection(appConfig: AppConfig, configStore: AppConfigStore) {
    val t = LocalWc.current
    Spacer(Modifier.height(14.dp))
    Text("MOTION LEVEL", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
    Spacer(Modifier.height(4.dp))
    Text(
        "Still freezes ambient background animations for calm bedrooms, OLED screens, and TVs.",
        style = WcType.bodySm.copy(fontSize = 11.5.sp),
        color = t.inkMuted,
    )
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            ThemeSchedulePolicy.MOTION_FULL to "Full",
            ThemeSchedulePolicy.MOTION_REDUCED to "Reduced",
            ThemeSchedulePolicy.MOTION_STILL to "Still",
        ).forEach { (id, label) ->
            val selected = appConfig.motionLevel.equals(id, ignoreCase = true)
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) t.accent else t.sunken)
                    .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
                    .clickable { configStore.update { it.copy(motionLevel = id) } }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.Medium),
                    color = if (selected) t.onAccent else t.ink,
                )
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Scheduled Night Dim (${"%02d".format(appConfig.dimStartHour)}:00–${"%02d".format(appConfig.dimEndHour)}:00)", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text("Crossfade to the dimmer night palette on your schedule", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Switch(
            checked = appConfig.dimScheduleEnabled,
            onCheckedChange = { on -> configStore.update { it.copy(dimScheduleEnabled = on) } },
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Scheduled Light/Dark (${"%02d".format(appConfig.darkStartHour)}:00–${"%02d".format(appConfig.lightStartHour)}:00)", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text("Switch light and dark theme on a fixed clock schedule", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Switch(
            checked = appConfig.themeScheduleEnabled,
            onCheckedChange = { on -> configStore.update { it.copy(themeScheduleEnabled = on) } },
        )
    }
    val hubCtx = androidx.compose.ui.platform.LocalContext.current
    val hubHa = (hubCtx.applicationContext as com.houseconsole.app.HouseApp).ha
    val hubIsAdmin by hubHa.isAdmin.collectAsStateWithLifecycle()
    if (hubIsAdmin && !hubHa.isRestrictedOrChildSession()) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Show developer tools", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                Text("Reveal local MCP gateway and developer diagnostics (admin only)", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
            }
            Switch(
                checked = appConfig.showDeveloperTools,
                onCheckedChange = { on -> configStore.update { it.copy(showDeveloperTools = on) } },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Tactile micro-acoustics", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text("Subtle 2 ms dial clicks; automatically muted in Quiet Hours", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Switch(
            checked = appConfig.tactileMicroAcoustics,
            onCheckedChange = { on -> configStore.update { it.copy(tactileMicroAcoustics = on) } },
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Ambient Optics rim light", style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
            Text("Subtle sun and room-Kelvin rim highlight on cards", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Switch(
            checked = appConfig.ambientOpticsEnabled,
            onCheckedChange = { on -> configStore.update { it.copy(ambientOpticsEnabled = on) } },
        )
    }
    WallReadabilityPreviewCard(appConfig)
}

/** Reactive TLS Certificate Pins & Push E2E Key controls (admin-gated, independent of UnifiedPush). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecurityTlsAndPushKeyChips(
    app: com.houseconsole.app.HouseApp,
    isAdmin: Boolean,
    showPushE2e: Boolean,
    runWithPin: (() -> Unit) -> Unit,
) {
    if (!isAdmin) return
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pins by app.tlsManager.pinStore.pins.collectAsStateWithLifecycle()
    var statusMsg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var inspectPins by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var diagCount by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableIntStateOf(com.houseconsole.app.core.CrashTelemetry.listReports().count { it.kind == "non_fatal" })
    }
    val t = LocalWc.current
    if (showPushE2e || pins.isNotEmpty() || diagCount > 0) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showPushE2e) {
                SecurityActionPill("shield-lock", "Copy E2E Key") {
                    runWithPin {
                        val k = com.houseconsole.app.core.TofuTlsManager.getOrCreatePushKey(app.secrets)
                        copySensitiveClip(ctx, "Push E2E Key", k)
                        statusMsg = "E2E key copied"
                    }
                }
                SecurityActionPill("key-change", "Rotate E2E Key") {
                    runWithPin {
                        com.houseconsole.app.core.TofuTlsManager.rotatePushKey(app.secrets)
                        statusMsg = "E2E key rotated (previous key valid 24h)"
                    }
                }
            }
            if (pins.isNotEmpty()) {
                SecurityActionPill("shield-check", "TLS Pins (${pins.size})") {
                    inspectPins = true
                }
            }
            if (diagCount > 0) {
                SecurityActionPill("bug-outline", "Clear Diagnostics ($diagCount)") {
                    com.houseconsole.app.core.CrashTelemetry.clearReports()
                    diagCount = 0
                    statusMsg = "Cleared non-fatal diagnostic ledger"
                }
            }
        }
        statusMsg?.let { Text(it, style = WcType.label, color = t.accent) }
    }
    if (inspectPins) {
        TlsPinInspectorDialog(
            pins = pins,
            onUnpin = { host ->
                runWithPin {
                    app.tlsManager.pinStore.unpin(host)
                    statusMsg = "Unpinned $host"
                }
            },
            onClearAll = {
                runWithPin {
                    pins.keys.toList().forEach { app.tlsManager.pinStore.unpin(it) }
                    statusMsg = "Cleared all pinned certificates"
                    inspectPins = false
                }
            },
            onDismiss = { inspectPins = false },
        )
    }
}

@Composable
private fun TlsPinInspectorDialog(
    pins: Map<String, com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin>,
    onUnpin: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    val nowMs = System.currentTimeMillis()
    val dateFmt = androidx.compose.runtime.remember {
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pinned TLS Certificates", style = WcType.headlineSm, color = t.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pins.isEmpty()) {
                    Text("No custom TLS certificates pinned.", style = WcType.bodySm, color = t.inkMuted)
                } else {
                    pins.values.sortedBy { it.hostPort }.forEach { pin ->
                        val remainingMs = pin.notAfterMs - nowMs
                        val expiringSoon = pin.notAfterMs > 0L && remainingMs in 0L until (30L * 86_400_000L)
                        val expired = pin.notAfterMs > 0L && remainingMs < 0L
                        val expiryText = if (pin.notAfterMs > 0L) dateFmt.format(java.util.Date(pin.notAfterMs)) else "Unknown"
                        val fpShort = pin.sha256Hex.chunked(2).joinToString(":")
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(t.sunken)
                                .border(1.dp, if (expired) t.alert else if (expiringSoon) Color(0xFFD97706) else t.border, RoundedCornerShape(12.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(pin.hostPort, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
                                Text(
                                    "Unpin",
                                    style = WcType.label.copy(fontWeight = FontWeight.Bold),
                                    color = t.alert,
                                    modifier = Modifier.clickable { onUnpin(pin.hostPort) }.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                            if (pin.subjectCn.isNotBlank() || pin.issuerCn.isNotBlank()) {
                                Text(
                                    "Subject: ${pin.subjectCn.ifBlank { "—" }} · Issuer: ${pin.issuerCn.ifBlank { "—" }}",
                                    style = WcType.label.copy(fontSize = 10.5.sp),
                                    color = t.inkMuted,
                                )
                            }
                            Text(
                                "Expires: $expiryText" + when {
                                    expired -> " (EXPIRED)"
                                    expiringSoon -> " (expiring <30d)"
                                    else -> ""
                                },
                                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = if (expired || expiringSoon) FontWeight.SemiBold else FontWeight.Normal),
                                color = when {
                                    expired -> t.alert
                                    expiringSoon -> Color(0xFFD97706)
                                    else -> t.inkMuted
                                },
                            )
                            Text(
                                "SHA-256: $fpShort",
                                style = WcType.label.copy(fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                color = t.inkDim,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (pins.isNotEmpty()) {
                androidx.compose.material3.TextButton(onClick = onClearAll) { Text("Clear All", color = t.alert) }
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalMcpAllowlistEditor(
    currentAllowlist: Set<String>,
    onSaveAllowlist: (Set<String>) -> Unit,
) {
    val t = LocalWc.current
    var draft by androidx.compose.runtime.remember(currentAllowlist) {
        androidx.compose.runtime.mutableStateOf(currentAllowlist.sorted().joinToString(", "))
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Write allowlist (required for writes; empty stays read-only)",
            style = WcType.label.copy(fontSize = 10.5.sp),
            color = t.inkMuted,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.material3.OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("light.kitchen, scene.movie_night", style = WcType.label) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            SecurityActionPill("check", "Save") {
                val parsed = draft.split(',', '\n', ' ')
                    .map { it.trim().lowercase() }
                    .filter { it.startsWith("light.") || it.startsWith("scene.") }
                    .toSet()
                onSaveAllowlist(parsed)
            }
        }
    }
}

@Composable
private fun SecurityActionPill(icon: String, label: String, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.surface)
            .border(1.dp, t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        MdiIcon(icon, tint = t.accent, modifier = Modifier.size(14.dp))
        Text(label, style = WcType.label, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun HaBrainPreferenceCard(
    haBrainPresent: Boolean,
    appConfig: AppConfig,
    configStore: AppConfigStore,
) {
    val t = LocalWc.current
    val active = com.houseconsole.app.core.SafetyAndTruthHelpers.shouldUseHaBrain(haBrainPresent, appConfig.preferHaBrain)
    WcCard(padding = 20.dp) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("brain", if (active) t.accent else t.inkMuted, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Home Assistant Brain Sync", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        when {
                            active -> "Active · Promises, Thermostat Guard & Batons run on HA"
                            haBrainPresent -> "Detected in HA · Using wall tablet instead"
                            else -> "Optional HA integration not detected · Using on-device brain"
                        },
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(
                    checked = appConfig.preferHaBrain,
                    enabled = haBrainPresent,
                    onCheckedChange = { on -> configStore.update { it.copy(preferHaBrain = on) } },
                )
            }
            Spacer(Modifier.fillMaxWidth().height(1.dp).background(t.border))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                MdiIcon("weather-partly-cloudy", if (appConfig.weatherEnsembleEnabled) t.accent else t.inkMuted, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Forecast Spread Guard", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    Text(
                        "Quietly softens AC pre-cooling & pre-heating when external forecast models disagree",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkMuted,
                    )
                }
                Switch(
                    checked = appConfig.weatherEnsembleEnabled,
                    onCheckedChange = { on -> configStore.update { it.copy(weatherEnsembleEnabled = on) } },
                )
            }
        }
    }
}

/** Accessible help & offline emergency manual chips available to all household members. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TroubleshootAndManualChips(appConfig: AppConfig, entities: Map<String, com.houseconsole.app.ha.Entity>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = remember(ctx) { ctx.applicationContext as? com.houseconsole.app.HouseApp } ?: return
    val link by app.ha.link.collectAsStateWithLifecycle()
    val currentUser by app.ha.currentUser.collectAsStateWithLifecycle()
    var showTroubleshoot by remember { mutableStateOf(false) }
    var showManual by remember { mutableStateOf(false) }
    Spacer(Modifier.height(10.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecurityActionPill("lifebuoy", "Something's Not Working") { showTroubleshoot = true }
        SecurityActionPill("book-alert-outline", "Emergency Manual") { showManual = true }
    }
    if (showTroubleshoot) {
        TroubleshootSheet(link = link, entities = entities, ha = app.ha, senderName = currentUser?.name.orEmpty()) { showTroubleshoot = false }
    }
    if (showManual) {
        EmergencyManualSheet(ha = app.ha, guestWifiSsid = appConfig.entities.guestStay.wifiSsid, emergencyContacts = appConfig.entities.guestStay.emergencyContacts) { showManual = false }
    }
}

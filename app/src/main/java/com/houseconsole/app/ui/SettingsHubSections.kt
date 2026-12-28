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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
        "ai" -> "AI & Brain"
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
            Triple("household", "Household, Kids & Access", "User Permissions, Guest Mode, Watch Companion & Updates"),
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
            Text("Override sun elevation when Theme is set to Auto", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
        }
        Switch(
            checked = appConfig.themeScheduleEnabled,
            onCheckedChange = { on -> configStore.update { it.copy(themeScheduleEnabled = on) } },
        )
    }
    val hubCtx = androidx.compose.ui.platform.LocalContext.current
    val hubHa = (hubCtx.applicationContext as com.houseconsole.app.HouseApp).ha
    val hubIsAdmin by hubHa.isAdmin.collectAsState()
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
    val pins by app.tlsManager.pinStore.pins.collectAsState()
    var statusMsg by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val t = LocalWc.current
    if (showPushE2e || pins.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showPushE2e) {
                SecurityActionPill("shield-lock", "Copy E2E Key") {
                    runWithPin {
                        val k = com.houseconsole.app.core.TofuTlsManager.getOrCreatePushKey(app.secrets)
                        ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Push E2E Key", k))
                        statusMsg = "E2E key copied"
                    }
                }
                SecurityActionPill("key-change", "Rotate E2E Key") {
                    runWithPin {
                        com.houseconsole.app.core.TofuTlsManager.rotatePushKey(app.secrets)
                        statusMsg = "E2E key rotated — update HA push sender"
                    }
                }
            }
            if (pins.isNotEmpty()) {
                SecurityActionPill("shield-check", "Clear TLS Pins (${pins.size})") {
                    runWithPin {
                        pins.keys.toList().forEach { app.tlsManager.pinStore.unpin(it) }
                        statusMsg = "Cleared all pinned certificates"
                    }
                }
            }
        }
        statusMsg?.let { Text(it, style = WcType.label, color = t.accent) }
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
        }
    }
}

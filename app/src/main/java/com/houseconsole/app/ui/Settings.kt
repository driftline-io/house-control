package com.houseconsole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.vector.ImageVector
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.app.kiosk.KioskPreferences
import com.houseconsole.app.positioning.RoomPositioningManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

const val LEARNING_PAUSE = "input_boolean.wall_console_learning"
const val LEARNING_RESET = "input_button.wall_console_learning_reset"

/** What the console's settings hold on this device (learning-store.js + the theme override). */
data class ConsoleSettings(
    val theme: String = "auto",
    val rightNow: Boolean = true,
    val resetAt: Long = 0,
    val hidden: Set<String> = emptySet(),
    val liveOverviewCameraIds: Set<String> = emptySet(),
)

interface SettingsActions {
    fun theme(mode: String); fun rightNow(on: Boolean); fun togglePause(); fun reset()
    fun openHa(); fun wallMode(on: Boolean); fun ambientMode(on: Boolean) {}; fun previewAmbient() {}; fun signOut()
    fun openSetup(initialStep: Int = 0) {}
    fun liveOverviewCameraIds(ids: Set<String>) {}
}

/** "today 06:12", "yesterday 21:40", "3 days ago" (learning-card.js learningSummary). */
fun lastLearned(generated: String?, zone: ZoneId = ZoneId.systemDefault()): String {
    val at = generated?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(zone) }.getOrNull() } ?: return "never"
    val days = ChronoUnit.DAYS.between(at.toLocalDate(), LocalDate.now(zone))
    val hhmm = "%02d:%02d".format(at.hour, at.minute)
    return if (days <= 0) "today $hhmm" else if (days == 1L) "yesterday $hhmm" else "$days days ago"
}

fun settingsCategoryTitle(categoryId: String): String = SettingsCategoryCatalog.titleFor(categoryId)

/** The console's Settings view (settings-tab.js + learning-card.js), and this device's own: wall mode, sign out, build. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsPage(
    s: ConsoleSettings,
    entities: Map<String, Entity>,
    wall: Boolean,
    ambient: Boolean = true,
    build: String,
    local: suspend (String) -> JsonElement,
    act: SettingsActions,
    positioning: RoomPositioningManager? = null,
    areas: List<AreaSummary> = emptyList(),
    positioningPaused: Boolean = false,
    kioskPrefs: KioskPreferences? = null,
    onLaunchYouTubeMusic: () -> Unit = {},
    onLaunchHomeAssistant: (() -> Unit)? = null,
    configStore: AppConfigStore? = null,
    appConfig: AppConfig = AppConfig(),
    isHaAdmin: Boolean = true,
    haUserName: String? = null,
    remoteSharedConfig: com.houseconsole.app.core.SharedHomeConfig? = null,
    onPushConfigToHa: (suspend () -> Result<Unit>)? = null,
    onPullConfigFromHa: (suspend () -> Result<Boolean>)? = null,
    onCustomizeOverview: (() -> Unit)? = null,
    onCustomizeMenu: (() -> Unit)? = null,
    onOpenGuestMode: (() -> Unit)? = null,
    onOpenLivingModes: (() -> Unit)? = null,
    onOpenDoorbellSettings: (() -> Unit)? = null,
    onTestDoorbellPopup: (() -> Unit)? = null,
    onUpdateEntityConfig: ((com.houseconsole.app.core.EntityConfig) -> Unit)? = null,
    loadLogbook: (suspend (Long, Long) -> List<com.houseconsole.app.ha.HaSocket.LogbookEntry>)? = null,
    onOpenAssistant: (() -> Unit)? = null,
    onOpenBrainLog: (() -> Unit)? = null,
    onTestGestureAction: (String) -> Unit = {},
    gemmaManager: com.houseconsole.app.ai.OnDeviceGemmaManager? = null,
    focusAmbient: Boolean = false,
    onAmbientFocusHandled: () -> Unit = {},
    haAccounts: List<com.houseconsole.app.ha.HaSocket.HaAccount> = emptyList(),
    allEntities: Map<String, Entity> = entities,
    allAreas: List<com.houseconsole.app.ha.Area> = emptyList(),
    areaOf: Map<String, String> = emptyMap(),
    labelsOf: Map<String, Set<String>> = emptyMap(),
    onRefreshHaAccounts: (suspend () -> Unit)? = null,
    onSaveUserAccessPolicies: ((List<com.houseconsole.app.core.UserAccessPolicy>) -> Unit)? = null,
    restrictedAccessSummary: String? = null,
    isRestrictedSession: Boolean = false,
    forcedKidMode: Boolean = false,
    wearSync: com.houseconsole.wear.WearSyncBridge? = null,
    updaterStatus: com.houseconsole.app.update.Updater.Status = com.houseconsole.app.update.Updater.Status.Idle,
    onCheckForUpdate: (suspend () -> com.houseconsole.app.update.Updater.CheckResult)? = null,
    onInstallUpdate: ((com.houseconsole.app.update.Updater.Offer) -> Unit)? = null,
    onBuildPairingBundle: (() -> com.houseconsole.app.ha.LanPairingManager.PairingBundle?)? = null,
    activeCategory: String? = null,
    onCategoryChange: ((String) -> Unit)? = null,
) {
    val t = LocalWc.current
    val settingsCtx = androidx.compose.ui.platform.LocalContext.current
    fun copyText(text: String) {
        val cm = settingsCtx.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("House Control", text))
    }
    val scope = rememberCoroutineScope()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val isTabletDisplay = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp >= 600
    var generated by remember { mutableStateOf<String?>(null) }
    var showEntityEditor by remember { mutableStateOf(false) }
    var showJsonConfig by remember { mutableStateOf(false) }
    var showLiveCameraPicker by remember { mutableStateOf(false) }
    var showChoreoLivingEditor by remember { mutableStateOf(false) }
    var showLanPairingDialog by remember { mutableStateOf(false) }
    var pendingAdminPinAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var settingsQuery by remember { mutableStateOf("") }
    var internalCategory by remember(focusAmbient) { mutableStateOf(if (focusAmbient) "kiosk" else "hub") }
    val currentCategory = activeCategory ?: internalCategory
    fun setCategory(next: String) {
        if (onCategoryChange != null) onCategoryChange(next) else internalCategory = next
    }
    androidx.activity.compose.BackHandler(enabled = settingsQuery.isNotEmpty()) {
        settingsQuery = ""
    }
    androidx.activity.compose.BackHandler(
        enabled = settingsQuery.isEmpty() && onCategoryChange == null && currentCategory != "hub",
    ) {
        setCategory("hub")
    }
    fun runWithAdminPinIfSet(action: () -> Unit) {
        if (kioskPrefs?.hasAdminPin() == true) pendingAdminPinAction = action else action()
    }
    var jsonDraft by remember { mutableStateOf("") }
    var jsonError by remember { mutableStateOf<String?>(null) }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    var syncing by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateCheckNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { while (true) { runCatching { ((local("wall-console/usage.json") as? JsonObject)?.get("generated") as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content }.getOrNull()?.takeIf { it.isNotBlank() }?.let { generated = it }; delay(10 * 60_000) } }
    LaunchedEffect(focusAmbient, kioskPrefs != null, positioning != null) {
        if (focusAmbient && kioskPrefs != null) {
            setCategory("kiosk")
            listState.animateScrollToItem(if (positioning != null) 2 else 1)
            onAmbientFocusHandled()
        }
    }
    LaunchedEffect(currentCategory) {
        if (!focusAmbient) listState.scrollToItem(0)
    }
    val qTokens = remember(settingsQuery) {
        settingsQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
    fun showCatItem(cat: String, keywords: String): Boolean {
        if (qTokens.isNotEmpty()) {
            val hay = "$cat $keywords".lowercase()
            return qTokens.all { it in hay }
        }
        return currentCategory == "all" || currentCategory == cat
    }
    @Composable fun Chip(icon: String, label: String, active: Boolean = false, onClick: () -> Unit) {
        val fg = if (active) t.onAccent else t.ink
        Row(Modifier.clip(RoundedCornerShape(50)).background(if (active) t.accent else t.sunken).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon(icon, fg, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = fg, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
    @Composable fun VectorChip(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
        val fg = if (active) t.onAccent else t.ink
        Row(Modifier.clip(RoundedCornerShape(50)).background(if (active) t.accent else t.sunken).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, label, tint = fg, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = fg, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
    @Composable fun Section(title: String, body: @Composable () -> Unit) {
        WcCard(padding = 20.dp) {
            Text(title.uppercase(), style = WcType.label.copy(fontSize = 13.sp), color = t.inkMuted)
            Spacer(Modifier.height(12.dp)); body()
        }
    }
    val navBottom = androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottom = LocalBottomDockClearance.current
    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 24.dp + navBottom + dockBottom),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "settings_hub_header") {
            WcCard(padding = 14.dp) {
                OutlinedTextField(
                    value = settingsQuery,
                    onValueChange = { settingsQuery = it },
                    placeholder = { Text("Search settings (theme, Wi-Fi, entities, PIN, watch…)", style = WcType.bodySm) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = if (settingsQuery.isNotEmpty()) {
                        { TextButton(onClick = { settingsQuery = "" }) { Text("Clear", style = WcType.label) } }
                    } else null,
                )
                if (qTokens.isEmpty()) {
                    if (currentCategory != "hub") {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(t.accent.copy(alpha = 0.14f))
                                    .border(1.dp, t.accent.copy(alpha = 0.5f), RoundedCornerShape(50))
                                    .clickable { setCategory("hub") }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MdiIcon("arrow-left", t.accent, Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Settings", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = t.accent, maxLines = 1, softWrap = false)
                            }
                            SettingsCategoryCatalog.chipItems.forEach { (id, lbl, icon) ->
                                val sel = currentCategory == id
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (sel) t.accent else t.sunken)
                                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                                        .clickable { setCategory(id) }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MdiIcon(icon, if (sel) t.onAccent else t.inkMuted, Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(lbl, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    if (currentCategory == "hub") {
                        Spacer(Modifier.height(12.dp))
                        val readyCount = appConfig.entities.upkeepTasks.count {
                            com.houseconsole.app.core.MaintenanceLogPolicy.statusAt(it) == com.houseconsole.app.core.MaintenanceStatus.OVERDUE
                        }
                        val catDefs = listOf(
                            Triple("today", "Home Today & Readiness", if (readyCount > 0) "$readyCount overdue task${if (readyCount == 1) "" else "s"} · Security, bins & batteries" else "Security readiness, bin collection, batteries & visits"),
                            Triple("appearance", "Appearance & Layout", "Theme, Living Modes, Overview & Menu customization"),
                            Triple("intercom", "Doorbell, Intercom & Quiet Hours", "Doorbell calls, Sound Monitor, Quiet Hours & privacy"),
                            Triple("rooms", "Rooms, Entities & Network", "Connection, Entities, Wi-Fi SSID & OTA, HA Sync"),
                            Triple("ai", "Assistant & Intelligence", "House Brain, Choreography, Gemma AI, Learning & Activity Log"),
                            Triple("household", "Household, Kids & Access", "User Permissions, Guest Mode, Watch Companion, Updates & Sign Out"),
                            Triple("kiosk", "Wall Tablet & Kiosk", "Room Positioning, Ambient Photo Clock & Kiosk Admin PIN"),
                        )
                        val catIcons = mapOf(
                            "today" to "check-circle-outline",
                            "appearance" to "palette",
                            "intercom" to "doorbell-video",
                            "rooms" to "home-edit-outline",
                            "ai" to "brain",
                            "household" to "account-group",
                            "kiosk" to "tablet-dashboard",
                        )
                        catDefs.forEach { (catId, title, sub) ->
                            SettingsCategoryRow(
                                icon = SettingsCategoryCatalog.iconsByCategory[catId] ?: "cog",
                                title = title,
                                subtitle = sub,
                                onClick = { setCategory(catId) },
                            )
                        }
                    }
                }
            }
        }
        if (showCatItem("appearance", "theme light dark auto contrast accessibility high wcag guest living modes senior simple")) item {
            Section("Theme") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(Triple("light", "Light", "white-balance-sunny"), Triple("dark", "Dark", "weather-night"), Triple("auto", "Auto", "theme-light-dark")).forEach { (id, label, icon) ->
                        Chip(icon, label, s.theme == id) { act.theme(id) }
                    }
                    if (onOpenGuestMode != null) {
                        Chip("account-circle", "Guest Mode") { onOpenGuestMode() }
                    }
                    if (onOpenLivingModes != null) {
                        val modeTag = when (appConfig.uiMode) {
                            AppConfig.UI_MODE_SENIOR -> " · Senior"
                            AppConfig.UI_MODE_SIMPLE -> " · Simple"
                            else -> ""
                        }
                        Chip("home-modern", "Household & Living Modes$modeTag", appConfig.uiMode != AppConfig.UI_MODE_STANDARD) {
                            onOpenLivingModes()
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text("PALETTE CONTRAST", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Uses Luminous Stone by default and switches to WCAG AA high contrast when OS High Contrast is enabled.",
                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AppConfig.CONTRAST_AUTO to "Auto (OS)",
                        AppConfig.CONTRAST_STANDARD to "Standard",
                        AppConfig.CONTRAST_HIGH to "High Contrast",
                    ).forEach { (id, label) ->
                        Chip("brightness-6", label, appConfig.highContrastMode == id) { configStore?.update { it.copy(highContrastMode = id) } }
                    }
                }
                if (configStore != null) MotionAndScheduleSection(appConfig, configStore)
            }
        }
        if (showCatItem("ai", "choreography quiet night movie dim focus fridge todo") && onUpdateEntityConfig != null && !isRestrictedSession && !forcedKidMode) {
            item(key = "choreography_settings") {
                val choreo = appConfig.entities.choreography
                val whisperOn = appConfig.entities.whisperNightMode
                Section("Choreography & Quiet Mode") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Movie Dim & Pathway Glow", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Softly dim room lights after dusk when TV starts; glow pathway on pause", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = choreo.movieDimEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(choreography = choreo.copy(movieDimEnabled = on)))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Doorbell Camera Pop-In (TV & Tablet)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Auto-float live front camera when doorbell rings or front porch detects a person", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = choreo.tvDoorbellPipEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(choreography = choreo.copy(tvDoorbellPipEnabled = on)))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Whisper-Aware Night Mode", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Quiet speaker & tablet announcements late at night or while Nap mode is active", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = whisperOn,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(whisperNightMode = on))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Attention Gravity", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Route doorbell rings to the closest active surface when room confidence is high", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = appConfig.entities.attentionGravityEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(attentionGravityEnabled = on))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("House Pulse Edge Aura", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Subtle 4dp breathing top/bottom aura for solar surplus, open entries, and alerts", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = appConfig.entities.housePulseEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(housePulseEnabled = on))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Chameleon Veil (Optional)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Off by default · Cloak private wall-tablet controls into calm guest glass when you step away", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = appConfig.entities.chameleonVeilEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(chameleonVeilEnabled = on))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Horizon Sun Arc (Optional)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Off by default · Show draggable sun arc above the 2D floorplan to scrub house warmth", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = appConfig.entities.horizonSunArcEnabled,
                            onCheckedChange = { on ->
                                onUpdateEntityConfig(appConfig.entities.copy(horizonSunArcEnabled = on))
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(Modifier.rise(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    VectorChip(Icons.Filled.Tune, "Configure Movie, TV PiP, Focus & Fridge") {
                        showChoreoLivingEditor = true
                    }
                }
            }
        }
        if (showCatItem("rooms", "doorbell video intercom camera quick replies ring two way talk") && onUpdateEntityConfig != null && !isRestrictedSession && !forcedKidMode) {
            item(key = "lan_audio_and_peer_calls") {
                val lanCtx = androidx.compose.ui.platform.LocalContext.current.house
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TabletAudioEndpointCard(
                        enabled = appConfig.entities.audioEndpointEnabled,
                        endpoint = lanCtx.audioEndpoint,
                        onToggle = { on -> onUpdateEntityConfig(appConfig.entities.copy(audioEndpointEnabled = on)) },
                    )
                    LanPeerDiscoveryCard(
                        enabled = appConfig.entities.lanPeerCallsEnabled,
                        manager = lanCtx.lanPeers,
                        onToggle = { on -> onUpdateEntityConfig(appConfig.entities.copy(lanPeerCallsEnabled = on)) },
                    )
                }
            }
            item(key = "doorbell_intercom_settings") {
                val ec = appConfig.entities
                val resolvedCam = com.houseconsole.app.core.EntityResolver.doorbellCamera(appConfig, entities)
                Section("Doorbell & Video Intercom") {
                    Text(
                        resolvedCam?.let { "Camera: ${it.name}" }
                            ?: "No doorbell camera detected yet — tap Configure below to choose one.",
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = if (resolvedCam != null) t.accent else t.inkMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                            Text("Show live video on doorbell ring", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text("Pop up the live doorbell call view with Talk, Quick Replies, Unlock, and Hang Up", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = ec.doorbellPopupEnabled,
                            onCheckedChange = { on -> onUpdateEntityConfig(ec.copy(doorbellPopupEnabled = on)) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    if (ec.doorbellPopupEnabled) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text("Also show on phones", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Auto-open on phones as well as wall tablets while the app is active", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = ec.doorbellPopupOnPhones,
                                onCheckedChange = { on -> onUpdateEntityConfig(ec.copy(doorbellPopupOnPhones = on)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text("Live two-way talk (WebRTC)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Talk live through compatible doorbells; falls back to speaker voice reply automatically", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = ec.doorbellTwoWayTalk,
                                onCheckedChange = { on -> onUpdateEntityConfig(ec.copy(doorbellTwoWayTalk = on)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text("Auto-unmute when answering", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Turn on visitor audio as soon as you tap Answer or Talk", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = ec.doorbellAutoUnmuteOnAnswer,
                                onCheckedChange = { on -> onUpdateEntityConfig(ec.copy(doorbellAutoUnmuteOnAnswer = on)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text("Play chime alert on ring", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Gentle ringtone when the doorbell opens (silenced in Whisper Night & Nap mode)", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = ec.doorbellRingSound,
                                onCheckedChange = { on -> onUpdateEntityConfig(ec.copy(doorbellRingSound = on)) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("AUTO-DISMISS IF UNANSWERED", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30 to "30s", 60 to "60s", 120 to "2 min", 0 to "Never").forEach { (secs, lbl) ->
                                Chip("clock-outline", lbl, ec.doorbellAutoDismissSec == secs) {
                                    onUpdateEntityConfig(ec.copy(doorbellAutoDismissSec = secs))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    run {
                        val dCtx = androidx.compose.ui.platform.LocalContext.current
                        var lockScreenEnabled by remember { mutableStateOf(com.houseconsole.app.doorbell.DoorbellCallPrefs.isEnabled(dCtx)) }
                        var testCountdownSec by remember { mutableStateOf<Int?>(null) }
                        val notifPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                        ) { granted ->
                            if (granted) {
                                com.houseconsole.app.doorbell.DoorbellCallPrefs.setEnabled(dCtx, true)
                                lockScreenEnabled = true
                                com.houseconsole.app.doorbell.DoorbellListenerService.start(dCtx)
                            }
                        }
                        LaunchedEffect(testCountdownSec) {
                            val sec = testCountdownSec ?: return@LaunchedEffect
                            if (sec <= 0) {
                                testCountdownSec = null
                            } else {
                                kotlinx.coroutines.delay(1_000L)
                                testCountdownSec = sec - 1
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                Text("Show over lock screen (background)", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                                Text("Keep a lightweight local HA listener active so doorbell rings wake this phone when locked (this device only)", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                            }
                            Spacer(Modifier.width(10.dp))
                            Switch(
                                checked = lockScreenEnabled,
                                onCheckedChange = { on ->
                                    if (on && android.os.Build.VERSION.SDK_INT >= 33 &&
                                        androidx.core.content.ContextCompat.checkSelfPermission(dCtx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        com.houseconsole.app.doorbell.DoorbellCallPrefs.setEnabled(dCtx, on)
                                        lockScreenEnabled = on
                                        com.houseconsole.app.doorbell.DoorbellListenerService.sync(dCtx)
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        if (lockScreenEnabled && !com.houseconsole.app.doorbell.DoorbellCallNotifier.canUseFullScreenIntent(dCtx)) {
                            Spacer(Modifier.height(8.dp))
                            Chip("bell-alert", "Allow full-screen notifications", active = false) {
                                com.houseconsole.app.doorbell.DoorbellCallNotifier.openFullScreenIntentSettings(dCtx)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (onOpenDoorbellSettings != null) {
                                Chip("cctv", "Camera, Sensor & Replies") { onOpenDoorbellSettings() }
                            }
                            if (onTestDoorbellPopup != null && resolvedCam != null) {
                                Chip("bell-ring", "Test Doorbell Call") { onTestDoorbellPopup() }
                            }
                            if (resolvedCam != null) {
                                val label = testCountdownSec?.let { "Lock phone… ${it}s" } ?: "Test Lock-Screen Call (5s)"
                                Chip("cellphone-lock", label, active = testCountdownSec != null) {
                                    if (testCountdownSec == null) {
                                        val appCtx = dCtx.applicationContext
                                        val camId = resolvedCam.id
                                        val camName = resolvedCam.name
                                        val sound = ec.doorbellRingSound
                                        testCountdownSec = 5
                                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                                            {
                                                com.houseconsole.app.doorbell.DoorbellCallNotifier.showIncomingCall(
                                                    context = appCtx,
                                                    cameraId = camId,
                                                    cameraName = camName,
                                                    isTest = true,
                                                    playSound = sound,
                                                )
                                            },
                                            5_000L,
                                        )
                                    }
                                }
                            }
                        }

                        // Zero-battery UnifiedPush / ntfy wake-up (no Firebase keys required)
                        Spacer(Modifier.height(14.dp))
                        val pushApp = dCtx.applicationContext as com.houseconsole.app.HouseApp
                        var pushSnap by remember { mutableStateOf(com.houseconsole.app.doorbell.DoorbellPushPrefs.load(dCtx, pushApp.secrets)) }
                        var pushCopied by remember { mutableStateOf(false) }
                        val distributors = remember { com.houseconsole.app.doorbell.DoorbellPushClient.discoverDistributors(dCtx) }
                        LaunchedEffect(pushSnap.enabled, pushSnap.endpointUrl) {
                            if (pushSnap.enabled && pushSnap.endpointUrl.isBlank()) {
                                repeat(12) {
                                    kotlinx.coroutines.delay(500L)
                                    val refreshed = com.houseconsole.app.doorbell.DoorbellPushPrefs.load(dCtx, pushApp.secrets)
                                    pushSnap = refreshed
                                    if (refreshed.endpointUrl.isNotBlank() || refreshed.lastError != null) return@LaunchedEffect
                                }
                            }
                        }
                        Text("ZERO-BATTERY PUSH (UNIFIEDPUSH / NTFY)", style = WcType.label.copy(fontSize = 10.5.sp), color = t.inkMuted)
                        Spacer(Modifier.height(4.dp))
                        val pushStatusText = when {
                            pushSnap.lastError != null -> pushSnap.lastError!!
                            pushSnap.isRegistered -> "Connected via ${pushSnap.distributorPkg} — ${pushSnap.endpointUrl.take(44)}${if (pushSnap.endpointUrl.length > 44) "…" else ""}"
                            pushSnap.enabled -> "Waiting for endpoint from ${pushSnap.distributorPkg}…"
                            distributors.isEmpty() -> "Install ntfy (or any UnifiedPush distributor) to wake this phone with zero idle battery drain."
                            else -> "Detected: ${distributors.joinToString { it.label }}. Connects directly with no Firebase keys."
                        }
                        Text(
                            pushStatusText,
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (pushSnap.lastError != null) Color(0xFFF2695E) else if (pushSnap.isRegistered) t.accent else t.inkMuted,
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (pushSnap.enabled) {
                                Chip("bell-off", "Disconnect Push") {
                                    com.houseconsole.app.doorbell.DoorbellPushClient.unregister(dCtx)
                                    pushSnap = com.houseconsole.app.doorbell.DoorbellPushPrefs.load(dCtx, pushApp.secrets)
                                }
                                Chip("content-copy", if (pushCopied) "Copied HA YAML" else "Copy HA Push YAML", active = pushCopied) {
                                    val triggerId = ec.doorbellTrigger.ifBlank {
                                        com.houseconsole.app.core.EntityResolver.doorbellTriggerCandidates(entities).firstOrNull()?.id.orEmpty()
                                    }
                                    val yaml = com.houseconsole.app.doorbell.UnifiedPushContract.buildHomeAssistantYaml(
                                        endpointUrl = pushSnap.endpointUrl,
                                        payloadSecret = pushSnap.payloadSecret,
                                        triggerEntityId = triggerId,
                                    )
                                    val cm = dCtx.getSystemService(android.content.ClipboardManager::class.java)
                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("HA Doorbell Push YAML", yaml))
                                    pushCopied = true
                                }
                                Chip("key-change", "Rotate Secret") {
                                    com.houseconsole.app.doorbell.DoorbellPushPrefs.rotatePayloadSecret(pushApp.secrets)
                                    pushSnap = com.houseconsole.app.doorbell.DoorbellPushPrefs.load(dCtx, pushApp.secrets)
                                    pushCopied = false
                                }
                            } else {
                                distributors.forEach { dist ->
                                    Chip("bell-ring-outline", "Connect ${dist.label}") {
                                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                                            androidx.core.content.ContextCompat.checkSelfPermission(dCtx, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                        ) {
                                            notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        val cam = resolvedCam
                                        com.houseconsole.app.doorbell.DoorbellPushClient.register(
                                            context = dCtx,
                                            distributorPkg = dist.packageName,
                                            cameraId = cam?.id.orEmpty(),
                                            cameraName = cam?.name ?: "Doorbell",
                                        )
                                        pushSnap = com.houseconsole.app.doorbell.DoorbellPushPrefs.load(dCtx, pushApp.secrets)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showCatItem("today", "home today readiness closed waste bins battery watch maintenance visits") && !isRestrictedSession && !forcedKidMode) {
            item(key = "home_today_digest") {
                val secItems = remember(allEntities) {
                    allEntities.values.mapNotNull { e ->
                        val kind = when {
                            e.id.startsWith("lock.") -> com.houseconsole.app.core.SecurityItemKind.LOCK
                            e.id.startsWith("cover.") -> com.houseconsole.app.core.SecurityItemKind.SHUTTER
                            e.id.startsWith("binary_sensor.") && e.id.contains("door") -> com.houseconsole.app.core.SecurityItemKind.DOOR
                            e.id.startsWith("binary_sensor.") && e.id.contains("window") -> com.houseconsole.app.core.SecurityItemKind.WINDOW
                            e.id.startsWith("binary_sensor.") && e.id.contains("leak") -> com.houseconsole.app.core.SecurityItemKind.LEAK
                            else -> return@mapNotNull null
                        }
                        val open = e.state.lowercase() in setOf("on", "open", "unlocked", "detected")
                        com.houseconsole.app.core.SecuritySensorSnapshot(e.id, e.name, kind, open, areaId = areaOf[e.id].orEmpty())
                    }
                }
                val secReport = remember(secItems, appConfig.entities.securityPanel) {
                    com.houseconsole.app.core.SecurityReadinessPolicy.evaluate(secItems, appConfig.entities.securityPanel)
                }
                val lowBats = remember(allEntities, appConfig.entities.lowBatteryThresholdPct) {
                    com.houseconsole.app.core.LowBatteryWatchPolicy.scan(
                        allEntities.mapValues { it.value.name to it.value.state },
                        lowThresholdPct = appConfig.entities.lowBatteryThresholdPct,
                        onlyFlagged = true,
                    )
                }
                HouseholdReadyCheckSection(
                    securityReport = secReport,
                    wasteBins = appConfig.entities.wasteBins,
                    lowBatteries = lowBats,
                    upkeepTasks = appConfig.entities.upkeepTasks,
                    visits = appConfig.entities.frontDoorVisits,
                    onUpdateUpkeep = { next -> onUpdateEntityConfig?.invoke(appConfig.entities.copy(upkeepTasks = next)) },
                )
            }
        }
        if (showCatItem("intercom", "intercom baby monitor cry smoke alarm quiet hours doorbell opener whisper stt transcript stun turn privacy") && onUpdateEntityConfig != null && !isRestrictedSession && !forcedKidMode) {
            item(key = "intercom_monitor_settings") {
                IntercomAndMonitorSettingsCard(
                    entityConfig = appConfig.entities,
                    onUpdate = { onUpdateEntityConfig(it) },
                )
            }
        }
        if (showCatItem("household", "maintenance log chores filter smoke alarm gutters upkeep") && onUpdateEntityConfig != null && !isRestrictedSession && !forcedKidMode) {
            item(key = "maintenance_log_card") {
                MaintenanceLogCard(
                    tasks = appConfig.entities.upkeepTasks,
                    onUpdateTasks = { next -> onUpdateEntityConfig(appConfig.entities.copy(upkeepTasks = next)) },
                )
            }
        }
        if (showCatItem("rooms", "front door visits timeline delivery parcel visitor") && !isRestrictedSession && !forcedKidMode) {
            item(key = "front_door_visits_card") {
                FrontDoorVisitsCard(
                    visits = appConfig.entities.frontDoorVisits,
                )
            }
        }
        if (showCatItem("kiosk", "room positioning bluetooth ble floor beacon calibrate") && positioning != null && !isRestrictedSession && !forcedKidMode) {
            item {
                RoomPositioningSection(positioning, areas, pausedUntilIdle = positioningPaused)
            }
        }
        if (showCatItem("kiosk", "ambient screensaver clock weather night sky sleep") && kioskPrefs != null && !isRestrictedSession && !forcedKidMode) {
            item(key = "ambient_settings") {
                AmbientSettingsCard(
                    prefs = kioskPrefs,
                    onPreviewAmbient = { act.previewAmbient() },
                    onAmbientEnabledChange = { act.ambientMode(it) },
                    showInAppIdleControls = com.houseconsole.app.BuildConfig.KIOSK_EDITION || isTabletDisplay,
                )
            }
        }
        if (showCatItem("kiosk", "kiosk lock pin wall tablet immersive android settings") && kioskPrefs != null && com.houseconsole.app.BuildConfig.KIOSK_EDITION && !isRestrictedSession && !forcedKidMode) {
            item {
                KioskSettingsSection(
                    prefs = kioskPrefs,
                    onLaunchYouTubeMusic = onLaunchYouTubeMusic,
                    onLaunchHomeAssistant = onLaunchHomeAssistant,
                    onTestGestureAction = onTestGestureAction,
                )
            }
        }
        if (showCatItem("ai", "gemma on device ai local llm model voice intelligence") && gemmaManager != null && !isRestrictedSession && !forcedKidMode) {
            item { OnDeviceAiSettingsCard(gemmaManager, configStore) }
        }
        if (showCatItem("ai", "mcp local tool gateway ai server bearer token api advanced developer labs") && !isRestrictedSession && !forcedKidMode) {
            item(key = "local_mcp_gateway") {
                val mcpCtx = androidx.compose.ui.platform.LocalContext.current
                val mcpApp = mcpCtx.house
                var mcpCfg by remember { mutableStateOf(com.houseconsole.app.core.LocalMcpGateway.loadConfig(mcpCtx, mcpApp.secrets)) }
                var copiedToken by remember { mutableStateOf(false) }
                var advancedExpanded by remember { mutableStateOf(mcpCfg.enabled) }
                val showAdvancedBody = advancedExpanded || qTokens.isNotEmpty()
                Section("Advanced & Developer") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(t.sunken)
                            .clickable { advancedExpanded = !advancedExpanded }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Local MCP AI Gateway", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                if (mcpCfg.enabled) "Active on port ${mcpCfg.port}" else "Optional local AI tool server · disabled by default",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                            )
                        }
                        MdiIcon(if (showAdvancedBody) "chevron-up" else "chevron-down", t.inkMuted, Modifier.size(18.dp))
                    }
                    if (showAdvancedBody) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Expose read-only smart-home state (or opt-in safe light/scene tools) over local HTTP JSON-RPC 2.0 to local AI agents like Claude Desktop or OpenCode.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Enable Local MCP Server (:${mcpCfg.port})", style = WcType.body, color = t.ink)
                            Text(
                                if (mcpCfg.enabled) "Listening on ${if (mcpCfg.allowLan) "LAN IPv4" else "127.0.0.1"}:${mcpCfg.port}" else "Disabled by default",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                            )
                        }
                        Switch(
                            checked = mcpCfg.enabled,
                            onCheckedChange = { on ->
                                com.houseconsole.app.core.LocalMcpGateway.saveConfig(mcpCtx, on, mcpCfg.allowLan, mcpCfg.allowWrites, mcpCfg.port)
                                mcpCfg = com.houseconsole.app.core.LocalMcpGateway.loadConfig(mcpCtx, mcpApp.secrets)
                                com.houseconsole.app.core.LocalMcpGateway.syncRuntime(mcpApp, mcpApp.scope)
                            },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                        )
                    }
                    if (mcpCfg.enabled) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Allow LAN connections", style = WcType.body, color = t.ink)
                                Text("Required for desktop AI tools on Wi-Fi (off = loopback only)", style = WcType.bodySm, color = t.inkMuted)
                            }
                            Switch(
                                checked = mcpCfg.allowLan,
                                onCheckedChange = { lan ->
                                    com.houseconsole.app.core.LocalMcpGateway.saveConfig(mcpCtx, mcpCfg.enabled, lan, mcpCfg.allowWrites, mcpCfg.port)
                                    mcpCfg = com.houseconsole.app.core.LocalMcpGateway.loadConfig(mcpCtx, mcpApp.secrets)
                                    com.houseconsole.app.core.LocalMcpGateway.syncRuntime(mcpApp, mcpApp.scope)
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Allow safe light & scene writes", style = WcType.body, color = t.ink)
                                Text("Never allows unlocking doors or disarming alarms", style = WcType.bodySm, color = t.inkMuted)
                            }
                            Switch(
                                checked = mcpCfg.allowWrites,
                                onCheckedChange = { wr ->
                                    com.houseconsole.app.core.LocalMcpGateway.saveConfig(mcpCtx, mcpCfg.enabled, mcpCfg.allowLan, wr, mcpCfg.port)
                                    mcpCfg = com.houseconsole.app.core.LocalMcpGateway.loadConfig(mcpCtx, mcpApp.secrets)
                                },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = t.accent),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(t.accent.copy(alpha = 0.14f))
                                    .clickable {
                                        copyText(mcpCfg.token)
                                        copiedToken = true
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (copiedToken) "Bearer Token Copied ✓" else "Copy Bearer Token",
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                    color = t.accent,
                                    maxLines = 1,
                                )
                            }
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(t.sunken)
                                    .border(1.dp, t.border, RoundedCornerShape(12.dp))
                                    .clickable {
                                        com.houseconsole.app.core.LocalMcpGateway.rotateToken(mcpApp.secrets)
                                        mcpCfg = com.houseconsole.app.core.LocalMcpGateway.loadConfig(mcpCtx, mcpApp.secrets)
                                        copiedToken = false
                                        com.houseconsole.app.core.LocalMcpGateway.syncRuntime(mcpApp, mcpApp.scope)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                            ) {
                                Text("Rotate", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            }
                        }
                    }
                    }
                }
            }
        }
        if (showCatItem("household", "wear watch companion os tile sync") && wearSync != null && !forcedKidMode) {
            item(key = "wear_companion") {
                val wearState by wearSync.state.collectAsState()
                var watchSyncing by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) { wearSync.refreshConnectedWatches() }
                if (wearState.available || !com.houseconsole.app.BuildConfig.KIOSK_EDITION) {
                    Section("Wear OS Watch Companion") {
                        val watches = wearState.connectedWatches
                        val subtitle = when {
                            watches.isNotEmpty() -> "Paired: ${watches.joinToString { it.displayName }} · auto-syncs Home Assistant sign-in & live glance."
                            wearState.available -> "No Wear OS watch currently connected. Install the Wear OS companion APK (house-wear.apk) to auto-sync."
                            else -> "Install House Control on your Wear OS watch for wrist controls, live energy, EV, tiles, and complications."
                        }
                        Text(subtitle, style = WcType.bodySm, color = t.inkMuted)
                        if (!wearState.lastStatus.isNullOrBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(wearState.lastStatus!!, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.accent)
                        }
                        Spacer(Modifier.height(12.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            VectorChip(Icons.Filled.Watch, if (watchSyncing) "Syncing…" else "Sync to Watch") {
                                if (!watchSyncing) {
                                    watchSyncing = true
                                    scope.launch {
                                        wearSync.syncCredentialsNow("manual")
                                        watchSyncing = false
                                    }
                                }
                            }
                            Chip("refresh", "Check Watch") {
                                scope.launch { wearSync.refreshConnectedWatches() }
                            }
                        }
                    }
                }
            }
        }
        if (showCatItem("ai", "learning reset pause suggestions brain") && !isRestrictedSession && !forcedKidMode && (entities[LEARNING_PAUSE] != null || entities[LEARNING_RESET] != null || generated != null)) {
            item {
                val paused = entities[LEARNING_PAUSE]?.state == "off"
                var confirming by remember { mutableStateOf(false) }
                LaunchedEffect(confirming) { if (confirming) { delay(4000); confirming = false } }
                Section("Learning") {
                    val homeZone = LocalHomeZone.current
                    Text(
                        if (paused) "Paused · last learned ${lastLearned(generated, homeZone)}"
                        else "Learning · nightly at 03:00 (last: ${lastLearned(generated, homeZone)})",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (entities[LEARNING_PAUSE] != null) Chip("pause-circle-outline", if (paused) "Resume" else "Pause") { act.togglePause() }
                        Chip("lightning-bolt-outline", "Suggested actions", s.rightNow) { act.rightNow(!s.rightNow) }
                        if (entities[LEARNING_RESET] != null) Chip("restore", if (confirming) "Tap again to confirm" else "Reset learning") { if (!confirming) confirming = true else { confirming = false; act.reset() } }
                    }
                }
            }
        }
        if (showCatItem("rooms", "connection home entities json setup ha companion")) item {
            Section("Connection & Home") {
                val haSummary = listOfNotNull(
                    appConfig.haLocalUrl.takeIf { it.isNotBlank() },
                    appConfig.haRemoteUrl.takeIf { it.isNotBlank() },
                ).joinToString(" · ").ifBlank { "Not configured" }
                val threeDOn = appConfig.hasHouseServer
                val hasHouseUrl = appConfig.hasHouseUrl
                val toggle3d: (Boolean) -> Unit = { on ->
                    if (configStore != null) {
                        when {
                            !on -> configStore.update { it.copy(device3dOverride = false) }
                            hasHouseUrl -> configStore.update { it.copy(device3dOverride = true) }
                            else -> act.openSetup(1)
                        }
                    } else {
                        act.openSetup(1)
                    }
                }
                Text("HA: $haSummary", style = WcType.bodySm, color = t.inkMuted)
                if (!isRestrictedSession && !forcedKidMode) {
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        VectorChip(Icons.Filled.Tune, "Connection Setup") { act.openSetup(0) }
                        if (onBuildPairingBundle != null && isHaAdmin && !forcedKidMode) {
                            Chip("cellphone-link", "Pair Device (LAN QR)") {
                                runWithAdminPinIfSet { showLanPairingDialog = true }
                            }
                        }
                        if (configStore != null && isHaAdmin) {
                            VectorChip(Icons.Filled.AutoAwesome, "Configure Entities") { showEntityEditor = true }
                            if (qTokens.any { "json" in it || "advanced" in it }) {
                                VectorChip(Icons.Filled.Code, "Entity Config JSON") {
                                    jsonDraft = configStore.exportJson()
                                    jsonError = null
                                    showJsonConfig = true
                                }
                            }
                        }
                        Chip("cog", "HA Companion App") { runWithAdminPinIfSet { act.openHa() } }
                    }
                }
                if (!isHaAdmin) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        buildString {
                            append("Signed in as ${haUserName ?: "non-admin"} · House entity configuration is read-only (editable by Home Assistant admins).")
                            if (!restrictedAccessSummary.isNullOrBlank()) {
                                append(" Access: $restrictedAccessSummary.")
                            }
                        },
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = t.inkMuted,
                    )
                }
            }
        }
        if (showCatItem("rooms", "home wifi ssid ota update url local network") && configStore != null && isHaAdmin && !forcedKidMode) {
            item(key = "wifi_ota_settings") {
                var ssidDraft by remember(appConfig.homeWifiSsid) { mutableStateOf(appConfig.homeWifiSsid) }
                var otaDraft by remember(appConfig.otaUrl) { mutableStateOf(appConfig.otaUrl) }
                var netSavedBanner by remember { mutableStateOf<String?>(null) }
                Section("Home Wi-Fi & App Update Feed") {
                    OutlinedTextField(
                        value = ssidDraft,
                        onValueChange = { ssidDraft = it.take(64); netSavedBanner = null },
                        label = { Text("Pinned Home Wi-Fi SSID (safe LAN detection)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = otaDraft,
                        onValueChange = { otaDraft = it.take(240); netSavedBanner = null },
                        label = { Text("OTA Update Server URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.clip(RoundedCornerShape(12.dp)).background(t.accent)
                                .clickable {
                                    configStore.update { cur ->
                                        cur.copy(
                                            homeWifiSsid = ssidDraft.trim(),
                                            otaUrl = AppConfig.normalizeUrl(otaDraft),
                                        )
                                    }
                                    netSavedBanner = "Saved network & OTA settings"
                                }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) { Text("Save Network", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White) }
                        netSavedBanner?.let {
                            Text(it, style = WcType.bodySm.copy(fontSize = 12.sp), color = Color(0xFF119B67))
                        }
                    }
                }
            }
        }
        if (showCatItem("household", "user access permissions child kid guest account room") && isHaAdmin && onSaveUserAccessPolicies != null) {
            item(key = "user_access_control") {
                UserAccessSettingsCard(
                    haAccounts = haAccounts,
                    allEntities = allEntities,
                    allAreas = allAreas,
                    areaOf = areaOf,
                    labelsOf = labelsOf,
                    policies = appConfig.entities.userAccessPolicies,
                    onRefreshAccounts = { onRefreshHaAccounts?.invoke() },
                    onSavePolicies = { policies -> runWithAdminPinIfSet { onSaveUserAccessPolicies(policies) } },
                )
            }
        }
        if ((showCatItem("household", "in car display android auto carplay store sideload") || showCatItem("rooms", "in car android auto carplay")) && !com.houseconsole.app.BuildConfig.KIOSK_EDITION) {
            item(key = "in_car_display_status") {
                val carCtx = androidx.compose.ui.platform.LocalContext.current
                val installer = remember(carCtx) {
                    runCatching {
                        if (android.os.Build.VERSION.SDK_INT >= 30) {
                            carCtx.packageManager.getInstallSourceInfo(carCtx.packageName).installingPackageName
                        } else {
                            @Suppress("DEPRECATION")
                            carCtx.packageManager.getInstallerPackageName(carCtx.packageName)
                        }
                    }.getOrNull()
                }
                val isPlayInstall = installer == "com.android.vending"
                val flavorText = if (!com.houseconsole.app.BuildConfig.ALLOW_SELF_UPDATE) "Store build (auto-update disabled)" else "Direct OTA build"
                Section("In-Car Display") {
                    Text(
                        "$flavorText · Installer: ${installer ?: "sideload / adb"}",
                        style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (isPlayInstall) {
                            "Installed via Google Play — eligible for standard Android Auto launcher visibility."
                        } else {
                            "Android Auto hides direct OTA/sideloaded builds unless installed via Google Play Internal Testing (phoneStore flavor) or Android Auto Developer Settings → Unknown sources."
                        },
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Remote lock, door, and alarm actions are blocked when you are detected away from home on both Android Auto and CarPlay.",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp),
                        color = t.inkDim,
                    )
                }
            }
        }
        if (showCatItem("rooms", "household config sync save push pull home assistant") && configStore != null && (onPushConfigToHa != null || onPullConfigFromHa != null)) {
            item {
                val remoteShared = remoteSharedConfig
                val roleNote = if (isHaAdmin) {
                    "Admins can edit · all household users auto-read."
                } else {
                    "Read-only for ${haUserName ?: "non-admin"} · editable by HA admins."
                }
                val remoteSummary = when {
                    remoteShared == null && isHaAdmin -> "Stored once per Home Assistant install (no YAML needed). Tap Save to HA to share your entity config across every device and user."
                    remoteShared == null -> "No household config has been saved in Home Assistant yet — ask a Home Assistant admin to open House Control once to sync it."
                    else -> {
                        val homeZone = LocalHomeZone.current
                        val whenStr = if (remoteShared.updatedAt > 0L) {
                            val dt = java.time.Instant.ofEpochMilli(remoteShared.updatedAt).atZone(homeZone)
                            val days = ChronoUnit.DAYS.between(dt.toLocalDate(), LocalDate.now(homeZone))
                            val hhmm = "%02d:%02d".format(dt.hour, dt.minute)
                            when {
                                days <= 0L -> "today $hhmm"
                                days == 1L -> "yesterday $hhmm"
                                else -> "$days days ago"
                            }
                        } else "saved"
                        "Stored in Home Assistant · updated $whenStr. $roleNote"
                    }
                }
                Section("Household Config") {
                    Text(remoteSummary, style = WcType.bodySm, color = t.inkMuted)
                    if (!syncStatus.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(syncStatus!!, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.accent)
                    }
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (isHaAdmin && onPushConfigToHa != null) {
                            VectorChip(Icons.Filled.CloudUpload, if (syncing) "Saving…" else "Save to HA") {
                                if (!syncing) {
                                    syncing = true
                                    syncStatus = null
                                    scope.launch {
                                        onPushConfigToHa()
                                            .onSuccess {
                                                syncStatus = "Saved household config to Home Assistant — all devices & users will sync automatically."
                                            }
                                            .onFailure { syncStatus = "Save failed: ${it.message}" }
                                        syncing = false
                                    }
                                }
                            }
                        }
                        if (onPullConfigFromHa != null) {
                            VectorChip(Icons.Filled.CloudDownload, if (syncing) "Refreshing…" else "Refresh from HA") {
                                if (!syncing) {
                                    syncing = true
                                    syncStatus = null
                                    scope.launch {
                                        onPullConfigFromHa()
                                            .onSuccess { updated -> syncStatus = if (updated) "Loaded latest household config from Home Assistant." else "Already up to date with Home Assistant." }
                                            .onFailure { syncStatus = "Refresh failed: ${it.message}" }
                                        syncing = false
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (showCatItem("appearance", "units metric imperial fahrenheit celsius clock 12h 24h language english us au gb region") && configStore != null && !forcedKidMode) item {
            val unitPrefs = LocalUnitPrefs.current
            Section("Units, Clock & Region") {
                Text(
                    "Resolved: ${unitPrefs.tempUnit} · ${unitPrefs.distanceUnit} · ${unitPrefs.windUnit} · ${unitPrefs.pressureUnit} · ${if (unitPrefs.use12HourClock) "12-hour" else "24-hour"} · ${if (unitPrefs.isUsEnglish) "US English" else "AU/UK English"}",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(10.dp))
                Text("MEASUREMENT SYSTEM", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        com.houseconsole.app.core.ResolvedUnitPrefs.PREF_AUTO to "Auto (HA)",
                        com.houseconsole.app.core.ResolvedUnitPrefs.PREF_METRIC to "Metric (°C, km)",
                        com.houseconsole.app.core.ResolvedUnitPrefs.PREF_IMPERIAL to "US / Imperial (°F, mi)",
                    ).forEach { (key, lbl) ->
                        Chip("ruler", lbl, appConfig.unitSystemPref == key) {
                            configStore.update { it.copy(unitSystemPref = key) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("CLOCK FORMAT", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        com.houseconsole.app.core.ResolvedUnitPrefs.CLOCK_AUTO to "Auto",
                        com.houseconsole.app.core.ResolvedUnitPrefs.CLOCK_12H to "12-hour (AM/PM)",
                        com.houseconsole.app.core.ResolvedUnitPrefs.CLOCK_24H to "24-hour",
                    ).forEach { (key, lbl) ->
                        Chip("clock-outline", lbl, appConfig.clockFormatPref == key) {
                            configStore.update { it.copy(clockFormatPref = key) }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("ENGLISH VARIANT", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkDim)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        com.houseconsole.app.core.ResolvedUnitPrefs.LANG_AUTO to "Auto",
                        com.houseconsole.app.core.ResolvedUnitPrefs.LANG_EN_US to "English (US)",
                        com.houseconsole.app.core.ResolvedUnitPrefs.LANG_EN_AU to "English (AU)",
                        com.houseconsole.app.core.ResolvedUnitPrefs.LANG_EN_GB to "English (UK)",
                    ).forEach { (key, lbl) ->
                        Chip("translate", lbl, appConfig.englishVariant.equals(key, ignoreCase = true)) {
                            configStore.update { it.copy(englishVariant = key) }
                        }
                    }
                }
            }
        }
        if (showCatItem("household", "crash telemetry diagnostics logs sentry webhook support bundle bug") && configStore != null && !forcedKidMode) item {
            val unitPrefs = LocalUnitPrefs.current
            val appCtx = androidx.compose.ui.platform.LocalContext.current
            var reportsRev by remember { mutableStateOf(0) }
            val reports = remember(reportsRev) { com.houseconsole.app.core.CrashTelemetry.listReports() }
            var endpointDraft by remember(appConfig.crashTelemetryEndpoint) { mutableStateOf(appConfig.crashTelemetryEndpoint) }
            var telemetryStatus by remember { mutableStateOf<String?>(null) }
            Section("Diagnostics & Crash Telemetry") {
                Text(
                    "Stored locally: ${reports.size} report(s). All Home Assistant tokens, URLs, IPs, and coordinates are scrubbed before saving or optional upload.",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .clickable { configStore.update { it.copy(crashTelemetryEnabled = !appConfig.crashTelemetryEnabled) } }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text("Opt-in Crash Upload", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                        Text(
                            if (appConfig.crashTelemetryEnabled) "Uploads redacted crash reports to your HTTPS DSN/webhook" else "Off by default — crash logs remain on this device only",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = appConfig.crashTelemetryEnabled,
                        onCheckedChange = { on -> configStore.update { it.copy(crashTelemetryEnabled = on) } },
                    )
                }
                if (appConfig.crashTelemetryEnabled) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = endpointDraft,
                        onValueChange = { endpointDraft = it },
                        label = { Text("Sentry DSN or HTTPS Webhook URL") },
                        placeholder = { Text("https://key@o0.ingest.sentry.io/123") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("content-save-outline", "Save Endpoint") {
                            configStore.update { it.copy(crashTelemetryEndpoint = endpointDraft.trim()) }
                            telemetryStatus = "Endpoint saved."
                        }
                        Chip("cloud-upload-outline", "Upload Pending") {
                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                val sent = com.houseconsole.app.core.CrashTelemetry.uploadPendingIfEnabled(appCtx.applicationContext.house.http, appConfig)
                                telemetryStatus = if (sent > 0) "Uploaded $sent redacted report(s)." else "No pending reports or HTTPS endpoint not set."
                                reportsRev++
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("content-copy", "Copy Support Bundle") {
                        val bundle = com.houseconsole.app.core.CrashTelemetry.buildRedactedSupportBundle(appConfig, unitPrefs)
                        copyText(bundle)
                        telemetryStatus = "Redacted support bundle copied (${bundle.length} chars)."
                    }
                    Chip("bug-check-outline", "Record Test Diagnostic") {
                        com.houseconsole.app.core.CrashTelemetry.recordTestDiagnostic()
                        reportsRev++
                        telemetryStatus = "Recorded test diagnostic locally."
                    }
                    if (reports.isNotEmpty()) {
                        Chip("delete-outline", "Clear Logs (${reports.size})") {
                            com.houseconsole.app.core.CrashTelemetry.clearReports()
                            reportsRev++
                            telemetryStatus = "Cleared local diagnostic logs."
                        }
                    }
                }
                telemetryStatus?.let { msg ->
                    Spacer(Modifier.height(8.dp))
                    Text(msg, style = WcType.bodySm, color = t.accent)
                }
            }
        }
        if (showCatItem("appearance", "device customize overview menu live cameras wall mode assistant update sign out") ||
            showCatItem("household", "device update sign out wall mode")
        ) item {
            Section("This device") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (onCustomizeOverview != null) VectorChip(Icons.Filled.Tune, "Customize Overview") { onCustomizeOverview() }
                    if (onCustomizeMenu != null) Chip("sort", "Customize Menu") { onCustomizeMenu() }
                    if (onOpenAssistant != null) VectorChip(Icons.Filled.AutoAwesome, "Assistant & House Brain") { onOpenAssistant() }
                    if (onOpenBrainLog != null) VectorChip(Icons.Filled.History, "House Brain log") { onOpenBrainLog() }
                    if (!isRestrictedSession && !forcedKidMode) {
                        val allCams = com.houseconsole.app.core.EntityResolver.cameras(entities)
                        if (allCams.isNotEmpty()) {
                            val liveCount = allCams.count { it.id in s.liveOverviewCameraIds }
                            val camLabel = if (liveCount > 0) "Live cameras ($liveCount)" else "Live cameras"
                            Chip("cctv", camLabel, liveCount > 0) { showLiveCameraPicker = true }
                        }
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        Chip("monitor", "Wall mode", wall) { act.wallMode(!wall) }
                        Chip("weather-night", "Night ambient", ambient) { act.ambientMode(!ambient) }
                        Chip("clock-outline", "Preview ambient") { act.previewAmbient() }
                        Chip("monitor", "Screen saver") {
                            runWithAdminPinIfSet {
                                com.houseconsole.app.ambient.HouseAmbientDreamService.openSystemScreenSaverSettings(ctx)
                            }
                        }
                    }
                    if (!forcedKidMode) {
                        if (updaterStatus is com.houseconsole.app.update.Updater.Status.Available && onInstallUpdate != null) {
                            Chip("update", "Download & Install (${updaterStatus.offer.name})", active = true) {
                                updateCheckNote = null
                                onInstallUpdate(updaterStatus.offer)
                            }
                        } else if (onCheckForUpdate != null) {
                            val checkLabel = when (updaterStatus) {
                                is com.houseconsole.app.update.Updater.Status.Downloading -> "Downloading… ${updaterStatus.pct}%"
                                is com.houseconsole.app.update.Updater.Status.Installing -> "Installing update…"
                                else -> if (checkingUpdate) "Checking…" else "Check for updates"
                            }
                            Chip("update", checkLabel) {
                                if (!checkingUpdate &&
                                    updaterStatus !is com.houseconsole.app.update.Updater.Status.Downloading &&
                                    updaterStatus !is com.houseconsole.app.update.Updater.Status.Installing
                                ) {
                                    checkingUpdate = true
                                    updateCheckNote = null
                                    scope.launch {
                                        updateCheckNote = when (val res = onCheckForUpdate()) {
                                            is com.houseconsole.app.update.Updater.CheckResult.UpdateAvailable ->
                                                "Update ${res.offer.name} available — tap Download & Install."
                                            com.houseconsole.app.update.Updater.CheckResult.UpToDate ->
                                                "Already on the latest build."
                                            com.houseconsole.app.update.Updater.CheckResult.Busy ->
                                                "Update already in progress."
                                            com.houseconsole.app.update.Updater.CheckResult.Skipped ->
                                                "Update check skipped on debug build."
                                            is com.houseconsole.app.update.Updater.CheckResult.Error ->
                                                "Check failed: ${res.message}"
                                        }
                                        checkingUpdate = false
                                    }
                                }
                            }
                        }
                        Chip("logout", "Sign out") { runWithAdminPinIfSet { act.signOut() } }
                    }
                }
                if (!updateCheckNote.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(updateCheckNote!!, style = WcType.bodySm, color = t.accent)
                }
                if (forcedKidMode) {
                    Spacer(Modifier.height(8.dp))
                    Text("Managed child account — contact a household admin to change device settings.", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                }
                Spacer(Modifier.height(12.dp))
                Text("Build $build", style = WcType.bodySm, color = t.inkMuted)
            }
        }
        if (showCatItem("ai", "activity logbook history events") && loadLogbook != null) {
            item {
                ActivityCard(online = entities.isNotEmpty(), loadLogbook = loadLogbook)
            }
        }
    }
    if (showLiveCameraPicker) {
        val allCams = com.houseconsole.app.core.EntityResolver.cameras(entities)
        var selected by remember(s.liveOverviewCameraIds) { mutableStateOf(s.liveOverviewCameraIds) }
        AlertDialog(
            onDismissRequest = { showLiveCameraPicker = false },
            title = { Text("Live Overview Cameras") },
            text = {
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "Selected cameras stream live on Overview. Unselected cameras stay tap-to-view.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { selected = allCams.map { it.id }.toSet() }) { Text("Select all") }
                        TextButton(onClick = { selected = emptySet() }) { Text("Clear all") }
                    }
                    Spacer(Modifier.height(4.dp))
                    allCams.forEach { cam ->
                        val checked = cam.id in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    selected = if (checked) selected - cam.id else selected + cam.id
                                }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selected = if (on) selected + cam.id else selected - cam.id
                                },
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(cam.name, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    act.liveOverviewCameraIds(selected)
                    showLiveCameraPicker = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showLiveCameraPicker = false }) { Text("Cancel") }
            },
        )
    }
    if (showLanPairingDialog && onBuildPairingBundle != null) {
        var session by remember { mutableStateOf<com.houseconsole.app.ha.LanPairingManager.ActiveSession?>(null) }
        var pairStatus by remember { mutableStateOf("Waiting for other device on same Wi-Fi…") }
        var secondsLeft by remember { mutableStateOf(90) }
        androidx.compose.runtime.DisposableEffect(showLanPairingDialog) {
            val bundle = onBuildPairingBundle()
            val created = bundle?.let { b ->
                com.houseconsole.app.ha.LanPairingManager.startSenderSession(scope, b) {
                    pairStatus = "Paired & transferred!"
                }
            }
            session = created
            onDispose {
                created?.close()
                session = null
            }
        }
        LaunchedEffect(session) {
            val s = session ?: return@LaunchedEffect
            while (true) {
                val rem = ((s.expiresAtMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
                secondsLeft = rem
                if (rem <= 0) {
                    pairStatus = "Code expired — reopen to generate a new PIN."
                    break
                }
                delay(1000L)
            }
        }
        val activeSession = session
        AlertDialog(
            onDismissRequest = { showLanPairingDialog = false },
            title = { Text("Pair Phone / Tablet (LAN)") },
            text = {
                androidx.compose.foundation.layout.Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (activeSession == null) {
                        Text("Connect to home Wi-Fi and sign in first to share a pairing session.", style = WcType.bodySm, color = t.alert)
                    } else {
                        Text("Note: Transfers your own HA login & permissions. For family members, sign in with their own HA account.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                        val matrix = remember(activeSession.uri) { com.houseconsole.app.core.QrEncoder.encode(activeSession.uri) }
                        androidx.compose.foundation.Canvas(
                            Modifier
                                .size(176.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(10.dp),
                        ) {
                            val cell = size.width / matrix.size.toFloat()
                            for (y in 0 until matrix.size) {
                                for (x in 0 until matrix.size) {
                                    if (matrix.get(x, y)) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = androidx.compose.ui.geometry.Offset(x * cell, y * cell),
                                            size = androidx.compose.ui.geometry.Size(cell, cell),
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            "6-Digit Confirmation PIN: ${activeSession.pin}",
                            style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                            color = t.accent,
                        )
                        Text(
                            activeSession.uri,
                            style = WcType.bodySm.copy(fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                            color = t.inkMuted,
                        )
                        Text("$pairStatus (${secondsLeft}s)", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                    }
                }
            },
            confirmButton = {
                activeSession?.let { s ->
                    TextButton(onClick = { copyText(s.uri) }) { Text("Copy Link") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showLanPairingDialog = false }) { Text("Close") }
            },
        )
    }
    if (showChoreoLivingEditor && onUpdateEntityConfig != null) {
        ChoreographyAndLivingEditorDialog(
            initialChoreography = appConfig.entities.choreography,
            initialLifeEvents = appConfig.entities.lifeEventModes,
            initialFridge = appConfig.entities.fridgeBoard,
            entities = entities,
            areas = areas.map { it.area },
            onSave = { nextC, nextL, nextF ->
                onUpdateEntityConfig(
                    appConfig.entities.copy(choreography = nextC, lifeEventModes = nextL, fridgeBoard = nextF),
                )
            },
            onClose = { showChoreoLivingEditor = false },
        )
    }
    if (showEntityEditor && configStore != null) {
        EntityConfigEditorDialog(
            initial = appConfig.entities,
            entities = entities,
            onSave = { updatedEntities ->
                configStore.update { it.copy(entities = updatedEntities) }
                showEntityEditor = false
                if (onPushConfigToHa != null) {
                    scope.launch {
                        onPushConfigToHa()
                            .onSuccess { syncStatus = "Saved & synced to Home Assistant." }
                            .onFailure { syncStatus = "Saved locally; HA sync failed: ${it.message}" }
                    }
                }
            },
            onOpenRawJson = {
                jsonDraft = configStore.exportJson()
                jsonError = null
                showJsonConfig = true
            },
            onClose = { showEntityEditor = false },
        )
    }
    if (showJsonConfig && configStore != null) {
        AlertDialog(
            onDismissRequest = { showJsonConfig = false },
            title = { Text("Entity & App Config (JSON)") },
            text = {
                androidx.compose.foundation.layout.Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "Map optional entities (Solar/Battery, EV, Pool, Appliances, Weather/AQI, Broadcast script) or copy/paste your config between devices.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = jsonDraft,
                        onValueChange = { jsonDraft = it; jsonError = null },
                        modifier = Modifier.fillMaxWidth().height(260.dp),
                        textStyle = WcType.bodySm,
                    )
                    if (!jsonError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(jsonError!!, style = WcType.bodySm, color = t.alert)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    configStore.importJson(jsonDraft)
                        .onSuccess {
                            showJsonConfig = false
                            if (onPushConfigToHa != null) {
                                scope.launch {
                                    onPushConfigToHa()
                                        .onSuccess { syncStatus = "Saved & synced to Home Assistant." }
                                        .onFailure { syncStatus = "Saved locally; HA sync failed: ${it.message}" }
                                }
                            }
                        }
                        .onFailure { jsonError = "Invalid JSON: ${it.message}" }
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { copyText(jsonDraft) }) { Text("Copy") }
                    TextButton(onClick = { showJsonConfig = false }) { Text("Cancel") }
                }
            },
        )
    }
    pendingAdminPinAction?.let { action ->
        val kp = kioskPrefs
        if (kp == null) {
            pendingAdminPinAction = null
        } else {
            var enteredPin by remember { mutableStateOf("") }
            var pinErr by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { pendingAdminPinAction = null },
                title = { Text("Enter Kiosk Admin PIN") },
                text = {
                    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = enteredPin,
                            onValueChange = { enteredPin = it.filter(Char::isDigit).take(8); pinErr = null },
                            label = { Text("Admin PIN") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword,
                                autoCorrectEnabled = false,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        pinErr?.let { msg -> Text(msg, style = WcType.bodySm, color = t.alert) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        when (val res = kp.verifyAdminPinResult(enteredPin)) {
                            KioskPreferences.PinVerifyResult.Success -> {
                                pendingAdminPinAction = null
                                action()
                            }
                            is KioskPreferences.PinVerifyResult.Wrong -> {
                                pinErr = if (res.attemptsRemainingBeforeLockout > 0) {
                                    "Incorrect Admin PIN (${res.attemptsRemainingBeforeLockout} attempts left)"
                                } else "Incorrect Admin PIN"
                                enteredPin = ""
                            }
                            is KioskPreferences.PinVerifyResult.Locked -> {
                                pinErr = "Too many attempts · try again in ${res.remainingSeconds}s"
                                enteredPin = ""
                            }
                        }
                    }) { Text("Unlock") }
                },
                dismissButton = {
                    TextButton(onClick = { pendingAdminPinAction = null }) { Text("Cancel") }
                },
            )
        }
    }
}

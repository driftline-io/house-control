package com.houseconsole.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.sp
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.houseconsole.app.ha.HaSocket
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import com.houseconsole.app.ui.HouseTheme
import com.houseconsole.app.ui.LightsScreen
import com.houseconsole.app.ui.Palette
import com.houseconsole.app.ui.SignInScreen
import com.houseconsole.app.ui.rise
import com.houseconsole.app.ui.roomsOf
import com.houseconsole.app.ui.notYet
import com.houseconsole.app.update.Updater
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class MainActivity : ComponentActivity() {
    /** A room asked for by a deep link (housecontrol://room/<area id>) */
    private val focus = mutableStateOf<String?>(null)
    /** A console section asked for by a deep link (housecontrol://console/<section>) */
    private val targetSection = mutableStateOf<String?>(null)
    private val open3d = mutableStateOf(false)
    private val in3dMode = mutableStateOf(false)
    /** The wall tablet's mode: the screen kept on, the system bars hidden (remembered on this device) */
    private val wallMode = mutableStateOf(false)
    /** Wall tablet night ambient clock display preference & active state */
    private val ambientMode = mutableStateOf(true)
    private val ambientActive = mutableStateOf(false)
    /** True while previewing Ambient from Settings — suppresses camera motion/face auto-wake. */
    private val ambientPreview = mutableStateOf(false)
    @Volatile private var ambientEnteredAtMs: Long = 0L
    /** The console's Settings view shown (from the cog), and its settings on this device */
    private val settingsOpen = mutableStateOf(false)
    /** Active sub-category inside Settings ("hub" = top-level category picker). */
    private val settingsCategory = mutableStateOf("hub")
    /** Scrolls Settings directly to Ambient & Screen Saver when opened from Android's Screen Saver gear. */
    private val focusAmbientSettings = mutableStateOf(false)
    /** Re-openable Setup Wizard (from Settings -> Connection & 3D Setup) */
    private val setupOpen = mutableStateOf(false)
    private val setupInitialStep = mutableStateOf(0)
    private val lastTouchMs = mutableStateOf(System.currentTimeMillis())

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        lastTouchMs.value = System.currentTimeMillis()
        return super.dispatchTouchEvent(ev)
    }
    private val consoleSettings = mutableStateOf(com.houseconsole.app.ui.ConsoleSettings())
    private fun saveSettings(s: com.houseconsole.app.ui.ConsoleSettings) {
        consoleSettings.value = s
        getSharedPreferences("app", MODE_PRIVATE).edit()
            .putString("theme", s.theme)
            .putBoolean("rightNow", s.rightNow)
            .putLong("resetAt", s.resetAt)
            .putStringSet("hidden", s.hidden)
            .putStringSet("liveOverviewCameraIds", s.liveOverviewCameraIds)
            .apply()
    }

    private fun setWallMode(on: Boolean) {
        wallMode.value = on
        getSharedPreferences("app", MODE_PRIVATE).edit().putBoolean("wall", on).apply()
        val keepOn = on && !house.kioskPrefs.isEnabled()
        if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
        if (on) { c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent)
        com.houseconsole.app.kiosk.KioskLockManager.applyWindowFlags(this, house.kioskPrefs.isEnabled())
        if (getSharedPreferences("app", MODE_PRIVATE).getBoolean("wall", false)) window.decorView.post { setWallMode(true) }
        ambientMode.value = getSharedPreferences("app", MODE_PRIVATE).getBoolean("ambient", true)
        lastTouchMs.value = System.currentTimeMillis()
        getSharedPreferences("app", MODE_PRIVATE).let { p ->
            consoleSettings.value = com.houseconsole.app.ui.ConsoleSettings(
                theme = p.getString("theme", "auto") ?: "auto",
                rightNow = p.getBoolean("rightNow", true),
                resetAt = p.getLong("resetAt", 0),
                hidden = p.getStringSet("hidden", emptySet())?.toSet() ?: emptySet(),
                liveOverviewCameraIds = p.getStringSet("liveOverviewCameraIds", emptySet())?.toSet() ?: emptySet(),
            )
        }
        setContent { Root() }
    }

    override fun onResume() {
        super.onResume()
        com.houseconsole.app.kiosk.MotionWakeService.setAppInForeground(true)
        com.houseconsole.app.kiosk.KioskLockManager.applyOnResume(this)
        runCatching { com.houseconsole.app.assistant.BrainService.sync(this) }
        lifecycleScope.launch { house.ha.refreshLabelsIfNonAdmin() }
    }

    override fun onPause() {
        com.houseconsole.app.kiosk.MotionWakeService.setAppInForeground(false)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        com.houseconsole.app.ui.CameraStreamPool.releaseAllDetached()
        com.houseconsole.app.widget.HouseStatusWidgetProvider.updateAll(this)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    override fun onStart() {
        super.onStart()
        val app = house
        if (app.auth.signedIn.value && app.config.current.setupComplete && app.config.current.hasHaUrl) {
            app.ha.start()
            app.ha.reconnect()
        }
        lifecycleScope.launch { app.updater.check() }
    }

    private fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(com.houseconsole.app.ambient.HouseAmbientDreamService.EXTRA_OPEN_SETTINGS, false) == true) {
            settingsOpen.value = true
            focusAmbientSettings.value = true
            intent.removeExtra(com.houseconsole.app.ambient.HouseAmbientDreamService.EXTRA_OPEN_SETTINGS)
        }
        val uri = intent?.data ?: return
        when (uri.host) {
            "auth" -> lifecycleScope.launch {
                house.auth.finish(uri)
                if (house.auth.signedIn.value && house.config.current.setupComplete) house.ha.start()
            }
            "room" -> focus.value = uri.pathSegments.firstOrNull()
            "console" -> targetSection.value = uri.pathSegments.firstOrNull() ?: "overview"
            "house" -> if (house.config.current.hasHouseServer) open3d.value = true
        }
    }

    private fun signIn() = lifecycleScope.launch {
        runCatching {
            CustomTabsIntent.Builder().build().launchUrl(this@MainActivity, house.auth.loginUri())
        }.onFailure {
            house.auth.error.value = it.message ?: "Could not launch Home Assistant sign-in."
        }
    }

    private fun openHomeAssistant(path: String = "lovelace/0") {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("homeassistant://navigate/$path"))) }
        catch (_: ActivityNotFoundException) { packageManager.getLaunchIntentForPackage("io.homeassistant.companion.android")?.let { startActivity(it) } }
    }

    @Composable
    private fun Root() {
        val app = house
        val appConfig by app.config.config.collectAsState()
        val signedIn by app.auth.signedIn.collectAsState()
        val error by app.auth.error.collectAsState()
        val haLink by app.ha.link.collectAsState()
        val isHaAdmin by app.ha.isAdmin.collectAsState()
        val remoteShared by app.ha.remoteSharedConfig.collectAsState()
        val remoteChecked by app.ha.remoteConfigChecked.collectAsState()
        // Single household config per Home Assistant install (admin-only Lovelace storage): all users auto-read; admins auto-seed once if HA has none yet.
        androidx.compose.runtime.LaunchedEffect(remoteShared, remoteChecked, isHaAdmin, haLink) {
            if (remoteShared != null) {
                app.config.applySharedConfig(remoteShared!!, force = !isHaAdmin && remoteShared!!.updatedAt != app.config.current.lastSyncedConfigAt)
            } else if (remoteChecked &&
                haLink == HaSocket.Link.Online &&
                isHaAdmin &&
                app.config.current.activeHomeId == "primary" &&
                app.config.current.lastSyncedConfigAt == 0L &&
                app.config.current.entities.hasAnyEntityMapping()
            ) {
                runCatching {
                    val shared = app.config.current.toSharedHomeConfig()
                    app.ha.saveSharedConfig(shared)
                    app.config.markConfigSynced(shared.updatedAt)
                }
            }
        }
        // Zero-config entity onboarding: on first online admin launch with empty device mappings,
        // automatically scan HA states and populate matching solar/battery/EV/weather/doorbell entities once.
        androidx.compose.runtime.LaunchedEffect(haLink, isHaAdmin, remoteChecked) {
            if (haLink != HaSocket.Link.Online || !isHaAdmin || !remoteChecked) return@LaunchedEffect
            val prefs = getSharedPreferences("app", MODE_PRIVATE)
            if (prefs.getBoolean("auto_detect_entities_v1", false)) return@LaunchedEffect
            val curEntities = app.ha.entities.value
            if (curEntities.isEmpty()) return@LaunchedEffect
            prefs.edit().putBoolean("auto_detect_entities_v1", true).apply()
            val detected = com.houseconsole.app.core.EntityAutoDetector.detect(app.config.current.entities, curEntities)
            if (detected.filledCount > 0) {
                app.config.update { cur -> cur.copy(entities = detected.config) }
                runCatching {
                    val shared = app.config.current.toSharedHomeConfig()
                    app.ha.saveSharedConfig(shared)
                    app.config.markConfigSynced(shared.updatedAt)
                }
            }
        }
        // Only observe sun.sun elevation at Root() so unrelated sensor ticks never recompose the entire activity tree
        val elev by androidx.compose.runtime.produceState<Double?>(
            initialValue = null,
            key1 = app.ha,
        ) {
            app.ha.entities.collect { map ->
                val next = map["sun.sun"]?.double("elevation")
                if (value != next) value = next
            }
        }
        // the console's theme by the sun (theme.js: dark below -2°, light above 2°, between them as it was), dimmed late at night
        // (as last shown, kept on this device: a dark flash at every launch until the sun's position came in otherwise)
        val prefs = remember { getSharedPreferences("app", MODE_PRIVATE) }
        var dark by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(prefs.getBoolean("dark", false)) }
        androidx.compose.runtime.LaunchedEffect(dark) { prefs.edit().putBoolean("dark", dark).apply() }
        if (elev != null) { if (elev!! < -2) dark = true else if (elev!! > 2) dark = false }
        com.houseconsole.app.core.ThemeSchedulePolicy.scheduledDark(
            java.time.Instant.ofEpochMilli(com.houseconsole.app.ui.clockMinute()).atZone(app.ha.homeZone.collectAsState().value).hour,
            appConfig,
        )?.let { dark = it }
        when (consoleSettings.value.theme) { "light" -> dark = false; "dark" -> dark = true }
        val homeZone by app.ha.homeZone.collectAsState()
        val haUnitSystem by app.ha.unitSystem.collectAsState()
        val unitPrefs = remember(appConfig.unitSystemPref, appConfig.clockFormatPref, appConfig.englishVariant, haUnitSystem) {
            com.houseconsole.app.core.ResolvedUnitPrefs.resolve(appConfig, haUnitSystem)
        }
        val nowMs = com.houseconsole.app.ui.clockMinute()
        val hour = java.time.Instant.ofEpochMilli(nowMs).atZone(homeZone).hour
        val systemHighContrast = com.houseconsole.app.ui.rememberSystemHighContrast()
        val useHighContrast = when (appConfig.highContrastMode) {
            com.houseconsole.app.core.AppConfig.CONTRAST_HIGH -> true
            com.houseconsole.app.core.AppConfig.CONTRAST_STANDARD -> false
            else -> systemHighContrast
        }
        val tokens = com.houseconsole.app.ui.WcTokens.resolve(
            dark = dark,
            isDimHour = com.houseconsole.app.core.ThemeSchedulePolicy.isDimHour(hour, appConfig),
            highContrast = useHighContrast,
        )
        val kioskActiveForUi by app.kioskPrefs.enabled.collectAsState()
        val screenHealthEnabled by app.kioskPrefs.screenHealth.collectAsState()
        // Subtle anti-burn-in / image-retention pixel shift (±3 dp X, ±2 dp Y every 2 minutes)
        val burnInActive = wallMode.value || (kioskActiveForUi && screenHealthEnabled)
        val wallStep = if (burnInActive) ((nowMs / 120_000L) % 9L).toInt() else -1
        val nudgeX = when (wallStep) { 0 -> (-3).dp; 1 -> 0.dp; 2 -> 3.dp; 3 -> 3.dp; 4 -> 3.dp; 5 -> 0.dp; 6 -> (-3).dp; 7 -> (-3).dp; else -> 0.dp }
        val nudgeY = when (wallStep) { 0 -> (-2).dp; 1 -> (-2).dp; 2 -> (-2).dp; 3 -> 0.dp; 4 -> 2.dp; 5 -> 2.dp; 6 -> 2.dp; 7 -> 0.dp; else -> 0.dp }
        val darkBars = tokens.dark || in3dMode.value || ambientActive.value
        androidx.compose.runtime.LaunchedEffect(darkBars) {
            val style = if (darkBars) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !darkBars
                isAppearanceLightNavigationBars = !darkBars
            }
        }
        val needsSetup = !appConfig.setupComplete || !signedIn || !appConfig.hasHaUrl || setupOpen.value
        com.houseconsole.app.ui.WcTheme(tokens, homeZone = homeZone, unitPrefs = unitPrefs) { Surface(Modifier.fillMaxSize(), color = tokens.canvas) {
            Box(Modifier.fillMaxSize()) {
                if (needsSetup) {
                    var reauthedInWizard by remember(setupOpen.value) { mutableStateOf(false) }
                    com.houseconsole.app.ui.SetupWizardScreen(
                        initialConfig = appConfig,
                        signedIn = signedIn,
                        authError = error,
                        http = app.http,
                        onTestToken = { url, tok -> app.auth.testConnection(url, tok) },
                        onSaveToken = { cfg, tok ->
                            reauthedInWizard = true
                            app.config.save(cfg)
                            app.auth.saveLongLivedToken(tok)
                        },
                        onStartOAuth = { cfg ->
                            reauthedInWizard = true
                            app.config.save(cfg)
                            signIn()
                        },
                        onFinish = { cfg ->
                            val prev = app.config.current
                            val haUrlChanged = !cfg.haLocalUrl.equals(prev.haLocalUrl, ignoreCase = true) ||
                                !cfg.haRemoteUrl.equals(prev.haRemoteUrl, ignoreCase = true)
                            if (haUrlChanged && !reauthedInWizard) {
                                com.houseconsole.app.ui.clearMediaArtworkCache()
                                app.ha.clearAllLocalData()
                                app.scope.launch { app.auth.signOut() }
                                app.config.save(cfg.copy(setupComplete = false))
                                return@SetupWizardScreen
                            }
                            app.config.save(cfg.copy(setupComplete = true))
                            setupOpen.value = false
                            app.ha.stop()
                            app.ha.start()
                        },
                        onPairBundle = { bundle ->
                            com.houseconsole.app.ui.clearMediaArtworkCache()
                            app.ha.clearAllLocalData()
                            app.config.save(
                                app.config.current.copy(
                                    homeName = bundle.homeName,
                                    haLocalUrl = bundle.haLocalUrl,
                                    haRemoteUrl = bundle.haRemoteUrl,
                                    authMode = bundle.authMode,
                                    oauthClientId = bundle.oauthClientId,
                                    enable3d = bundle.enable3d,
                                    houseLocalUrl = bundle.houseLocalUrl,
                                    houseRemoteUrl = bundle.houseRemoteUrl,
                                    homeWifiSsid = bundle.homeWifiSsid,
                                    setupComplete = true,
                                ),
                            )
                            app.auth.importPairedCredentials(bundle.llatToken, bundle.refreshToken)
                            setupOpen.value = false
                            app.ha.stop()
                            app.ha.start()
                        },
                        onCancel = if (setupOpen.value && signedIn && appConfig.setupComplete) ({ setupOpen.value = false }) else null,
                        initialStep = if (setupOpen.value && signedIn && appConfig.hasHaUrl) setupInitialStep.value else 0,
                    )
                } else {
                    Console(pixelShiftX = nudgeX, pixelShiftY = nudgeY)
                }
            }
            // the console's night veil (data-dim: the dark theme at night, toned down a further 22%)
            if (tokens.isDim) Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.22f)))
        } }
    }

    @Composable
    private fun Console(
        pixelShiftX: androidx.compose.ui.unit.Dp = 0.dp,
        pixelShiftY: androidx.compose.ui.unit.Dp = 0.dp,
    ) {
        val app = house
        val unitPrefs = com.houseconsole.app.ui.LocalUnitPrefs.current
        val appConfig by app.config.config.collectAsState()
        val rawEntities by app.ha.entities.collectAsState()
        val hiddenIds by app.ha.hiddenIds.collectAsState()
        val rawAreas by app.ha.areas.collectAsState()
        val areaOf by app.ha.areaOf.collectAsState()
        val deviceOf by app.ha.deviceOf.collectAsState()
        val platformOf by app.ha.platformOf.collectAsState()
        val labelsOf by app.ha.labelsOf.collectAsState()
        val haUser by app.ha.currentUser.collectAsState()
        val isHaAdmin by app.ha.isAdmin.collectAsState()
        val haAccounts by app.ha.haAccounts.collectAsState()
        val policyReady by app.ha.policyReady.collectAsState()
        val guestStore = remember { com.houseconsole.app.ui.GuestModeStore(this@MainActivity, app.secrets) }
        var guestState by remember { mutableStateOf(guestStore.load()) }
        var showGuestSetup by remember { mutableStateOf(false) }
        val activeAccessPolicy = remember(haUser, isHaAdmin, appConfig.entities.userAccessPolicies) {
            com.houseconsole.app.core.UserAccessControl.resolveActivePolicy(
                userId = haUser?.id,
                userName = haUser?.name,
                isAdmin = isHaAdmin,
                policies = appConfig.entities.userAccessPolicies,
            )
        }
        val allowedTabSet = remember(activeAccessPolicy) {
            com.houseconsole.app.core.UserAccessControl.allowedTabs(activeAccessPolicy)
        }
        val allVisibleEntities = remember(rawEntities, hiddenIds) {
            if (hiddenIds.isEmpty()) rawEntities
            else rawEntities.filter { (id, e) -> id !in hiddenIds || e.domain !in HaSocket.HIDDEN_DISPLAY_DOMAINS }
        }
        val selfPersonId = remember(haUser, allVisibleEntities) {
            com.houseconsole.app.family.FamilyLocatorCore.resolveSelfMemberId(haUser?.id, haUser?.name, allVisibleEntities)
        }
        val selfPersonRole = remember(selfPersonId, labelsOf, allVisibleEntities) {
            com.houseconsole.app.core.UserAccessControl.resolvePersonRole(selfPersonId, labelsOf, allVisibleEntities)
        }
        val canPauseOwnLocation = remember(isHaAdmin, selfPersonRole) {
            com.houseconsole.app.core.UserAccessControl.canPauseLocation(isHaAdmin, selfPersonRole)
        }
        val forcedKidMode = remember(selfPersonRole) {
            com.houseconsole.app.core.UserAccessControl.isForcedKidMode(selfPersonRole)
        }
        val canUse3d = false
        val entities = remember(allVisibleEntities, areaOf, activeAccessPolicy, policyReady, isHaAdmin) {
            if (!policyReady && !isHaAdmin && app.ha.isRestrictedOrChildSession()) emptyMap()
            else com.houseconsole.app.core.UserAccessControl.filterEntities(allVisibleEntities, areaOf, activeAccessPolicy)
        }
        val areas = remember(rawAreas, activeAccessPolicy, policyReady, isHaAdmin) {
            if (!policyReady && !isHaAdmin && app.ha.isRestrictedOrChildSession()) emptyList()
            else com.houseconsole.app.core.UserAccessControl.filterAreas(rawAreas, activeAccessPolicy)
        }
        // Keep transport-level gate in HaSocket synchronized with Guest Mode & per-user policy (keyed on entity IDs, not live values!)
        val visibleEntityKeys = remember(allVisibleEntities.keys) { allVisibleEntities.keys }
        androidx.compose.runtime.LaunchedEffect(activeAccessPolicy, selfPersonRole, guestState, rawAreas, areaOf, visibleEntityKeys) {
            val guestAllowedAreas = if (guestState.allowedAreaIds.isNotEmpty()) {
                guestState.allowedAreaIds
            } else {
                rawAreas
                    .filterNot { "master" in it.name.lowercase() || "bedroom" in it.name.lowercase() }
                    .map { it.id }
                    .toSet()
            }
            val guestEntityIds = allVisibleEntities.values
                .filter { e ->
                    val aid = areaOf[e.id]
                    aid in guestAllowedAreas && e.domain in setOf("light", "climate", "media_player", "fan", "cover", "switch") &&
                        !com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id) &&
                        e.id != appConfig.entities.poolHeater &&
                        "master" !in e.name.lowercase()
                }
                .map { it.id }
                .toSet()
            app.ha.updateAccessContext(
                policy = activeAccessPolicy,
                personRole = selfPersonRole,
                guestActive = guestState.active,
                guestAreaIds = guestAllowedAreas,
                guestEntityIds = guestEntityIds,
            )
            if (guestState.active) com.houseconsole.app.ui.CameraStreamPool.releaseAll()
        }
        // Fail closed while waiting for initial user identity & policy verification on restricted/unverified sessions
        if (!policyReady && haUser == null && app.ha.isRestrictedOrChildSession() && !guestState.active) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.CircularProgressIndicator()
                    Text("Verifying household access…", style = com.houseconsole.app.ui.WcType.bodySm, color = com.houseconsole.app.ui.LocalWc.current.inkMuted)
                }
            }
            return
        }
        val weatherId = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.weatherId(appConfig, entities) }
        val homeName = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.homeName(appConfig, entities) }
        val remoteShared by app.ha.remoteSharedConfig.collectAsState()
        val link by app.ha.link.collectAsState()
        val update by app.updater.status.collectAsState()
        val dismissedUpdateCode by app.updater.dismissedVersionCode.collectAsState()
        val room by focus
        val section by targetSection
        val online = link == HaSocket.Link.Online
        val scope = rememberCoroutineScope()
        val rooms = remember(entities, areas, areaOf) { roomsOf(entities, areas, areaOf) }
        // Periodic update check (every 15 min): notifies via UpdateBar, never auto-downloads or auto-installs
        androidx.compose.runtime.LaunchedEffect(Unit) {
            while (true) {
                kotlinx.coroutines.delay(15 * 60_000L)
                app.updater.check()
            }
        }
        // the rain facts (weather.js), shared from the always-on assistant engine
        val weatherFacts by app.assistant.weatherFacts.collectAsState()
        var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(com.houseconsole.app.ui.Tab.Overview) }
        val t = com.houseconsole.app.ui.LocalWc.current
        val curHaF = com.houseconsole.app.ui.LocalUnitPrefs.current.haIsFahrenheit
        val rawSummaries = remember(entities, areas, areaOf, curHaF) {
            com.houseconsole.app.ui.areaSummaries(entities, areas, areaOf, haIsFahrenheit = curHaF)
        }
        val wallLikeDisplay = wallMode.value || BuildConfig.KIOSK_EDITION || androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 840
        val hidePrivateWallAreas = remember(wallLikeDisplay, appConfig.entities.lifeEventModes, entities) {
            wallLikeDisplay && com.houseconsole.app.core.LifeEventModesEngine.shouldHidePrivateAreasOnWall(appConfig)
        }
        val summaries = remember(rawSummaries, hidePrivateWallAreas) {
            if (!hidePrivateWallAreas) rawSummaries
            else rawSummaries.filterNot { com.houseconsole.app.core.HouseholdMagic.isBedroomArea(it.area.name) }
        }
        var full3d by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        if (!canUse3d && full3d) full3d = false
        if (open3d.value) { if (canUse3d) full3d = true; open3d.value = false }
        androidx.compose.runtime.SideEffect { in3dMode.value = full3d }
        var openArea by remember { mutableStateOf<String?>(null) }
        androidx.compose.runtime.LaunchedEffect(room, activeAccessPolicy) {
            val r = room ?: return@LaunchedEffect
            if (com.houseconsole.app.core.UserAccessControl.isTabAllowed(com.houseconsole.app.ui.Tab.Areas, activeAccessPolicy) &&
                com.houseconsole.app.core.UserAccessControl.isAreaAllowed(r, activeAccessPolicy)
            ) {
                full3d = false; settingsOpen.value = false; tab = com.houseconsole.app.ui.Tab.Areas; openArea = r
            }
            focus.value = null
        }
        androidx.compose.runtime.LaunchedEffect(section, activeAccessPolicy, canUse3d) {
            val s = section ?: return@LaunchedEffect
            full3d = false; openArea = null
            when (s.lowercase()) {
                "settings" -> settingsOpen.value = true
                "house", "3d" -> {
                    settingsOpen.value = false
                    if (canUse3d) full3d = true
                }
                else -> {
                    settingsOpen.value = false
                    com.houseconsole.app.ui.Tab.entries.firstOrNull { it.name.equals(s, ignoreCase = true) }?.let { tTarget ->
                        if (com.houseconsole.app.core.UserAccessControl.isTabAllowed(tTarget, activeAccessPolicy)) tab = tTarget
                    }
                }
            }
            targetSection.value = null
        }
        var openClimate by remember { mutableStateOf<String?>(null) }
        var openCover by remember { mutableStateOf<String?>(null) }
        var openCamera by remember { mutableStateOf<Pair<String, String>?>(null) }
        var openCameraWall by remember { mutableStateOf(false) }
        var haNotifications by remember { mutableStateOf<List<HaSocket.HaNotification>>(emptyList()) }
        androidx.compose.runtime.LaunchedEffect(online) {
            if (!online) return@LaunchedEffect
            while (true) {
                runCatching { app.ha.persistentNotifications() }.onSuccess { haNotifications = it }
                kotlinx.coroutines.delay(30_000L)
            }
        }
        androidx.compose.runtime.LaunchedEffect(entities) {
            com.houseconsole.app.ui.EntityRecencyStore.observeEntities(entities)
        }
        val recencyQueryIds = remember(entities.keys, appConfig.entities) {
            val ec = appConfig.entities
            buildList {
                entities.values.forEach { e ->
                    if (e.domain == "climate" && !com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id)) add(e.id)
                    else if (e.domain == "cover" && !com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id)) add(e.id)
                    else if (e.domain == "vacuum") add(e.id)
                }
                listOf(
                    ec.coffeeSwitch, ec.coffeeBrewing, ec.coffeeSteamBoiler, ec.coffeeBackflush,
                    ec.coffeeStartBackflush, ec.coffeeTargetTemp, ec.coffeeTotalCoffees, ec.coffeeTotalFlushes,
                    ec.poolHeater, ec.poolPump, ec.poolLights, ec.poolJets, ec.poolBubbles,
                    ec.washerSwitch, ec.washerStatus, ec.washerPhase, ec.washerProgram, ec.washerDoor,
                    ec.dryerRunning, ec.dryerStatus,
                    ec.dishwasherState, ec.dishwasherStatus, ec.dishwasherActiveProgram, ec.dishwasherDoor,
                ).filter { it.isNotBlank() && entities[it] != null }.forEach { add(it) }
            }.distinct()
        }
        androidx.compose.runtime.LaunchedEffect(online, recencyQueryIds) {
            if (!online || recencyQueryIds.isEmpty()) return@LaunchedEffect
            while (true) {
                val nowMs = System.currentTimeMillis()
                runCatching {
                    app.ha.history(
                        ids = recencyQueryIds,
                        startMs = nowMs - 7L * 86_400_000L,
                        endMs = nowMs,
                        significantChangesOnly = true,
                    )
                }.onSuccess { hist ->
                    com.houseconsole.app.ui.EntityRecencyStore.updateFromHistory(recencyQueryIds, hist)
                }
                kotlinx.coroutines.delay(10 * 60_000L)
            }
        }
        var doorbellPopup by remember { mutableStateOf(false) }
        var openVacuum by remember { mutableStateOf<String?>(null) }
        var openMedia by remember { mutableStateOf<String?>(null) }
        var openAlarm by remember { mutableStateOf(false) }
        var openSearch by remember { mutableStateOf(false) }
        var openHistory by remember { mutableStateOf<com.houseconsole.app.ha.Entity?>(null) }
        var openCustomizeOverview by remember { mutableStateOf(false) }
        var overviewEditMode by remember { mutableStateOf(false) }
        var openAddOverviewCard by remember { mutableStateOf(false) }
        var openCustomizeMenu by remember { mutableStateOf(false) }
        var openDoorbellSettings by remember { mutableStateOf(false) }
        var pendingUndo by remember { mutableStateOf<com.houseconsole.app.ui.UndoAction?>(null) }
        data class CaptureMoodReq(
            val scopeLabel: String,
            val areaId: String?,
            val candidates: List<com.houseconsole.app.ha.Entity>,
            val existing: com.houseconsole.app.core.SavedScene? = null,
        )
        var captureMoodReq by remember { mutableStateOf<CaptureMoodReq?>(null) }
        var manageMood by remember { mutableStateOf<com.houseconsole.app.core.SavedScene?>(null) }
        val overviewLayoutStore = remember { com.houseconsole.app.ui.OverviewLayoutStore(this@MainActivity) }
        var overviewLayout by remember { mutableStateOf(overviewLayoutStore.load()) }
        val navMenuOrderStore = remember { com.houseconsole.app.ui.NavMenuOrderStore(this@MainActivity) }
        var navTabOrder by remember { mutableStateOf(navMenuOrderStore.load()) }
        var navHiddenTabs by remember { mutableStateOf(navMenuOrderStore.loadHidden()) }
        var actionError by remember { mutableStateOf<String?>(null) }
        var activeSweepReceipt by remember { mutableStateOf<com.houseconsole.app.core.SafetyAndTruthHelpers.SweepReceipt?>(null) }
        var explainEntityId by remember { mutableStateOf<String?>(null) }
        var pendingDoubleDoseBaton by remember { mutableStateOf<com.houseconsole.app.core.HouseholdLivingEngine.BatonStatus?>(null) }
        var dismissedComingName by remember { mutableStateOf<String?>(null) }
        androidx.compose.runtime.LaunchedEffect(actionError) {
            if (actionError != null) {
                kotlinx.coroutines.delay(4_000)
                actionError = null
            }
        }
        fun runHa(label: String, block: suspend () -> Unit) {
            scope.launch {
                runCatching { block() }.onFailure { err ->
                    android.util.Log.w("HouseApp", "$label failed: ${err.message}", err)
                    actionError = err.message?.take(120) ?: "$label failed"
                }
            }
        }
        val toggle: (com.houseconsole.app.ha.Entity) -> Unit = { e -> runHa("toggle ${e.name}") { app.ha.callService(e.domain, "toggle", e.id) } }
        val bright: (com.houseconsole.app.ha.Entity, Int) -> Unit = { e, pct -> runHa("${e.name} brightness") { app.ha.callService("light", "turn_on", e.id, buildJsonObject { put("brightness_pct", pct) }) } }
        fun saveAndSyncEntityConfig(nextEc: com.houseconsole.app.core.EntityConfig) {
            app.config.update { it.copy(entities = nextEc) }
            if (!app.ha.isAdmin.value) return
            scope.launch {
                runCatching {
                    val shared = app.config.current.toSharedHomeConfig()
                    app.ha.saveSharedConfig(shared)
                    app.config.markConfigSynced(shared.updatedAt)
                }
            }
        }
        fun recordUndo(message: String, affected: Iterable<com.houseconsole.app.ha.Entity>) {
            val snapped = com.houseconsole.app.core.SceneSnapshotter.captureAll(affected)
            if (snapped.isNotEmpty()) {
                pendingUndo = com.houseconsole.app.ui.UndoAction(message = message, states = snapped)
            }
        }
        fun applySavedMood(mood: com.houseconsole.app.core.SavedScene) {
            val before = mood.states.mapNotNull { entities[it.entityId] }
            recordUndo("Applied ${mood.name}", before)
            val calls = com.houseconsole.app.core.SceneSnapshotter.buildRestoreCalls(mood.states)
            runHa("mood ${mood.name}") { app.ha.executeServiceCalls(calls) }
        }
        fun upsertSavedMood(scene: com.houseconsole.app.core.SavedScene) {
            val cur = appConfig.entities.savedScenes
            val updated = if (cur.any { it.id == scene.id }) cur.map { if (it.id == scene.id) scene else it } else cur + scene
            saveAndSyncEntityConfig(appConfig.entities.copy(savedScenes = updated))
        }
        fun deleteSavedMood(sceneId: String) {
            saveAndSyncEntityConfig(appConfig.entities.copy(savedScenes = appConfig.entities.savedScenes.filterNot { it.id == sceneId }))
        }
        // #1 Predictive "Right Now" learning store + #3 Life-Event Modes + #4 Movie Choreography + #6 Fridge Board + #8 Mood Painter
        val predictiveStore = remember { com.houseconsole.app.core.PredictiveActionStore(this@MainActivity) }
        var predictiveLearning by remember { mutableStateOf(predictiveStore.load()) }
        val movieChoreoTracker = remember { com.houseconsole.app.core.ChoreographyEngine.MovieChoreographyTracker() }
        var activateLifeModeKind by remember { mutableStateOf<String?>(null) }
        var showStormSurvivalDialog by remember { mutableStateOf(false) }
        var moodPainterAreaId by remember { mutableStateOf<String?>(null) }
        val fridgeTodoEntity = remember(appConfig.entities.fridgeBoard, entities) {
            com.houseconsole.app.ui.resolveShoppingTodoEntity(appConfig.entities.fridgeBoard, entities)
        }
        var fridgeTodoItems by remember { mutableStateOf<List<String>>(emptyList()) }
        fun refreshFridgeTodos() {
            val tid = fridgeTodoEntity?.id ?: return
            scope.launch {
                runCatching { app.ha.getTodoItems(tid) }
                    .onSuccess { fridgeTodoItems = it }
            }
        }
        androidx.compose.runtime.LaunchedEffect(fridgeTodoEntity?.id, online) {
            val tid = fridgeTodoEntity?.id ?: run { fridgeTodoItems = emptyList(); return@LaunchedEffect }
            if (!online) return@LaunchedEffect
            while (true) {
                runCatching { app.ha.getTodoItems(tid) }.onSuccess { fridgeTodoItems = it }
                kotlinx.coroutines.delay(90_000L)
            }
        }
        val autoAppliedTariffWindows = remember { mutableSetOf<String>() }
        fun clearClimateOverrideEntry(entityId: String) {
            val cur = app.config.current.entities.climateOverrides
            if (cur.any { it.entityId == entityId }) {
                val next = cur.filterNot { it.entityId == entityId }
                saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
                com.houseconsole.app.core.ClimateOverrideScheduler.sync(this@MainActivity, next)
            }
        }
        fun applyClimateOverridePlans(plans: List<com.houseconsole.app.core.ClimateIntelligence.OverridePlan>, undoLabel: String) {
            if (plans.isEmpty()) return
            val nowMs = System.currentTimeMillis()
            val curEnts = app.ha.entities.value
            val before = plans.mapNotNull { curEnts[it.override.entityId] }
            if (before.isNotEmpty()) recordUndo(undoLabel, before)
            val newById = plans.associate { it.override.entityId to it.override }
            val kept = app.config.current.entities.climateOverrides
                .filter { it.untilMs > nowMs && it.entityId !in newById }
            val next = kept + plans.map { it.override }
            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
            com.houseconsole.app.core.ClimateOverrideScheduler.sync(this@MainActivity, next, nowMs)
            val calls = plans.flatMap { it.calls }
            if (calls.isNotEmpty()) {
                runHa(undoLabel) { app.ha.executeServiceCalls(calls) }
            }
        }
        fun startClimateOverride(entity: com.houseconsole.app.ha.Entity, kind: String, durationMinutes: Int) {
            val nowMs = System.currentTimeMillis()
            val curEnts = app.ha.entities.value
            val curHaF = app.ha.unitSystem.value.isFahrenheit
            val outTemp = com.houseconsole.app.core.EntityResolver.currentWeatherTempC(app.config.current, curEnts, curHaF)
            val existing = com.houseconsole.app.core.ClimateIntelligence.activeOverrideFor(entity.id, app.config.current.entities.climateOverrides, nowMs)
            val plan = com.houseconsole.app.core.ClimateIntelligence.buildOverridePlan(
                entity = entity,
                outsideTempC = outTemp,
                kind = kind,
                durationMinutes = durationMinutes,
                nowMs = nowMs,
                existingOverride = existing,
                haIsFahrenheit = curHaF,
                unitPrefs = com.houseconsole.app.core.ResolvedUnitPrefs.resolve(app.config.current, app.ha.unitSystem.value),
            ) ?: return
            com.houseconsole.app.ui.EntityRecencyStore.record(entity.id)
            applyClimateOverridePlans(listOf(plan), plan.summary)
        }
        fun extendClimateOverride(entityId: String, addMinutes: Int) {
            val nowMs = System.currentTimeMillis()
            val cur = app.config.current.entities.climateOverrides
            val maxUntil = nowMs + 12L * 3_600_000L
            val updated = cur.map { ov ->
                if (ov.entityId == entityId && ov.untilMs > nowMs) {
                    ov.copy(untilMs = (ov.untilMs + addMinutes * 60_000L).coerceAtMost(maxUntil))
                } else ov
            }
            if (updated != cur) {
                saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = updated))
                com.houseconsole.app.core.ClimateOverrideScheduler.sync(this@MainActivity, updated, nowMs)
            }
        }
        fun cancelClimateOverride(entityId: String) {
            val cur = app.config.current.entities.climateOverrides
            val ov = cur.firstOrNull { it.entityId == entityId } ?: return
            val next = cur.filterNot { it.entityId == entityId }
            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = next))
            com.houseconsole.app.core.ClimateOverrideScheduler.sync(this@MainActivity, next)
            if (ov.kind != com.houseconsole.app.core.ClimateIntelligence.KIND_AUTO_OFF) {
                app.ha.entities.value[entityId]?.let { recordUndo("Reverted ${ov.zoneName}", listOf(it)) }
                val restoreCalls = com.houseconsole.app.core.ClimateIntelligence.buildRestoreCalls(ov)
                if (restoreCalls.isNotEmpty()) {
                    runHa("revert ${ov.zoneName}") { app.ha.executeServiceCalls(restoreCalls) }
                }
            }
        }
        fun revertTariffClimateAdvice(advice: com.houseconsole.app.core.ClimateIntelligence.TariffClimateAdvice) {
            autoAppliedTariffWindows += advice.windowKey
            val targetKind = if (advice.isPeakShift) {
                com.houseconsole.app.core.ClimateIntelligence.KIND_PEAK_SHIFT
            } else {
                com.houseconsole.app.core.ClimateIntelligence.KIND_PRECONDITION
            }
            val cur = app.config.current.entities.climateOverrides
            val matching = cur.filter { it.kind == targetKind }
            if (matching.isEmpty()) return
            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = cur.filterNot { it.kind == targetKind }))
            val curEnts = app.ha.entities.value
            val before = matching.mapNotNull { curEnts[it.entityId] }
            if (before.isNotEmpty()) recordUndo("Reverted ${advice.badge.lowercase()}", before)
            val restoreCalls = matching.flatMap { com.houseconsole.app.core.ClimateIntelligence.buildRestoreCalls(it) }
            if (restoreCalls.isNotEmpty()) {
                runHa("revert climate shift") { app.ha.executeServiceCalls(restoreCalls) }
            }
        }
        fun mitigateMouldRisk(risk: com.houseconsole.app.core.ClimateIntelligence.RoomMouldRisk, preferDry: Boolean) {
            val curEnts = app.ha.entities.value
            if (!preferDry && risk.exhaustEntityId != null) {
                val call = com.houseconsole.app.core.ClimateIntelligence.buildExhaustOnCall(risk) ?: return
                curEnts[call.entityId]?.let { recordUndo("${risk.areaName}: exhaust on", listOf(it)) }
                runHa("${risk.areaName} exhaust on") { app.ha.executeServiceCalls(listOf(call)) }
                return
            }
            val plan = com.houseconsole.app.core.ClimateIntelligence.buildDryOverrideForRisk(
                risk = risk,
                entities = curEnts,
                activeOverrides = app.config.current.entities.climateOverrides,
                durationMinutes = 60,
                haIsFahrenheit = app.ha.unitSystem.value.isFahrenheit,
            )
            if (plan != null) {
                applyClimateOverridePlans(listOf(plan), "${risk.areaName}: Dry 1h")
            } else {
                val call = com.houseconsole.app.core.ClimateIntelligence.buildExhaustOnCall(risk) ?: return
                curEnts[call.entityId]?.let { recordUndo("${risk.areaName}: exhaust on", listOf(it)) }
                runHa("${risk.areaName} exhaust on") { app.ha.executeServiceCalls(listOf(call)) }
            }
        }
        fun setGroupLightsPower(label: String, lights: List<com.houseconsole.app.ha.Entity>, turnOn: Boolean) {
            val targets = if (turnOn) lights.filter { it.available } else lights.filter { it.on }
            if (targets.isEmpty()) return
            recordUndo("$label: lights ${if (turnOn) "on" else "off"}", targets)
            runHa("$label lights ${if (turnOn) "on" else "off"}") {
                app.ha.callService("light", if (turnOn) "turn_on" else "turn_off", targets.map { it.id })
            }
        }
        fun setGroupLightsBrightness(label: String, lights: List<com.houseconsole.app.ha.Entity>, pct: Int) {
            val targets = com.houseconsole.app.ui.LightsModel.groupBrightnessTargets(lights)
            if (targets.isEmpty()) return
            val clamped = pct.coerceIn(1, 100)
            recordUndo("$label: $clamped%", targets)
            val data = buildJsonObject { put("brightness_pct", clamped) }
            runHa("$label brightness $clamped%") {
                app.ha.callService("light", "turn_on", targets.map { it.id }, data)
            }
        }
        fun applyGroupLightPreset(
            label: String,
            lights: List<com.houseconsole.app.ha.Entity>,
            preset: com.houseconsole.app.ui.LightScenePreset,
            preferLitOnly: Boolean,
        ) {
            val targets = com.houseconsole.app.ui.LightsModel.groupPresetTargets(lights, preferLitOnly)
            if (targets.isEmpty()) return
            val batches = com.houseconsole.app.ui.LightsModel.batchPresetCalls(targets, preset)
            if (batches.isEmpty()) return
            val affectedIds = batches.flatMap { it.first }.toSet()
            recordUndo("$label · ${preset.label}", targets.filter { it.id in affectedIds })
            runHa("$label ${preset.label}") {
                batches.forEach { (ids, payload) ->
                    app.ha.callService("light", "turn_on", ids, payload)
                }
            }
        }
        fun setGroupLightsKelvin(label: String, lights: List<com.houseconsole.app.ha.Entity>, kelvin: Int) {
            val targets = com.houseconsole.app.ui.LightsModel.groupPresetTargets(lights, preferLitOnly = true)
                .filter { com.houseconsole.app.ui.LightsModel.hasKelvin(it) }
            if (targets.isEmpty()) return
            recordUndo("$label · ${kelvin}K", targets)
            val byKelvin = targets.groupBy { l ->
                val minK = l.int("min_color_temp_kelvin") ?: 2200
                val maxK = (l.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
                kelvin.coerceIn(minK, maxK)
            }
            runHa("$label warmth ${kelvin}K") {
                byKelvin.forEach { (clampedK, group) ->
                    app.ha.callService(
                        "light",
                        "turn_on",
                        group.map { it.id },
                        buildJsonObject { put("color_temp_kelvin", clampedK) },
                    )
                }
            }
        }
        fun setGroupLightsRgb(label: String, lights: List<com.houseconsole.app.ha.Entity>, rgb: Triple<Int, Int, Int>) {
            val targets = com.houseconsole.app.ui.LightsModel.groupPresetTargets(lights, preferLitOnly = true)
                .filter { com.houseconsole.app.ui.LightsModel.hasColor(it) }
            if (targets.isEmpty()) return
            recordUndo("$label colour", targets)
            val payload = kotlinx.serialization.json.JsonObject(
                mapOf(
                    "rgb_color" to kotlinx.serialization.json.JsonArray(
                        listOf(
                            kotlinx.serialization.json.JsonPrimitive(rgb.first),
                            kotlinx.serialization.json.JsonPrimitive(rgb.second),
                            kotlinx.serialization.json.JsonPrimitive(rgb.third),
                        ),
                    ),
                ),
            )
            runHa("$label colour") {
                app.ha.callService("light", "turn_on", targets.map { it.id }, payload)
            }
        }
        fun triggerSceneOrScriptWithUndo(e: com.houseconsole.app.ha.Entity) {
            if (e.domain == "scene") {
                val sceneArea = areaOf[e.id]
                val affected = if (sceneArea != null) {
                    areaOf.filterValues { it == sceneArea }.keys.mapNotNull { entities[it] }.filter { it.domain in com.houseconsole.app.core.SceneSnapshotter.MOOD_DOMAINS }
                } else {
                    entities.values.filter { it.domain == "light" && it.available }
                }
                recordUndo("Activated ${e.name}", affected)
            }
            runHa("run ${e.name}") { app.ha.callService(e.domain, "turn_on", e.id) }
        }

        // Device-to-device Intercom playback & incoming banner listener
        val deviceId = remember { com.houseconsole.app.ui.IntercomDeviceIdentity.deviceId(this@MainActivity) }
        val intercomPlayer = remember { com.houseconsole.app.ui.IntercomPlaybackEngine(this@MainActivity) }
        androidx.compose.runtime.DisposableEffect(Unit) { onDispose { intercomPlayer.release() } }
        var incomingIntercom by remember { mutableStateOf<HaSocket.IntercomEvent?>(null) }

        // Tablet-only live doorbell pop-up when a doorbell chime event fires
        val cfg = androidx.compose.ui.platform.LocalConfiguration.current
        val isTabletMode = cfg.screenWidthDp >= 840 && cfg.screenHeightDp >= 600
        val senderName = remember(isTabletMode) { com.houseconsole.app.ui.IntercomDeviceIdentity.senderName(this@MainActivity, isTabletMode) }
        var lastIntercomPlayedAtMs by remember { mutableStateOf(0L) }
        fun playIncomingIntercom(ev: HaSocket.IntercomEvent, forceSpeakText: Boolean) {
            if (guestState.active) return
            scope.launch {
                val mediaId = ev.mediaContentId
                if (mediaId != null) {
                    val url = app.ha.resolveTrustedIntercomMediaUrl(mediaId)
                    if (url != null) {
                        intercomPlayer.playAudioUrl(url)
                        return@launch
                    }
                }
                if (ev.message.isNotBlank() && (forceSpeakText || isTabletMode)) {
                    intercomPlayer.speakText("${ev.sender} says: ${ev.message}")
                }
            }
        }
        androidx.compose.runtime.LaunchedEffect(deviceId, isTabletMode, guestState.active) {
            app.ha.intercomEvents.collect { ev ->
                if (guestState.active) return@collect
                if (ev.senderId == deviceId) return@collect
                val now = System.currentTimeMillis()
                if (now - ev.timestamp > 30_000L) return@collect
                if (now - lastIntercomPlayedAtMs < 3_000L) return@collect
                if (ev.target != "all" && ev.target != "devices") return@collect
                lastIntercomPlayedAtMs = now
                incomingIntercom = ev
                ambientActive.value = false
                lastTouchMs.value = now
                playIncomingIntercom(ev, forceSpeakText = false)
            }
        }
        suspend fun fireIntercomEvent(target: String, message: String, mediaContentId: String? = null) {
            val payload = kotlinx.serialization.json.buildJsonObject {
                put("id", kotlinx.serialization.json.JsonPrimitive("${deviceId}_${System.currentTimeMillis()}"))
                put("sender", kotlinx.serialization.json.JsonPrimitive(senderName))
                put("sender_id", kotlinx.serialization.json.JsonPrimitive(deviceId))
                put("target", kotlinx.serialization.json.JsonPrimitive(target))
                put("message", kotlinx.serialization.json.JsonPrimitive(message))
                if (mediaContentId != null) put("media_content_id", kotlinx.serialization.json.JsonPrimitive(mediaContentId))
                put("timestamp", kotlinx.serialization.json.JsonPrimitive(System.currentTimeMillis()))
            }
            app.ha.fireEvent(com.houseconsole.app.core.AppConfig.HA_INTERCOM_EVENT_TYPE, payload)
        }
        val positioningProfile by app.positioning.profile.collectAsState()
        val detectedRoom by app.positioning.detectedRoom.collectAsState()
        val activeLanCall by app.lanPeers.activeCall.collectAsState()
        val activeLanFrame by app.lanPeers.remoteFrame.collectAsState()
        androidx.compose.runtime.LaunchedEffect(appConfig.entities.audioEndpointEnabled) {
            if (appConfig.entities.audioEndpointEnabled) app.audioEndpoint.start()
            else app.audioEndpoint.stop()
        }
        androidx.compose.runtime.LaunchedEffect(appConfig.entities.lanPeerCallsEnabled) {
            if (appConfig.entities.lanPeerCallsEnabled) app.lanPeers.start()
            else app.lanPeers.stop()
        }
        var chameleonOwnerUnlockMs by remember { mutableStateOf(0L) }
        val chameleonState = remember(
            appConfig.entities.chameleonVeilEnabled,
            wallLikeDisplay,
            guestState.active,
            appConfig.entities.lifeEventModes,
            doorbellPopup,
            detectedRoom,
            chameleonOwnerUnlockMs,
            com.houseconsole.app.ui.clockMinute(),
        ) {
            com.houseconsole.app.core.ChameleonVeilPolicy.evaluate(
                com.houseconsole.app.core.ChameleonVeilPolicy.Input(
                    featureEnabled = appConfig.entities.chameleonVeilEnabled,
                    isWallTablet = wallLikeDisplay,
                    hostingActive = com.houseconsole.app.core.LifeEventModesEngine.shouldHidePrivateAreasOnWall(appConfig),
                    guestModeActive = guestState.active,
                    doorbellRinging = doorbellPopup,
                    ownerVerifiedProximity = (detectedRoom?.confidence ?: 0f) >= 0.7f,
                    lastOwnerUnlockMs = chameleonOwnerUnlockMs,
                    nowMs = System.currentTimeMillis(),
                ),
            )
        }
        var acknowledgedEmergencyId by remember { mutableStateOf<String?>(null) }
        // The always-on household assistant (feed, plan, one button, rhythm) computed by AssistantEngine
        val assistant = app.assistant
        val nowFeed by assistant.feed.collectAsState()
        val oneButton by assistant.oneButton.collectAsState()
        val dayPlan by assistant.plan.collectAsState()
        val executedSteps by assistant.executedSteps.collectAsState()
        val brainStatus by assistant.brain.collectAsState()
        val brainLogs by assistant.logs.collectAsState()
        val rhythms by assistant.rhythm.collectAsState()
        val weeklyDigest by assistant.digest.collectAsState()
        val healthReport by assistant.healthReport.collectAsState()
        val vacationActive by assistant.vacationActive.collectAsState()
        val vacationHistory by assistant.vacationHistory.collectAsState()
        val vacationHistoryRefreshing by assistant.vacationHistoryRefreshing.collectAsState()
        val homeZone by app.ha.homeZone.collectAsState()
        var openAssistant by remember { mutableStateOf(false) }
        var openBrainLog by remember { mutableStateOf(false) }
        var openRhythm by remember { mutableStateOf(false) }
        var openAdmin by remember { mutableStateOf(false) }
        var openDigest by remember { mutableStateOf(false) }
        var openHealth by remember { mutableStateOf(false) }
        var openTimers by remember { mutableStateOf(false) }
        var openMediaLibrary by remember { mutableStateOf(false) }
        var browseLibraryPlayerId by remember { mutableStateOf<String?>(null) }
        val ambientCfg by app.kioskPrefs.ambient.collectAsState()
        val gemmaCfg by app.gemma.settings.collectAsState()
        val gemmaModels by app.gemma.downloadedIds.collectAsState()
        val gemmaFlowReady = remember(gemmaCfg, gemmaModels) { app.gemma.isReadyForFlowBuilder() }
        val gemmaSearchReady = remember(gemmaCfg, gemmaModels) { app.gemma.isReadyForSmartSearch() }
        val gemmaVisionReady = remember(gemmaCfg, gemmaModels) { app.gemma.isReadyForVision() }
        val localAlarms by app.kioskPrefs.alarms.collectAsState()
        val brightnessCurve by app.kioskPrefs.brightnessCurve.collectAsState()
        val volumeCurve by app.kioskPrefs.volumeCurve.collectAsState()
        val gestureCfg by app.kioskPrefs.gestures.collectAsState()
        val sharedTimers = appConfig.entities.sharedTimers
        var sunriseProgress by remember { mutableStateOf(0f) }
        var ringingAlarm by remember { mutableStateOf<com.houseconsole.app.core.LocalAlarm?>(null) }
        var ringingTimer by remember { mutableStateOf<com.houseconsole.app.core.SharedTimer?>(null) }
        var swoopRoomId by remember { mutableStateOf<String?>(null) }
        var swoopBanner by remember { mutableStateOf<String?>(null) }
        var kidMode by remember { mutableStateOf(assistant.kidMode()) }
        var ownerSel by remember { mutableStateOf(assistant.ownerPersonId()) }
        var brainOn by remember { mutableStateOf(assistant.brainEnabled()) }

        // Family direct & group messaging state (synced via HA + mobile_app push notifications)
        val familyMessages by app.ha.familyMessages.collectAsState()
        val notifyServices by app.ha.notifyServices.collectAsState()
        var familyReadByThread by remember { mutableStateOf(com.houseconsole.app.ui.FamilyChatReadStore.loadAll(this@MainActivity)) }
        var pendingFamilyChatPeerId by remember { mutableStateOf<String?>(null) }
        var incomingFamilyMessage by remember { mutableStateOf<com.houseconsole.app.family.FamilyMessage?>(null) }
        val familySessionStartMs = remember { System.currentTimeMillis() }
        val seenFamilyMsgIds = remember { mutableSetOf<String>() }
        val familySenderId = remember(isTabletMode, selfPersonId, ownerSel) {
            when {
                !isTabletMode && !selfPersonId.isNullOrBlank() -> selfPersonId
                !ownerSel.isNullOrBlank() -> ownerSel!!
                isTabletMode -> com.houseconsole.app.family.FamilyMessaging.HOME_ID
                !selfPersonId.isNullOrBlank() -> selfPersonId
                else -> com.houseconsole.app.family.FamilyMessaging.HOME_ID
            }
        }
        val familySenderName = remember(familySenderId, entities, haUser, senderName, isTabletMode) {
            when {
                familySenderId == com.houseconsole.app.family.FamilyMessaging.HOME_ID ->
                    if (isTabletMode) "Home Tablet" else senderName
                else -> entities[familySenderId]?.name?.takeIf { it.isNotBlank() }
                    ?: haUser?.name?.takeIf { it.isNotBlank() }
                    ?: senderName
            }
        }
        fun activateLifeEventMode(kind: String, areaId: String, durationMinutes: Int) {
            val curEnts = app.ha.entities.value
            val plan = com.houseconsole.app.core.LifeEventModesEngine.buildActivationPlan(
                kind = kind,
                config = app.config.current,
                entities = curEnts,
                areas = app.ha.areas.value,
                areaOf = app.ha.areaOf.value,
                areaId = areaId,
                personName = familySenderName,
                durationMinutes = durationMinutes,
            )
            val before = plan.applyCalls.mapNotNull { curEnts[it.entityId] }.distinctBy { it.id }
            if (before.isNotEmpty()) recordUndo(plan.summary, before)
            val curModes = app.config.current.entities.lifeEventModes.activeModes
                .filterNot { it.kind == kind && (areaId.isBlank() || it.areaId == areaId) }
            saveAndSyncEntityConfig(
                app.config.current.entities.copy(
                    lifeEventModes = app.config.current.entities.lifeEventModes.copy(activeModes = curModes + plan.mode),
                ),
            )
            if (plan.applyCalls.isNotEmpty()) {
                runHa(plan.summary) { app.ha.executeServiceCalls(plan.applyCalls) }
            }
        }
        fun endLifeEventMode(mode: com.houseconsole.app.core.ActiveLifeEventMode) {
            val restoreCalls = com.houseconsole.app.core.LifeEventModesEngine.buildRestoreCalls(mode)
            val remaining = app.config.current.entities.lifeEventModes.activeModes.filterNot { it.id == mode.id }
            saveAndSyncEntityConfig(
                app.config.current.entities.copy(
                    lifeEventModes = app.config.current.entities.lifeEventModes.copy(activeModes = remaining),
                ),
            )
            if (restoreCalls.isNotEmpty()) {
                runHa("Restore ${mode.label}") { app.ha.executeServiceCalls(restoreCalls) }
            }
        }
        fun handoffAudio(sourceSpeakerId: String, targetSpeakerId: String) {
            val src = entities[sourceSpeakerId] ?: return
            val dst = entities[targetSpeakerId] ?: return
            val plan = com.houseconsole.app.core.ChoreographyEngine.buildAudioHandoff(src, dst) ?: return
            if (plan.calls.isEmpty()) return
            runHa("Throw audio to ${plan.targetName}") {
                app.ha.executeServiceCalls(plan.calls)
            }
            actionError = "Moved ${plan.mediaTitle} to ${plan.targetName}"
        }
        fun executeCompoundPlan(plan: com.houseconsole.app.core.CompoundConciergeEngine.CompoundPlan) {
            if (plan.steps.isEmpty()) return
            val directCalls = mutableListOf<com.houseconsole.app.core.ServiceCallSpec>()
            val newPromises = mutableListOf<com.houseconsole.app.core.HousePromise>()
            val newTimers = mutableListOf<com.houseconsole.app.core.SharedTimer>()
            val affectedIds = mutableSetOf<String>()
            var addedTodo = false
            val nowMs = System.currentTimeMillis()
            for (step in plan.steps) {
                when (step) {
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.ClimateOverrideStep -> {
                        entities[step.entityId]?.let { ce ->
                            startClimateOverride(ce, step.overrideKind, step.durationMinutes)
                        }
                    }
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.TimedPromiseStep -> {
                        newPromises += step.promise
                    }
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.ShoppingAddStep -> {
                        addedTodo = true
                        directCalls += com.houseconsole.app.core.ServiceCallSpec(
                            domain = "todo",
                            service = "add_item",
                            entityId = step.todoEntityId,
                            data = buildJsonObject { put("item", step.itemText) },
                        )
                    }
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.TimerStep -> {
                        newTimers += com.houseconsole.app.core.SharedTimer(
                            id = "tm_${nowMs}_${newTimers.size}",
                            label = step.label,
                            durationSec = step.durationSec,
                            endEpochMs = nowMs + step.durationSec * 1000L,
                            createdBy = familySenderName,
                        )
                    }
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.MoodPaintStep -> {
                        directCalls += step.calls
                        affectedIds += step.calls.map { it.entityId }
                    }
                    is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.DirectServiceStep -> {
                        directCalls += step.calls
                        affectedIds += step.calls.map { it.entityId }
                    }
                }
            }
            if (newPromises.isNotEmpty() || newTimers.isNotEmpty()) {
                val cur = app.config.current.entities
                saveAndSyncEntityConfig(
                    cur.copy(
                        promises = cur.promises + newPromises,
                        sharedTimers = cur.sharedTimers + newTimers,
                    ),
                )
            }
            if (affectedIds.isNotEmpty()) {
                recordUndo("Concierge (${plan.steps.size} actions)", affectedIds.mapNotNull { entities[it] })
            }
            if (directCalls.isNotEmpty()) {
                runHa("concierge plan") {
                    app.ha.executeServiceCalls(directCalls)
                    if (addedTodo) {
                        kotlinx.coroutines.delay(700L)
                        refreshFridgeTodos()
                    }
                }
            }
        }
        androidx.compose.runtime.LaunchedEffect(familyMessages, familySenderId, deviceId, isTabletMode, guestState.active) {
            if (guestState.active) return@LaunchedEffect
            for (msg in familyMessages) {
                if (!seenFamilyMsgIds.add(msg.id)) continue
                if (msg.ts < familySessionStartMs - 15_000L) continue
                if (!com.houseconsole.app.family.FamilyMessaging.isAddressedToDevice(msg, familySenderId, deviceId, isTabletMode)) continue
                val alreadyRead = (familyReadByThread[msg.threadKey()] ?: 0L) >= msg.ts
                if (alreadyRead) continue
                incomingFamilyMessage = msg
                if (isTabletMode) {
                    ambientActive.value = false
                    lastTouchMs.value = System.currentTimeMillis()
                    if (msg.isVoiceNote && msg.recipientPersonId == com.houseconsole.app.family.FamilyMessaging.HOME_ID) {
                        val url = msg.audioMediaId.takeIf { it.isNotBlank() }?.let { app.ha.resolveTrustedIntercomMediaUrl(it) }
                        if (!url.isNullOrBlank()) {
                            intercomPlayer.playAudioUrl(url, key = msg.id, withChime = true)
                        } else if (msg.audioBase64.isNotBlank()) {
                            intercomPlayer.playBase64Audio(msg.id, msg.audioBase64, withChime = true)
                        }
                    }
                }
                val notifSender = if (msg.recipientPersonId == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
                    "${msg.senderName} · Family"
                } else {
                    msg.senderName
                }
                val notifBody = if (msg.isVoiceNote) "🎤 ${msg.text}" else msg.text
                com.houseconsole.app.core.LiveProgressNotifier.postFamilyMessage(
                    this@MainActivity,
                    notifSender,
                    notifBody,
                    msg.threadKey(),
                )
            }
        }

        suspend fun flashTargetLights(lightIds: List<String>) {
            lightIds.take(10).forEach { lid ->
                runCatching {
                    app.ha.service(
                        "light",
                        "turn_on",
                        kotlinx.serialization.json.JsonObject(
                            mapOf(
                                "entity_id" to kotlinx.serialization.json.JsonPrimitive(lid),
                                "flash" to kotlinx.serialization.json.JsonPrimitive("short"),
                            ),
                        ),
                    )
                }
            }
        }

        var broadcastHistory by remember { mutableStateOf(com.houseconsole.app.ui.IntercomHistoryStore.load(this@MainActivity)) }
        var bannerVoicePlayingId by remember { mutableStateOf<String?>(null) }

        fun playFamilyVoiceNote(msg: com.houseconsole.app.family.FamilyMessage, withChime: Boolean = false) {
            if (bannerVoicePlayingId == msg.id) {
                intercomPlayer.stopAudio()
                bannerVoicePlayingId = null
                return
            }
            intercomPlayer.stopAudio()
            bannerVoicePlayingId = msg.id
            scope.launch {
                val url = msg.audioMediaId.takeIf { it.isNotBlank() }?.let { app.ha.resolveTrustedIntercomMediaUrl(it) }
                if (!url.isNullOrBlank()) {
                    intercomPlayer.playAudioUrl(
                        url = url,
                        key = msg.id,
                        withChime = withChime,
                        onDone = { if (bannerVoicePlayingId == msg.id) bannerVoicePlayingId = null },
                    )
                } else if (msg.audioBase64.isNotBlank()) {
                    intercomPlayer.playBase64Audio(
                        key = msg.id,
                        base64 = msg.audioBase64,
                        withChime = withChime,
                        onDone = { if (bannerVoicePlayingId == msg.id) bannerVoicePlayingId = null },
                    )
                } else {
                    bannerVoicePlayingId = null
                }
            }
        }

        suspend fun sendIntercomText(target: com.houseconsole.app.ui.IntercomTarget, message: String): String {
            val broadcastScript = com.houseconsole.app.core.EntityResolver.broadcastScript(appConfig, entities)
            val allSpeakers = com.houseconsole.app.core.EntityResolver.intercomSpeakers(
                appConfig, entities, platformOf, deviceOf, areaOf, includeGroups = false,
            ).map { it.id }
            val ttsId = com.houseconsole.app.core.EntityResolver.primaryTtsEntity(entities)?.id
            val occ = com.houseconsole.app.core.HouseholdMagic.resolveOccupiedTargets(
                entities, appConfig, areas, areaOf, detectedRoom?.areaId,
                platformOf = platformOf, deviceOf = deviceOf,
            )
            val mutedAreas = com.houseconsole.app.core.LifeEventModesEngine.mutedAreaIds(appConfig)
            val whisperMode = com.houseconsole.app.core.CompoundConciergeEngine.shouldWhisperNow(appConfig, entities, zoneId = homeZone)
            val rawDestSpeakers: List<String> = when {
                target.speakerIds.isNotEmpty() -> target.speakerIds.distinct()
                target.isOccupied -> occ.speakerIds.ifEmpty { allSpeakers }
                target.isAll -> allSpeakers
                target.isDeviceOnly || target.personIds.isNotEmpty() -> emptyList()
                target.id.startsWith("media_player.") -> listOf(target.id)
                else -> emptyList()
            }
            val destSpeakers = if (mutedAreas.isEmpty()) rawDestSpeakers else rawDestSpeakers.filterNot { areaOf[it] in mutedAreas }
            val effectiveVolume = target.volumeLevel ?: if (whisperMode) 0.26f else null

            val parts = mutableListOf<String>()
            var speakerPlayed = 0
            if (target.isAll && broadcastScript != null && effectiveVolume == null && target.speakerIds.isEmpty() && mutedAreas.isEmpty()) {
                runCatching { fireIntercomEvent("all", message) }
                app.ha.service(
                    "script",
                    broadcastScript.removePrefix("script."),
                    kotlinx.serialization.json.JsonObject(mapOf("message" to kotlinx.serialization.json.JsonPrimitive(message))),
                    recordHabit = false,
                    timeoutMs = 25_000L,
                )
                speakerPlayed = allSpeakers.size.coerceAtLeast(1)
                parts += "Broadcast to All Speakers"
            } else if (destSpeakers.isNotEmpty()) {
                if (target.isAll || target.includeDevices) {
                    runCatching { fireIntercomEvent(if (target.isAll) "all" else "devices", message) }
                }
                app.ha.speakTts(
                    speakerIds = destSpeakers,
                    message = message,
                    ttsEntityId = ttsId,
                    broadcastVolume = effectiveVolume,
                    duckAndResume = target.duckAndResume,
                )
                speakerPlayed = destSpeakers.size
                parts += if (destSpeakers.size == 1) (entities[destSpeakers.first()]?.name ?: target.label) else "${destSpeakers.size} speakers"
            } else if (target.isDeviceOnly || target.includeDevices || (target.personIds.isEmpty() && (target.isAll || target.isOccupied))) {
                fireIntercomEvent(if (target.isAll) "all" else "devices", message)
                parts += "Wall Tablet"
            }

            if (target.personIds.isNotEmpty() && !guestState.active) {
                for (pid in target.personIds.distinct()) {
                    val pName = if (pid == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
                        "Family Chat"
                    } else {
                        entities[pid]?.name ?: pid
                    }
                    app.ha.sendFamilyMessage(
                        senderPersonId = familySenderId,
                        senderName = familySenderName,
                        senderDeviceId = deviceId,
                        recipientPersonId = pid,
                        recipientName = pName,
                        text = message,
                    )
                }
                parts += if (target.personIds.size == 1) {
                    val only = target.personIds.first()
                    if (only == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) "Family Chat"
                    else entities[only]?.name?.substringBefore(' ') ?: "family"
                } else {
                    "${target.personIds.size} people"
                }
            }

            if (target.flashLights && destSpeakers.isNotEmpty()) {
                val flashIds = when {
                    target.isOccupied -> occ.lightIds.ifEmpty {
                        entities.values.filter { it.domain == "light" && it.on && it.available && !it.attrs.containsKey("entity_id") }.map { it.id }
                    }
                    target.isAll -> entities.values.filter { it.domain == "light" && it.on && it.available && !it.attrs.containsKey("entity_id") }.map { it.id }
                    else -> {
                        val areasForSp = destSpeakers.mapNotNull { areaOf[it] }.toSet()
                        entities.values.filter { it.domain == "light" && it.available && areaOf[it.id] in areasForSp }.map { it.id }
                    }
                }
                flashTargetLights(flashIds)
            }

            val summary = "Sent to ${parts.joinToString(" + ").ifBlank { target.label }}"
            broadcastHistory = com.houseconsole.app.ui.IntercomHistoryStore.record(
                this@MainActivity,
                com.houseconsole.app.ui.BroadcastHistoryEntry(
                    id = "txt_${System.currentTimeMillis()}",
                    timestamp = System.currentTimeMillis(),
                    sender = senderName,
                    targetLabel = target.label,
                    message = message,
                    succeededCount = speakerPlayed,
                    totalCount = destSpeakers.size,
                ),
            )
            return summary
        }

        suspend fun sendIntercomVoice(target: com.houseconsole.app.ui.IntercomTarget, clip: com.houseconsole.app.ui.RecordedVoiceClip): String {
            val allSpeakers = com.houseconsole.app.core.EntityResolver.intercomSpeakers(
                appConfig, entities, platformOf, deviceOf, areaOf, includeGroups = false,
            ).map { it.id }
            val occ = com.houseconsole.app.core.HouseholdMagic.resolveOccupiedTargets(
                entities, appConfig, areas, areaOf, detectedRoom?.areaId,
                platformOf = platformOf, deviceOf = deviceOf,
            )
            val mutedAreas = com.houseconsole.app.core.LifeEventModesEngine.mutedAreaIds(appConfig)
            val whisperMode = com.houseconsole.app.core.CompoundConciergeEngine.shouldWhisperNow(appConfig, entities, zoneId = homeZone)
            val rawDestSpeakers: List<String> = when {
                target.speakerIds.isNotEmpty() -> target.speakerIds.distinct()
                target.isOccupied -> occ.speakerIds.ifEmpty { allSpeakers }
                target.isAll -> allSpeakers
                target.isDeviceOnly || target.personIds.isNotEmpty() -> emptyList()
                target.id.startsWith("media_player.") -> listOf(target.id)
                else -> emptyList()
            }
            val destSpeakers = if (mutedAreas.isEmpty()) rawDestSpeakers else rawDestSpeakers.filterNot { areaOf[it] in mutedAreas }
            val effectiveVoiceVolume = target.volumeLevel ?: if (whisperMode) 0.26f else null
            val needsTabletEvent = target.isDeviceOnly || target.includeDevices || (target.personIds.isEmpty() && destSpeakers.isEmpty())

            val parts = mutableListOf<String>()
            var speakerMediaId: String? = null
            var deliveryReport: HaSocket.BroadcastDeliveryReport? = null

            // 1. Speaker & Wall Tablet broadcast (with optional baked-in PA chime, volume snapshot/restore, & duck/resume)
            if (destSpeakers.isNotEmpty() || needsTabletEvent) {
                val (uploadBytes, uploadMime, uploadExt) = if (destSpeakers.isNotEmpty() && target.playChime) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                        com.houseconsole.app.ui.VoiceChimeSynthesizer.prependChimeToM4aAsWav(this@MainActivity, clip.bytes)
                    }
                } else {
                    Triple(clip.bytes, clip.mimeType, clip.fileExtension)
                }
                val fileName = "intercom_${System.currentTimeMillis()}.$uploadExt"
                val mediaId = app.ha.uploadLocalMedia(fileName, uploadBytes, uploadMime)
                speakerMediaId = mediaId

                if (needsTabletEvent) {
                    runCatching { fireIntercomEvent(if (target.isAll) "all" else "devices", "Voice message (${com.houseconsole.app.ui.VoiceWaveformHelper.formatDurationSec(clip.durationSec)})", mediaId) }
                    if (destSpeakers.isEmpty()) parts += "Wall Tablet"
                }
                if (destSpeakers.isNotEmpty()) {
                    val effectiveDurMs = clip.durationMs + if (target.playChime) 500L else 0L
                    val report = app.ha.broadcastMediaToSpeakers(
                        speakerIds = destSpeakers,
                        mediaContentId = mediaId,
                        mimeType = uploadMime,
                        durationMs = effectiveDurMs,
                        broadcastVolume = effectiveVoiceVolume,
                        duckAndResume = target.duckAndResume,
                    )
                    deliveryReport = report
                    parts += if (report.totalCount == 1) {
                        entities[report.succeededIds.first()]?.name ?: target.label
                    } else {
                        "${report.succeededIds.size}/${report.totalCount} speakers"
                    }
                    if (target.flashLights) {
                        val flashIds = when {
                            target.isOccupied -> occ.lightIds
                            target.isAll -> entities.values.filter { it.domain == "light" && it.on && it.available }.map { it.id }
                            else -> {
                                val areasForSp = destSpeakers.mapNotNull { areaOf[it] }.toSet()
                                entities.values.filter { it.domain == "light" && it.available && areaOf[it.id] in areasForSp }.map { it.id }
                            }
                        }
                        flashTargetLights(flashIds)
                    }
                }
            }

            // 2. Direct voice notes to selected Family Members / Family Chat (compact AAC .m4a!)
            var familyMediaId: String? = null
            if (target.personIds.isNotEmpty() && !guestState.active) {
                var sharedUploadId: String? = if (isHaAdmin) {
                    runCatching { app.ha.uploadLocalMedia("fmsg_${System.currentTimeMillis()}.m4a", clip.bytes, "audio/mp4") }.getOrNull()
                } else null
                for (pid in target.personIds.distinct()) {
                    val pName = if (pid == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
                        "Family Chat"
                    } else {
                        entities[pid]?.name ?: pid
                    }
                    val sent = app.ha.sendFamilyVoiceMessage(
                        senderPersonId = familySenderId,
                        senderName = familySenderName,
                        senderDeviceId = deviceId,
                        recipientPersonId = pid,
                        recipientName = pName,
                        audioBytes = clip.bytes,
                        durationSec = clip.durationSec,
                        waveform = clip.waveform,
                        preUploadedMediaId = sharedUploadId,
                    )
                    if (sharedUploadId == null && sent.audioMediaId.isNotBlank()) sharedUploadId = sent.audioMediaId
                }
                familyMediaId = sharedUploadId
                parts += if (target.personIds.size == 1) {
                    val only = target.personIds.first()
                    if (only == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) "Family Chat"
                    else entities[only]?.name?.substringBefore(' ') ?: "family"
                } else {
                    "${target.personIds.size} people"
                }
            }

            val historyMediaId = speakerMediaId ?: familyMediaId
            broadcastHistory = com.houseconsole.app.ui.IntercomHistoryStore.record(
                this@MainActivity,
                com.houseconsole.app.ui.BroadcastHistoryEntry(
                    id = "vox_${System.currentTimeMillis()}",
                    timestamp = System.currentTimeMillis(),
                    sender = senderName,
                    targetLabel = target.label,
                    message = "Voice broadcast (${com.houseconsole.app.ui.VoiceWaveformHelper.formatDurationSec(clip.durationSec)})",
                    mediaContentId = historyMediaId,
                    durationSec = clip.durationSec,
                    waveform = clip.waveform,
                    succeededCount = deliveryReport?.succeededIds?.size ?: 0,
                    totalCount = deliveryReport?.totalCount ?: 0,
                ),
            )
            return "Voice played on ${parts.joinToString(" + ").ifBlank { target.label }}"
        }

        suspend fun rebroadcastHistoryEntry(target: com.houseconsole.app.ui.IntercomTarget, entry: com.houseconsole.app.ui.BroadcastHistoryEntry): String {
            val mediaId = entry.mediaContentId
            if (mediaId.isNullOrBlank()) {
                return sendIntercomText(target, entry.message)
            }
            val mime = if (mediaId.endsWith(".wav", ignoreCase = true)) "audio/wav" else "audio/mp4"
            val allSpeakers = com.houseconsole.app.core.EntityResolver.intercomSpeakers(
                appConfig, entities, platformOf, deviceOf, areaOf, includeGroups = false,
            ).map { it.id }
            val occ = com.houseconsole.app.core.HouseholdMagic.resolveOccupiedTargets(
                entities, appConfig, areas, areaOf, detectedRoom?.areaId,
                platformOf = platformOf, deviceOf = deviceOf,
            )
            val destSpeakers: List<String> = when {
                target.speakerIds.isNotEmpty() -> target.speakerIds.distinct()
                target.isOccupied -> occ.speakerIds.ifEmpty { allSpeakers }
                target.isAll -> allSpeakers
                target.isDeviceOnly || target.personIds.isNotEmpty() -> emptyList()
                target.id.startsWith("media_player.") -> listOf(target.id)
                else -> emptyList()
            }
            val parts = mutableListOf<String>()
            if (target.isDeviceOnly || target.includeDevices || (destSpeakers.isEmpty() && target.personIds.isEmpty())) {
                runCatching { fireIntercomEvent(if (target.isAll) "all" else "devices", entry.message, mediaId) }
                if (destSpeakers.isEmpty()) parts += "Wall Tablet"
            }
            if (destSpeakers.isNotEmpty()) {
                val report = app.ha.broadcastMediaToSpeakers(
                    speakerIds = destSpeakers,
                    mediaContentId = mediaId,
                    mimeType = mime,
                    durationMs = (entry.durationSec.coerceAtLeast(3) * 1000L),
                    broadcastVolume = target.volumeLevel,
                    duckAndResume = target.duckAndResume,
                )
                parts += "${report.succeededIds.size}/${report.totalCount} speakers"
            }
            if (target.personIds.isNotEmpty() && !guestState.active) {
                for (pid in target.personIds.distinct()) {
                    val pName = if (pid == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) "Family Chat" else entities[pid]?.name ?: pid
                    app.ha.sendFamilyVoiceMessage(
                        senderPersonId = familySenderId,
                        senderName = familySenderName,
                        senderDeviceId = deviceId,
                        recipientPersonId = pid,
                        recipientName = pName,
                        audioBytes = ByteArray(0),
                        durationSec = entry.durationSec.coerceAtLeast(1),
                        waveform = entry.waveform,
                        preUploadedMediaId = mediaId,
                    )
                }
                parts += "${target.personIds.size} people"
            }
            return "Re-broadcast to ${parts.joinToString(" + ").ifBlank { target.label }}"
        }
        val doorbellCam = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.doorbellCamera(appConfig, entities) }
        val chimeState = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.doorbellChimeState(appConfig, entities) }
        val lastChime = remember { mutableStateOf<String?>(null) }
        val chimeHydrated = remember { mutableStateOf(false) }
        val scrapbook = remember { com.houseconsole.app.core.SnapshotScrapbook(this@MainActivity) }
        var scrapbookEntries by remember { mutableStateOf(scrapbook.list()) }
        fun runFeedAction(item: com.houseconsole.app.assistant.FeedItem, action: com.houseconsole.app.assistant.FeedAction) {
            if (action.calls.isNotEmpty()) {
                val before = action.calls.mapNotNull { entities[it.entityId] }.distinctBy { it.id }
                recordUndo(action.label, before)
                runHa(action.label) { app.ha.executeServiceCalls(action.calls) }
            }
            val h = action.handler
            when {
                h == null -> {}
                h == "open:rhythm" -> openRhythm = true
                h == "open:admin" -> openAdmin = true
                h == "open:digest" -> openDigest = true
                h == "open:brain_log" -> openBrainLog = true
                h.startsWith("maintenance_done:") -> assistant.markMaintenanceDone(h.removePrefix("maintenance_done:"))
                h.startsWith("plug_ack:") -> assistant.ackPlug(h.removePrefix("plug_ack:"))
                h.startsWith("message_person:") -> {
                    val (svc, msg) = h.removePrefix("message_person:").split("|", limit = 2).let { it[0] to it.getOrElse(1) { "Everything OK?" } }
                    runHa("message") {
                        app.ha.service("notify", svc, buildJsonObject { put("title", homeName); put("message", msg) })
                    }
                }
                h.startsWith("announce_area:") -> {
                    val (areaId, msg) = h.removePrefix("announce_area:").split("|", limit = 2).let { it[0] to it.getOrElse(1) { "Hello!" } }
                    val speakers = com.houseconsole.app.core.EntityResolver.intercomSpeakers(appConfig, entities).filter { areaOf[it.id] == areaId }.map { it.id }
                    val ttsId = com.houseconsole.app.core.EntityResolver.primaryTtsEntity(entities)?.id
                    if (speakers.isNotEmpty()) runHa("check-in") { app.ha.speakTts(speakers, msg, ttsId) }
                }
            }
            assistant.accepted(item, action)
            if (action.handler?.startsWith("open:") != true) assistant.dismiss(item)
        }
        var openPromiseDialog by remember { mutableStateOf<Boolean>(false) }
        var openVacationSchedule by remember { mutableStateOf<Boolean>(false) }
        var promisePreselect by remember { mutableStateOf<com.houseconsole.app.ha.Entity?>(null) }
        var welcomeNote by remember { mutableStateOf<com.houseconsole.app.core.FamilyNote?>(null) }
        var openLivingModesHub by remember { mutableStateOf(false) }
        var openBatonsDialog by remember { mutableStateOf(false) }
        var openPreFlightDialog by remember { mutableStateOf(false) }
        var openHomeSwitcher by remember { mutableStateOf(false) }
        var openGuestWelcomePack by remember { mutableStateOf(false) }
        var careHomeGlances by remember { mutableStateOf<List<com.houseconsole.app.core.HousingModesEngine.CareHomeGlance>>(emptyList()) }
        val firedLivingGuardKeys = remember { mutableSetOf<String>() }
        val upcomingEvents by app.assistant.events.collectAsState()

        suspend fun refreshCareHomeGlances() {
            val careHomes = app.config.current.savedHomes.filter { it.role == "care" }
            if (careHomes.isEmpty()) {
                careHomeGlances = emptyList()
                return
            }
            val nowMs = System.currentTimeMillis()
            val results = careHomes.map { prof ->
                val fetched = app.auth.fetchCareHomeStates(prof)
                fetched.fold(
                    onSuccess = { states ->
                        com.houseconsole.app.core.HousingModesEngine.evaluateCareHomeSnapshot(prof, states, nowMs, zone = homeZone)
                    },
                    onFailure = {
                        com.houseconsole.app.core.HousingModesEngine.CareHomeGlance(
                            profileId = prof.id,
                            homeName = prof.name,
                            level = com.houseconsole.app.core.HousingModesEngine.CareHomeLevel.OFFLINE,
                            headline = "Unable to reach right now",
                            detail = "Check network or access token",
                            checkedAtMs = nowMs,
                        )
                    },
                )
            }
            careHomeGlances = results
        }

        androidx.compose.runtime.LaunchedEffect(appConfig.savedHomes) {
            if (appConfig.savedHomes.none { it.role == "care" }) {
                careHomeGlances = emptyList()
                return@LaunchedEffect
            }
            while (true) {
                refreshCareHomeGlances()
                kotlinx.coroutines.delay(5 * 60_000L)
            }
        }

        fun switchHomeProfile(profile: com.houseconsole.app.core.HomeProfile) {
            val prevId = appConfig.activeHomeId.ifBlank { "primary" }
            val switchedToken = app.auth.activateHomeProfileToken(prevId, profile.id)
            if (!switchedToken && profile.id != prevId) {
                actionError = "No access token stored for ${profile.name} — add or re-save this home."
                return
            }
            app.config.update { cur ->
                val ensuredList = if (cur.savedHomes.any { it.id == prevId }) cur.savedHomes else {
                    cur.savedHomes + com.houseconsole.app.core.HomeProfile(
                        id = prevId,
                        name = cur.homeName.ifBlank { "Primary Home" },
                        role = "primary",
                        haLocalUrl = cur.haLocalUrl,
                        haRemoteUrl = cur.haRemoteUrl,
                    )
                }
                cur.copy(
                    activeHomeId = profile.id,
                    homeName = profile.name,
                    haLocalUrl = profile.haLocalUrl,
                    haRemoteUrl = profile.haRemoteUrl,
                    savedHomes = ensuredList,
                )
            }
            com.houseconsole.app.core.Endpoints.reset()
            app.ha.reconnect()
            openHomeSwitcher = false
        }

        val haBrainPresent by app.ha.haBrainActive.collectAsState()
        val useHaBrain = com.houseconsole.app.core.SafetyAndTruthHelpers.shouldUseHaBrain(haBrainPresent, appConfig.preferHaBrain)
        fun commitBatonToggle(bs: com.houseconsole.app.core.HouseholdLivingEngine.BatonStatus) {
            val u = com.houseconsole.app.core.HouseholdLivingEngine.toggleBaton(bs.baton, bs.isDone, familySenderName, System.currentTimeMillis())
            saveAndSyncEntityConfig(appConfig.entities.copy(batons = appConfig.entities.batons.copy(batons = appConfig.entities.batons.batons.map { if (it.id == u.id) u else it })))
            if (useHaBrain) scope.launch { app.ha.callHaBrain("house_control/ack_baton", com.houseconsole.app.core.SafetyAndTruthHelpers.haBrainAckBatonPayload(u.id, u.title, !bs.isDone, familySenderName)) }
            else if (!app.ha.isAdmin.value) scope.launch { if (!com.houseconsole.app.core.SafetyAndTruthHelpers.relayBatonToHa(app.ha, entities, u.title, if (!bs.isDone) "done" else "undone", familySenderId, familySenderName, deviceId)) actionError = "Saved locally only — not synced." }
        }
        fun toggleBatonStatus(bs: com.houseconsole.app.core.HouseholdLivingEngine.BatonStatus) {
            if (!bs.isDone && com.houseconsole.app.core.HouseholdDFeatures.evaluateDoubleDose(bs.baton) != null) { pendingDoubleDoseBaton = bs; return }
            commitBatonToggle(bs)
        }


        // One-Off Promises & Room Automation Hold evaluator (runs every 10s while online, admin sessions only, unless HA Brain handles it)
        androidx.compose.runtime.LaunchedEffect(online, isHaAdmin, useHaBrain, activeAccessPolicy, forcedKidMode, guestState.active) {
            if (!online || !isHaAdmin || useHaBrain || activeAccessPolicy != null || forcedKidMode || guestState.active) return@LaunchedEffect
            while (true) {
                val nowMs = System.currentTimeMillis()
                val curCfg = app.config.current.entities
                val curEnts = app.ha.entities.value
                // 1. Evaluate due promises
                val due = curCfg.promises.filter { com.houseconsole.app.core.HouseIntelligence.isPromiseDue(it, curEnts, nowMs) }
                if (due.isNotEmpty()) {
                    val remaining = curCfg.promises.filterNot { p -> due.any { it.id == p.id } }
                    saveAndSyncEntityConfig(curCfg.copy(promises = remaining))
                    val areasMap = app.ha.accessibleAreas().associate { it.id to it.name }
                    val areaMap = app.ha.areaOf.value
                    for (p in due) {
                        val triggerReason = when (p.triggerKind) {
                            "sunset" -> "One-off promise triggered at sunset."
                            "everyone_away" -> "One-off promise triggered because everyone left home."
                            "entity_state" -> {
                                val condName = curEnts[p.triggerConditionEntity]?.name ?: p.triggerConditionEntity
                                "One-off promise triggered when $condName reached \"${p.triggerConditionState}\"."
                            }
                            else -> "One-off scheduled promise reached its target time."
                        }
                        val targetEntity = curEnts[p.entityId]
                        val undoCalls = if (!p.notifyOnly && targetEntity != null) {
                            com.houseconsole.app.core.SceneSnapshotter.buildRestoreCalls(
                                com.houseconsole.app.core.SceneSnapshotter.captureAll(listOf(targetEntity)),
                            ).map { com.houseconsole.app.assistant.CallSpec.from(it) }
                        } else emptyList()
                        if (p.notifyOnly) {
                            com.houseconsole.app.core.LiveProgressNotifier.postAlert(this@MainActivity, "House Console", p.label)
                        } else {
                            runCatching { app.ha.callServiceRaw(p.domain, p.service, p.entityId, p.serviceDataJson) }
                        }
                        val actionDesc = if (p.notifyOnly) {
                            listOf("Alert: ${p.label}")
                        } else {
                            val parsedData = runCatching {
                                kotlinx.serialization.json.Json.parseToJsonElement(p.serviceDataJson) as kotlinx.serialization.json.JsonObject
                            }.getOrDefault(kotlinx.serialization.json.JsonObject(emptyMap()))
                            com.houseconsole.app.assistant.BrainLogSync.describeServiceCalls(
                                listOf(com.houseconsole.app.core.ServiceCallSpec(p.domain, p.service, p.entityId, parsedData)),
                                curEnts,
                            )
                        }
                        assistant.recordAction(
                            kind = "promise",
                            title = p.label,
                            reason = triggerReason,
                            dedupeId = "promise:${p.id}:$nowMs",
                            actions = actionDesc,
                            entityIds = listOfNotNull(p.entityId.takeIf { it.isNotBlank() }),
                            areaName = areaMap[p.entityId]?.let { areasMap[it] }.orEmpty(),
                            autonomous = true,
                            undo = undoCalls,
                            mirrorLogbook = true,
                        )
                    }
                }
                // 2. Auto-resume expired room automation holds
                val expiredHolds = curCfg.roomHolds.filter { it.untilMs in 1..nowMs }
                if (expiredHolds.isNotEmpty()) {
                    val keptHolds = curCfg.roomHolds.filterNot { h -> expiredHolds.any { it.areaId == h.areaId } }
                    saveAndSyncEntityConfig(app.config.current.entities.copy(roomHolds = keptHolds))
                    for (h in expiredHolds) {
                        if (h.automationIds.isNotEmpty()) {
                            runCatching { app.ha.callService("automation", "turn_on", h.automationIds) }
                            val autoNames = h.automationIds.map { id -> "Resume ${curEnts[id]?.name ?: id}" }
                            assistant.recordAction(
                                kind = "hold",
                                title = "Resumed ${h.areaName} automations",
                                reason = "Temporary automation pause for ${h.areaName} expired.",
                                dedupeId = "hold_exp:${h.areaId}:${h.untilMs}",
                                actions = autoNames,
                                entityIds = h.automationIds,
                                areaName = h.areaName,
                                autonomous = true,
                                mirrorLogbook = true,
                            )
                        }
                    }
                }
                // 2b. Auto-revert expired timed climate overrides (also handled in background via AssistantEngine + AlarmManager)
                assistant.evaluateExpiredClimateOverrides(nowMs)
                // 2c. Opt-in Wall Tablet Brain auto Peak Shift & Solar/Off-Peak Pre-Conditioning
                val tcCfg = app.config.current.entities.tariffClimate
                if (isTabletMode && curEnts.isNotEmpty() && (tcCfg.autoPeakShift || tcCfg.autoPrecondition)) {
                    val curPrefs = com.houseconsole.app.core.ResolvedUnitPrefs.resolve(app.config.current, app.ha.unitSystem.value)
                    val advice = com.houseconsole.app.core.ClimateIntelligence.evaluateTariffClimateAdvice(
                        config = app.config.current,
                        entities = curEnts,
                        overrides = app.config.current.entities.climateOverrides,
                        nowMs = nowMs,
                        zone = homeZone,
                        unitPrefs = curPrefs,
                    )
                    if (advice != null && !advice.alreadyApplied && advice.plans.isNotEmpty() && advice.windowKey !in autoAppliedTariffWindows) {
                        val allow = (advice.isPeakShift && tcCfg.autoPeakShift) || (advice.isPrecondition && tcCfg.autoPrecondition)
                        if (allow) {
                            autoAppliedTariffWindows += advice.windowKey
                            val before = advice.plans.mapNotNull { curEnts[it.override.entityId] }
                            val undoCalls = com.houseconsole.app.core.SceneSnapshotter.buildRestoreCalls(
                                com.houseconsole.app.core.SceneSnapshotter.captureAll(before),
                            ).map { com.houseconsole.app.assistant.CallSpec.from(it) }
                            val newById = advice.plans.associate { it.override.entityId to it.override }
                            val kept = app.config.current.entities.climateOverrides
                                .filter { it.untilMs > nowMs && it.entityId !in newById }
                            saveAndSyncEntityConfig(app.config.current.entities.copy(climateOverrides = kept + advice.plans.map { it.override }))
                            val applyCalls = advice.plans.flatMap { it.calls }
                            if (applyCalls.isNotEmpty()) {
                                runCatching { app.ha.executeServiceCalls(applyCalls) }
                            }
                            assistant.recordAction(
                                kind = "climate_tariff",
                                title = advice.title,
                                reason = advice.detail,
                                dedupeId = "tariff_climate:${advice.windowKey}",
                                actions = advice.plans.map { it.summary },
                                entityIds = advice.plans.map { it.override.entityId },
                                areaName = "",
                                autonomous = true,
                                undo = undoCalls,
                                mirrorLogbook = true,
                            )
                        }
                    }
                }
                // 2d. Renter Safety Plug Auto-Shutoff (#8)
                val plugAlerts = com.houseconsole.app.core.HousingModesEngine.evaluateSafetyPlugs(app.config.current, curEnts, nowMs)
                for (al in plugAlerts) {
                    if (al.shouldAutoShutoff) {
                        val key = "safety_plug:${al.rule.entityId}:${nowMs / 300_000L}"
                        if (key !in firedLivingGuardKeys) {
                            firedLivingGuardKeys += key
                            runCatching { app.ha.executeServiceCalls(listOf(al.shutoffCall)) }
                            assistant.recordAction(
                                kind = "safety_plug",
                                title = "Safety shutoff: ${al.displayName}",
                                reason = al.reason,
                                dedupeId = key,
                                actions = listOf("Turned off ${al.displayName}"),
                                entityIds = listOf(al.rule.entityId),
                                areaName = "",
                                autonomous = true,
                                mirrorLogbook = true,
                            )
                        }
                    }
                }
                // 2e. Virtual Thermostats hysteresis control (#8, Wall Tablet Brain only)
                val vts = com.houseconsole.app.core.HousingModesEngine.evaluateVirtualThermostats(app.config.current.entities.renter.virtualThermostats, curEnts)
                if (isTabletMode) {
                    for (vt in vts) {
                        val call = vt.pendingCall ?: continue
                        val key = "vt:${vt.config.id}:${call.service}:${nowMs / 120_000L}"
                        if (key !in firedLivingGuardKeys) {
                            firedLivingGuardKeys += key
                            runCatching { app.ha.executeServiceCalls(listOf(call)) }
                        }
                    }
                }
                // 2f. Pet Guardian thermal recovery & sunset lamp (#4, Wall Tablet Brain only)
                if (isTabletMode && app.config.current.entities.petGuardian.enabled) {
                    val pg = com.houseconsole.app.core.HouseholdLivingEngine.evaluatePetGuardian(
                        config = app.config.current,
                        entities = curEnts,
                        areas = app.ha.areas.value,
                        areaOf = app.ha.areaOf.value,
                    )
                    if (pg != null) {
                        val isAlert = pg.alertState == com.houseconsole.app.core.HouseholdLivingEngine.PetAlertState.TOO_HOT ||
                            pg.alertState == com.houseconsole.app.core.HouseholdLivingEngine.PetAlertState.TOO_COLD
                        if (isAlert && app.config.current.entities.petGuardian.autoRecoverClimate && pg.recoveryCalls.isNotEmpty()) {
                            val key = "pet_recover:${pg.recoveryCalls.first().entityId}:${nowMs / 1_800_000L}"
                            if (key !in firedLivingGuardKeys) {
                                firedLivingGuardKeys += key
                                runCatching { app.ha.executeServiceCalls(pg.recoveryCalls) }
                                assistant.recordAction(
                                    kind = "pet_guardian",
                                    title = "Pet Guardian climate recovery",
                                    reason = pg.detail,
                                    dedupeId = key,
                                    actions = listOf(pg.recoveryLabel ?: "Adjusted climate for pets"),
                                    entityIds = pg.recoveryCalls.map { it.entityId }.distinct(),
                                    areaName = "",
                                    autonomous = true,
                                    mirrorLogbook = true,
                                )
                            }
                        }
                        val lampCall = pg.sunsetLightCall
                        if (lampCall != null) {
                            val dayKey = "pet_lamp:${java.time.LocalDate.now(homeZone)}:${lampCall.entityId}"
                            if (dayKey !in firedLivingGuardKeys) {
                                firedLivingGuardKeys += dayKey
                                runCatching { app.ha.executeServiceCalls(listOf(lampCall)) }
                                assistant.recordAction(
                                    kind = "pet_guardian",
                                    title = "Turned on pet comfort lamp at sunset",
                                    reason = "Everyone is still away after sunset while Pet Guardian is armed.",
                                    dedupeId = dayKey,
                                    actions = listOf("Turned on ${curEnts[lampCall.entityId]?.name ?: lampCall.entityId}"),
                                    entityIds = listOf(lampCall.entityId),
                                    areaName = "",
                                    autonomous = true,
                                    mirrorLogbook = true,
                                )
                            }
                        }
                    }
                }
                // 2g. Guest Stay auto-expiry & climate min/max guardrails (#9)
                val gsCfg = app.config.current.entities.guestStay
                if (gsCfg.enabled) {
                    val climates = curEnts.values.filter { it.domain == "climate" && it.available }
                    val gsEval = com.houseconsole.app.core.HousingModesEngine.evaluateGuestStayGuardrails(gsCfg, climates, nowMs)
                    if (gsEval.isExpired) {
                        saveAndSyncEntityConfig(app.config.current.entities.copy(guestStay = gsCfg.copy(enabled = false)))
                    } else if (isTabletMode && gsEval.clampCalls.isNotEmpty()) {
                        val key = "guest_clamp:${nowMs / 300_000L}"
                        if (key !in firedLivingGuardKeys) {
                            firedLivingGuardKeys += key
                            runCatching { app.ha.executeServiceCalls(gsEval.clampCalls) }
                        }
                    }
                }
                // 2h. Life-Event Modes auto-expiry + pre-mode snapshot restore (#3)
                val expiredLifeModes = com.houseconsole.app.core.LifeEventModesEngine.expiredModes(app.config.current, nowMs)
                if (expiredLifeModes.isNotEmpty()) {
                    val expiredIds = expiredLifeModes.map { it.id }.toSet()
                    val keptModes = app.config.current.entities.lifeEventModes.activeModes.filterNot { it.id in expiredIds }
                    saveAndSyncEntityConfig(
                        app.config.current.entities.copy(
                            lifeEventModes = app.config.current.entities.lifeEventModes.copy(activeModes = keptModes),
                        ),
                    )
                    if (isTabletMode) {
                        val restoreCalls = expiredLifeModes.flatMap { com.houseconsole.app.core.LifeEventModesEngine.buildRestoreCalls(it) }
                        if (restoreCalls.isNotEmpty()) {
                            runCatching { app.ha.executeServiceCalls(restoreCalls) }
                        }
                    }
                }
                // 2i. Movie Dim & Pause-to-Pathway Glow Choreography (#4, fallback when Wall Tablet Brain service isn't running)
                if (isTabletMode && !brainStatus.active && curEnts.isNotEmpty() && app.config.current.entities.choreography.movieDimEnabled) {
                    val step = movieChoreoTracker.step(
                        config = app.config.current,
                        entities = curEnts,
                        areas = app.ha.areas.value,
                        areaOf = app.ha.areaOf.value,
                        nowMs = nowMs,
                        zoneId = homeZone,
                    )
                    if (step != null && step.calls.isNotEmpty()) {
                        runCatching { app.ha.executeServiceCalls(step.calls) }
                        assistant.recordAction(
                            kind = "movie_choreography",
                            title = step.actionTitle,
                            reason = "Automatic theater choreography while watching TV after dusk.",
                            dedupeId = "movie_choreo:${step.actionTitle}:${nowMs / 60_000L}",
                            actions = listOf(step.actionTitle),
                            entityIds = step.calls.map { it.entityId }.distinct(),
                            areaName = "",
                            autonomous = true,
                            mirrorLogbook = true,
                        )
                    }
                }
                // 3. Quiet ongoing lock-screen progress notification on phones for charging EVs, appliances, climate overrides, or promises
                if (!isTabletMode) {
                    val chargingEv = com.houseconsole.app.ui.VehicleDiscovery.discover(app.config.current, curEnts)
                        .firstOrNull { it.isCharging }
                    val activeCycles = com.houseconsole.app.ui.activeApplianceCycles(curEnts)
                    val activeOv = com.houseconsole.app.core.ClimateIntelligence.activeOverrides(curCfg.climateOverrides, nowMs).firstOrNull()
                    val nextTimed = app.config.current.entities.promises
                        .filter { it.triggerKind == "at_time" && it.triggerAtMs > nowMs }
                        .minByOrNull { it.triggerAtMs }
                    when {
                        chargingEv != null -> {
                            val pctText = chargingEv.batteryPct?.let { "$it%" } ?: "Charging"
                            val kwText = chargingEv.chargePowerKw?.let { " · ${String.format(java.util.Locale.US, "%.1f", it)} kW" }.orEmpty()
                            val rangeText = chargingEv.rangeKm?.let { " · $it ${chargingEv.rangeUnit}" }.orEmpty()
                            com.houseconsole.app.core.LiveProgressNotifier.updateLiveStatus(
                                context = this@MainActivity,
                                title = "${chargingEv.name}: $pctText$kwText",
                                subtitle = "EV charging$rangeText",
                                progressPct = chargingEv.batteryPct,
                                deepLinkRoute = "cars",
                            )
                        }
                        activeCycles.isNotEmpty() -> {
                            val c = activeCycles.first()
                            com.houseconsole.app.core.LiveProgressNotifier.updateLiveStatus(
                                context = this@MainActivity,
                                title = "${c.name}: ${c.status}",
                                subtitle = "Active in $homeName",
                                deepLinkRoute = "devices",
                            )
                        }
                        activeOv != null -> {
                            val remMins = ((activeOv.untilMs - nowMs) / 60_000L).coerceAtLeast(1L)
                            com.houseconsole.app.core.LiveProgressNotifier.updateLiveStatus(
                                context = this@MainActivity,
                                title = "${activeOv.zoneName}: ${activeOv.label.ifBlank { activeOv.kind }}",
                                subtitle = "${remMins}m remaining",
                                deepLinkRoute = "climate",
                            )
                        }
                        nextTimed != null -> {
                            val mins = ((nextTimed.triggerAtMs - nowMs) / 60_000L).coerceAtLeast(1L)
                            com.houseconsole.app.core.LiveProgressNotifier.updateLiveStatus(
                                context = this@MainActivity,
                                title = nextTimed.label,
                                subtitle = "Scheduled in ${mins}m",
                                deepLinkRoute = "flows",
                            )
                        }
                        else -> com.houseconsole.app.core.LiveProgressNotifier.updateLiveStatus(this@MainActivity, null, null)
                    }
                }
                kotlinx.coroutines.delay(10_000L)
            }
        }

        // Arrival-triggered Family Notes & Split-Arrival Choreography watcher
        val prevPersonStates = remember { mutableMapOf<String, String>() }
        androidx.compose.runtime.LaunchedEffect(entities, appConfig.entities.familyNotes, appConfig.entities.departureArrival) {
            val people = com.houseconsole.app.core.EntityResolver.people(entities)
            val previouslyHomeCount = prevPersonStates.values.count { it.equals("home", true) }
            for (p in people) {
                val prev = prevPersonStates[p.id]
                prevPersonStates[p.id] = p.state
                if (prev != null && !prev.equals("home", true) && p.state.equals("home", true)) {
                    val match = appConfig.entities.familyNotes.firstOrNull { !it.delivered && it.triggerPersonId == p.id }
                    if (match != null) {
                        welcomeNote = match
                        ambientActive.value = false
                        lastTouchMs.value = System.currentTimeMillis()
                        if (isTabletMode) intercomPlayer.speakText("Welcome home ${match.triggerPersonName}. ${match.text}")
                        val updatedNotes = appConfig.entities.familyNotes.map { if (it.id == match.id) it.copy(delivered = true) else it }
                        saveAndSyncEntityConfig(appConfig.entities.copy(familyNotes = updatedNotes))
                    }
                    // #3 Split-Arrival Choreography (late-night 15% pathway vs first-home 65% welcome)
                    if (isTabletMode && appConfig.entities.departureArrival.autoLatePathway && isHaAdmin) {
                        val nowMs = System.currentTimeMillis()
                        val key = "arrival:${p.id}:${nowMs / 300_000L}"
                        if (key !in firedLivingGuardKeys) {
                            firedLivingGuardKeys += key
                            val hr = java.time.ZonedDateTime.now().hour
                            val plan = com.houseconsole.app.core.HouseholdLivingEngine.buildArrivalChoreography(
                                config = appConfig,
                                entities = entities,
                                isFirstHome = previouslyHomeCount == 0,
                                hourOfDay = hr,
                            )
                            if (plan.calls.isNotEmpty()) {
                                runCatching { app.ha.executeServiceCalls(plan.calls) }
                                assistant.recordAction(
                                    kind = "arrival",
                                    title = "${plan.label} (${p.name})",
                                    reason = if (plan.isQuietLateArrival) "Quiet late-night arrival lighting." else "Welcome-home arrival lighting.",
                                    dedupeId = key,
                                    actions = listOf(plan.label),
                                    entityIds = plan.calls.map { it.entityId },
                                    areaName = "",
                                    autonomous = true,
                                    mirrorLogbook = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        androidx.compose.runtime.LaunchedEffect(entities.isNotEmpty(), chimeState, isTabletMode, doorbellCam, appConfig.entities.doorbellPopupEnabled, appConfig.entities.doorbellPopupOnPhones) {
            if (!chimeHydrated.value) {
                if (entities.isNotEmpty()) {
                    lastChime.value = chimeState
                    chimeHydrated.value = true
                }
            } else if (chimeState != null && chimeState != lastChime.value) {
                lastChime.value = chimeState
                if (doorbellCam != null) {
                    // Save a local JPEG snapshot to the Doorbell Scrapbook (and optionally annotate with on-device Gemma Vision)
                    scope.launch {
                        runCatching {
                            val bytes = app.ha.cameraStill(doorbellCam.id)
                            val entry = scrapbook.save(doorbellCam.id, doorbellCam.name, "Doorbell pressed", bytes)
                            scrapbookEntries = scrapbook.list()
                            if (entry != null && app.gemma.isReadyForVision() && app.gemma.settings.value.autoDescribeDoorbell) {
                                app.gemma.describeCameraSnapshot(doorbellCam.name, bytes, isDoorbell = true).onSuccess { summary ->
                                    scrapbook.updateLabel(entry.id, "Doorbell · ${summary.take(140)}")
                                    scrapbookEntries = scrapbook.list()
                                }
                            }
                        }
                    }
                }
                val canShowPopup = com.houseconsole.app.core.EntityResolver.shouldShowDoorbellPopup(
                    config = appConfig,
                    isTabletMode = isTabletMode,
                    hasDoorbellCamera = doorbellCam != null,
                    isRestricted = guestState.active || activeAccessPolicy != null || forcedKidMode,
                )
                val gravityAllowsThisSurface = if (!appConfig.entities.attentionGravityEnabled) {
                    true
                } else {
                    val selfId = if (isTabletMode) "this_tablet" else "this_phone"
                    val det = detectedRoom
                    val route = com.houseconsole.app.core.AttentionGravityEngine.route(
                        com.houseconsole.app.core.AttentionGravityEngine.RouteInput(
                            detectedRoomId = det?.areaId,
                            roomConfidence = det?.confidence ?: 0f,
                            nowMs = System.currentTimeMillis(),
                            hourOfDay = java.time.ZonedDateTime.now(homeZone).hour,
                            surfaces = listOf(
                                com.houseconsole.app.core.AttentionGravityEngine.SurfaceCandidate(
                                    id = selfId,
                                    kind = if (isTabletMode) com.houseconsole.app.core.AttentionGravityEngine.SurfaceKind.TABLET else com.houseconsole.app.core.AttentionGravityEngine.SurfaceKind.PHONE,
                                    label = if (isTabletMode) "Wall Tablet" else "Phone",
                                    roomId = det?.areaId,
                                    isScreenOn = !ambientActive.value,
                                ),
                            ),
                        ),
                    )
                    route.isBroadcastFallback || selfId in route.targetSurfaceIds
                }
                if (canShowPopup && gravityAllowsThisSurface && doorbellCam != null) {
                    full3d = false
                    ambientActive.value = false
                    doorbellPopup = true
                    openCamera = doorbellCam.id to doorbellCam.name
                }
                val speakerId = com.houseconsole.app.core.EntityResolver.doorbellSpeaker(appConfig, entities)?.id.orEmpty()
                val porchId = com.houseconsole.app.core.EntityResolver.doorbellLight(appConfig, entities)?.id.orEmpty()
                val replies = appConfig.entities.doorbellQuickReplies.ifEmpty {
                    listOf("Just a moment — coming to the door!", "Please leave it at the door, thanks!")
                }
                app.wearSync.pushDoorbellAlert(
                    cameraName = doorbellCam?.name ?: "Doorbell",
                    quickReplies = replies,
                    speakerEntityId = speakerId,
                    porchLightId = porchId,
                )
            }
        }

        // Keep MotionWakeService & HA tablet sensor publisher synced with Ambient state and live presence events
        androidx.compose.runtime.LaunchedEffect(ambientActive.value, ambientPreview.value) {
            if (ambientActive.value) ambientEnteredAtMs = System.currentTimeMillis()
            com.houseconsole.app.kiosk.MotionWakeService.setAmbientOverlayActive(ambientActive.value && !ambientPreview.value)
            app.tabletSensors.setScreenActive(!ambientActive.value)
        }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            com.houseconsole.app.kiosk.MotionWakeService.presenceEvents.collect { sig ->
                if (sig.face) app.tabletSensors.onFaceDetected()
                else if (sig.motion) app.tabletSensors.onMotionDetected()
            }
        }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            com.houseconsole.app.kiosk.MotionWakeService.wakeEvents.collect {
                if (ambientPreview.value) return@collect
                if (ambientActive.value && System.currentTimeMillis() - ambientEnteredAtMs < 3_000L) return@collect
                lastTouchMs.value = System.currentTimeMillis()
                ambientActive.value = false
            }
        }

        // Evaluate synced timers, local sunrise alarms, 24-hour brightness/volume curves, and Ambient idle dim
        val kioskActiveForAmbient by app.kioskPrefs.enabled.collectAsState()
        val screenHealthActive by app.kioskPrefs.screenHealth.collectAsState()
        androidx.compose.runtime.LaunchedEffect(
            sharedTimers, localAlarms, brightnessCurve, volumeCurve,
            ambientActive.value, ambientPreview.value, kioskActiveForAmbient, screenHealthActive,
        ) {
            var lastVolAppliedMin = -1
            while (true) {
                val nowMs = System.currentTimeMillis()
                val zNow = java.time.Instant.ofEpochMilli(nowMs).atZone(homeZone)
                ringingTimer = sharedTimers.firstOrNull { it.isRinging(nowMs) }
                ringingAlarm = com.houseconsole.app.ui.AlarmEvaluator.activeRingingAlarm(localAlarms, zNow)
                val sp = com.houseconsole.app.ui.AlarmEvaluator.sunriseProgress(localAlarms, zNow)
                sunriseProgress = sp

                val nowMin = zNow.hour * 60 + zNow.minute
                val lateNightNow = zNow.hour >= 21 || zNow.hour < 6
                val sunDownNow = (entities["sun.sun"]?.double("elevation") ?: 10.0) < -2.0
                val ambientDim = ambientActive.value && !ambientPreview.value && kioskActiveForAmbient && screenHealthActive
                val targetBrightPct = when {
                    sp > 0.01f -> {
                        val base = if (brightnessCurve.enabled) com.houseconsole.app.core.CurveInterpolator.evaluate(brightnessCurve.points, nowMin) else 15
                        (base + ((95 - base) * sp).toInt()).coerceIn(5, 100)
                    }
                    ambientDim && !brightnessCurve.enabled -> when {
                        lateNightNow -> 4
                        sunDownNow -> 8
                        else -> 18
                    }
                    brightnessCurve.enabled -> {
                        val curvePct = com.houseconsole.app.core.CurveInterpolator.evaluate(brightnessCurve.points, nowMin)
                        if (ambientDim) (curvePct * 0.55).toInt().coerceAtLeast(4) else curvePct
                    }
                    else -> -1
                }
                val lp = window.attributes
                val desiredBright = if (targetBrightPct >= 0) (targetBrightPct / 100f).coerceIn(0.03f, 1f) else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                if (kotlin.math.abs(lp.screenBrightness - desiredBright) > 0.01f) {
                    lp.screenBrightness = desiredBright
                    window.attributes = lp
                }

                if (volumeCurve.enabled && lastVolAppliedMin != nowMin) {
                    lastVolAppliedMin = nowMin
                    val volPct = com.houseconsole.app.core.CurveInterpolator.evaluate(volumeCurve.points, nowMin)
                    runCatching {
                        val am = getSystemService(android.media.AudioManager::class.java)
                        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                        val targetVol = kotlin.math.round(max * (volPct / 100.0)).toInt().coerceIn(0, max)
                        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, targetVol, 0)
                    }
                }
                kotlinx.coroutines.delay(if (sharedTimers.isNotEmpty() || localAlarms.any { it.enabled }) 1_000L else 15_000L)
            }
        }

        val posEnabled by app.positioning.enabled.collectAsState()
        val calibrating by app.positioning.calibrating.collectAsState()
        var manualRoomPause by remember { mutableStateOf(false) }

        fun userNavigated() {
            lastTouchMs.value = System.currentTimeMillis()
            if (posEnabled) manualRoomPause = true
        }

        data class NavEntry(val tab: com.houseconsole.app.ui.Tab, val area: String? = null, val settings: Boolean = false)
        val navStack = remember { androidx.compose.runtime.mutableStateListOf<NavEntry>() }
        val homeTab = remember(activeAccessPolicy, navTabOrder) {
            com.houseconsole.app.core.UserAccessControl.fallbackTab(activeAccessPolicy, navTabOrder)
        }
        androidx.compose.runtime.LaunchedEffect(activeAccessPolicy, allowedTabSet, homeTab, tab, openArea) {
            if (tab !in allowedTabSet) {
                navStack.clear()
                tab = homeTab
                openArea = null
            } else if (openArea != null && !com.houseconsole.app.core.UserAccessControl.isAreaAllowed(openArea!!, activeAccessPolicy)) {
                openArea = null
            }
        }
        fun navigateTo(newTab: com.houseconsole.app.ui.Tab, newArea: String? = null, newSettings: Boolean = false) {
            userNavigated()
            if (!newSettings && newTab !in allowedTabSet) return
            if (newArea != null && !com.houseconsole.app.core.UserAccessControl.isAreaAllowed(newArea, activeAccessPolicy)) return
            val cur = NavEntry(tab, openArea, settingsOpen.value)
            val next = NavEntry(newTab, newArea, newSettings)
            if (cur == next) return
            if (newTab == homeTab && newArea == null && !newSettings) {
                navStack.clear()
            } else {
                navStack.add(cur)
                if (navStack.size > 30) navStack.removeAt(0)
            }
            if (newSettings != settingsOpen.value) {
                settingsCategory.value = "hub"
            }
            tab = newTab
            openArea = newArea
            settingsOpen.value = newSettings
        }
        fun navigateBack() {
            userNavigated()
            if (settingsOpen.value && settingsCategory.value != "hub") {
                settingsCategory.value = "hub"
                return
            }
            settingsCategory.value = "hub"
            if (navStack.isNotEmpty()) {
                val prev = navStack.removeAt(navStack.lastIndex)
                tab = if (prev.tab in allowedTabSet) prev.tab else homeTab
                openArea = prev.area?.takeIf { com.houseconsole.app.core.UserAccessControl.isAreaAllowed(it, activeAccessPolicy) }
                settingsOpen.value = prev.settings
            } else {
                tab = homeTab
                openArea = null
                settingsOpen.value = false
            }
        }
        androidx.activity.compose.BackHandler(
            enabled = !full3d && (navStack.isNotEmpty() || settingsOpen.value || openArea != null || tab != homeTab),
        ) { navigateBack() }

        // Tablet idle monitor: returns cleanly to the Home (Overview) tab and enters Ambient Mode after configured idle timeout
        androidx.compose.runtime.LaunchedEffect(
            ambientMode.value, ambientCfg.enabled, ambientCfg.enabledModes, ambientCfg.autoNowPlaying,
            ambientCfg.idleTimeoutSec, isTabletMode, full3d, openCamera, kioskActiveForAmbient, screenHealthActive, wallMode.value,
        ) {
            val hasAnyAmbient = ambientCfg.enabled && (ambientCfg.enabledModes.isNotEmpty() || ambientCfg.autoNowPlaying)
            val configuredSec = ambientCfg.idleTimeoutSec
            val alwaysOnIdle = wallMode.value || kioskActiveForAmbient
            if (configuredSec <= 0 || !isTabletMode || full3d || openCamera != null) return@LaunchedEffect
            if (!alwaysOnIdle && (!ambientMode.value || !hasAnyAmbient)) return@LaunchedEffect
            val configuredMs = configuredSec * 1_000L
            while (true) {
                kotlinx.coroutines.delay(5_000L)
                if (ambientActive.value) continue
                val now = System.currentTimeMillis()
                val zNow = java.time.Instant.ofEpochMilli(now).atZone(homeZone)
                val lateNight = zNow.hour >= 21 || zNow.hour < 6
                val sunDown = (entities["sun.sun"]?.double("elevation") ?: 10.0) < -2.0
                val thresholdMs = when {
                    alwaysOnIdle -> configuredMs
                    lateNight || sunDown -> configuredMs
                    else -> Long.MAX_VALUE
                }
                if (now - lastTouchMs.value >= thresholdMs) {
                    // Always return to the Home (Overview) tab so waking from idle lands cleanly on Home
                    tab = com.houseconsole.app.ui.Tab.Overview
                    openArea = null
                    settingsOpen.value = false
                    openClimate = null
                    openCover = null
                    openCameraWall = false
                    openVacuum = null
                    openMedia = null
                    openAlarm = false
                    openSearch = false
                    openHistory = null
                    openCustomizeOverview = false
                    openCustomizeMenu = false
                    openDoorbellSettings = false
                    openAssistant = false
                    openBrainLog = false
                    openRhythm = false
                    openAdmin = false
                    openDigest = false
                    openHealth = false
                    openTimers = false
                    openMediaLibrary = false
                    openPromiseDialog = false
                    openVacationSchedule = false
                    navStack.clear()
                    if (ambientMode.value && hasAnyAmbient) {
                        ambientPreview.value = false
                        ambientActive.value = true
                    } else {
                        lastTouchMs.value = now
                    }
                }
            }
        }

        // Auto-switch to the detected room's Area when positioning and auto-morphing are enabled.
        // If the user explicitly navigates elsewhere, pause auto-switching until the device has been idle for >= 60 s.
        val autoMorphRoom by app.positioning.autoMorphRoom.collectAsState()
        androidx.compose.runtime.LaunchedEffect(posEnabled, autoMorphRoom, detectedRoom, summaries, manualRoomPause, calibrating) {
            if (!posEnabled || !autoMorphRoom || calibrating != null) return@LaunchedEffect
            val det = detectedRoom ?: return@LaunchedEffect
            val matched = summaries.firstOrNull {
                (det.areaId != null && it.area.id == det.areaId) ||
                    it.area.name.equals(det.roomName, ignoreCase = true) ||
                    it.area.id.equals(det.roomName, ignoreCase = true)
            } ?: return@LaunchedEffect
            if (manualRoomPause) {
                while (true) {
                    val idleMs = System.currentTimeMillis() - lastTouchMs.value
                    if (idleMs >= 60_000L) break
                    kotlinx.coroutines.delay((60_000L - idleMs).coerceAtLeast(1_000L))
                }
                manualRoomPause = false
            }
            if (calibrating == null && (full3d || settingsOpen.value || tab != com.houseconsole.app.ui.Tab.Areas || openArea != matched.area.id)) {
                full3d = false
                settingsOpen.value = false
                tab = com.houseconsole.app.ui.Tab.Areas
                openArea = matched.area.id
            }
        }
        val covers = remember(scope) { object : com.houseconsole.app.ui.CoverActions {
            fun go(b: suspend () -> Unit) { scope.launch { runCatching { b() } } }
            override fun open(id: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService("cover", "open_cover", id) } }
            override fun close(id: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService("cover", "close_cover", id) } }
            override fun stop(id: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService("cover", "stop_cover", id) } }
            override fun position(id: String, pct: Int) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService("cover", "set_cover_position", id, kotlinx.serialization.json.JsonObject(mapOf("position" to kotlinx.serialization.json.JsonPrimitive(pct)))) } }
        } }
        val media = remember(scope) { object : com.houseconsole.app.ui.MediaActions {
            fun go(b: suspend () -> Unit) { scope.launch { runCatching { b() } } }
            override fun call(id: String, service: String) = go { app.ha.callService("media_player", service, id) }
            override fun volume(id: String, v: Float) = go { app.ha.callService("media_player", "volume_set", id, kotlinx.serialization.json.JsonObject(mapOf("volume_level" to kotlinx.serialization.json.JsonPrimitive(v)))) }
            override fun mute(id: String, muted: Boolean) = go { app.ha.callService("media_player", "volume_mute", id, kotlinx.serialization.json.JsonObject(mapOf("is_volume_muted" to kotlinx.serialization.json.JsonPrimitive(muted)))) }
            override fun selectSource(id: String, source: String) = go { app.ha.callService("media_player", "select_source", id, kotlinx.serialization.json.JsonObject(mapOf("source" to kotlinx.serialization.json.JsonPrimitive(source)))) }
            override fun selectSoundMode(id: String, mode: String) = go { app.ha.callService("media_player", "select_sound_mode", id, kotlinx.serialization.json.JsonObject(mapOf("sound_mode" to kotlinx.serialization.json.JsonPrimitive(mode)))) }
            override fun join(leaderId: String, memberIds: List<String>) = go {
                app.ha.callService(
                    "media_player",
                    "join",
                    leaderId,
                    kotlinx.serialization.json.JsonObject(
                        mapOf("group_members" to kotlinx.serialization.json.JsonArray(memberIds.map { kotlinx.serialization.json.JsonPrimitive(it) })),
                    ),
                )
            }
            override fun unjoin(memberId: String) = go { app.ha.callService("media_player", "unjoin", memberId) }
        } }
        val rest: suspend (String) -> kotlinx.serialization.json.JsonElement = { p -> app.ha.rest(p) }
        val appliances = remember(scope) { object : com.houseconsole.app.ui.ApplianceActions {
            fun go(b: suspend () -> Unit) { scope.launch { runCatching { b() } } }
            override fun toggle(id: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService(id.substringBefore('.'), "toggle", id) } }
            override fun press(id: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go { app.ha.callService("button", "press", id) } }
            override fun number(id: String, v: Double) { com.houseconsole.app.ui.EntityRecencyStore.record(id, debounceMs = 1800L); go { app.ha.callService("number", "set_value", id, kotlinx.serialization.json.JsonObject(mapOf("value" to kotlinx.serialization.json.JsonPrimitive(v)))) } }
            override fun vacuum(id: String, service: String) {
                com.houseconsole.app.ui.EntityRecencyStore.record(id.substringBefore('|'))
                go {
                    if (service == "set_fan_speed") { val (v, sp) = id.split('|'); app.ha.callService("vacuum", service, v, kotlinx.serialization.json.JsonObject(mapOf("fan_speed" to kotlinx.serialization.json.JsonPrimitive(sp)))) }
                    else app.ha.callService("vacuum", service, id)
                }
            }
        } }
        var climateError by remember { mutableStateOf<String?>(null) }
        val climate = remember(scope) { object : com.houseconsole.app.ui.ClimateActions {
            fun go(label: String, b: suspend () -> Unit) {
                climateError = null
                scope.launch {
                    runCatching { b() }.onFailure { err ->
                        android.util.Log.w("Climate", "$label failed: ${err.message}", err)
                        climateError = err.message ?: "Home Assistant refused $label"
                    }
                }
            }
            fun d(vararg p: Pair<String, Any>) = kotlinx.serialization.json.JsonObject(p.associate { (k, v) -> k to when (v) { is Number -> kotlinx.serialization.json.JsonPrimitive(v); else -> kotlinx.serialization.json.JsonPrimitive(v.toString()) } })
            override fun toggle(id: String) {
                com.houseconsole.app.ui.EntityRecencyStore.record(id)
                if (app.ha.entities.value[id]?.state != "off") clearClimateOverrideEntry(id)
                go("toggle $id") { app.ha.callService("climate", "toggle", id) }
            }
            override fun setTemp(id: String, v: Double) { com.houseconsole.app.ui.EntityRecencyStore.record(id, debounceMs = 1800L); go("set_temperature $id") { app.ha.callService("climate", "set_temperature", id, d("temperature" to v)) } }
            override fun setMode(id: String, m: String) {
                com.houseconsole.app.ui.EntityRecencyStore.record(id)
                if (m.equals("off", ignoreCase = true)) clearClimateOverrideEntry(id)
                go("set_hvac_mode $id -> $m") { app.ha.callService("climate", "set_hvac_mode", id, d("hvac_mode" to m)) }
            }
            override fun setFan(id: String, f: String) { com.houseconsole.app.ui.EntityRecencyStore.record(id); go("set_fan_mode $id -> $f") { app.ha.callService("climate", "set_fan_mode", id, d("fan_mode" to f)) } }
            override fun startTimer(timer: String, minutes: Int) { openClimate?.let { com.houseconsole.app.ui.EntityRecencyStore.record(it) }; go("timer.start $timer") { app.ha.service("timer", "start", d("entity_id" to timer, "duration" to "%02d:%02d:00".format(minutes / 60, minutes % 60))) } }
            override fun cancelTimer(timer: String) { openClimate?.let { com.houseconsole.app.ui.EntityRecencyStore.record(it) }; go("timer.cancel $timer") { app.ha.callService("timer", "cancel", timer) } }
            override fun toggleHold(boolean: String) { openClimate?.let { com.houseconsole.app.ui.EntityRecencyStore.record(it) }; go("toggle $boolean") { app.ha.callService("input_boolean", "toggle", boolean) } }
            override fun setHoldCeiling(number: String, v: Double) { openClimate?.let { com.houseconsole.app.ui.EntityRecencyStore.record(it, debounceMs = 1800L) }; go("set_value $number") { app.ha.callService("input_number", "set_value", number, d("value" to v)) } }
            override fun setHoldEnd(datetime: String, hhmm: String) { openClimate?.let { com.houseconsole.app.ui.EntityRecencyStore.record(it) }; go("set_datetime $datetime") { app.ha.callService("input_datetime", "set_datetime", datetime, d("time" to "$hhmm:00")) } }
        } }
        val effectiveUiMode = remember(appConfig.uiMode, activeAccessPolicy) {
            com.houseconsole.app.core.UserAccessControl.effectiveUiMode(appConfig.uiMode, activeAccessPolicy)
        }
        if (full3d) { full3d = false; swoopRoomId = null; swoopBanner = null }
        run {
        val topWeatherCond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(appConfig, entities)
        val topWeatherTemp = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(appConfig, entities)
        val kioskEnabled by app.kioskPrefs.enabled.collectAsState()
        val topBack: (() -> Unit)? = if (openArea != null || settingsOpen.value) ({ navigateBack() }) else null

        fun executeGestureAction(action: String) {
            if (guestState.active) return
            lastTouchMs.value = System.currentTimeMillis()
            when (action) {
                "ambient" -> {
                    val next = !ambientActive.value
                    ambientPreview.value = false
                    if (next) ambientEnteredAtMs = System.currentTimeMillis()
                    ambientActive.value = next
                }
                "security" -> { ambientPreview.value = false; ambientActive.value = false; navigateTo(com.houseconsole.app.ui.Tab.Security) }
                "house_3d" -> if (canUse3d) { ambientPreview.value = false; ambientActive.value = false; full3d = true }
                "timers" -> { ambientPreview.value = false; ambientActive.value = false; openTimers = true }
                "one_button" -> {
                    val ob = oneButton
                    if (ob != null && activeAccessPolicy == null && !forcedKidMode) {
                        val before = ob.calls.mapNotNull { entities[it.entityId] }
                        recordUndo(ob.label, before)
                        runHa(ob.label) { app.ha.executeServiceCalls(ob.calls) }
                    }
                }
                "all_lights_off" -> {
                    if (activeAccessPolicy == null && !forcedKidMode) {
                        val ids = summaries.flatMap { it.lightIds }.filter { entities[it]?.on == true }
                        if (ids.isNotEmpty()) {
                            recordUndo("All lights off", ids.mapNotNull { entities[it] })
                            runHa("all lights off") { app.ha.callService("light", "turn_off", ids) }
                        }
                    }
                }
                "bedtime" -> {
                    if (activeAccessPolicy == null && !forcedKidMode) {
                        val ids = summaries.flatMap { it.lightIds }.filter { entities[it]?.on == true }
                        val lockId = com.houseconsole.app.core.EntityResolver.primaryLock(appConfig, entities)?.id
                        runHa("bedtime sweep") {
                            if (ids.isNotEmpty()) app.ha.callService("light", "turn_off", ids)
                            if (lockId != null) app.ha.callService("lock", "lock", lockId)
                        }
                    }
                }
            }
        }

        val clapListener = remember {
            com.houseconsole.app.ui.ClapListener(this@MainActivity, scope) {
                runOnUiThread { executeGestureAction(app.kioskPrefs.gestures.value.clapAction) }
            }
        }
        androidx.compose.runtime.DisposableEffect(gestureCfg.enabled, gestureCfg.clapEnabled, guestState.active) {
            clapListener.setEnabled(gestureCfg.enabled && gestureCfg.clapEnabled && !guestState.active)
            onDispose { clapListener.setEnabled(false) }
        }

        val activeTimerCount = sharedTimers.count { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }
        val multiTouchExclusions = remember { com.houseconsole.app.ui.MultiTouchExclusionRegistry() }
        androidx.compose.runtime.CompositionLocalProvider(
            com.houseconsole.app.ui.LocalMultiTouchExclusionRegistry provides multiTouchExclusions,
        ) {
        Box(
            with(com.houseconsole.app.ui.MultiTouchHelper) {
                Modifier.fillMaxSize().attach(
                    enabled = gestureCfg.enabled && !guestState.active && !full3d,
                    exclusionRegistry = multiTouchExclusions,
                    onTwoFingerSwipeDown = { executeGestureAction(gestureCfg.twoFingerDown) },
                    onTwoFingerSwipeUp = { executeGestureAction(gestureCfg.twoFingerUp) },
                    onThreeFingerTap = { executeGestureAction(gestureCfg.threeFingerTap) },
                )
            },
        ) {
        val effectiveHiddenTabs = remember(navHiddenTabs, allowedTabSet, activeAccessPolicy) {
            if (activeAccessPolicy == null) navHiddenTabs
            else navHiddenTabs + (com.houseconsole.app.ui.Tab.entries.toSet() - allowedTabSet)
        }
        val allowHideOverview = activeAccessPolicy != null && com.houseconsole.app.ui.Tab.Overview !in allowedTabSet
        val activeShellTab = when {
            settingsOpen.value -> null
            openArea != null -> com.houseconsole.app.ui.Tab.Areas
            else -> tab
        }
        val housePulseSnapshot = remember(entities, appConfig.entities.housePulseEnabled) {
            if (!appConfig.entities.housePulseEnabled) null
            else {
                val enNow = com.houseconsole.app.core.EnergyNow(entities, appConfig)
                val solarSurplus = (enNow.solarKw ?: 0.0) > ((enNow.loadKw ?: 0.0) + 0.25) || (enNow.exportKw ?: 0.0) > 0.15
                val openEntry = entities.values.any { e ->
                    (e.domain == "cover" && e.str("device_class") == "garage" && e.state == "open") ||
                        (e.domain == "binary_sensor" && e.str("device_class") in setOf("door", "garage_door") && e.state == "on")
                }
                val urgent = entities.values.any { e ->
                    (e.domain == "alarm_control_panel" && e.state == "triggered") ||
                        (e.domain == "binary_sensor" && e.str("device_class") in setOf("smoke", "gas", "moisture") && e.state == "on")
                }
                com.houseconsole.app.core.HousePulseEngine.evaluate(
                    hasUrgentAlert = urgent,
                    hasOpenEntry = openEntry,
                    isSomeoneArrivingSoon = false,
                    hasFreeSolarSurplus = solarSurplus,
                )
            }
        }
        val motionLvl = com.houseconsole.app.ui.MotionLevel.resolve(appConfig.motionLevel, com.houseconsole.app.ui.rememberReducedMotion())
        val reducedMotion = motionLvl != com.houseconsole.app.ui.MotionLevel.FULL
        androidx.compose.runtime.CompositionLocalProvider(
            com.houseconsole.app.ui.LocalMotionLevel provides motionLvl,
            com.houseconsole.app.ui.LocalReducedMotion provides reducedMotion,
        ) {
        com.houseconsole.app.ui.ConsoleShell(
            activeShellTab,
            { navigateTo(it) },
            mapOf(com.houseconsole.app.ui.Tab.Lights to summaries.sumOf { it.lightsOn }, com.houseconsole.app.ui.Tab.Covers to summaries.sumOf { it.coversOpen }),
            tabOrder = navTabOrder,
            hiddenTabs = effectiveHiddenTabs,
            allowHideOverview = allowHideOverview,
            onTimers = { openTimers = true },
            activeTimerCount = activeTimerCount,
            onYouTubeMusic = if (kioskEnabled) ({ com.houseconsole.app.kiosk.KioskLockManager.launchYouTubeMusic(this@MainActivity) }) else null,
            onBack = topBack,
            onCustomizeMenu = if (activeAccessPolicy == null && !forcedKidMode) ({ openCustomizeMenu = true }) else null,
            adaptiveBarOnly = effectiveUiMode != com.houseconsole.app.core.AppConfig.UI_MODE_STANDARD && (openArea != null || settingsOpen.value),
            pixelShiftX = pixelShiftX,
            pixelShiftY = pixelShiftY,
            housePulse = housePulseSnapshot?.state,
        ) { wide ->
            Column(Modifier.fillMaxSize()) {
                if (com.houseconsole.app.core.UserAccessControl.isExpiredPolicy(activeAccessPolicy)) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        com.houseconsole.app.ui.WcCard(padding = 24.dp) {
                            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                                com.houseconsole.app.ui.MdiIcon("clock-alert-outline", t.alert, Modifier.size(40.dp))
                                androidx.compose.material3.Text("Guest Pass Expired", style = com.houseconsole.app.ui.WcType.headlineSm, color = t.ink)
                                androidx.compose.material3.Text(
                                    "Your temporary house access has ended. Ask a household admin to extend your Guest Pass, or sign out.",
                                    style = com.houseconsole.app.ui.WcType.bodySm,
                                    color = t.inkMuted,
                                )
                                Box(
                                    Modifier
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                        .background(t.accent)
                                        .clickable { settingsActions.signOut() }
                                        .padding(horizontal = 22.dp, vertical = 10.dp),
                                ) {
                                    androidx.compose.material3.Text("Sign Out", style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = androidx.compose.ui.graphics.Color.White)
                                }
                            }
                        }
                    }
                    return@Column
                }
                if (effectiveUiMode != com.houseconsole.app.core.AppConfig.UI_MODE_STANDARD && (openArea != null || settingsOpen.value)) {
                    val isSen = effectiveUiMode == com.houseconsole.app.core.AppConfig.UI_MODE_SENIOR
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(t.surface)
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                .background(t.accent)
                                .clickable { navigateBack() }
                                .padding(horizontal = 16.dp, vertical = if (isSen) 12.dp else 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            com.houseconsole.app.ui.MdiIcon("arrow-left", androidx.compose.ui.graphics.Color.White, Modifier.size(if (isSen) 22.dp else 18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (settingsOpen.value && settingsCategory.value != "hub") "Settings" else "Home",
                                style = com.houseconsole.app.ui.WcType.body.copy(fontSize = if (isSen) 18.sp else 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                                color = androidx.compose.ui.graphics.Color.White,
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(
                            if (settingsOpen.value) com.houseconsole.app.ui.settingsCategoryTitle(settingsCategory.value) else summaries.firstOrNull { it.area.id == openArea }?.area?.name ?: "Room",
                            style = com.houseconsole.app.ui.WcType.headlineSm.copy(fontSize = if (isSen) 22.sp else 19.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(t.border))
                } else {
                com.houseconsole.app.ui.TopBar(
                    when {
                        settingsOpen.value -> com.houseconsole.app.ui.settingsCategoryTitle(settingsCategory.value)
                        openArea != null -> summaries.firstOrNull { it.area.id == openArea }?.area?.name ?: tab.label
                        tab == com.houseconsole.app.ui.Tab.Overview -> homeName
                        else -> tab.label
                    },
                    topWeatherCond,
                    topWeatherTemp?.let {
                        com.houseconsole.app.core.HouseUnits.formatEntityTemp(
                            it,
                            com.houseconsole.app.core.EntityResolver.currentWeatherTempUnit(appConfig, entities),
                            unitPrefs,
                            decimals = 0,
                            includeUnit = false,
                        )
                    } ?: "—",
                    wide,
                    onWeather = { if (com.houseconsole.app.ui.Tab.Weather in allowedTabSet) navigateTo(com.houseconsole.app.ui.Tab.Weather) },
                    onCalendar = { if (com.houseconsole.app.ui.Tab.Calendar in allowedTabSet) navigateTo(com.houseconsole.app.ui.Tab.Calendar) },
                    onSearch = { openSearch = true },
                    onTimers = { openTimers = true },
                    activeTimerCount = activeTimerCount,
                    onBack = topBack,
                ) { Settings { if (settingsOpen.value) navigateBack() else navigateTo(tab, newSettings = true) } }
                }
                UpdateBar(
                    status = update,
                    dismissedVersionCode = dismissedUpdateCode,
                    onInstall = { offer -> scope.launch { app.updater.install(offer) } },
                    onDismiss = { app.updater.dismissBanner() },
                )
                if (actionError != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(t.alert.copy(alpha = 0.16f))
                            .clickable { actionError = null }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            actionError!!,
                            style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                            color = t.alert,
                            modifier = Modifier.weight(1f),
                        )
                        Text("Dismiss", style = com.houseconsole.app.ui.WcType.label, color = t.alert)
                    }
                }
                if (link != HaSocket.Link.Online && entities.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Connecting to Home Assistant…", color = t.inkMuted) }
                    return@Column
                }
                val epochs = remember { intArrayOf(-1) }
                val shownKey = if (settingsOpen.value) "settings" else openArea?.let { "area:$it" } ?: tab.name
                val reduced = com.houseconsole.app.ui.LocalReducedMotion.current
                Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
                if (!ambientActive.value && !full3d) {
                androidx.compose.animation.AnimatedContent(shownKey, Modifier.fillMaxSize(), transitionSpec = {
                    val leaveMs = com.houseconsole.app.ui.Motion.LEAVE_MS
                    val enterMs = if (reduced) com.houseconsole.app.ui.Motion.MICRO_MS else com.houseconsole.app.ui.Motion.BASE_MS
                    val enter = if (reduced) {
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(enterMs))
                    } else {
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(enterMs, delayMillis = 40, easing = com.houseconsole.app.ui.Motion.EaseOut)) +
                            androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(enterMs, delayMillis = 40, easing = com.houseconsole.app.ui.Motion.EaseOut), initialScale = 0.992f)
                    }
                    val exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(leaveMs, easing = com.houseconsole.app.ui.Motion.EaseIn)) +
                        if (reduced) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(leaveMs, easing = com.houseconsole.app.ui.Motion.EaseIn), targetScale = 0.99f)
                    enter togetherWith exit
                }, label = "view") { shown ->
                val shownEpoch = remember(shown) { epochs[0]++; com.houseconsole.app.ui.ViewEpoch(epochs[0], System.currentTimeMillis()) }
                androidx.compose.runtime.CompositionLocalProvider(com.houseconsole.app.ui.LocalViewEpoch provides shownEpoch) { Column {
                val areaShown = shown.removePrefix("area:").takeIf { shown.startsWith("area:") }
                val shownTab = if (areaShown != null || shown == "settings") com.houseconsole.app.ui.Tab.Areas else com.houseconsole.app.ui.Tab.valueOf(shown)
                if (shown == "settings") {
                    com.houseconsole.app.ui.SettingsPage(
                        consoleSettings.value, entities, wallMode.value, ambientMode.value, BuildConfig.VERSION_NAME,
                        { p -> app.ha.local(p) }, settingsActions, app.positioning, summaries, manualRoomPause,
                        kioskPrefs = app.kioskPrefs,
                        onLaunchYouTubeMusic = { com.houseconsole.app.kiosk.KioskLockManager.launchYouTubeMusic(this@MainActivity) },
                        onLaunchHomeAssistant = { com.houseconsole.app.kiosk.KioskLockManager.launchHomeAssistant(this@MainActivity) },
                        configStore = app.config,
                        appConfig = appConfig,
                        isHaAdmin = isHaAdmin,
                        haUserName = haUser?.name,
                        remoteSharedConfig = remoteShared,
                        onPushConfigToHa = if (isHaAdmin) ({
                            runCatching {
                                val shared = app.config.current.toSharedHomeConfig()
                                app.ha.saveSharedConfig(shared)
                                app.config.markConfigSynced(shared.updatedAt)
                            }
                        }) else null,
                        onPullConfigFromHa = {
                            runCatching {
                                val shared = app.ha.loadSharedConfig()
                                    ?: error("No household config saved in Home Assistant yet (an HA admin needs to save it once)")
                                app.config.applySharedConfig(shared, force = true)
                            }
                        },
                        onCustomizeOverview = if (!forcedKidMode) ({ openCustomizeOverview = true }) else null,
                        onCustomizeMenu = if (activeAccessPolicy == null && !forcedKidMode) ({ openCustomizeMenu = true }) else null,
                        onOpenGuestMode = if (isHaAdmin && !forcedKidMode) ({ showGuestSetup = true }) else null,
                        onOpenLivingModes = if (!forcedKidMode) ({ openLivingModesHub = true }) else null,
                        onOpenDoorbellSettings = if (!forcedKidMode && activeAccessPolicy == null) ({ openDoorbellSettings = true }) else null,
                        onTestDoorbellPopup = if (!forcedKidMode && activeAccessPolicy == null && doorbellCam != null) ({
                            full3d = false
                            ambientActive.value = false
                            doorbellPopup = true
                            openCamera = doorbellCam.id to doorbellCam.name
                        }) else null,
                        onUpdateEntityConfig = if (!forcedKidMode && activeAccessPolicy == null) ({ nextEc -> saveAndSyncEntityConfig(nextEc) }) else null,
                        loadLogbook = if (activeAccessPolicy == null && !forcedKidMode) ({ a, b -> app.ha.logbookEvents(a, b) }) else null,
                        onOpenAssistant = if (activeAccessPolicy == null && !forcedKidMode) ({ openAssistant = true }) else null,
                        onOpenBrainLog = if (activeAccessPolicy == null && !forcedKidMode) ({ openBrainLog = true }) else null,
                        onTestGestureAction = { act -> executeGestureAction(act) },
                        gemmaManager = app.gemma,
                        focusAmbient = focusAmbientSettings.value,
                        onAmbientFocusHandled = { focusAmbientSettings.value = false },
                        haAccounts = haAccounts,
                        allEntities = allVisibleEntities,
                        allAreas = rawAreas,
                        areaOf = areaOf,
                        labelsOf = labelsOf,
                        onRefreshHaAccounts = if (isHaAdmin) ({ app.ha.refreshHaAccounts(); app.ha.refreshLabels() }) else null,
                        onSaveUserAccessPolicies = if (isHaAdmin) ({ nextPolicies ->
                            saveAndSyncEntityConfig(appConfig.entities.copy(userAccessPolicies = nextPolicies))
                        }) else null,
                        restrictedAccessSummary = activeAccessPolicy?.let { com.houseconsole.app.core.UserAccessControl.summarize(it) },
                        isRestrictedSession = activeAccessPolicy != null,
                        forcedKidMode = forcedKidMode,
                        wearSync = app.wearSync,
                        updaterStatus = update,
                        onCheckForUpdate = { app.updater.check(manual = true) },
                        onInstallUpdate = { offer -> scope.launch { app.updater.install(offer) } },
                        onBuildPairingBundle = if (isHaAdmin && !forcedKidMode) ({
                            val exp = app.auth.exportForWatchSync()
                            val curCfg = app.config.current
                            if (exp != null) {
                                com.houseconsole.app.ha.LanPairingManager.PairingBundle(
                                    homeName = curCfg.homeName,
                                    haLocalUrl = curCfg.haLocalUrl,
                                    haRemoteUrl = curCfg.haRemoteUrl,
                                    authMode = curCfg.authMode,
                                    oauthClientId = curCfg.oauthClientId,
                                    llatToken = exp.llatToken,
                                    refreshToken = exp.refreshToken,
                                    enable3d = curCfg.enable3d,
                                    houseLocalUrl = curCfg.houseLocalUrl,
                                    houseRemoteUrl = curCfg.houseRemoteUrl,
                                    homeWifiSsid = curCfg.homeWifiSsid,
                                )
                            } else null
                        }) else null,
                        activeCategory = settingsCategory.value,
                        onCategoryChange = { settingsCategory.value = it },
                    )
                } else if (areaShown != null) {
                    summaries.firstOrNull { it.area.id == areaShown }?.let { sm ->
                        val roomMoods = remember(appConfig.entities.savedScenes, areaShown) {
                            appConfig.entities.savedScenes.filter { it.areaId == areaShown }
                        }
                        val activeHold = remember(appConfig.entities.roomHolds, areaShown) {
                            appConfig.entities.roomHolds.firstOrNull { it.areaId == areaShown && it.untilMs > System.currentTimeMillis() }
                        }
                        val roomMouldRisk = remember(appConfig, entities, areas, areaOf, areaShown, unitPrefs) {
                            com.houseconsole.app.core.ClimateIntelligence.assessRoomMouldRisks(appConfig, entities, areas, areaOf, unitPrefs = unitPrefs)
                                .firstOrNull { it.areaId == areaShown }
                        }
                        com.houseconsole.app.ui.AreaDetail(sm, areaOf.filterValues { it == areaShown }.keys.toList(), entities, deviceOf, { navigateBack() }, toggle, bright,
                            { id -> scope.launch { runCatching { app.ha.callService("automation", "trigger", id) } } }, climate, { openClimate = it }, covers, { openCover = it }, media, appliances,
                            { ids, a, b -> app.ha.history(ids, a, b) }, { p -> app.ha.local(p) },
                            onLightData = { e, data -> scope.launch { runCatching { app.ha.callService("light", "turn_on", e.id, data) } } },
                            image = { p -> app.ha.proxyImage(p) },
                            onOpenVacuum = { openVacuum = it }, onOpenMedia = { openMedia = it },
                            roomMoods = roomMoods,
                            onApplyMood = { mood -> applySavedMood(mood) },
                            onCaptureRoomMood = { cands -> captureMoodReq = CaptureMoodReq(sm.area.name, sm.area.id, cands) },
                            onManageMood = { mood -> manageMood = mood },
                            activeRoomHold = activeHold,
                            onToggleRoomHold = { autoIds ->
                                if (activeHold != null) {
                                    saveAndSyncEntityConfig(appConfig.entities.copy(roomHolds = appConfig.entities.roomHolds.filterNot { it.areaId == areaShown }))
                                    runHa("resume ${sm.area.name} automations") { app.ha.callService("automation", "turn_on", activeHold.automationIds) }
                                } else if (autoIds.isNotEmpty()) {
                                    val newHold = com.houseconsole.app.core.RoomHold(areaShown, sm.area.name, autoIds, System.currentTimeMillis() + 2 * 3_600_000L)
                                    saveAndSyncEntityConfig(appConfig.entities.copy(roomHolds = appConfig.entities.roomHolds.filterNot { it.areaId == areaShown } + newHold))
                                    runHa("hold ${sm.area.name} automations") { app.ha.callService("automation", "turn_off", autoIds) }
                                }
                            },
                            onWindDown = { plan ->
                                recordUndo("Wind down ${plan.areaName}", plan.affected)
                                runHa("wind down ${plan.areaName}") { app.ha.executeServiceCalls(plan.calls) }
                            },
                            onToggleRoomLights = { ls, turnOn -> setGroupLightsPower(sm.area.name, ls, turnOn) },
                            onRoomBrightness = { ls, pct -> setGroupLightsBrightness(sm.area.name, ls, pct) },
                            onApplyRoomPreset = { ls, preset -> applyGroupLightPreset(sm.area.name, ls, preset, preferLitOnly = false) },
                            onRoomKelvin = { ls, k -> setGroupLightsKelvin(sm.area.name, ls, k) },
                            onRoomRgb = { ls, rgb -> setGroupLightsRgb(sm.area.name, ls, rgb) },
                            onActivateScene = { sc -> triggerSceneOrScriptWithUndo(sc) },
                            activeClimateOverrides = appConfig.entities.climateOverrides,
                            onCancelClimateOverride = { cid -> cancelClimateOverride(cid) },
                            roomMouldRisk = roomMouldRisk,
                            onMitigateMould = { risk, preferDry -> mitigateMouldRisk(risk, preferDry) },
                            onOpenMoodPainter = if (sm.lights > 0) ({ moodPainterAreaId = areaShown }) else null,
                        )
                    }
                } else when (shownTab) {
                    com.houseconsole.app.ui.Tab.Areas -> com.houseconsole.app.ui.AreasGrid(
                        summaries = summaries,
                        wide = wide,
                        entities = entities,
                        areaOf = areaOf,
                        calibration = positioningProfile,
                        detectedAreaId = detectedRoom?.areaId,
                        onThrowAudio = { src, dst, _ -> handoffAudio(src, dst) },
                        onApplyHorizonHour = { targetHour ->
                            val target = com.houseconsole.app.core.LightDynamics.circadianTarget(targetHour, indoorLux = null)
                            val litLights = entities.values.filter { it.domain == "light" && it.on && it.available && it.attrs["entity_id"] == null }
                            if (litLights.isNotEmpty()) {
                                val bri = ((target.brightnessPct / 100f) * 255f).toInt().coerceIn(1, 255)
                                val base = buildJsonObject {
                                    put("brightness", kotlinx.serialization.json.JsonPrimitive(bri))
                                    put("color_temp_kelvin", kotlinx.serialization.json.JsonPrimitive(target.kelvin))
                                }
                                val payload = com.houseconsole.app.core.LightDynamics.withTransition(base, 3)
                                recordUndo("Horizon · ${target.phaseLabel}", litLights)
                                runHa("Horizon · ${target.phaseLabel}") {
                                    app.ha.callService("light", "turn_on", litLights.map { it.id }, payload)
                                }
                            }
                        },
                        onToggleGlareGuard = { areaId ->
                            val cur = appConfig.entities.glareGuardedRoomIds
                            val next = if (areaId in cur) cur - areaId else cur + areaId
                            saveAndSyncEntityConfig(appConfig.entities.copy(glareGuardedRoomIds = next))
                        },
                    ) { navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = it) }
                    com.houseconsole.app.ui.Tab.Covers -> com.houseconsole.app.ui.CoversTab(
                        entities = entities,
                        act = covers,
                        onOpenAll = {
                            val targets = entities.values.filter { e ->
                                if (e.domain != "cover" || com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id)) return@filter false
                                if (com.houseconsole.app.core.EntityResolver.isGarageOrGateCover(e)) return@filter false
                                if (!e.available || e.state == "opening") return@filter false
                                val pos = e.int("current_position")
                                if (pos != null) pos < 100 else e.state != "open"
                            }
                            if (targets.isNotEmpty()) {
                                recordUndo("Opened ${targets.size} cover${if (targets.size == 1) "" else "s"}", targets)
                                runHa("open all covers") { app.ha.callService("cover", "open_cover", targets.map { it.id }) }
                            }
                        },
                        onCloseAll = {
                            val targets = entities.values.filter { e ->
                                if (e.domain != "cover" || com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, e.id)) return@filter false
                                if (!e.available || e.state == "closing") return@filter false
                                val pos = e.int("current_position")
                                if (pos != null) pos > 0 else (e.state == "open" || e.state == "opening")
                            }
                            if (targets.isNotEmpty()) {
                                recordUndo("Closed ${targets.size} cover${if (targets.size == 1) "" else "s"}", targets)
                                runHa("close all covers") { app.ha.callService("cover", "close_cover", targets.map { it.id }) }
                            }
                        },
                        onOpen = { openCover = it },
                    )
                    com.houseconsole.app.ui.Tab.Devices -> com.houseconsole.app.ui.DevicesTab(
                        entities = entities,
                        act = appliances,
                        onOpenVacuum = { openVacuum = it },
                        onTogglePool = { id ->
                            com.houseconsole.app.ui.EntityRecencyStore.record(id)
                            scope.launch { runCatching { app.ha.callService(id.substringBefore('.'), "toggle", id) } }
                        },
                    )
                    com.houseconsole.app.ui.Tab.Cars -> com.houseconsole.app.ui.CarsTab(
                        config = appConfig,
                        entities = entities,
                        wide = wide,
                        imageLoader = { p -> app.ha.proxyImage(p) },
                        onService = { d, s, data -> runHa("$d.$s") { app.ha.service(d, s, data) } },
                        onUpdateEv = { idx, updated ->
                            val cur = appConfig.entities.resolvedEvs().toMutableList()
                            if (idx in cur.indices) cur[idx] = updated else cur += updated
                            saveAndSyncEntityConfig(appConfig.entities.withEvs(cur))
                        },
                        isAdmin = isHaAdmin,
                        onUploadVehiclePhoto = { fileName, bytes ->
                            app.ha.uploadImage(fileName, bytes, "image/jpeg")
                        },
                        onDeleteVehiclePhoto = { staleUrl ->
                            scope.launch { app.ha.deleteUploadedImage(staleUrl) }
                        },
                        onOpenSettings = { navigateTo(tab, newSettings = true) },
                    )
                    com.houseconsole.app.ui.Tab.Family -> com.houseconsole.app.ui.FamilyTab(
                        config = appConfig,
                        entities = entities,
                        wide = wide,
                        isAdmin = isHaAdmin,
                        haUserId = haUser?.id,
                        haUserName = haUser?.name,
                        canPauseLocation = canPauseOwnLocation,
                        hideExactGps = com.houseconsole.app.core.UserAccessControl.shouldHideExactGps(activeAccessPolicy),
                        manager = app.familyLocator,
                        imageLoader = { p -> app.ha.proxyImage(p) },
                        historyLoader = { ids, a, b -> app.ha.history(ids, a, b, timeoutMs = 25_000L) },
                        onUpdateFamilyConfig = { nextFl ->
                            saveAndSyncEntityConfig(appConfig.entities.copy(familyLocator = nextFl))
                        },
                        messages = familyMessages,
                        notifyServices = notifyServices,
                        thisDeviceId = deviceId,
                        isTabletMode = isTabletMode,
                        senderPersonId = familySenderId,
                        initialChatPeerId = pendingFamilyChatPeerId,
                        onInitialChatHandled = { pendingFamilyChatPeerId = null },
                        lastReadByThread = familyReadByThread,
                        onMarkThreadRead = { threadKey, ts ->
                            com.houseconsole.app.ui.FamilyChatReadStore.markRead(this@MainActivity, threadKey, ts)
                            familyReadByThread = familyReadByThread + (threadKey to maxOf(familyReadByThread[threadKey] ?: 0L, ts))
                        },
                        onRefreshMessages = {
                            if (isHaAdmin) app.ha.ingestRelayedFamilyMessages()
                            app.ha.loadFamilyMessages()
                        },
                        onSendMessage = if (!guestState.active) ({ recipientId, recipientName, text ->
                            runCatching {
                                app.ha.sendFamilyMessage(
                                    senderPersonId = familySenderId,
                                    senderName = familySenderName,
                                    senderDeviceId = deviceId,
                                    recipientPersonId = recipientId,
                                    recipientName = recipientName,
                                    text = text,
                                )
                            }
                        }) else null,
                        onSendVoiceMessage = if (!guestState.active) ({ recipientId, recipientName, clip ->
                            runCatching {
                                app.ha.sendFamilyVoiceMessage(
                                    senderPersonId = familySenderId,
                                    senderName = familySenderName,
                                    senderDeviceId = deviceId,
                                    recipientPersonId = recipientId,
                                    recipientName = recipientName,
                                    audioBytes = clip.bytes,
                                    durationSec = clip.durationSec,
                                    waveform = clip.waveform,
                                )
                            }
                        }) else null,
                        onResolveVoiceUrl = { mediaId -> app.ha.resolveTrustedIntercomMediaUrl(mediaId) },
                    )
                    com.houseconsole.app.ui.Tab.Network -> com.houseconsole.app.ui.NetworkTab(
                        entities = entities,
                        wide = wide,
                        imageLoader = { p -> app.ha.proxyImage(p) },
                        onService = { d, s, data -> runHa("$d.$s") { app.ha.service(d, s, data) } },
                        historyLoader = { ids, a, b -> app.ha.history(ids, a, b, timeoutMs = 15_000L) },
                    )
                    com.houseconsole.app.ui.Tab.Security -> com.houseconsole.app.ui.SecurityTab(
                        entities = entities,
                        areas = areas,
                        areaOf = areaOf,
                        labelsOf = labelsOf,
                        config = appConfig,
                        ha = app.ha,
                        still = { id -> app.ha.cameraStill(id) },
                        snapshots = scrapbookEntries,
                        snapshotFile = { scrapbook.fileOf(it) },
                        healthReport = healthReport,
                        vacationConfig = appConfig.entities.vacation,
                        vacationActive = vacationActive,
                        has3d = canUse3d,
                        onAlarmAction = { id, svc, code ->
                            val data = if (!code.isNullOrBlank()) kotlinx.serialization.json.JsonObject(mapOf("code" to kotlinx.serialization.json.JsonPrimitive(code))) else kotlinx.serialization.json.JsonObject(emptyMap())
                            runHa(svc) { app.ha.callService("alarm_control_panel", svc, id, data) }
                        },
                        onToggleLock = { lockEnt ->
                            val svc = if (lockEnt.state == "locked") "unlock" else "lock"
                            runHa("$svc ${lockEnt.name}") { app.ha.callService("lock", svc, lockEnt.id) }
                        },
                        onOpenCamera = { cam -> openCamera = cam.id to cam.name },
                        onToggleVacation = { on -> assistant.setVacation(appConfig.entities.vacation.copy(enabled = on)) },
                        onOpenVacationSchedule = { openVacationSchedule = true },
                        onOpenHealth = { openHealth = true },
                        onShowIn3d = { areaId, banner ->
                            if (canUse3d) {
                                swoopRoomId = areaId
                                swoopBanner = banner
                                full3d = true
                            }
                        },
                    )
                    com.houseconsole.app.ui.Tab.Flows -> com.houseconsole.app.ui.FlowsTab(
                        entities = entities,
                        areas = areas,
                        areaOf = areaOf,
                        flows = appConfig.entities.flows,
                        brainLogs = brainLogs,
                        has3d = canUse3d,
                        loadLogbook = { a, b -> app.ha.logbookEvents(a, b) },
                        onSaveFlow = { flow, mirror -> assistant.saveFlow(flow, mirror) },
                        onToggleFlow = { id, on -> assistant.toggleFlow(id, on) },
                        onDeleteFlow = { id -> assistant.deleteFlow(id) },
                        onRunFlow = { flow -> assistant.runFlowNow(flow) },
                        onToggleHaAutomation = { id, on ->
                            runHa("automation $id") { app.ha.callService("automation", if (on) "turn_on" else "turn_off", id) }
                        },
                        onTriggerHaAutomation = { id ->
                            runHa("trigger $id") { app.ha.callService("automation", "trigger", id) }
                        },
                        onPauseHaAutomation = { id ->
                            val autoName = entities[id]?.name ?: id
                            val hold = com.houseconsole.app.core.RoomHold("auto:$id", autoName, listOf(id), System.currentTimeMillis() + 2 * 3_600_000L)
                            saveAndSyncEntityConfig(appConfig.entities.copy(roomHolds = appConfig.entities.roomHolds.filterNot { it.areaId == hold.areaId } + hold))
                            runHa("pause $autoName 2h") { app.ha.callService("automation", "turn_off", id) }
                        },
                        onUndoEntity = { e ->
                            if (e.domain == "lock" && e.state == "locked") {
                                actionError = "Unlock ${e.name} directly in Security (hold to unlock)."
                            } else {
                                val svc = when (e.domain) {
                                    "cover" -> if (e.state in setOf("open", "opening")) "close_cover" else "open_cover"
                                    "lock" -> "lock"
                                    else -> if (e.on) "turn_off" else "turn_on"
                                }
                                runHa("undo ${e.name}") { app.ha.callService(e.domain, svc, e.id) }
                            }
                        },
                        onShowIn3d = { areaId, banner ->
                            if (canUse3d) {
                                swoopRoomId = areaId
                                swoopBanner = banner
                                full3d = true
                            }
                        },
                        onParseFlowWithAi = if (gemmaFlowReady) ({ prompt ->
                            app.gemma.parseFlowWithAi(prompt, entities, areas, appConfig)
                        }) else null,
                        onUndoCalls = { calls, label ->
                            runHa("undo $label") { app.ha.executeServiceCalls(calls, recordHabit = false) }
                        },
                        onOpenBrainLog = { openBrainLog = true },
                        habitState = assistant.habits.state,
                    )
                    com.houseconsole.app.ui.Tab.Media -> {
                        val detRoom by app.positioning.detectedRoom.collectAsState()
                        com.houseconsole.app.ui.MediaTab(
                            entities,
                            remember(entities.keys, deviceOf) { com.houseconsole.app.ui.mediaDevices(entities, deviceOf) },
                            media,
                            { p -> app.ha.proxyImage(p) },
                            onOpen = { openMedia = it },
                            kioskEnabled = app.kioskPrefs.enabled.collectAsState().value,
                            onLaunchYouTubeMusic = { com.houseconsole.app.kiosk.KioskLockManager.launchYouTubeMusic(this@MainActivity) },
                            areaOf = areaOf,
                            currentRoomAreaId = detRoom?.areaId,
                            currentRoomName = detRoom?.roomName,
                            onBrowseLibrary = { pid ->
                                browseLibraryPlayerId = pid
                                openMediaLibrary = true
                            },
                            areas = areas,
                            onFlickThrowAudio = { src, dst, dstAreaId, dstAreaName ->
                                handoffAudio(src, dst)
                                if (dstAreaId.isNotBlank()) {
                                    val roomLights = entities.values.filter { areaOf[it.id] == dstAreaId && it.domain == "light" && it.available && !it.on }
                                    if (roomLights.isNotEmpty()) {
                                        val payload = com.houseconsole.app.core.LightDynamics.withTransition(
                                            buildJsonObject {
                                                put("brightness_pct", kotlinx.serialization.json.JsonPrimitive(45))
                                                put("color_temp_kelvin", kotlinx.serialization.json.JsonPrimitive(2700))
                                            },
                                            3,
                                        )
                                        runHa("Welcome light · $dstAreaName") {
                                            app.ha.callService("light", "turn_on", roomLights.map { it.id }, payload)
                                        }
                                    }
                                }
                            },
                        )
                    }
                    com.houseconsole.app.ui.Tab.Calendar -> com.houseconsole.app.ui.CalendarTab(
                        rest = rest,
                        online = online,
                        entities = entities,
                        onCreateEvent = { calId, summary, start, end, allDay, loc, desc ->
                            app.ha.createCalendarEvent(calId, summary, start, end, allDay, loc, desc)
                        },
                    )
                    com.houseconsole.app.ui.Tab.Weather -> com.houseconsole.app.ui.WeatherTab(entities, online, weatherFacts, { calls -> scope.launch { calls.forEach { (d, sv, data) -> runCatching { app.ha.service(d, sv, data) } } } }) { type -> weatherId?.let { app.ha.forecast(it, type) } ?: emptyList() }
                    com.houseconsole.app.ui.Tab.Energy -> com.houseconsole.app.ui.EnergyTab(
                        entities = entities,
                        online = online,
                        stats = { ids, a, b, period -> app.ha.statistics(ids, a, b, period) },
                        onOpenHistory = { openHistory = it },
                        onSaveEntityConfig = { nextEc -> saveAndSyncEntityConfig(nextEc) },
                        onTurnOffEntity = { eid -> runHa("turn off $eid") { app.ha.callService(eid.substringBefore('.'), "turn_off", eid) } },
                        onRunAutopilotCalls = if (activeAccessPolicy == null && !forcedKidMode && !guestState.active) ({ calls, label ->
                            val affected = calls.mapNotNull { entities[it.entityId] }
                            recordUndo(label, affected)
                            runHa(label) { app.ha.executeServiceCalls(calls) }
                        }) else null,
                    )
                    com.houseconsole.app.ui.Tab.Climate -> {
                        val climateNow = com.houseconsole.app.ui.clockMinute()
                        val mouldRisks = remember(appConfig, entities, areas, areaOf, unitPrefs) {
                            com.houseconsole.app.core.ClimateIntelligence.assessRoomMouldRisks(appConfig, entities, areas, areaOf, unitPrefs = unitPrefs)
                        }
                        val tariffAdvice = remember(appConfig, entities, homeZone, unitPrefs, climateNow / 60_000L) {
                            com.houseconsole.app.core.ClimateIntelligence.evaluateTariffClimateAdvice(
                                config = appConfig,
                                entities = entities,
                                overrides = appConfig.entities.climateOverrides,
                                nowMs = climateNow,
                                zone = homeZone,
                                unitPrefs = unitPrefs,
                            )
                        }
                        val virtualThermostats = remember(appConfig.entities.renter.virtualThermostats, entities) {
                            com.houseconsole.app.core.HousingModesEngine.evaluateVirtualThermostats(
                                appConfig.entities.renter.virtualThermostats,
                                entities,
                            )
                        }
                        com.houseconsole.app.ui.ClimateTab(
                            entities = entities,
                            act = climate,
                            onAllOff = {
                                val activeZones = entities.values.filter {
                                    it.domain == "climate" &&
                                        !com.houseconsole.app.ui.ClimateRules.isVehicle(it.id) &&
                                        it.available &&
                                        it.state != "off"
                                }
                                if (activeZones.isNotEmpty()) {
                                    val zoneIds = activeZones.map { it.id }.toSet()
                                    if (appConfig.entities.climateOverrides.any { it.entityId in zoneIds }) {
                                        saveAndSyncEntityConfig(
                                            appConfig.entities.copy(
                                                climateOverrides = appConfig.entities.climateOverrides.filterNot { it.entityId in zoneIds },
                                            ),
                                        )
                                    }
                                    recordUndo("Turned off ${activeZones.size} climate zone${if (activeZones.size == 1) "" else "s"}", activeZones)
                                    runHa("all climate off") { app.ha.callService("climate", "turn_off", activeZones.map { it.id }) }
                                }
                            },
                            onOpen = { openClimate = it },
                            activeOverrides = appConfig.entities.climateOverrides,
                            mouldRisks = mouldRisks,
                            tariffAdvice = tariffAdvice,
                            tariffClimateConfig = appConfig.entities.tariffClimate,
                            onCancelOverride = { cid -> cancelClimateOverride(cid) },
                            onApplyTariffAdvice = { adv -> applyClimateOverridePlans(adv.plans, adv.title) },
                            onRevertTariffAdvice = { adv -> revertTariffClimateAdvice(adv) },
                            onUpdateTariffClimateConfig = if (activeAccessPolicy == null && !forcedKidMode) ({ nextTc ->
                                saveAndSyncEntityConfig(appConfig.entities.copy(tariffClimate = nextTc))
                            }) else null,
                            onMitigateMould = { risk, preferDry -> mitigateMouldRisk(risk, preferDry) },
                            onOpenArea = { areaId -> navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = areaId) },
                            virtualThermostats = virtualThermostats,
                            onToggleVirtualThermostat = { vtId ->
                                val nextList = appConfig.entities.renter.virtualThermostats.map {
                                    if (it.id == vtId) it.copy(enabled = !it.enabled) else it
                                }
                                saveAndSyncEntityConfig(appConfig.entities.copy(renter = appConfig.entities.renter.copy(virtualThermostats = nextList)))
                            },
                            onSetVirtualThermostatTarget = { vtId, targetC ->
                                val nextList = appConfig.entities.renter.virtualThermostats.map {
                                    if (it.id == vtId) it.copy(targetTempC = targetC) else it
                                }
                                saveAndSyncEntityConfig(appConfig.entities.copy(renter = appConfig.entities.renter.copy(virtualThermostats = nextList)))
                            },
                        )
                    }
                    com.houseconsole.app.ui.Tab.Lights -> com.houseconsole.app.ui.CohesiveLightsTab(
                        summaries = summaries,
                        entities = entities,
                        areaOf = areaOf,
                        onAllOff = {
                            val lit = summaries.flatMap { it.lightIds }.distinct().mapNotNull { entities[it] }.filter { it.on }
                            if (lit.isNotEmpty()) {
                                recordUndo("Turned off ${lit.size} light${if (lit.size == 1) "" else "s"}", lit)
                                runHa("all lights off") { app.ha.callService("light", "turn_off", lit.map { it.id }) }
                            }
                        },
                        onToggleAll = { ls, turnOn -> setGroupLightsPower("Lights", ls, turnOn) },
                        onGroupBrightness = { label, ls, pct -> setGroupLightsBrightness(label, ls, pct) },
                        onApplyPreset = { label, ls, preset, preferLitOnly -> applyGroupLightPreset(label, ls, preset, preferLitOnly) },
                        onGroupKelvin = { label, ls, k -> setGroupLightsKelvin(label, ls, k) },
                        onGroupRgb = { label, ls, rgb -> setGroupLightsRgb(label, ls, rgb) },
                        onArea = { navigateTo(com.houseconsole.app.ui.Tab.Lights, newArea = it.area.id) },
                        onToggleArea = { s ->
                            val off = s.lightsOn > 0
                            val targetEntities = (if (off) s.lightIds.filter { entities[it]?.on == true } else s.lightIds).mapNotNull { entities[it] }
                            if (targetEntities.isNotEmpty()) {
                                recordUndo("${s.area.name}: lights ${if (off) "off" else "on"}", targetEntities)
                                runHa("toggle ${s.area.name} lights") { app.ha.callService("light", if (off) "turn_off" else "turn_on", targetEntities.map { it.id }) }
                            }
                        },
                        onToggleLight = toggle,
                        onLightBrightness = bright,
                        onLightData = { e, data -> scope.launch { runCatching { app.ha.callService("light", "turn_on", e.id, data) } } },
                        onActivateScene = { sc -> triggerSceneOrScriptWithUndo(sc) },
                        onLightCall = { service, ids, data ->
                            val targetEntities = ids.mapNotNull { entities[it] }
                            if (targetEntities.isNotEmpty()) {
                                recordUndo("${if (service == "turn_off") "Off" else "On"}: ${targetEntities.size} light${if (targetEntities.size == 1) "" else "s"}", targetEntities)
                                runHa("lights $service") { app.ha.callService("light", service, ids, data) }
                            }
                        },
                    )
                    // (a tablet or the wall: the console's masonry, two or three columns; a phone: one)
                    com.houseconsole.app.ui.Tab.Overview -> {
                        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        val livingNowMs = com.houseconsole.app.ui.clockMinute()
                        val batonStatuses = remember(appConfig, entities, homeZone, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.HouseholdLivingEngine.evaluateBatons(appConfig, entities, livingNowMs, zone = homeZone)
                        }
                        var runwayDismissedKey by remember { mutableStateOf("") }
                        val nextTimedEvent = remember(upcomingEvents, livingNowMs) {
                            upcomingEvents.firstOrNull { !it.allDay && it.start.toInstant().toEpochMilli() > livingNowMs }
                        }
                        val runwayPlan = remember(nextTimedEvent, entities, appConfig, livingNowMs, homeZone) {
                            val evObj = nextTimedEvent ?: return@remember null
                            val en = com.houseconsole.app.core.EnergyNow(entities, appConfig)
                            val wxCond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(appConfig, entities)
                            com.houseconsole.app.core.HouseRunwayEngine.evaluate(
                                com.houseconsole.app.core.HouseRunwayEngine.RunwayInput(
                                    eventTitle = evObj.summary,
                                    eventStartMs = evObj.start.toInstant().toEpochMilli(),
                                    weatherCondition = wxCond,
                                    ev = en.primaryEv,
                                    nowMs = livingNowMs,
                                    homeZone = homeZone,
                                ),
                            )
                        }
                        var dismissedSlipIds by remember { mutableStateOf(emptySet<String>()) }
                        val slipstreamCues = remember(batonStatuses, fridgeTodoEntity?.state, appConfig.entities.lifeEventModes, livingNowMs, homeZone, dismissedSlipIds, entities) {
                            val overdueBaton = batonStatuses.firstOrNull { it.isOverdue && !it.isDone }?.baton?.title
                            val openShop = fridgeTodoEntity?.state?.toIntOrNull() ?: 0
                            val muted = com.houseconsole.app.core.LifeEventModesEngine.mutedAreaIds(appConfig, livingNowMs)
                            val anyPlayerPaused = entities.values.any { it.domain == "media_player" && it.state == "paused" }
                            val nowSec = livingNowMs / 1000.0
                            val recentArrival = entities.values.any {
                                it.domain == "person" && it.state.equals("home", ignoreCase = true) && (nowSec - it.lastChanged) in 0.0..1200.0
                            }
                            com.houseconsole.app.core.ChoreSlipstreamEngine.evaluate(
                                com.houseconsole.app.core.ChoreSlipstreamEngine.SlipstreamInput(
                                    movieJustPaused = anyPlayerPaused,
                                    justArrivedHome = recentArrival,
                                    overdueEveningBatonLabel = overdueBaton,
                                    openShoppingCount = openShop,
                                    mutedAreaIds = muted,
                                    nowMs = livingNowMs,
                                    homeZone = homeZone,
                                ),
                            ).filterNot { it.id in dismissedSlipIds }
                        }
                        var empathyApplied by remember { mutableStateOf(false) }
                        var empathyDismissed by remember { mutableStateOf(false) }
                        val empathyPlan = remember(appConfig.entities.lifeEventModes, livingNowMs, homeZone) {
                            val sickActive = com.houseconsole.app.core.LifeEventModesEngine.activeModes(appConfig, livingNowMs)
                                .any { it.kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_SICK_DAY }
                            com.houseconsole.app.core.EmpathyPulseEngine.evaluate(
                                com.houseconsole.app.core.EmpathyPulseEngine.EmpathyInput(
                                    sickOrRestDayActive = sickActive,
                                    nowMs = livingNowMs,
                                    homeZone = homeZone,
                                ),
                            )
                        }
                        val safetyPlugAlerts = remember(appConfig, entities, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.HousingModesEngine.evaluateSafetyPlugs(appConfig, entities, livingNowMs)
                        }
                        val petStatus = remember(appConfig, entities, areas, areaOf) {
                            com.houseconsole.app.core.HouseholdLivingEngine.evaluatePetGuardian(appConfig, entities, areas, areaOf)
                        }
                        val kidRoutines = remember(appConfig, entities, weatherFacts, haUser?.id, homeZone, livingNowMs / 60_000L) {
                            val rainSoon = com.houseconsole.app.ui.rainWarning(weatherFacts, entities) != null
                            com.houseconsole.app.core.HouseholdLivingEngine.evaluateKidRoutines(
                                routines = appConfig.entities.kidRoutines,
                                entities = entities,
                                rainSoon = rainSoon,
                                outsideTempC = topWeatherTemp,
                                currentUserId = haUser?.id,
                                nowMs = livingNowMs,
                                zone = homeZone,
                            ).filter { it.isActiveWindow || it.doneCount > 0 || forcedKidMode }
                        }
                        val sharedAppliances = remember(appConfig, entities, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.HousingModesEngine.evaluateSharedAppliances(appConfig, entities, livingNowMs)
                        }
                        val mouldDismissRev = com.houseconsole.app.ui.MouldDismissStore.revision
                        val attnCtx = androidx.compose.ui.platform.LocalContext.current
                        val showAttention = remember(entities, areas, areaOf, mouldDismissRev, unitPrefs) {
                            com.houseconsole.app.ui.hasAttention(entities, areas, areaOf, attnCtx, unitPrefs = unitPrefs)
                        }
                        val showBedtime = com.houseconsole.app.ui.isBedtimeNow()
                        val activeVehicles = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.activeVehicles(appConfig, entities) }
                        val parkingId = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.parkingWatchId(appConfig, entities) }
                        val showParking = parkingId != null
                        val broadcastId = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.broadcastScript(appConfig, entities) }
                        val primaryLock = remember(appConfig, entities) { com.houseconsole.app.core.EntityResolver.primaryLock(appConfig, entities) }
                        val showSecurity = remember(appConfig, entities, primaryLock) {
                            primaryLock != null || com.houseconsole.app.core.EntityResolver.primaryAlarm(entities) != null || com.houseconsole.app.core.EntityResolver.cameras(entities).isNotEmpty()
                        }
                        val showCalendars = remember(entities) { com.houseconsole.app.core.EntityResolver.calendars(entities).isNotEmpty() }
                        val showPower = remember(entities) { com.houseconsole.app.ui.hasEnergyData(entities) }
                        val showAir = remember(entities) { com.houseconsole.app.ui.hasAirQualityData(entities) }
                        val showNowPlaying = remember(entities) { entities.values.any { it.domain == "media_player" && it.state == "playing" } }
                        val lightsOnCount = remember(summaries) { summaries.sumOf { it.lightsOn } }
                        val lightsTotalCount = remember(summaries) { summaries.sumOf { it.lights } }
                        val predictedActions = remember(appConfig, entities, areas, areaOf, detectedRoom?.areaId, predictiveLearning, homeZone, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.PredictiveActionEngine.evaluate(
                                config = appConfig,
                                entities = entities,
                                areas = areas,
                                areaOf = areaOf,
                                currentAreaId = detectedRoom?.areaId,
                                learning = predictiveLearning,
                                nowMs = livingNowMs,
                                zoneId = homeZone,
                            )
                        }
                        val activeLifeModes = remember(appConfig.entities.lifeEventModes, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.LifeEventModesEngine.activeModes(appConfig, livingNowMs)
                        }
                        val stormSurvivalStatus = remember(appConfig, entities, livingNowMs / 60_000L) {
                            com.houseconsole.app.core.LifeEventModesEngine.evaluateStormSurvival(appConfig, entities, livingNowMs)
                        }
                        var morningDismissedDate by remember { mutableStateOf("") }
                        val nowZonedOverview = remember(livingNowMs / 60_000L, homeZone) {
                            java.time.Instant.ofEpochMilli(livingNowMs).atZone(homeZone)
                        }
                        val todayMorningKey = nowZonedOverview.toLocalDate().toString()
                        val calMorningTitles = remember(entities) {
                            com.houseconsole.app.core.EntityResolver.calendars(entities)
                                .mapNotNull { it.str("message")?.takeIf { m -> m.isNotBlank() } }
                        }
                        val morningBrief = remember(appConfig, entities, areas, areaOf, calMorningTitles, nowZonedOverview, forcedKidMode, guestState.active) {
                            if (forcedKidMode || guestState.active) null
                            else com.houseconsole.app.core.MorningWhisperEngine.evaluate(
                                config = appConfig,
                                entities = entities,
                                areas = areas,
                                areaOf = areaOf,
                                calendarSummaries = calMorningTitles,
                                now = nowZonedOverview,
                                unitPrefs = unitPrefs,
                            )
                        }
                        val dockClearance = com.houseconsole.app.ui.LocalBottomDockClearance.current
                        androidx.activity.compose.BackHandler(overviewEditMode) { overviewEditMode = false }
                        val gridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
                        androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid(
                            columns = androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells.Adaptive(if (wide) 360.dp else 2000.dp),
                            state = gridState,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp + navBottom + dockClearance),
                            verticalItemSpacing = 14.dp, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(14.dp)) {
                            if (showAttention) item(key = "overview_attention", span = com.houseconsole.app.ui.FullLine) {
                                com.houseconsole.app.ui.AttentionStrip(
                                    entities = entities,
                                    areas = areas,
                                    areaOf = areaOf,
                                    onOpenSecurity = { navigateTo(com.houseconsole.app.ui.Tab.Security) },
                                    onOpenArea = { areaId -> navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = areaId) },
                                    onLockDoor = { lockId -> runHa("lock door") { app.ha.callService("lock", "lock", lockId) } },
                                    onMitigateMould = { risk, preferDry -> mitigateMouldRisk(risk, preferDry) },
                                )
                            }
                            val vacationActiveNow = com.houseconsole.app.core.EntityResolver.vacationStatus(
                                config = appConfig,
                                entities = entities,
                                simulatorActive = vacationActive,
                            ).active
                            if (vacationActiveNow) {
                                item(key = "overview_vacation_mode", span = com.houseconsole.app.ui.FullLine) {
                                    val status = com.houseconsole.app.core.EntityResolver.vacationStatus(
                                        config = appConfig,
                                        entities = entities,
                                        simulatorActive = vacationActive,
                                        nowSec = com.houseconsole.app.ui.clockMinute() / 1000.0,
                                    )
                                    val canTurnOff = status.toggleEntityId != null || status.simulatorEnabled
                                    com.houseconsole.app.ui.VacationModeBanner(
                                        status = status,
                                        onTurnOff = if (canTurnOff) {
                                            {
                                                status.toggleEntityId?.let { id ->
                                                    val domain = id.substringBefore('.')
                                                    runHa("turn off ${status.title.lowercase()}") {
                                                        app.ha.callService(domain, "turn_off", id)
                                                    }
                                                }
                                                if (status.simulatorEnabled) {
                                                    assistant.setVacation(appConfig.entities.vacation.copy(enabled = false))
                                                }
                                            }
                                        } else null,
                                        onOpenSchedule = { openVacationSchedule = true },
                                        onOpenSecurity = { navigateTo(com.houseconsole.app.ui.Tab.Security) },
                                    )
                                }
                            }
                            if (posEnabled && detectedRoom != null && !forcedKidMode) {
                                val det = detectedRoom!!
                                val matchedSummary = summaries.firstOrNull {
                                    (det.areaId != null && it.area.id == det.areaId) ||
                                        it.area.name.equals(det.roomName, ignoreCase = true) ||
                                        it.area.id.equals(det.roomName, ignoreCase = true)
                                }
                                if (matchedSummary != null) {
                                    item(key = "overview_follow_me_room", span = com.houseconsole.app.ui.FullLine) {
                                        val tc = com.houseconsole.app.ui.LocalWc.current
                                        androidx.compose.foundation.layout.Row(
                                            Modifier
                                                .rise()
                                                .fillMaxWidth()
                                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                                .background(tc.accent.copy(alpha = 0.11f))
                                                .border(1.dp, tc.accent.copy(alpha = 0.30f), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                                                .clickable {
                                                    navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = matchedSummary.area.id)
                                                }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                                        ) {
                                            com.houseconsole.app.ui.MdiIcon("crosshairs-gps", tc.accent, Modifier.size(18.dp))
                                            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                                androidx.compose.material3.Text(
                                                    "Near ${matchedSummary.area.name}",
                                                    style = com.houseconsole.app.ui.WcType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                                    color = tc.ink,
                                                    maxLines = 1,
                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                )
                                                androidx.compose.material3.Text(
                                                    "${(det.confidence * 100).toInt()}% confidence · Follow-Me active",
                                                    style = com.houseconsole.app.ui.WcType.bodySm,
                                                    color = tc.inkMuted,
                                                    maxLines = 1,
                                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                )
                                            }
                                            androidx.compose.material3.Text(
                                                if (autoMorphRoom) "Pause Auto" else "Open Room",
                                                style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                                color = androidx.compose.ui.graphics.Color.White,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                                    .background(tc.accent)
                                                    .clickable {
                                                        if (autoMorphRoom) {
                                                            app.positioning.setAutoMorphRoom(false)
                                                        } else {
                                                            navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = matchedSummary.area.id)
                                                        }
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            if (morningBrief != null && morningDismissedDate != todayMorningKey) {
                                item(key = "overview_morning_whisper", span = com.houseconsole.app.ui.FullLine) {
                                    val tc = com.houseconsole.app.ui.LocalWc.current
                                    var briefExpanded by androidx.compose.runtime.saveable.rememberSaveable(todayMorningKey, isTabletMode) {
                                        androidx.compose.runtime.mutableStateOf(isTabletMode)
                                    }
                                    com.houseconsole.app.ui.WcCard(padding = if (briefExpanded) 16.dp else 12.dp) {
                                        androidx.compose.foundation.layout.Row(
                                            Modifier.fillMaxWidth().clickable { briefExpanded = !briefExpanded },
                                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                        ) {
                                            com.houseconsole.app.ui.MdiIcon("weather-sunset-up", tc.lights, Modifier.size(19.dp))
                                            Spacer(Modifier.width(8.dp))
                                            androidx.compose.material3.Text(
                                                morningBrief.headline,
                                                style = com.houseconsole.app.ui.WcType.body.copy(fontSize = 14.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                                color = tc.ink,
                                                maxLines = if (briefExpanded) 2 else 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            androidx.compose.material3.Text(
                                                if (briefExpanded) "Less" else "${morningBrief.bullets.size} details",
                                                style = com.houseconsole.app.ui.WcType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                                color = tc.inkMuted,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            androidx.compose.material3.Text(
                                                "Listen",
                                                style = com.houseconsole.app.ui.WcType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                                color = tc.accent,
                                                modifier = Modifier
                                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                                    .background(tc.accent.copy(alpha = 0.14f))
                                                    .clickable { intercomPlayer.speakText(morningBrief.spokenSummary) }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            androidx.compose.material3.Text(
                                                "Hide",
                                                style = com.houseconsole.app.ui.WcType.label,
                                                color = tc.inkMuted,
                                                modifier = Modifier
                                                    .clickable { morningDismissedDate = todayMorningKey }
                                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                            )
                                        }
                                        if (briefExpanded) {
                                            Spacer(Modifier.height(8.dp))
                                            morningBrief.bullets.forEach { line ->
                                                androidx.compose.material3.Text("• $line", style = com.houseconsole.app.ui.WcType.bodySm, color = tc.inkMuted)
                                            }
                                        }
                                    }
                                }
                            }
                            if (sharedTimers.any { !it.dismissed && (it.isPaused || it.endEpochMs > 0L) }) {
                                item(key = "overview_active_timers", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.ActiveTimerStrip(
                                        timers = sharedTimers,
                                        onOpenTimers = { openTimers = true },
                                        onDismissTimer = { tid ->
                                            saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.id == tid }))
                                        },
                                    )
                                }
                            }
                            // 3.1 House Runway (next upcoming timed calendar event within 10h)
                            if (runwayPlan != null && "${nextTimedEvent?.summary}_${nextTimedEvent?.start}" != runwayDismissedKey) {
                                item(key = "overview_house_runway", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.HouseRunwayCard(
                                        plan = runwayPlan,
                                        onDismiss = { runwayDismissedKey = "${nextTimedEvent?.summary}_${nextTimedEvent?.start}" },
                                        onPrepNow = {
                                            val evClim = appConfig.entities.resolvedEvs().firstOrNull()?.climate?.takeIf { it.isNotBlank() }
                                            if (evClim != null) {
                                                runHa("Pre-condition EV") { app.ha.callService("climate", "turn_on", evClim) }
                                            }
                                            runwayDismissedKey = "${nextTimedEvent?.summary}_${nextTimedEvent?.start}"
                                        },
                                    )
                                }
                            }
                            // 3.2 Chore Slipstream (real opportunity-window cues, auto-cleared when resolved)
                            if (slipstreamCues.isNotEmpty()) {
                                item(key = "overview_chore_slipstream", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.ChoreSlipstreamBanner(
                                        cues = slipstreamCues,
                                        onTriggerCue = { cue ->
                                            val aid = cue.targetAreaId ?: return@ChoreSlipstreamBanner
                                            val roomLights = entities.values.filter { areaOf[it.id] == aid && it.domain == "light" && it.available }
                                            if (roomLights.isNotEmpty()) {
                                                val payload = com.houseconsole.app.core.LightDynamics.withTransition(
                                                    buildJsonObject {
                                                        put("brightness_pct", kotlinx.serialization.json.JsonPrimitive(cue.cueGlowPct))
                                                        put("color_temp_kelvin", kotlinx.serialization.json.JsonPrimitive(cue.cueKelvin))
                                                    },
                                                    3,
                                                )
                                                runHa("Slipstream path") { app.ha.callService("light", "turn_on", roomLights.map { it.id }, payload) }
                                            }
                                        },
                                        onDismissCue = { cid -> dismissedSlipIds = dismissedSlipIds + cid },
                                    )
                                }
                            }
                            // 3.3 Empathy Pulse (calm rest-mode reflex)
                            if (empathyPlan != null && !empathyDismissed) {
                                item(key = "overview_empathy_pulse", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.EmpathyPulseBanner(
                                        plan = empathyPlan,
                                        applied = empathyApplied,
                                        onApply = {
                                            val lit = entities.values.filter { it.domain == "light" && it.on && it.available && it.attrs["entity_id"] == null }
                                            if (lit.isNotEmpty()) {
                                                recordUndo("Rested mode lighting", lit)
                                                val payload = com.houseconsole.app.core.LightDynamics.withTransition(
                                                    buildJsonObject {
                                                        put("brightness_pct", kotlinx.serialization.json.JsonPrimitive(empathyPlan.pathwayDimPct))
                                                        put("color_temp_kelvin", kotlinx.serialization.json.JsonPrimitive(empathyPlan.pathwayKelvin))
                                                    },
                                                    empathyPlan.fadeSec,
                                                )
                                                runHa("Rested mode") { app.ha.callService("light", "turn_on", lit.map { it.id }, payload) }
                                            }
                                            empathyApplied = true
                                        },
                                        onUndo = {
                                            empathyApplied = false
                                            pendingUndo?.let { u ->
                                                val restore = com.houseconsole.app.core.SceneSnapshotter.buildRestoreCalls(u.states)
                                                if (restore.isNotEmpty()) {
                                                    runHa("Undo rested mode") { app.ha.executeServiceCalls(restore) }
                                                }
                                                pendingUndo = null
                                            }
                                        },
                                        onDismiss = { empathyDismissed = true },
                                    )
                                }
                            }
                            // #8 Renter Safety Plug Alert Banner (safety alert stays pinned above hero)
                            if (safetyPlugAlerts.isNotEmpty()) {
                                item(key = "overview_safety_plugs", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.RenterSafetyAlertBanner(
                                        alerts = safetyPlugAlerts,
                                        onShutoff = { al ->
                                            runHa("turn off ${al.displayName}") {
                                                app.ha.executeServiceCalls(listOf(al.shutoffCall))
                                            }
                                        },
                                    )
                                }
                            }
                            item(key = "overview_hero_header", span = com.houseconsole.app.ui.FullLine) {
                                com.houseconsole.app.ui.HomeHeroHeader(
                                    entities = entities,
                                    lightsOn = lightsOnCount,
                                    lightsTotal = lightsTotalCount,
                                    alert = com.houseconsole.app.ui.rainWarning(weatherFacts, entities),
                                    onGo = { navigateTo(it) },
                                    onRun = { calls -> scope.launch { calls.forEach { (d, sv, data) -> runCatching { app.ha.service(d, sv, data) } } } },
                                    onOpenPreFlight = if (activeAccessPolicy == null && !forcedKidMode) ({ openPreFlightDialog = true }) else null,
                                    onOpenHomeSwitcher = if (!forcedKidMode) ({ openHomeSwitcher = true }) else null,
                                    onOpenGuestPack = if (!forcedKidMode) ({ openGuestWelcomePack = true }) else null,
                                    onCustomizeOverview = if (!forcedKidMode) ({ overviewEditMode = !overviewEditMode }) else null,
                                )
                            }
                            val nowZoned = java.time.ZonedDateTime.now(homeZone)
                            val todayPlan = dayPlan
                            val planApproval = appConfig.entities.dayPlanApproval
                            val planToday = todayPlan?.takeIf { it.dateIso == nowZoned.toLocalDate().toString() }
                            val planTodayApproval = planToday != null && planApproval.dateIso == planToday.dateIso
                            val planSkipped = planTodayApproval && planApproval.skipped
                            val planDisabled = if (planTodayApproval) planApproval.disabledStepIds.toSet() else emptySet()
                            val nowMinuteOfDay = nowZoned.hour * 60 + nowZoned.minute
                            val remainingPlanSteps = planToday?.steps?.count { s ->
                                s.id !in planDisabled &&
                                    "${planToday.dateIso}:${s.id}" !in executedSteps &&
                                    nowMinuteOfDay <= s.timeMinute + 20
                            } ?: 0
                            val thermalAdvice = com.houseconsole.app.ui.solarThermalAdvice(weatherFacts, entities, unitPrefs)
                            val showScenes = com.houseconsole.app.ui.discoverScenesAndScripts(entities).isNotEmpty() ||
                                appConfig.entities.savedScenes.isNotEmpty() ||
                                entities.values.any { it.domain == "light" && it.available }
                            val showPresence = com.houseconsole.app.core.EntityResolver.people(entities).isNotEmpty()
                            val baseKeys = overviewLayout.visibleKeys()
                            val (contextKeys, contextBadgeLabel) = if (!overviewEditMode && overviewLayout.autoReorderWhenAway) {
                                com.houseconsole.app.core.HouseIntelligence.smartContextOrder(
                                    baseKeys = baseKeys,
                                    entities = entities,
                                    hourOfDay = nowZoned.hour,
                                )
                            } else {
                                baseKeys to null
                            }
                            if (overviewEditMode && !forcedKidMode) {
                                item(key = "overview_edit_bar", span = com.houseconsole.app.ui.FullLine) {
                                    com.houseconsole.app.ui.OverviewEditBar(
                                        contextLabel = contextBadgeLabel,
                                        autoContextEnabled = overviewLayout.autoReorderWhenAway,
                                        hiddenCount = overviewLayout.hidden.size,
                                        onToggleAutoContext = {
                                            val next = overviewLayout.copy(autoReorderWhenAway = !overviewLayout.autoReorderWhenAway)
                                            overviewLayout = next
                                            overviewLayoutStore.save(next)
                                        },
                                        onAddCard = { openAddOverviewCard = true },
                                        onOpenListEditor = { openCustomizeOverview = true },
                                        onDone = { overviewEditMode = false },
                                    )
                                }
                            }
                            val defsByKey = com.houseconsole.app.ui.DEFAULT_OVERVIEW_CARDS.associateBy { it.key }
                            fun overviewSlot(
                                cardKey: String,
                                itemKey: String = "overview_$cardKey",
                                body: @Composable () -> Unit,
                            ) {
                                val span = if (overviewLayout.isWide(cardKey)) com.houseconsole.app.ui.FullLine else null
                                item(key = itemKey, span = span) {
                                    val orderedNow = overviewLayout.orderedKeys()
                                    val visOrder = contextKeys.filter { it !in overviewLayout.hidden }
                                    val visIdx = visOrder.indexOf(cardKey)
                                    val ordIdx = orderedNow.indexOf(cardKey)
                                    com.houseconsole.app.ui.EditableOverviewSlot(
                                        title = defsByKey[cardKey]?.label ?: cardKey,
                                        editMode = overviewEditMode,
                                        wideScreen = wide,
                                        isWideCard = overviewLayout.isWide(cardKey),
                                        canMoveUp = visIdx > 0 && ordIdx > 0,
                                        canMoveDown = visIdx >= 0 && visIdx < visOrder.lastIndex && ordIdx < orderedNow.lastIndex,
                                        onMoveUp = {
                                            if (visIdx > 0) {
                                                val prevKey = visOrder[visIdx - 1]
                                                val nextOrder = com.houseconsole.app.ui.reorderOverviewKeys(orderedNow, ordIdx, orderedNow.indexOf(prevKey))
                                                val next = overviewLayout.copy(order = nextOrder)
                                                overviewLayout = next
                                                overviewLayoutStore.save(next)
                                            }
                                        },
                                        onMoveDown = {
                                            if (visIdx >= 0 && visIdx < visOrder.lastIndex) {
                                                val nextKey = visOrder[visIdx + 1]
                                                val nextOrder = com.houseconsole.app.ui.reorderOverviewKeys(orderedNow, ordIdx, orderedNow.indexOf(nextKey))
                                                val next = overviewLayout.copy(order = nextOrder)
                                                overviewLayout = next
                                                overviewLayoutStore.save(next)
                                            }
                                        },
                                        onToggleWide = {
                                            val nextWide = if (overviewLayout.isWide(cardKey)) overviewLayout.wideCards - cardKey else overviewLayout.wideCards + cardKey
                                            val next = overviewLayout.copy(wideCards = nextWide)
                                            overviewLayout = next
                                            overviewLayoutStore.save(next)
                                        },
                                        onHide = {
                                            val next = overviewLayout.copy(hidden = overviewLayout.hidden + cardKey)
                                            overviewLayout = next
                                            overviewLayoutStore.save(next)
                                        },
                                        content = body,
                                    )
                                }
                            }
                            val predEntityOverlap = predictedActions.flatMap { it.affectedEntityIds }.toSet()
                            contextKeys.forEach { cardKey ->
                                when (cardKey) {
                                    "predictive_actions" -> if (!vacationActiveNow && predictedActions.isNotEmpty() && !forcedKidMode) {
                                        overviewSlot("predictive_actions") {
                                            com.houseconsole.app.ui.PredictiveActionBar(
                                                actions = predictedActions,
                                                onRun = { act ->
                                                    predictiveLearning = predictiveStore.recordTap(act.id)
                                                    val affected = act.affectedEntityIds.mapNotNull { entities[it] }
                                                    if (affected.isNotEmpty()) recordUndo(act.undoLabel, affected)
                                                    runHa(act.title) { app.ha.executeServiceCalls(act.calls) }
                                                },
                                                onDismiss = { act ->
                                                    predictiveLearning = predictiveStore.recordDismiss(act.id)
                                                },
                                            )
                                        }
                                    }
                                    "life_modes" -> if (!forcedKidMode && activeAccessPolicy == null) {
                                        overviewSlot("life_modes") {
                                            com.houseconsole.app.ui.LifeEventModesCard(
                                                activeModes = activeLifeModes,
                                                stormStatus = stormSurvivalStatus,
                                                nowMs = livingNowMs,
                                                onQuickActivate = { kind ->
                                                    if (kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_STORM_OUTAGE) {
                                                        showStormSurvivalDialog = true
                                                    } else {
                                                        activateLifeModeKind = kind
                                                    }
                                                },
                                                onEndMode = { mode -> endLifeEventMode(mode) },
                                                onOpenStormSheet = { showStormSurvivalDialog = true },
                                            )
                                        }
                                    }
                                    "fridge_board" -> if (!forcedKidMode) {
                                        overviewSlot("fridge_board") {
                                            val allTodoLists = remember(entities) {
                                                entities.values.filter { it.domain == "todo" && it.available }.sortedBy { it.name.lowercase() }
                                            }
                                            com.houseconsole.app.ui.KitchenFridgeBoardCard(
                                                board = appConfig.entities.fridgeBoard,
                                                shoppingTodo = fridgeTodoEntity,
                                                shoppingItems = fridgeTodoItems,
                                                authorName = familySenderName,
                                                todoCandidates = allTodoLists,
                                                onSelectTodoList = { nextTodoId ->
                                                    saveAndSyncEntityConfig(
                                                        appConfig.entities.copy(
                                                            fridgeBoard = appConfig.entities.fridgeBoard.copy(todoEntityId = nextTodoId),
                                                        ),
                                                    )
                                                },
                                                onAddSketch = { sketch ->
                                                    val cur = appConfig.entities.fridgeBoard
                                                    saveAndSyncEntityConfig(
                                                        appConfig.entities.copy(
                                                            fridgeBoard = cur.copy(sketches = (listOf(sketch) + cur.sketches).take(8)),
                                                        ),
                                                    )
                                                },
                                                onDeleteSketch = { sid ->
                                                    val cur = appConfig.entities.fridgeBoard
                                                    saveAndSyncEntityConfig(
                                                        appConfig.entities.copy(
                                                            fridgeBoard = cur.copy(sketches = cur.sketches.filterNot { it.id == sid }),
                                                        ),
                                                    )
                                                },
                                                onAddShoppingItem = { text ->
                                                    val tid = fridgeTodoEntity?.id
                                                    if (tid != null) {
                                                        fridgeTodoItems = fridgeTodoItems + text
                                                        runHa("add shopping item") {
                                                            app.ha.callService("todo", "add_item", tid, buildJsonObject { put("item", text) })
                                                            kotlinx.coroutines.delay(500L)
                                                            refreshFridgeTodos()
                                                        }
                                                    }
                                                },
                                                onCompleteShoppingItem = { itemText ->
                                                    val tid = fridgeTodoEntity?.id
                                                    if (tid != null) {
                                                        fridgeTodoItems = fridgeTodoItems.filterNot { it == itemText }
                                                        runHa("complete shopping item") {
                                                            app.ha.callService("todo", "update_item", tid, buildJsonObject {
                                                                put("item", itemText)
                                                                put("status", "completed")
                                                            })
                                                            kotlinx.coroutines.delay(500L)
                                                            refreshFridgeTodos()
                                                        }
                                                    }
                                                },
                                                onSaveMeal = { entry ->
                                                    val cur = appConfig.entities.fridgeBoard
                                                    val nextMeals = cur.meals.filterNot { it.dayOfWeek == entry.dayOfWeek } +
                                                        if (entry.title.isNotBlank()) listOf(entry) else emptyList()
                                                    saveAndSyncEntityConfig(
                                                        appConfig.entities.copy(
                                                            fridgeBoard = cur.copy(meals = nextMeals.sortedBy { it.dayOfWeek }),
                                                        ),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                    "care_home" -> if (careHomeGlances.isNotEmpty() && !forcedKidMode) {
                                        overviewSlot("care_home") {
                                            com.houseconsole.app.ui.CareHomeGlanceStrip(
                                                glances = careHomeGlances,
                                                onRefresh = { scope.launch { refreshCareHomeGlances() } },
                                                onSwitchHome = { pid ->
                                                    appConfig.savedHomes.firstOrNull { it.id == pid }?.let { switchHomeProfile(it) }
                                                },
                                            )
                                        }
                                    }
                                    "pet_guardian" -> if (petStatus != null && (petStatus.armed || petStatus.alertState != com.houseconsole.app.core.HouseholdLivingEngine.PetAlertState.SAFE)) {
                                        overviewSlot("pet_guardian") {
                                            com.houseconsole.app.ui.PetGuardianCard(
                                                status = petStatus,
                                                onRecover = {
                                                    if (petStatus.recoveryCalls.isNotEmpty()) {
                                                        runHa(petStatus.recoveryLabel ?: "Pet comfort") { app.ha.executeServiceCalls(petStatus.recoveryCalls) }
                                                    }
                                                },
                                                onToggleManualArm = {
                                                    val cur = appConfig.entities.petGuardian
                                                    saveAndSyncEntityConfig(appConfig.entities.copy(petGuardian = cur.copy(manualArmed = !cur.manualArmed)))
                                                },
                                                onPeekCamera = if (petStatus.cameraEntityId != null) ({ cid ->
                                                    openCamera = cid to (entities[cid]?.name ?: "Pet Camera")
                                                }) else null,
                                            )
                                        }
                                    }
                                    "kid_routines" -> kidRoutines.forEach { kr ->
                                        overviewSlot("kid_routines", itemKey = "overview_kid_${kr.routine.id}") {
                                            com.houseconsole.app.ui.KidRoutineCard(
                                                status = kr,
                                                onToggleStep = { stepId ->
                                                    val todayIso = java.time.LocalDate.now(homeZone).toString()
                                                    val nextList = appConfig.entities.kidRoutines.map { r ->
                                                        if (r.id == kr.routine.id) com.houseconsole.app.core.HouseholdLivingEngine.toggleKidStep(r, stepId, todayIso) else r
                                                    }
                                                    saveAndSyncEntityConfig(appConfig.entities.copy(kidRoutines = nextList))
                                                },
                                                onTriggerReward = kr.routine.rewardEntityId.takeIf { it.isNotBlank() }?.let { rid ->
                                                    {
                                                        val dom = rid.substringBefore('.')
                                                        val svc = if (dom == "scene" || dom == "script") "turn_on" else "turn_on"
                                                        runHa("kid reward") { app.ha.callService(dom, svc, rid) }
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    "pass_baton" -> if (batonStatuses.isNotEmpty()) {
                                        overviewSlot("pass_baton") {
                                            com.houseconsole.app.ui.PassTheBatonCard(
                                                statuses = batonStatuses,
                                                nudgesSnoozedUntilMs = appConfig.entities.batons.nudgesSnoozedUntilMs,
                                                nowMs = livingNowMs,
                                                onToggleBaton = { bs -> toggleBatonStatus(bs) },
                                                onSnoozeNudges = {
                                                    val until = System.currentTimeMillis() + 3_600_000L
                                                    saveAndSyncEntityConfig(appConfig.entities.copy(batons = appConfig.entities.batons.copy(nudgesSnoozedUntilMs = until)))
                                                },
                                                onManage = if (!forcedKidMode) ({ openBatonsDialog = true }) else null,
                                            )
                                        }
                                    }
                                    "shared_appliances" -> if (sharedAppliances.isNotEmpty()) {
                                        overviewSlot("shared_appliances") {
                                            com.houseconsole.app.ui.SharedApplianceQueueCard(
                                                slots = sharedAppliances,
                                                selfName = familySenderName,
                                                onClaim = { eid, name, asNext ->
                                                    val curClaims = appConfig.entities.sharedLiving.applianceClaims
                                                    val existing = curClaims.firstOrNull { it.entityId == eid }
                                                    val nextClaim = if (asNext) {
                                                        (existing ?: com.houseconsole.app.core.ApplianceClaim(entityId = eid, applianceName = name)).copy(
                                                            nextInQueue = familySenderName,
                                                        )
                                                    } else {
                                                        com.houseconsole.app.core.ApplianceClaim(
                                                            entityId = eid,
                                                            applianceName = name,
                                                            claimedBy = familySenderName,
                                                            claimedAtMs = System.currentTimeMillis(),
                                                            nextInQueue = existing?.nextInQueue?.takeIf { it != familySenderName }.orEmpty(),
                                                        )
                                                    }
                                                    val updated = curClaims.filterNot { it.entityId == eid } + nextClaim
                                                    saveAndSyncEntityConfig(
                                                        appConfig.entities.copy(
                                                            sharedLiving = appConfig.entities.sharedLiving.copy(applianceClaims = updated),
                                                        ),
                                                    )
                                                },
                                                onNudge = { slot ->
                                                    val who = slot.claimedBy.ifBlank { "everyone" }
                                                    val msg = "Friendly nudge for $who: ${slot.name} (${slot.stateLabel}) is ready to unload!"
                                                    scope.launch {
                                                        runCatching {
                                                            app.ha.sendFamilyMessage(
                                                                senderPersonId = familySenderId,
                                                                senderName = familySenderName,
                                                                senderDeviceId = deviceId,
                                                                recipientPersonId = com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID,
                                                                recipientName = "Family Chat",
                                                                text = msg,
                                                            )
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                    }
                                    "day_plan" -> if (!vacationActiveNow && planToday != null && !planSkipped && remainingPlanSteps > 0) {
                                        overviewSlot("day_plan") {
                                            com.houseconsole.app.ui.TodaysPlanCard(
                                                plan = planToday,
                                                approval = planApproval,
                                                executed = executedSteps,
                                                autonomy = appConfig.entities.autonomy,
                                                kidMode = kidMode || forcedKidMode,
                                                nowMinute = nowZoned.hour * 60 + nowZoned.minute,
                                                brainRunning = brainStatus.active || brainStatus.otherName != null,
                                                currency = appConfig.entities.tariff.currencySymbol,
                                                onApprove = { ok -> assistant.approvePlan(ok) },
                                                onToggle = { sid -> assistant.toggleStep(sid) },
                                            )
                                        }
                                    }
                                    "one_button" -> if (!vacationActiveNow) oneButton?.takeUnless { ob ->
                                        predEntityOverlap.isNotEmpty() && ob.calls.all { it.entityId in predEntityOverlap }
                                    }?.let { ob ->
                                        overviewSlot("one_button") {
                                            com.houseconsole.app.ui.OneButtonCard(
                                                s = ob,
                                                onRun = {
                                                    val before = ob.calls.mapNotNull { entities[it.entityId] }
                                                    recordUndo(ob.label, before)
                                                    runHa(ob.label) { app.ha.executeServiceCalls(ob.calls) }
                                                },
                                                onDismiss = { assistant.dismissOneButton(ob) },
                                            )
                                        }
                                    }
                                    "now_feed" -> if (!vacationActiveNow && nowFeed.isNotEmpty()) {
                                        overviewSlot("now_feed") {
                                            com.houseconsole.app.ui.NowFeedCard(
                                                items = nowFeed,
                                                kidMode = kidMode || forcedKidMode,
                                                onAction = { item, action -> runFeedAction(item, action) },
                                                onDismiss = { item -> assistant.dismiss(item) },
                                                onNotUseful = { item -> assistant.notUseful(item) },
                                                onGrant = { key -> assistant.setAutonomy(key, com.houseconsole.app.assistant.Autonomy.AUTO) },
                                                onDecline = { key -> assistant.declineOffer(key) },
                                            )
                                        }
                                    }
                                    "promises" -> if (appConfig.entities.promises.isNotEmpty() || appConfig.entities.roomHolds.any { it.untilMs > System.currentTimeMillis() }) {
                                        overviewSlot("promises") {
                                            com.houseconsole.app.ui.ActivePromisesStrip(
                                                promises = appConfig.entities.promises,
                                                roomHolds = appConfig.entities.roomHolds,
                                                nowMs = com.houseconsole.app.ui.clockMinute(),
                                                onCancelPromise = { pid -> saveAndSyncEntityConfig(appConfig.entities.copy(promises = appConfig.entities.promises.filterNot { it.id == pid })) },
                                                onResumeRoomHold = { hold ->
                                                    saveAndSyncEntityConfig(appConfig.entities.copy(roomHolds = appConfig.entities.roomHolds.filterNot { it.areaId == hold.areaId }))
                                                    runHa("resume ${hold.areaName}") { app.ha.callService("automation", "turn_on", hold.automationIds) }
                                                },
                                                onCreateNew = { promisePreselect = null; openPromiseDialog = true },
                                            )
                                        }
                                    }
                                    "notifications" -> if (haNotifications.isNotEmpty()) {
                                        overviewSlot("notifications") {
                                            com.houseconsole.app.ui.PersistentNotificationsCard(haNotifications) { nid ->
                                                haNotifications = haNotifications.filterNot { it.id == nid }
                                                runHa("dismiss notification") { app.ha.dismissNotification(nid) }
                                            }
                                        }
                                    }
                                    "favorites" -> overviewSlot("favorites") {
                                        com.houseconsole.app.ui.PinnedFavoritesStrip(
                                            pinnedIds = appConfig.entities.pinnedFavorites,
                                            entities = entities,
                                            onToggle = toggle,
                                            onRunSceneOrScript = { e -> triggerSceneOrScriptWithUndo(e) },
                                            onToggleLock = { l ->
                                                val lockNow = l.state != "locked"
                                                runHa(if (lockNow) "lock" else "unlock") { app.ha.callService("lock", if (lockNow) "lock" else "unlock", l.id) }
                                            },
                                            onOpenClimate = { openClimate = it },
                                            onOpenCover = { openCover = it },
                                            onOpenCamera = { name, id -> openCamera = id to name },
                                            onSavePinned = { nextPinned -> saveAndSyncEntityConfig(appConfig.entities.copy(pinnedFavorites = nextPinned)) },
                                        )
                                    }
                                    "house_3d" -> Unit
                                    "now_playing" -> if (showNowPlaying) overviewSlot("now_playing") {
                                        val playingId = entities.values.filter { it.domain == "media_player" && it.state == "playing" }.maxByOrNull { it.lastChanged }?.id
                                        com.houseconsole.app.ui.NowPlaying(
                                            entities,
                                            { p -> app.ha.proxyImage(p) },
                                            onTogglePlay = { if (playingId != null) media.call(playingId, "media_play_pause") },
                                        ) { if (playingId != null) openMedia = playingId else navigateTo(com.houseconsole.app.ui.Tab.Media) }
                                    }
                                    "presence" -> if (showPresence) overviewSlot("presence") {
                                        com.houseconsole.app.ui.FamilyPresenceCard(
                                            entities = entities,
                                            onOpenFamily = { navigateTo(com.houseconsole.app.ui.Tab.Family) },
                                            onOpenHistory = { openHistory = it },
                                        )
                                    }
                                    "scenes" -> if (showScenes) overviewSlot("scenes") {
                                        com.houseconsole.app.ui.ScenesCard(
                                            entities = entities,
                                            savedScenes = appConfig.entities.savedScenes,
                                            onRunSavedScene = { mood -> applySavedMood(mood) },
                                            onManageSavedScene = { mood -> manageMood = mood },
                                            onCaptureMood = {
                                                val cands = entities.values.filter { it.domain in com.houseconsole.app.core.SceneSnapshotter.MOOD_DOMAINS && it.available }
                                                captureMoodReq = CaptureMoodReq(homeName, null, cands)
                                            },
                                            onTrigger = { e -> triggerSceneOrScriptWithUndo(e) },
                                        )
                                    }
                                    "thermal_advice" -> if (!vacationActiveNow && thermalAdvice != null && thermalAdvice.actionable && thermalAdvice.run.isNotEmpty()) {
                                        overviewSlot("thermal_advice") {
                                            com.houseconsole.app.ui.ThermalAdviceCard(thermalAdvice) { calls ->
                                                runHa("thermal advice") { calls.forEach { (d, sv, data) -> app.ha.service(d, sv, data) } }
                                            }
                                        }
                                    }
                                    "suggested" -> if (!vacationActiveNow && consoleSettings.value.rightNow) overviewSlot("suggested") {
                                        com.houseconsole.app.ui.SuggestedCard(entities, weatherFacts, consoleSettings.value.resetAt, consoleSettings.value.hidden, { p -> app.ha.local(p) },
                                            { calls -> runHa("suggested action") { calls.forEach { (d, sv, data) -> app.ha.service(d, sv, data) } } }, areaOf = areaOf) { id -> saveSettings(consoleSettings.value.copy(hidden = consoleSettings.value.hidden + id)) }
                                    }
                                    "right_now" -> overviewSlot("right_now") {
                                        com.houseconsole.app.ui.RightNow(
                                            entities = entities,
                                            lightsOn = lightsOnCount,
                                            lightsTotal = lightsTotalCount,
                                            onLights = { navigateTo(com.houseconsole.app.ui.Tab.Lights) },
                                            onClimate = { navigateTo(com.houseconsole.app.ui.Tab.Climate) },
                                            onMedia = { navigateTo(com.houseconsole.app.ui.Tab.Media) },
                                            onSecurity = { if (app.ha.isTabAllowedNow(com.houseconsole.app.ui.Tab.Security)) navigateTo(com.houseconsole.app.ui.Tab.Security) },
                                        )
                                    }
                                    "bedtime" -> if (!vacationActiveNow && showBedtime) overviewSlot("bedtime") {
                                        val allLightIds = summaries.flatMap { it.lightIds }
                                        com.houseconsole.app.ui.BedtimeCard(
                                            entities = entities,
                                            lightIds = allLightIds,
                                            onSweep = {
                                                val (affected, calls) = com.houseconsole.app.core.HouseIntelligence.buildHouseSweepCalls(entities, appConfig, allLightIds)
                                                if (calls.isNotEmpty()) {
                                                    recordUndo("Goodnight (${calls.size} actions)", affected)
                                                    scope.launch { activeSweepReceipt = com.houseconsole.app.core.SafetyAndTruthHelpers.executeSweepWithReceipt(app.ha, "Goodnight", entities, calls) }
                                                }
                                            },
                                            onTuckIn = if (activeAccessPolicy == null && !forcedKidMode) ({
                                                val tuck = com.houseconsole.app.core.CircadianTuckInEngine.buildTuckInPlan(appConfig, entities, areas, areaOf)
                                                if (tuck.calls.isNotEmpty()) {
                                                    recordUndo("House Tuck-In (${tuck.calls.size} actions)", tuck.calls.mapNotNull { entities[it.entityId] })
                                                    runHa("House Tuck-In") { app.ha.executeServiceCalls(tuck.calls) }
                                                }
                                            }) else null,
                                        ) { navigateTo(it) }
                                    }
                                    "agenda" -> if (showCalendars) overviewSlot("agenda") {
                                        com.houseconsole.app.ui.AgendaCard(rest, online, entities) { navigateTo(com.houseconsole.app.ui.Tab.Calendar) }
                                    }
                                    "power" -> if (showPower) overviewSlot("power") {
                                        com.houseconsole.app.ui.PowerCard(entities, online) { ids, a, b, period -> app.ha.statistics(ids, a, b, period) }
                                    }
                                    "vehicle" -> activeVehicles.forEachIndexed { idx, ev ->
                                        overviewSlot("vehicle", itemKey = "overview_vehicle_$idx") {
                                            com.houseconsole.app.ui.VehicleCard(entities, ev) {
                                                navigateTo(com.houseconsole.app.ui.Tab.Cars)
                                            }
                                        }
                                    }
                                    "parking" -> if (showParking) overviewSlot("parking") {
                                        val pid = parkingId ?: return@overviewSlot
                                        com.houseconsole.app.ui.ParkingCard(entities) { runHa("parking watch") { app.ha.callService("input_boolean", "toggle", pid) } }
                                    }
                                    "air" -> if (showAir) overviewSlot("air") {
                                        Box(Modifier.clickable {
                                            val aqiEnt = appConfig.entities.aqiEntity.takeIf { it.isNotBlank() }?.let { entities[it] }
                                                ?: entities.values.firstOrNull { it.str("device_class") == "aqi" && it.state.toDoubleOrNull() != null }
                                            if (aqiEnt != null) openHistory = aqiEnt
                                        }) { com.houseconsole.app.ui.AirCard(entities) }
                                    }
                                    "security" -> if (showSecurity) overviewSlot("security") {
                                        com.houseconsole.app.ui.SecurityCard(
                                            entities,
                                            onLockToggle = { lock -> primaryLock?.let { l -> runHa(if (lock) "lock" else "unlock") { app.ha.callService("lock", if (lock) "lock" else "unlock", l.id) } } },
                                            onAlarmClick = { openAlarm = true },
                                            onCameraWall = { openCameraWall = true },
                                            liveCameraIds = consoleSettings.value.liveOverviewCameraIds,
                                            ha = app.ha,
                                            still = { e -> app.ha.cameraStill(e) },
                                        ) { id, name -> openCamera = id to name }
                                    }
                                    "snapshots" -> if (scrapbookEntries.isNotEmpty()) overviewSlot("snapshots") {
                                        com.houseconsole.app.ui.SnapshotScrapbookCard(
                                            entries = scrapbookEntries,
                                            fileOf = { scrapbook.fileOf(it) },
                                            onOpenCameras = { openCameraWall = true },
                                        )
                                    }
                                    "notes" -> overviewSlot("notes") {
                                        com.houseconsole.app.ui.FamilyNotesCard(
                                            notes = appConfig.entities.familyNotes,
                                            people = com.houseconsole.app.core.EntityResolver.people(entities),
                                            authorName = senderName,
                                            onAddNote = { n -> saveAndSyncEntityConfig(appConfig.entities.copy(familyNotes = listOf(n) + appConfig.entities.familyNotes)) },
                                            onDeleteNote = { nid -> saveAndSyncEntityConfig(appConfig.entities.copy(familyNotes = appConfig.entities.familyNotes.filterNot { it.id == nid })) },
                                        )
                                    }
                                    "broadcast" -> overviewSlot("broadcast") {
                                        val occTargets = com.houseconsole.app.core.HouseholdMagic.resolveOccupiedTargets(
                                            entities, appConfig, areas, areaOf, detectedRoom?.areaId,
                                            platformOf = platformOf, deviceOf = deviceOf,
                                        )
                                        com.houseconsole.app.ui.IntercomCard(
                                            entities = entities,
                                            occupiedRoomNames = occTargets.areaNames,
                                            platformOf = platformOf,
                                            deviceOf = deviceOf,
                                            areaOf = areaOf,
                                            selfPersonId = familySenderId,
                                            allowFamilyTargets = !guestState.active,
                                            history = broadcastHistory,
                                            onPlayHistoryClip = { entry ->
                                                val mid = entry.mediaContentId
                                                if (!mid.isNullOrBlank()) {
                                                    scope.launch {
                                                        val url = app.ha.resolveTrustedIntercomMediaUrl(mid)
                                                        if (!url.isNullOrBlank()) intercomPlayer.playAudioUrl(url, key = entry.id, withChime = false)
                                                    }
                                                }
                                            },
                                            onRebroadcastHistory = { target, entry -> rebroadcastHistoryEntry(target, entry) },
                                            onSendText = { target, msg -> sendIntercomText(target, msg) },
                                            onSendVoice = { target, clip -> sendIntercomVoice(target, clip) },
                                        )
                                    }
                                }
                            }
                            if (!forcedKidMode) {
                                item(key = "overview_customize_footer", span = com.houseconsole.app.ui.FullLine) {
                                    Box(Modifier.rise().fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                                        Row(
                                            Modifier
                                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                                .background(t.surface)
                                                .border(1.dp, t.border, androidx.compose.foundation.shape.RoundedCornerShape(50))
                                                .clickable {
                                                    if (overviewEditMode) openAddOverviewCard = true else overviewEditMode = true
                                                }
                                                .padding(horizontal = 16.dp, vertical = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            com.houseconsole.app.ui.MdiIcon(
                                                "view-grid-outline",
                                                t.inkMuted,
                                                Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(7.dp))
                                            Text(
                                                if (overviewEditMode) "+ Add or Hide Overview Cards" else "Edit Overview Layout",
                                                style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                                                color = t.inkMuted,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                } } } }
                var showReconnectBanner by remember { mutableStateOf(false) }
                var lastOnlineAtMs by remember { mutableStateOf(System.currentTimeMillis()) }
                val haDisconnected = link != HaSocket.Link.Online
                androidx.compose.runtime.LaunchedEffect(haDisconnected, entities.size) {
                    if (!haDisconnected) {
                        lastOnlineAtMs = System.currentTimeMillis()
                        showReconnectBanner = false
                    } else {
                        kotlinx.coroutines.delay(10_000L)
                        showReconnectBanner = true
                    }
                }
                val asOfClock = remember(lastOnlineAtMs) { com.houseconsole.app.core.SafetyAndTruthHelpers.formatClockHm(lastOnlineAtMs) }
                androidx.compose.animation.AnimatedVisibility(
                    visible = showReconnectBanner && entities.isNotEmpty(),
                    modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 10.dp),
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) +
                        androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(180)) { -it },
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180)) +
                        androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(180)) { -it },
                ) {
                    val pillShape = androidx.compose.foundation.shape.RoundedCornerShape(50)
                    Row(
                        Modifier
                            .shadow(8.dp, pillShape)
                            .clip(pillShape)
                            .background(if (t.dark) androidx.compose.ui.graphics.Color(0xF02B2111) else androidx.compose.ui.graphics.Color(0xF7FFFBEB))
                            .border(1.dp, com.houseconsole.app.ui.WcTokens.Amber.copy(alpha = 0.55f), pillShape)
                            .clickable { app.ha.reconnect() }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (link == HaSocket.Link.Connecting) "Reconnecting · data as of $asOfClock" else "Offline · data as of $asOfClock",
                            style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                            color = com.houseconsole.app.ui.WcTokens.Amber,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Retry",
                            style = com.houseconsole.app.ui.WcType.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                            color = com.houseconsole.app.ui.WcTokens.Amber,
                        )
                    }
                }
                }
            }
        }
        } // closes LocalReducedMotion provider
        } // closes multi-touch gesture Box
        } // closes LocalMultiTouchExclusionRegistry provider
        }
        if (openCameraWall) {
            val cams = com.houseconsole.app.core.EntityResolver.cameras(entities)
            if (cams.isNotEmpty()) {
                com.houseconsole.app.ui.CameraWallDialog(
                    cameras = cams,
                    ha = app.ha,
                    still = { e -> app.ha.cameraStill(e) },
                    onClose = { openCameraWall = false },
                )
            } else {
                openCameraWall = false
            }
        }
        openCamera?.let { (id, name) ->
            val primaryLock = com.houseconsole.app.core.EntityResolver.primaryLock(appConfig, entities)
            val isFrontDoor = doorbellCam?.id == id
            val doorLocked = if (isFrontDoor && primaryLock != null) primaryLock.state == "locked" else null
            val porchLight = if (isFrontDoor) com.houseconsole.app.core.EntityResolver.doorbellLight(appConfig, entities) else null
            val doorbellSpeaker = if (isFrontDoor) com.houseconsole.app.core.EntityResolver.doorbellSpeaker(appConfig, entities) else null
            val doorbellReplyScript = if (isFrontDoor) com.houseconsole.app.core.EntityResolver.doorbellReplyScript(appConfig, entities) else null
            val broadcastScript = if (isFrontDoor) com.houseconsole.app.core.EntityResolver.broadcastScript(appConfig, entities) else null
            val quickReplies = if (isFrontDoor) com.houseconsole.app.core.EntityResolver.doorbellQuickReplies(appConfig) else emptyList()
            val replyTargetLabel = when {
                !isFrontDoor -> null
                doorbellReplyScript != null -> entities[doorbellReplyScript]?.name ?: "Doorbell Script"
                doorbellSpeaker != null -> doorbellSpeaker.name
                broadcastScript != null -> "House Speakers"
                else -> "Wall Tablet"
            }
            val allowDoorbellControls = !guestState.active && activeAccessPolicy == null && !forcedKidMode
            val nowZoned = java.time.ZonedDateTime.now(homeZone)
            val quietHour = nowZoned.hour >= 22 || nowZoned.hour < 7
            val napActive = com.houseconsole.app.core.LifeEventModesEngine.activeModes(appConfig, System.currentTimeMillis())
                .any { it.kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_NAP }
            val ringSoundOk = appConfig.entities.doorbellRingSound && !(appConfig.entities.whisperNightMode && (quietHour || napActive))
            com.houseconsole.app.ui.CameraSheet(
                name = name,
                entityId = id,
                still = { e -> app.ha.cameraStill(e) },
                streamUrl = { e -> app.ha.cameraStreamUrl(e) },
                ha = app.ha,
                isDoorbell = isFrontDoor,
                doorbellAlert = doorbellPopup && isFrontDoor,
                doorbellTwoWayEnabled = appConfig.entities.doorbellTwoWayTalk && allowDoorbellControls,
                doorbellAutoUnmuteOnAnswer = appConfig.entities.doorbellAutoUnmuteOnAnswer,
                doorbellRingSound = ringSoundOk,
                doorbellAutoDismissSec = appConfig.entities.doorbellAutoDismissSec,
                doorLocked = doorLocked,
                onDoorLockToggle = if (isFrontDoor && primaryLock != null && allowDoorbellControls) { lock ->
                    scope.launch { runCatching { app.ha.callService("lock", if (lock) "lock" else "unlock", primaryLock.id) } }
                } else null,
                porchLight = porchLight,
                onPorchLightToggle = if (porchLight != null && allowDoorbellControls) ({
                    runHa("porch light") { app.ha.callService("light", "toggle", porchLight.id) }
                }) else null,
                quickReplies = if (allowDoorbellControls) quickReplies else emptyList(),
                replyTargetLabel = if (allowDoorbellControls) replyTargetLabel else null,
                onSendQuickReply = if (isFrontDoor && allowDoorbellControls) ({ msg ->
                    val ttsId = com.houseconsole.app.core.EntityResolver.primaryTtsEntity(entities)?.id
                    when {
                        doorbellReplyScript != null -> app.ha.service(
                            "script",
                            doorbellReplyScript.removePrefix("script."),
                            kotlinx.serialization.json.JsonObject(mapOf("message" to kotlinx.serialization.json.JsonPrimitive(msg))),
                        )
                        doorbellSpeaker != null -> app.ha.speakTts(listOf(doorbellSpeaker.id), msg, ttsId)
                        broadcastScript != null -> app.ha.service(
                            "script",
                            broadcastScript.removePrefix("script."),
                            kotlinx.serialization.json.JsonObject(mapOf("message" to kotlinx.serialization.json.JsonPrimitive(msg))),
                        )
                        else -> fireIntercomEvent("devices", msg)
                    }
                }) else null,
                onSendVoiceReply = if (isFrontDoor && allowDoorbellControls) ({ bytes ->
                    val mediaId = app.ha.uploadLocalMedia("doorbell_reply_${System.currentTimeMillis()}.m4a", bytes, "audio/mp4")
                    if (doorbellSpeaker != null) {
                        app.ha.playMediaAnnounce(listOf(doorbellSpeaker.id), mediaId, "audio/mp4")
                    } else {
                        val allSpeakers = com.houseconsole.app.core.EntityResolver.intercomSpeakers(appConfig, entities).map { it.id }
                        runCatching { fireIntercomEvent("all", "Doorbell voice reply", mediaId) }
                        if (allSpeakers.isNotEmpty()) app.ha.playMediaAnnounce(allSpeakers, mediaId, "audio/mp4")
                    }
                }) else null,
                onEditDoorbellSettings = if (isFrontDoor && allowDoorbellControls) ({ openDoorbellSettings = true }) else null,
                onDescribeWithAi = if (gemmaVisionReady) ({
                    runCatching {
                        val bytes = app.ha.cameraStill(id)
                        app.gemma.describeCameraSnapshot(name, bytes, isDoorbell = isFrontDoor).getOrThrow()
                    }
                }) else null,
                onAskWithAi = if (gemmaVisionReady) ({ q ->
                    runCatching {
                        val bytes = app.ha.cameraStill(id)
                        app.gemma.describeCameraSnapshot(name, bytes, isDoorbell = isFrontDoor, question = q).getOrThrow()
                    }
                }) else null,
                autoDescribeOnOpen = gemmaVisionReady && gemmaCfg.autoDescribeDoorbell,
            ) {
                openCamera = null
                doorbellPopup = false
            }
        }
        openCover?.let { id ->
            entities[id]?.let { e ->
                com.houseconsole.app.ui.CoverSheet(
                    e = e,
                    act = covers,
                    onCreatePromise = { ent -> promisePreselect = ent; openPromiseDialog = true },
                ) { openCover = null }
            }
        }
        openClimate?.let { id ->
            entities[id]?.let { e ->
                val activeOv = com.houseconsole.app.core.ClimateIntelligence.activeOverrideFor(
                    e.id,
                    appConfig.entities.climateOverrides,
                    System.currentTimeMillis(),
                )
                com.houseconsole.app.ui.ClimateSheet(
                    e = e,
                    entities = entities,
                    act = climate,
                    error = climateError,
                    history = { ids, a, b -> app.ha.history(ids, a, b) },
                    activeOverride = activeOv,
                    onStartOverride = { kind, mins -> startClimateOverride(e, kind, mins) },
                    onExtendOverride = { addMin -> extendClimateOverride(e.id, addMin) },
                    onCancelOverride = { cancelClimateOverride(e.id) },
                ) { openClimate = null; climateError = null }
            }
        }
        openVacuum?.let { id -> entities[id]?.let { e -> com.houseconsole.app.ui.VacuumSheet(e, appliances) { openVacuum = null } } }
        openMedia?.let { id ->
            entities[id]?.let { e ->
                val targets = remember(e.id, entities) {
                    com.houseconsole.app.core.ChoreographyEngine.discoverHandoffTargets(entities, excludeId = e.id)
                }
                com.houseconsole.app.ui.MediaSheet(
                    e = e,
                    act = media,
                    image = { p -> app.ha.proxyImage(p) },
                    handoffTargets = targets,
                    onHandoff = { target -> handoffAudio(e.id, target.id) },
                ) { openMedia = null }
            }
        }
        if (openAlarm) {
            com.houseconsole.app.core.EntityResolver.primaryAlarm(entities)?.let { alarm ->
                com.houseconsole.app.ui.AlarmPanelDialog(
                    alarm = alarm,
                    onAction = { svc, code ->
                        runHa("alarm $svc") {
                            val data = if (!code.isNullOrBlank()) {
                                kotlinx.serialization.json.JsonObject(mapOf("code" to kotlinx.serialization.json.JsonPrimitive(code)))
                            } else kotlinx.serialization.json.JsonObject(emptyMap())
                            app.ha.callService("alarm_control_panel", svc, alarm.id, data)
                        }
                    },
                    onClose = { openAlarm = false },
                )
            } ?: run { openAlarm = false }
        }
        if (openSearch) {
            com.houseconsole.app.ui.QuickSearchDialog(
                areas = summaries,
                entities = entities,
                onOpenArea = { areaId -> navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = areaId) },
                onToggleEntity = { e ->
                    runHa("toggle ${e.name}") {
                        if (e.domain == "lock") {
                            app.ha.callService("lock", if (e.state == "locked") "unlock" else "lock", e.id)
                        } else {
                            app.ha.callService(e.domain, "toggle", e.id)
                        }
                    }
                },
                onTriggerSceneOrScript = { e -> triggerSceneOrScriptWithUndo(e) },
                onOpenClimate = { openClimate = it },
                onOpenCover = { openCover = it },
                onOpenMedia = { openMedia = it },
                onOpenVacuum = { openVacuum = it },
                onOpenCamera = { id, name -> openCamera = id to name },
                onOpenHistory = { openHistory = it },
                onAskAssist = if (activeAccessPolicy == null && !forcedKidMode && !guestState.active) ({ prompt -> app.ha.runAssist(prompt) }) else null,
                onAskGemma = if (gemmaSearchReady && activeAccessPolicy == null && !forcedKidMode && !guestState.active) ({ prompt ->
                    app.gemma.askHouseWithAi(prompt, entities, areas, areaOf, appConfig)
                }) else null,
                onRunAiAction = { call ->
                    runHa(call.entityId) { app.ha.executeServiceCalls(listOf(call)) }
                },
                areaOf = areaOf,
                onRunCompoundPlan = if (activeAccessPolicy == null && !forcedKidMode && !guestState.active) ({ plan ->
                    executeCompoundPlan(plan)
                }) else null,
                onSaveCompoundAsFlow = if (activeAccessPolicy == null && !forcedKidMode && !guestState.active) ({ plan ->
                    val firstDirect = plan.steps.singleOrNull()
                    val targetCall = when (firstDirect) {
                        is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.DirectServiceStep -> firstDirect.calls.firstOrNull()
                        is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.MoodPaintStep -> firstDirect.calls.firstOrNull()
                        is com.houseconsole.app.core.CompoundConciergeEngine.ConciergeStep.ClimateOverrideStep -> com.houseconsole.app.core.ServiceCallSpec("climate", "turn_on", firstDirect.entityId)
                        else -> null
                    }
                    if (plan.steps.size != 1 || targetCall == null) {
                        actionError = "Multi-step or unsupported plans can't be saved as a single flow."
                    } else {
                        val actionKind = when (targetCall.service) { "turn_off" -> "turn_off"; "close_cover" -> "close_cover"; "open_cover" -> "open_cover"; "set_temperature", "set_hvac_mode" -> "set_climate"; else -> "turn_on" }
                        assistant.saveFlow(com.houseconsole.app.core.HouseFlow("compound_${System.currentTimeMillis()}", plan.rawQuery.trim().replaceFirstChar { it.uppercase() }.take(48), true, "anyone_home", actionKind, targetCall.entityId), mirrorToHa = false)
                    }
                }) else null,
                onClose = { openSearch = false },
            )
        }
        openHistory?.let { ent ->
            com.houseconsole.app.ui.EntityHistoryDialog(
                entity = ent,
                loadHistory = { ids, a, b -> app.ha.history(ids, a, b) },
                onClose = { openHistory = null },
            )
        }
        if (openCustomizeOverview) {
            val activeKeysNow = remember(entities, appConfig, vacationActive, careHomeGlances, canUse3d, haNotifications, nowFeed, oneButton, scrapbookEntries) {
                val onVac = com.houseconsole.app.core.EntityResolver.vacationStatus(appConfig, entities, simulatorActive = vacationActive).active
                buildSet {
                    if (!onVac) add("predictive_actions")
                    add("favorites"); add("right_now"); add("notes"); add("broadcast"); add("life_modes"); add("fridge_board")
                    if (careHomeGlances.isNotEmpty() && !forcedKidMode) add("care_home")
                    if (canUse3d) add("house_3d")
                    if (entities.values.any { it.domain == "media_player" && it.state == "playing" }) add("now_playing")
                    if (com.houseconsole.app.core.EntityResolver.people(entities).isNotEmpty()) add("presence")
                    if (com.houseconsole.app.ui.discoverScenesAndScripts(entities).isNotEmpty() || appConfig.entities.savedScenes.isNotEmpty()) add("scenes")
                    if (com.houseconsole.app.core.EntityResolver.calendars(entities).isNotEmpty()) add("agenda")
                    if (com.houseconsole.app.ui.hasEnergyData(entities)) add("power")
                    if (com.houseconsole.app.core.EntityResolver.activeVehicles(appConfig, entities).isNotEmpty()) add("vehicle")
                    if (com.houseconsole.app.ui.hasAirQualityData(entities)) add("air")
                    if (com.houseconsole.app.core.EntityResolver.primaryLock(appConfig, entities) != null || com.houseconsole.app.core.EntityResolver.cameras(entities).isNotEmpty()) add("security")
                    if (scrapbookEntries.isNotEmpty()) add("snapshots")
                    if (haNotifications.isNotEmpty()) add("notifications")
                    if (!onVac && nowFeed.isNotEmpty()) add("now_feed")
                    if (!onVac && oneButton != null) add("one_button")
                    if (appConfig.entities.batons.batons.isNotEmpty()) add("pass_baton")
                    if (appConfig.entities.petGuardian.enabled) add("pet_guardian")
                    if (appConfig.entities.kidRoutines.isNotEmpty()) add("kid_routines")
                    if (appConfig.entities.sharedLiving.enabled) add("shared_appliances")
                }
            }
            com.houseconsole.app.ui.OverviewCustomizeDialog(
                initial = overviewLayout,
                activeKeys = activeKeysNow,
                showAwayToggle = true,
                onSave = { updated ->
                    overviewLayout = updated
                    overviewLayoutStore.save(updated)
                },
                onClose = { openCustomizeOverview = false },
            )
        }
        if (openAddOverviewCard) {
            com.houseconsole.app.ui.AddOverviewCardSheet(
                layout = overviewLayout,
                onToggleVisible = { cardKey ->
                    val nextHidden = if (cardKey in overviewLayout.hidden) overviewLayout.hidden - cardKey else overviewLayout.hidden + cardKey
                    val next = overviewLayout.copy(hidden = nextHidden)
                    overviewLayout = next
                    overviewLayoutStore.save(next)
                },
                onReset = {
                    val next = com.houseconsole.app.ui.OverviewLayout()
                    overviewLayout = next
                    overviewLayoutStore.save(next)
                },
                onClose = { openAddOverviewCard = false },
            )
        }
        if (openCustomizeMenu) {
            com.houseconsole.app.ui.MenuOrderDialog(
                initial = navTabOrder,
                initialHidden = navHiddenTabs,
                onSave = { updatedOrder, updatedHidden ->
                    navTabOrder = updatedOrder
                    navHiddenTabs = updatedHidden
                    navMenuOrderStore.save(updatedOrder)
                    navMenuOrderStore.saveHidden(updatedHidden)
                    if (tab != com.houseconsole.app.ui.Tab.Overview && tab in updatedHidden) {
                        tab = com.houseconsole.app.ui.Tab.Overview
                    }
                },
                onClose = { openCustomizeMenu = false },
            )
        }
        captureMoodReq?.let { req ->
            com.houseconsole.app.ui.CaptureMoodDialog(
                scopeLabel = req.scopeLabel,
                areaId = req.areaId,
                candidates = req.candidates,
                existingScene = req.existing,
                onSave = { scene -> upsertSavedMood(scene) },
                onDelete = req.existing?.let { ex -> { id -> deleteSavedMood(id) } },
                onClose = { captureMoodReq = null },
            )
        }
        manageMood?.let { mood ->
            com.houseconsole.app.ui.ManageMoodDialog(
                mood = mood,
                onOverwriteNow = {
                    val fresh = com.houseconsole.app.core.SceneSnapshotter.captureAll(mood.states.mapNotNull { entities[it.entityId] })
                    if (fresh.isNotEmpty()) {
                        upsertSavedMood(mood.copy(states = fresh, createdAt = System.currentTimeMillis()))
                    }
                },
                onEdit = {
                    val cands = if (mood.areaId != null) {
                        areaOf.filterValues { it == mood.areaId }.keys.mapNotNull { entities[it] }
                    } else {
                        entities.values.filter { it.domain in com.houseconsole.app.core.SceneSnapshotter.MOOD_DOMAINS && it.available }
                    }
                    captureMoodReq = CaptureMoodReq(
                        scopeLabel = mood.areaName ?: homeName,
                        areaId = mood.areaId,
                        candidates = cands,
                        existing = mood,
                    )
                },
                onDelete = { deleteSavedMood(mood.id) },
                onClose = { manageMood = null },
            )
        }
        if (openDoorbellSettings) {
            com.houseconsole.app.ui.DoorbellQuickReplyEditorDialog(
                initialConfig = appConfig.entities,
                entities = entities,
                onSave = { updated -> saveAndSyncEntityConfig(updated) },
                onClose = { openDoorbellSettings = false },
            )
        }
        if (chameleonState.isVeiled) {
            val wxSummary = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(appConfig, entities)?.let { c ->
                "${com.houseconsole.app.core.HouseUnits.formatCanonicalTempC(c, unitPrefs, decimals = 0)} outside"
            }
            com.houseconsole.app.ui.ChameleonVeilOverlay(
                homeName = com.houseconsole.app.core.EntityResolver.homeName(appConfig, entities),
                reason = chameleonState.reason,
                weatherSummary = wxSummary,
                onUnlock = { chameleonOwnerUnlockMs = System.currentTimeMillis() },
            )
        }
        if (openPromiseDialog) {
            com.houseconsole.app.ui.CreatePromiseDialog(
                preselected = promisePreselect,
                entities = entities,
                onSave = { p -> saveAndSyncEntityConfig(appConfig.entities.copy(promises = appConfig.entities.promises + p)) },
                onClose = { openPromiseDialog = false; promisePreselect = null },
            )
        }
        if (showGuestSetup) {
            com.houseconsole.app.ui.GuestModeSetupDialog(
                initial = guestState,
                summaries = summaries,
                onSave = { next, newPin ->
                    val saved = guestStore.save(next, newPin)
                    guestState = saved
                    if (next.wifiSsid.isNotBlank() || next.wifiPassword.isNotBlank() || next.welcomeNote.isNotBlank()) {
                        val stay = appConfig.entities.guestStay
                        saveAndSyncEntityConfig(
                            appConfig.entities.copy(
                                guestStay = stay.copy(
                                    wifiSsid = next.wifiSsid.ifBlank { stay.wifiSsid },
                                    wifiPassword = next.wifiPassword.ifBlank { stay.wifiPassword },
                                    emergencyContacts = next.welcomeNote.ifBlank { stay.emergencyContacts },
                                ),
                            ),
                        )
                    }
                    if (saved.active) {
                        settingsOpen.value = false
                        ambientActive.value = false
                        ambientPreview.value = false
                        openCamera = null
                        openCameraWall = false
                        full3d = false
                    }
                },
                onOpenWelcomePack = if (isHaAdmin && !forcedKidMode) ({ openGuestWelcomePack = true }) else null,
                entities = entities,
                areaOf = areaOf,
                homeName = homeName,
                haUrl = appConfig.haLocalUrl.ifBlank { appConfig.haRemoteUrl },
                onCreateGuestPass = if (isHaAdmin && !forcedKidMode) ({ policy, _ ->
                    val kept = appConfig.entities.userAccessPolicies.filterNot { it.displayName.equals(policy.displayName, ignoreCase = true) }
                    saveAndSyncEntityConfig(appConfig.entities.copy(userAccessPolicies = kept + policy))
                }) else null,
                onClose = { showGuestSetup = false },
            )
        }
        val brainStatusText = when {
            brainStatus.active -> "● This device is the active house brain"
            brainStatus.otherName != null -> "● House brain running on ${brainStatus.otherName}"
            brainStatus.thisDevice -> "Starting… (another brain may be active)"
            else -> "○ No house brain running — suggestions only appear while the app is open"
        }
        if (openAssistant) {
            val recentBrainCount = remember(brainLogs) {
                val cutoff = System.currentTimeMillis() - 86_400_000L
                brainLogs.count { it.ts >= cutoff && com.houseconsole.app.assistant.BrainLogSync.isBrainAction(it) }
            }
            com.houseconsole.app.ui.AssistantSettingsDialog(
                people = if (wallLikeDisplay) emptyList() else com.houseconsole.app.core.EntityResolver.people(entities),
                areas = areas,
                ownerId = if (wallLikeDisplay) null else ownerSel,
                kidMode = kidMode,
                brainEnabled = brainOn,
                brainStatus = brainStatusText,
                notifyPhones = appConfig.entities.notifyPhones,
                rhythmAlerts = appConfig.entities.rhythmAlerts,
                wellbeingAreas = appConfig.entities.wellbeingAreas,
                wellbeingByHour = appConfig.entities.wellbeingByHour,
                preCoolHotTempC = appConfig.entities.preCoolHotTempC,
                circadian = appConfig.entities.circadian,
                vacation = appConfig.entities.vacation,
                autonomy = appConfig.entities.autonomy,
                onOwner = { assistant.setOwner(it); ownerSel = it },
                onKidMode = { on -> assistant.setKidMode(on); kidMode = on },
                onBrain = { on -> assistant.setBrainEnabled(on); brainOn = on },
                onNotifyPhones = { assistant.setNotifyPhones(it) },
                onRhythmAlerts = { assistant.setRhythmAlerts(it) },
                onWellbeing = { ids, h -> assistant.setWellbeing(ids, h) },
                onPreCoolHotTemp = { assistant.setPreCoolHotTemp(it) },
                onCircadian = { assistant.setCircadian(it) },
                onRunTuckIn = if (activeAccessPolicy == null && !forcedKidMode) ({
                    val tuck = com.houseconsole.app.core.CircadianTuckInEngine.buildTuckInPlan(appConfig, entities, areas, areaOf)
                    if (tuck.calls.isNotEmpty()) {
                        recordUndo("House Tuck-In (${tuck.calls.size} actions)", tuck.calls.mapNotNull { entities[it.entityId] })
                        runHa("House Tuck-In") { app.ha.executeServiceCalls(tuck.calls) }
                    }
                }) else null,
                onVacation = { assistant.setVacation(it) },
                onAutonomy = { key, lv -> assistant.setAutonomy(key, lv) },
                onOpenRhythm = { openRhythm = true },
                onOpenAdmin = { openAdmin = true },
                onOpenDigest = { openDigest = true },
                onOpenHealth = { openHealth = true },
                onOpenVacationSchedule = { openVacationSchedule = true },
                onOpenBrainLog = { openBrainLog = true },
                recentBrainCount = recentBrainCount,
                onClose = { openAssistant = false },
            )
        }
        if (openBrainLog) {
            com.houseconsole.app.ui.BrainActivityLogDialog(
                entries = brainLogs,
                brainStatus = brainStatusText,
                areas = areas,
                areaOf = areaOf,
                has3d = canUse3d,
                currencySymbol = appConfig.entities.tariff.currencySymbol,
                onRefresh = { assistant.refreshBrainLog() },
                onUndo = { calls, label ->
                    runHa("undo $label") { app.ha.executeServiceCalls(calls, recordHabit = false) }
                },
                onShowIn3d = { areaId, banner ->
                    if (canUse3d) {
                        swoopRoomId = areaId
                        swoopBanner = banner
                        full3d = true
                    }
                },
                onOpenRules = if (!openAssistant) ({ openBrainLog = false; openAssistant = true }) else null,
                onClose = { openBrainLog = false },
            )
        }
        if (openVacationSchedule) {
            com.houseconsole.app.ui.VacationScheduleDialog(
                config = appConfig,
                vacationConfig = appConfig.entities.vacation,
                vacationSimulating = vacationActive,
                history = vacationHistory,
                historyRefreshing = vacationHistoryRefreshing,
                entities = entities,
                areas = areas,
                areaOf = areaOf,
                homeZone = homeZone,
                onUpdateVacation = { assistant.setVacation(it) },
                onRefreshHistory = { assistant.refreshVacationHistory(force = true) },
                onToggleHaEntity = { id, turnOn ->
                    val domain = id.substringBefore('.')
                    runHa(if (turnOn) "turn on vacation mode" else "turn off vacation mode") {
                        app.ha.callService(domain, if (turnOn) "turn_on" else "turn_off", id)
                    }
                },
                onOpenSecurity = if (tab != com.houseconsole.app.ui.Tab.Security) {
                    { navigateTo(com.houseconsole.app.ui.Tab.Security) }
                } else null,
                onDismiss = { openVacationSchedule = false },
            )
        }
        if (openHealth) {
            val healthAnoms = remember(appConfig, entities, homeZone) {
                com.houseconsole.app.core.ApplianceAnomalyEngine.detect(appConfig, entities, zoneId = homeZone)
            }
            com.houseconsole.app.ui.HomeHealthDialog(
                report = healthReport,
                anomalies = healthAnoms,
                onInstallUpdate = { id -> runHa("install update $id") { app.ha.callService("update", "install", id) } },
                onSetBatteryType = { id, type -> assistant.setBatteryType(id, type) },
                onClose = { openHealth = false },
            )
        }
        if (openTimers) {
            com.houseconsole.app.ui.TimersAlarmsDialog(
                timers = sharedTimers,
                alarms = localAlarms,
                onStartTimer = { lbl, durSec ->
                    val tm = com.houseconsole.app.core.SharedTimer(
                        id = "tm_${System.currentTimeMillis()}",
                        label = lbl,
                        durationSec = durSec,
                        endEpochMs = System.currentTimeMillis() + durSec * 1000L,
                        createdBy = android.os.Build.MODEL,
                    )
                    saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.dismissed } + tm))
                },
                onPauseResumeTimer = { tid ->
                    val now = System.currentTimeMillis()
                    val next = sharedTimers.map { tm ->
                        if (tm.id != tid) tm
                        else if (tm.isPaused) tm.copy(endEpochMs = now + tm.pausedRemainingSec * 1000L, pausedRemainingSec = 0)
                        else tm.copy(endEpochMs = 0L, pausedRemainingSec = tm.remainingSec(now).coerceAtLeast(1))
                    }
                    saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = next))
                },
                onAddMinuteTimer = { tid ->
                    val now = System.currentTimeMillis()
                    val next = sharedTimers.map { tm ->
                        if (tm.id != tid) tm
                        else if (tm.isPaused) tm.copy(pausedRemainingSec = tm.pausedRemainingSec + 60, durationSec = tm.durationSec + 60)
                        else tm.copy(endEpochMs = maxOf(tm.endEpochMs, now) + 60_000L, durationSec = tm.durationSec + 60, dismissed = false)
                    }
                    saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = next))
                },
                onDeleteTimer = { tid ->
                    saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.id == tid }))
                },
                onSaveAlarms = { next -> app.kioskPrefs.setAlarms(next) },
                onClose = { openTimers = false },
            )
        }
        if (openMediaLibrary) {
            com.houseconsole.app.ui.MediaLibraryDialog(
                entities = entities,
                initialPlayerId = browseLibraryPlayerId,
                ha = app.ha,
                proxyArt = { p -> app.ha.proxyImage(p) },
                onClose = { openMediaLibrary = false },
            )
        }
        if (openRhythm) {
            val z = homeZone
            com.houseconsole.app.ui.FamilyRhythmDialog(
                rhythms = rhythms,
                wake = assistant.memory.typicalWake(z)?.let { com.houseconsole.app.assistant.formatMinute(it.minuteOfDay) },
                bed = assistant.memory.typicalBedtime(z)?.let { com.houseconsole.app.assistant.formatMinute(it.minuteOfDay) },
                onClose = { openRhythm = false },
            )
        }
        if (openAdmin) {
            com.houseconsole.app.ui.HomeAdminDialog(
                tasks = appConfig.entities.maintenanceTasks,
                acHours = assistant.acHours(),
                lowBatteries = com.houseconsole.app.assistant.HomeAdmin.lowBatteries(entities),
                onDone = { assistant.markMaintenanceDone(it) },
                onRemove = { assistant.removeMaintenanceTask(it) },
                onAdd = { title, days -> assistant.addMaintenanceTask(title, days) },
                onClose = { openAdmin = false },
            )
        }
        if (openDigest) {
            val d = weeklyDigest ?: com.houseconsole.app.assistant.WeeklyDigest.build(
                assistant.logEntries(), emptyList(), java.time.ZonedDateTime.now(), appConfig.entities.tariff.currencySymbol,
            )
            com.houseconsole.app.ui.WeeklyDigestDialog(d) { openDigest = false }
        }

        // Global overlays: Incoming Intercom Banner / Welcome Home Note (top) and 6-Second Undo Bar (bottom)
        val overlayNavBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Box(Modifier.fillMaxSize()) {
            com.houseconsole.app.ui.WelcomeHomeNoteBanner(
                note = welcomeNote,
                onDismiss = { welcomeNote = null },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            )
            com.houseconsole.app.ui.IncomingIntercomBanner(
                event = incomingIntercom,
                onReplay = { ev -> playIncomingIntercom(ev, forceSpeakText = true) },
                onQuickReply = { reply ->
                    runHa("intercom reply") {
                        sendIntercomText(com.houseconsole.app.ui.IntercomTarget("devices", "Wall Tablet", isDeviceOnly = true), reply)
                    }
                },
                onDismiss = {
                    intercomPlayer.stopAudio()
                    incomingIntercom = null
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            )
            com.houseconsole.app.ui.IncomingFamilyMessageBanner(
                message = if (incomingIntercom == null) incomingFamilyMessage else null,
                onOpenChat = { msg ->
                    val peer = com.houseconsole.app.family.FamilyMessaging.peerIdFor(msg, familySenderId)
                    incomingFamilyMessage = null
                    pendingFamilyChatPeerId = peer
                    navigateTo(com.houseconsole.app.ui.Tab.Family)
                },
                onQuickReply = { msg, reply ->
                    val peer = com.houseconsole.app.family.FamilyMessaging.peerIdFor(msg, familySenderId)
                    val peerName = when (peer) {
                        com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID -> "Family Chat"
                        com.houseconsole.app.family.FamilyMessaging.HOME_ID -> "Home Tablet"
                        else -> entities[peer]?.name ?: msg.senderName
                    }
                    incomingFamilyMessage = null
                    com.houseconsole.app.ui.FamilyChatReadStore.markRead(this@MainActivity, msg.threadKey(), msg.ts)
                    familyReadByThread = familyReadByThread + (msg.threadKey() to maxOf(familyReadByThread[msg.threadKey()] ?: 0L, msg.ts))
                    runHa("reply to $peerName") {
                        app.ha.sendFamilyMessage(
                            senderPersonId = familySenderId,
                            senderName = familySenderName,
                            senderDeviceId = deviceId,
                            recipientPersonId = peer,
                            recipientName = peerName,
                            text = reply,
                        )
                    }
                },
                onDismiss = {
                    if (bannerVoicePlayingId == incomingFamilyMessage?.id) {
                        intercomPlayer.stopAudio()
                        bannerVoicePlayingId = null
                    }
                    incomingFamilyMessage = null
                },
                onPlayVoice = { msg -> playFamilyVoiceNote(msg, withChime = false) },
                isPlayingVoice = incomingFamilyMessage?.id != null && bannerVoicePlayingId == incomingFamilyMessage?.id,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 12.dp, start = 16.dp, end = 16.dp),
            )
            if (!full3d) {
                com.houseconsole.app.ui.UndoFloatingBar(
                    action = pendingUndo,
                    onUndo = { act ->
                        pendingUndo = null
                        val calls = com.houseconsole.app.core.SceneSnapshotter.buildRestoreCalls(act.states)
                        runHa("undo ${act.message}") { app.ha.executeServiceCalls(calls, recordHabit = false) }
                    },
                    onDismiss = { pendingUndo = null },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = overlayNavBottom + if (isTabletMode) 20.dp else 14.dp,
                        ),
                )
            }
        }

        val activeEmergency = remember(entities, areas, areaOf, appConfig) {
            com.houseconsole.app.core.HouseholdMagic.detectEmergency(entities, appConfig, areas, areaOf)
        }
        val canRunEmergencyControls = !guestState.active && activeAccessPolicy == null && !forcedKidMode
        if (activeEmergency != null && activeEmergency.id != acknowledgedEmergencyId) {
            com.houseconsole.app.ui.EmergencyOverlayDialog(
                emergency = activeEmergency,
                has3d = canUse3d,
                onRunEmergencyActions = if (canRunEmergencyControls) ({
                    runHa("emergency choreography") { app.ha.executeServiceCalls(activeEmergency.emergencyCalls) }
                    acknowledgedEmergencyId = activeEmergency.id
                }) else null,
                onOpenRoom = if (canRunEmergencyControls) ({ areaId ->
                    acknowledgedEmergencyId = activeEmergency.id
                    navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = areaId)
                }) else null,
                onShowIn3d = if (canUse3d) ({ areaId ->
                    acknowledgedEmergencyId = activeEmergency.id
                    if (areaId != null) {
                        swoopRoomId = areaId
                        swoopBanner = "${activeEmergency.title}${activeEmergency.areaName?.let { " · $it" }.orEmpty()}"
                    }
                    full3d = true
                }) else null,
                onDismiss = { acknowledgedEmergencyId = activeEmergency.id },
            )
        }
        if (guestState.active) {
            val guestTemp = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(appConfig, entities)?.let {
                com.houseconsole.app.core.HouseUnits.formatEntityTemp(
                    it,
                    com.houseconsole.app.core.EntityResolver.currentWeatherTempUnit(appConfig, entities),
                    unitPrefs,
                    decimals = 0,
                    includeUnit = false,
                )
            } ?: "—"
            com.houseconsole.app.ui.GuestModeOverlay(
                state = guestState,
                homeName = homeName,
                weatherTemp = guestTemp,
                summaries = summaries,
                entities = entities,
                areaOf = areaOf,
                onVerifyPin = { candidate -> guestStore.verifyPin(candidate) },
                onToggleAreaLights = { s ->
                    val off = s.lightsOn > 0
                    val ids = if (off) s.lightIds.filter { entities[it]?.on == true } else s.lightIds
                    if (ids.isNotEmpty()) runHa("guest lights") { app.ha.callService("light", if (off) "turn_off" else "turn_on", ids) }
                },
                onClimateToggle = { c -> climate.toggle(c.id) },
                onExitGuestMode = {
                    val exited = guestStore.save(guestState.copy(active = false))
                    guestState = exited
                },
                onOpenWelcomePack = { openGuestWelcomePack = true },
            )
        }

        // #5 Adaptive Interface Mode overlay (Simple Companion & Senior High-Contrast Large)
        if (effectiveUiMode != com.houseconsole.app.core.AppConfig.UI_MODE_STANDARD &&
            !settingsOpen.value &&
            openArea == null &&
            !guestState.active &&
            !ambientActive.value &&
            !full3d
        ) {
            val adaptiveNowMs = com.houseconsole.app.ui.clockMinute()
            val adaptiveBatons = remember(appConfig, entities, homeZone, adaptiveNowMs / 60_000L) {
                com.houseconsole.app.core.HouseholdLivingEngine.evaluateBatons(appConfig, entities, adaptiveNowMs, zone = homeZone)
            }
            val adaptiveWeatherCond = com.houseconsole.app.core.EntityResolver.currentWeatherCondition(appConfig, entities)
            val adaptiveWeatherTemp = com.houseconsole.app.core.EntityResolver.currentWeatherTemp(appConfig, entities)
            val adaptiveEpoch = remember(effectiveUiMode) { com.houseconsole.app.ui.ViewEpoch(0, System.currentTimeMillis()) }
            androidx.compose.runtime.CompositionLocalProvider(com.houseconsole.app.ui.LocalViewEpoch provides adaptiveEpoch) {
            com.houseconsole.app.ui.AdaptiveHomeScreen(
                mode = effectiveUiMode,
                homeName = homeName,
                weatherCond = adaptiveWeatherCond,
                weatherTemp = adaptiveWeatherTemp,
                summaries = summaries,
                entities = entities,
                batonStatuses = adaptiveBatons,
                canSwitchBackToStandard = activeAccessPolicy?.uiMode.isNullOrBlank(),
                onSwitchToStandard = { app.config.update { it.copy(uiMode = com.houseconsole.app.core.AppConfig.UI_MODE_STANDARD) } },
                onToggleLightGroup = { s ->
                    val off = s.lightsOn > 0
                    val ids = if (off) s.lightIds.filter { entities[it]?.on == true } else s.lightIds
                    if (ids.isNotEmpty()) runHa("${s.area.name} lights") { app.ha.callService("light", if (off) "turn_off" else "turn_on", ids) }
                },
                onAllLightsOff = {
                    val lit = summaries.flatMap { it.lightIds }.distinct().filter { entities[it]?.on == true }
                    if (lit.isNotEmpty()) runHa("all lights off") { app.ha.callService("light", "turn_off", lit) }
                },
                onAllClimateOff = {
                    val active = entities.values.filter { it.domain == "climate" && it.available && it.state != "off" && !com.houseconsole.app.ui.ClimateRules.isVehicle(it.id) }
                    if (active.isNotEmpty()) runHa("all climate off") { app.ha.callService("climate", "turn_off", active.map { it.id }) }
                },
                onOpenArea = { areaId -> navigateTo(com.houseconsole.app.ui.Tab.Areas, newArea = areaId) },
                onOpenClimate = { cid -> openClimate = cid },
                onAdjustClimateTemp = { cid, nextTemp -> climate.setTemp(cid, nextTemp) },
                onToggleBaton = { bs -> toggleBatonStatus(bs) },
                onOpenPreFlight = { openPreFlightDialog = true },
                onOpenGuestGuide = { openGuestWelcomePack = true },
                onCallFamily = {
                    val alertMsg = "$familySenderName pressed Call Family — please check in."
                    scope.launch {
                        val eventOk = runCatching { fireIntercomEvent("all", alertMsg) }.isSuccess
                        val chatOk = runCatching { app.ha.sendFamilyMessage(familySenderId, familySenderName, deviceId, com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID, "Family Chat", alertMsg) }.isSuccess
                        actionError = if (eventOk || chatOk) "Family alert sent to everyone." else "Could not send family alert — check connection."
                    }
                },
                onOpenSettings = { navigateTo(tab, newSettings = true) },
            )
            }
        }
        val overlayActive = guestState.active || (effectiveUiMode != com.houseconsole.app.core.AppConfig.UI_MODE_STANDARD && !settingsOpen.value && openArea == null && !ambientActive.value && !full3d)
        if (overlayActive && (actionError != null || link != HaSocket.Link.Online)) {
            com.houseconsole.app.ui.OverlayStatusBanner(actionError, link != HaSocket.Link.Online) { actionError = null }
        }

        // #3 Life-Event Modes & Storm Survival Dialogs + #8 Mood Painter Dialog
        activateLifeModeKind?.let { kind ->
            com.houseconsole.app.ui.ActivateLifeModeDialog(
                kind = kind,
                areas = areas,
                onConfirm = { areaId, durationMin ->
                    activateLifeEventMode(kind, areaId, durationMin)
                    activateLifeModeKind = null
                },
                onClose = { activateLifeModeKind = null },
            )
        }
        if (showStormSurvivalDialog) {
            val dialogStorm = remember(appConfig, entities) {
                com.houseconsole.app.core.LifeEventModesEngine.evaluateStormSurvival(appConfig, entities)
            }
            com.houseconsole.app.ui.StormSurvivalDialog(
                status = dialogStorm,
                onShedSingle = { cand ->
                    entities[cand.entityId]?.let { recordUndo("Shed ${cand.name}", listOf(it)) }
                    runHa("shed ${cand.name}") { app.ha.executeServiceCalls(listOf(cand.shutoffCall)) }
                },
                onShedAllAndArm = {
                    activateLifeEventMode(com.houseconsole.app.core.LifeEventModesEngine.KIND_STORM_OUTAGE, "", 240)
                    showStormSurvivalDialog = false
                },
                onDisarm = {
                    appConfig.entities.lifeEventModes.activeModes
                        .firstOrNull { it.kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_STORM_OUTAGE }
                        ?.let { endLifeEventMode(it) }
                    showStormSurvivalDialog = false
                },
                onClose = { showStormSurvivalDialog = false },
            )
        }
        moodPainterAreaId?.let { aid ->
            val area = areas.firstOrNull { it.id == aid }
            if (area != null) {
                val roomEntIds = areaOf.filterValues { it == aid }.keys
                val roomLights = roomEntIds.mapNotNull { entities[it] }.filter { it.domain == "light" && it.available }
                val roomCovers = roomEntIds.mapNotNull { entities[it] }.filter {
                    it.domain == "cover" && it.available && !com.houseconsole.app.core.EntityResolver.isEvEntity(appConfig, it.id)
                }
                com.houseconsole.app.ui.MoodPainterDialog(
                    roomName = area.name,
                    lights = roomLights,
                    covers = roomCovers,
                    onApply = { palette, calls ->
                        val affected = calls.mapNotNull { entities[it.entityId] }.distinctBy { it.id }
                        if (affected.isNotEmpty()) recordUndo("Painted ${area.name} · ${palette.name}", affected)
                        if (calls.isNotEmpty()) {
                            runHa("paint ${area.name}") { app.ha.executeServiceCalls(calls) }
                        }
                        moodPainterAreaId = null
                    },
                    onClose = { moodPainterAreaId = null },
                )
            } else {
                moodPainterAreaId = null
            }
        }

        // #2–#10 Living Modes & Household Dialogs
        if (openLivingModesHub) {
            com.houseconsole.app.ui.LivingModesHubDialog(
                appConfig = appConfig,
                entities = entities,
                onUpdateAppConfig = { transform -> app.config.update(transform) },
                onSaveEntityConfig = { nextEc -> saveAndSyncEntityConfig(nextEc) },
                onOpenBatons = { openLivingModesHub = false; openBatonsDialog = true },
                onOpenHomeSwitcher = { openLivingModesHub = false; openHomeSwitcher = true },
                onOpenGuestPack = { openLivingModesHub = false; openGuestWelcomePack = true },
                onOpenPreFlight = { openLivingModesHub = false; openPreFlightDialog = true },
                areas = rawAreas,
                haAccounts = haAccounts,
                onClose = { openLivingModesHub = false },
            )
        }
        if (openBatonsDialog) {
            com.houseconsole.app.ui.BatonManagerDialog(
                config = appConfig.entities.batons,
                onSave = { nextBatons ->
                    saveAndSyncEntityConfig(appConfig.entities.copy(batons = nextBatons))
                    openBatonsDialog = false
                },
                onClose = { openBatonsDialog = false },
            )
        }
        if (openPreFlightDialog) {
            val pfNowMs = com.houseconsole.app.ui.clockMinute()
            val pfRain = com.houseconsole.app.ui.rainWarning(weatherFacts, entities) != null
            val pfReport = remember(appConfig, entities, areaOf, pfRain, pfNowMs / 60_000L) {
                com.houseconsole.app.core.HouseholdLivingEngine.evaluatePreFlightCheck(
                    config = appConfig,
                    entities = entities,
                    areaOf = areaOf,
                    rainSoon = pfRain,
                    nowMs = pfNowMs,
                )
            }
            val pfArrival = remember(appConfig, entities, pfNowMs / 60_000L) {
                com.houseconsole.app.core.HouseholdLivingEngine.buildArrivalChoreography(
                    config = appConfig,
                    entities = entities,
                    isFirstHome = true,
                    hourOfDay = java.time.ZonedDateTime.now().hour,
                )
            }
            com.houseconsole.app.ui.PreFlightLeavingDialog(
                report = pfReport,
                arrivalPlan = pfArrival,
                onFixItem = { item ->
                    if (item.fixCalls.isNotEmpty()) {
                        val before = item.fixCalls.mapNotNull { entities[it.entityId] }
                        recordUndo(item.title, before)
                        runHa(item.title) { app.ha.executeServiceCalls(item.fixCalls) }
                    }
                },
                onFixAll = {
                    if (pfReport.allFixCalls.isNotEmpty()) {
                        val before = pfReport.allFixCalls.mapNotNull { entities[it.entityId] }.distinctBy { it.id }
                        recordUndo("Leaving (${pfReport.allFixCalls.size} actions)", before)
                        openPreFlightDialog = false
                        scope.launch { activeSweepReceipt = com.houseconsole.app.core.SafetyAndTruthHelpers.executeSweepWithReceipt(app.ha, "Leaving", entities, pfReport.allFixCalls) }
                    }
                },
                onTestArrival = {
                    if (pfArrival.calls.isNotEmpty()) {
                        runHa(pfArrival.label) { app.ha.executeServiceCalls(pfArrival.calls) }
                    }
                },
                onClose = { openPreFlightDialog = false },
            )
        }
        val comingResponder = remember(familyMessages) { com.houseconsole.app.core.HouseholdDFeatures.activeResponderName(familyMessages) }
        com.houseconsole.app.ui.PartDOverlayDialogs(
            comingResponder?.takeIf { it != dismissedComingName }, { dismissedComingName = comingResponder }, activeSweepReceipt,
            { r -> scope.launch { activeSweepReceipt = com.houseconsole.app.core.SafetyAndTruthHelpers.executeSweepWithReceipt(app.ha, "${activeSweepReceipt?.title ?: "Sweep"} Retry", entities, r) } },
            { activeSweepReceipt = null }, explainEntityId, entities, brainLogs, appConfig.entities.flows,
            { fid -> assistant.toggleFlow(fid, false) }, { explainEntityId = null }, pendingDoubleDoseBaton,
            { bs -> pendingDoubleDoseBaton = null; commitBatonToggle(bs) }, { pendingDoubleDoseBaton = null },
        )
        if (openHomeSwitcher) {
            com.houseconsole.app.ui.HomeSwitcherDialog(
                activeHomeId = appConfig.activeHomeId.ifBlank { "primary" },
                activeHomeName = homeName,
                savedHomes = appConfig.savedHomes,
                onSwitch = { prof -> switchHomeProfile(prof) },
                onAddHome = { prof, token ->
                    app.auth.saveHomeToken(prof.id, token)
                    app.config.update { cur -> cur.copy(savedHomes = cur.savedHomes.filterNot { it.id == prof.id } + prof) }
                    if (prof.role == "care") scope.launch { refreshCareHomeGlances() }
                },
                onDeleteHome = { pid ->
                    app.auth.deleteHomeToken(pid)
                    app.config.update { cur -> cur.copy(savedHomes = cur.savedHomes.filterNot { it.id == pid }) }
                    careHomeGlances = careHomeGlances.filterNot { it.profileId == pid }
                },
                onClose = { openHomeSwitcher = false },
            )
        }
        if (openGuestWelcomePack) {
            com.houseconsole.app.ui.GuestWelcomePackDialog(
                homeName = homeName,
                guestStay = appConfig.entities.guestStay,
                isAdmin = isHaAdmin && !guestState.active,
                onSave = { nextStay ->
                    saveAndSyncEntityConfig(appConfig.entities.copy(guestStay = nextStay))
                },
                onClose = { openGuestWelcomePack = false },
            )
        }

        androidx.activity.compose.BackHandler(ambientActive.value && !guestState.active) {
            lastTouchMs.value = System.currentTimeMillis()
            ambientPreview.value = false
            ambientActive.value = false
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = ambientActive.value && !guestState.active,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(450)),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(260)),
        ) {
            val ambientMotionLvl = com.houseconsole.app.ui.MotionLevel.resolve(appConfig.motionLevel, com.houseconsole.app.ui.rememberReducedMotion())
            val ambientReduced = ambientMotionLvl != com.houseconsole.app.ui.MotionLevel.FULL
            androidx.compose.runtime.CompositionLocalProvider(
                com.houseconsole.app.ui.LocalMotionLevel provides ambientMotionLvl,
                com.houseconsole.app.ui.LocalReducedMotion provides ambientReduced,
            ) {
            com.houseconsole.app.ui.AmbientDisplayOverlay(
                entities = entities,
                lightsOn = summaries.sumOf { it.lightsOn },
                rest = rest,
                online = online,
                onWake = {
                    lastTouchMs.value = System.currentTimeMillis()
                    ambientPreview.value = false
                    ambientActive.value = false
                },
                settings = ambientCfg,
                timers = sharedTimers,
                sunriseProgress = sunriseProgress,
                proxyArt = { p -> app.ha.proxyImage(p) },
                onMediaAction = { id, svc -> media.call(id, svc) },
                onChangeMode = { nextMode -> app.kioskPrefs.setAmbient(ambientCfg.copy(mode = nextMode)) },
                onOpenTimers = {
                    ambientPreview.value = false
                    ambientActive.value = false
                    openTimers = true
                },
                screenHealthCare = kioskActiveForAmbient && screenHealthActive,
                isPreview = ambientPreview.value,
            )
            }
        }
        if (!guestState.active) {
            com.houseconsole.app.ui.RingingAlertOverlay(
                ringingTimer = ringingTimer,
                ringingAlarm = ringingAlarm,
                onAddMinuteTimer = { tid ->
                    val now = System.currentTimeMillis()
                    saveAndSyncEntityConfig(
                        appConfig.entities.copy(
                            sharedTimers = sharedTimers.map { tm ->
                                if (tm.id == tid) tm.copy(endEpochMs = now + 60_000L, durationSec = tm.durationSec + 60, dismissed = false) else tm
                            },
                        ),
                    )
                },
                onDismissTimer = { tid ->
                    saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.id == tid }))
                },
                onSnoozeAlarm = { aid ->
                    com.houseconsole.app.core.LocalAlarmScheduler.stopActiveRingtone(this@MainActivity)
                    val snoozeUntil = System.currentTimeMillis() + 9 * 60_000L
                    val key = com.houseconsole.app.ui.AlarmEvaluator.fireKey(java.time.ZonedDateTime.now())
                    app.kioskPrefs.setAlarms(localAlarms.map { if (it.id == aid) it.copy(snoozedUntilMs = snoozeUntil, lastFiredKey = key) else it })
                },
                onStopAlarm = { aid ->
                    com.houseconsole.app.core.LocalAlarmScheduler.stopActiveRingtone(this@MainActivity)
                    val key = com.houseconsole.app.ui.AlarmEvaluator.fireKey(java.time.ZonedDateTime.now())
                    app.kioskPrefs.setAlarms(
                        localAlarms.map { a ->
                            if (a.id != aid) a
                            else a.copy(snoozedUntilMs = 0L, lastFiredKey = key, enabled = if (a.weekdays.isEmpty()) false else a.enabled)
                        },
                    )
                },
            )
        }
        activeLanCall?.let { call ->
            com.houseconsole.app.ui.LanPeerCallOverlay(
                call = call,
                remoteFrameBytes = activeLanFrame,
                onAccept = { app.lanPeers.acceptIncoming() },
                onHangup = { app.lanPeers.declineOrHangup() },
            )
        }
    }

    @Composable
    private fun Settings(onClick: () -> Unit = { lastTouchMs.value = System.currentTimeMillis(); settingsOpen.value = !settingsOpen.value }) {
        val t = com.houseconsole.app.ui.LocalWc.current
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (settingsOpen.value) t.accent.copy(alpha = 0.14f) else t.surface)
                .border(1.dp, if (settingsOpen.value) t.accent.copy(alpha = 0.45f) else t.border, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(com.houseconsole.app.ui.MdiIcons.of("cog"), "Settings", tint = if (settingsOpen.value) t.accent else t.ink, modifier = Modifier.size(18.dp))
        }
    }

    private val settingsActions = object : com.houseconsole.app.ui.SettingsActions {
        override fun theme(mode: String) = saveSettings(consoleSettings.value.copy(theme = mode))
        override fun rightNow(on: Boolean) = saveSettings(consoleSettings.value.copy(rightNow = on))
        override fun liveOverviewCameraIds(ids: Set<String>) = saveSettings(consoleSettings.value.copy(liveOverviewCameraIds = ids))
        override fun togglePause() { lifecycleScope.launch { runCatching { house.ha.callService("input_boolean", "toggle", com.houseconsole.app.ui.LEARNING_PAUSE) } } }
        override fun reset() { saveSettings(consoleSettings.value.copy(resetAt = System.currentTimeMillis(), hidden = emptySet())); lifecycleScope.launch { runCatching { house.ha.callService("input_button", "press", com.houseconsole.app.ui.LEARNING_RESET) } } }
        override fun openHa() = openHomeAssistant("config/dashboard")
        override fun wallMode(on: Boolean) = setWallMode(on)
        override fun ambientMode(on: Boolean) {
            ambientMode.value = on
            getSharedPreferences("app", MODE_PRIVATE).edit().putBoolean("ambient", on).apply()
            val curAmb = house.kioskPrefs.ambient.value
            if (curAmb.enabled != on) house.kioskPrefs.setAmbient(curAmb.copy(enabled = on))
            if (!on) {
                ambientPreview.value = false
                ambientActive.value = false
            }
        }
        override fun previewAmbient() {
            ambientEnteredAtMs = System.currentTimeMillis()
            ambientPreview.value = true
            ambientActive.value = true
        }
        override fun openSetup(initialStep: Int) {
            settingsOpen.value = false
            setupInitialStep.value = initialStep
            setupOpen.value = true
        }
        override fun signOut() {
            settingsOpen.value = false
            lifecycleScope.launch {
                com.houseconsole.app.ui.CameraStreamPool.releaseAll()
                com.houseconsole.app.ui.clearMediaArtworkCache()
                house.wearSync.clearWatchCredentials()
                house.ha.clearAllLocalData()
                house.auth.signOut()
                house.kioskPrefs.clearSensitiveSecrets()
                house.familyLocator.clearLocalData()
                house.config.clearHouseholdDataOnSignOut()
                com.houseconsole.app.ui.GuestModeStore(this@MainActivity, house.secrets).clear()
                com.houseconsole.app.core.SignOutSweeper.sweep(this@MainActivity, filesDir)
            }
        }
    }

    @Composable
    private fun UpdateBar(
        status: Updater.Status,
        dismissedVersionCode: Int?,
        onInstall: (Updater.Offer) -> Unit,
        onDismiss: () -> Unit,
    ) {
        if (!Updater.shouldShowBanner(status, dismissedVersionCode)) return
        val t = com.houseconsole.app.ui.LocalWc.current
        val isFailed = status is Updater.Status.Failed
        val tint = if (isFailed) t.alert else t.accent
        val text = when (status) {
            is Updater.Status.Available -> "Update available (${status.offer.name})"
            is Updater.Status.Downloading -> "Downloading update ${status.offer.name}… ${status.pct}%"
            is Updater.Status.Installing -> "Installing update ${status.offer.name}…"
            is Updater.Status.Failed -> "Update failed: ${status.why}"
            Updater.Status.Idle -> return
        }
        Column(
            Modifier
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .background(tint.copy(alpha = 0.14f))
                .border(1.dp, tint.copy(alpha = 0.28f), MaterialTheme.shapes.medium),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                com.houseconsole.app.ui.MdiIcon(
                    if (isFailed) "alert-circle-outline" else "update",
                    tint,
                    Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text,
                    Modifier.weight(1f),
                    style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
                    color = if (isFailed) t.alert else t.ink,
                )
                when (status) {
                    is Updater.Status.Available -> {
                        TextButton(onClick = onDismiss) {
                            Text("Later", color = t.inkMuted)
                        }
                        Box(
                            Modifier
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                                .background(t.accent)
                                .clickable { onInstall(status.offer) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                "Download & Install",
                                style = com.houseconsole.app.ui.WcType.bodySm.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                                color = androidx.compose.ui.graphics.Color.White,
                            )
                        }
                    }
                    is Updater.Status.Failed -> {
                        if (status.offer != null) {
                            TextButton(onClick = { onInstall(status.offer) }) {
                                Text("Retry", color = t.alert)
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Dismiss", color = t.inkMuted)
                        }
                    }
                    else -> Unit
                }
            }
            when (status) {
                is Updater.Status.Downloading -> androidx.compose.material3.LinearProgressIndicator(
                    progress = { (status.pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = t.accent,
                    trackColor = t.accent.copy(alpha = 0.20f),
                )
                is Updater.Status.Installing -> androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = t.accent,
                    trackColor = t.accent.copy(alpha = 0.20f),
                )
                else -> Unit
            }
        }
    }
}

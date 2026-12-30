package com.houseconsole.wear.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import androidx.wear.compose.material.ToggleChipDefaults
import androidx.wear.compose.material.Vignette
import androidx.wear.compose.material.VignettePosition
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.houseconsole.wear.WearHouseApp
import com.houseconsole.wear.core.SensitiveActionPolicy
import com.houseconsole.wear.core.WearAccessControl
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.core.WearEntity
import com.houseconsole.wear.core.WearLinkState
import com.houseconsole.wear.core.WearLiveState
import com.houseconsole.wear.core.WearPhoneSyncListener
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLDecoder
import java.net.URLEncoder
import kotlin.math.roundToInt

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
private fun dec(s: String): String = URLDecoder.decode(s, "UTF-8")

@Composable
fun WearHouseRoot(
    app: WearHouseApp,
    initialRoute: String?,
    onConsumeInitialRoute: () -> Unit,
    onLaunchVoiceInput: (prompt: String, onResult: (String) -> Unit) -> Unit,
    onLaunchTextInput: (prompt: String, initial: String, onResult: (String) -> Unit) -> Unit,
) {
    val signedIn by app.store.signedIn.collectAsState()
    val config by app.store.config.collectAsState()
    val live by app.ha.state.collectAsState()
    val glance by app.store.glance.collectAsState()
    val nav = rememberSwipeDismissableNavController()
    val scope = rememberCoroutineScope()

    var toast by remember { mutableStateOf<String?>(null) }
    fun showToast(msg: String) {
        toast = msg
        scope.launch {
            delay(2_200)
            if (toast == msg) toast = null
        }
    }

    LaunchedEffect(signedIn, config.hasHaUrl) {
        if (signedIn && config.hasHaUrl) app.ha.start()
    }

    LaunchedEffect(initialRoute, signedIn, live.policyReady, live.isRestricted, live.activePolicy) {
        if (!initialRoute.isNullOrBlank() && signedIn) {
            if (!live.isAdmin && !live.policyReady) return@LaunchedEffect
            val route = initialRoute
            onConsumeInitialRoute()
            val policy = live.activePolicy
            val allowed = when (route) {
                "energy" -> !live.isLockedDown && WearAccessControl.isTabAllowed("Energy", policy)
                "ev" -> !live.isLockedDown && WearAccessControl.isTabAllowed("Vehicles", policy)
                "security" -> !live.isLockedDown && WearAccessControl.isTabAllowed("Security", policy)
                "family" -> WearAccessControl.isTabAllowed("Family", policy)
                "rooms" -> WearAccessControl.isTabAllowed("Areas", policy)
                "climate" -> WearAccessControl.isTabAllowed("Climate", policy)
                "doorbell" -> !live.isLockedDown
                else -> false
            }
            if (allowed) {
                nav.navigate(route) { launchSingleTop = true }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(WearColors.Canvas),
    ) {
        if (!signedIn || !config.hasHaUrl) {
            WearSetupScreen(
                app = app,
                live = live,
                isSignedIn = false,
                onLaunchTextInput = onLaunchTextInput,
                onToast = ::showToast,
            )
        } else {
            SwipeDismissableNavHost(navController = nav, startDestination = "home") {
                composable("home") {
                    WearHomeScreen(
                        app = app,
                        live = live,
                        glance = glance,
                        onNavigate = { route -> nav.navigate(route) },
                        onToast = ::showToast,
                    )
                }
                composable("rooms") {
                    WearRoomsScreen(
                        live = live,
                        onOpenRoom = { areaId -> nav.navigate("room/${enc(areaId)}") },
                    )
                }
                composable("room/{areaId}") { entry ->
                    val areaId = entry.arguments?.getString("areaId")?.let(::dec).orEmpty()
                    WearRoomDetailScreen(
                        app = app,
                        live = live,
                        areaId = areaId,
                        onOpenLight = { id -> nav.navigate("light/${enc(id)}") },
                        onOpenClimate = { id -> nav.navigate("climate_dial/${enc(id)}") },
                        onToast = ::showToast,
                    )
                }
                composable("light/{entityId}") { entry ->
                    val entityId = entry.arguments?.getString("entityId")?.let(::dec).orEmpty()
                    WearLightDimmerScreen(app = app, live = live, entityId = entityId, onToast = ::showToast)
                }
                composable("climate") {
                    WearClimateScreen(
                        live = live,
                        onOpenClimate = { id -> nav.navigate("climate_dial/${enc(id)}") },
                    )
                }
                composable("climate_dial/{entityId}") { entry ->
                    val entityId = entry.arguments?.getString("entityId")?.let(::dec).orEmpty()
                    WearClimateDialScreen(app = app, live = live, entityId = entityId, onToast = ::showToast)
                }
                composable("ev") {
                    WearEvScreen(app = app, live = live, onToast = ::showToast)
                }
                composable("energy") {
                    WearEnergyScreen(live = live, glance = glance)
                }
                composable("security") {
                    WearSecurityScreen(app = app, live = live, onToast = ::showToast)
                }
                composable("family") {
                    WearFamilyAssistScreen(
                        app = app,
                        live = live,
                        onLaunchVoiceInput = onLaunchVoiceInput,
                        onToast = ::showToast,
                    )
                }
                composable("setup") {
                    WearSetupScreen(
                        app = app,
                        live = live,
                        isSignedIn = true,
                        onLaunchTextInput = onLaunchTextInput,
                        onToast = ::showToast,
                    )
                }
                composable("doorbell") {
                    WearDoorbellScreen(
                        app = app,
                        live = live,
                        onBack = { nav.popBackStack() },
                        onToast = ::showToast,
                    )
                }
                composable("favorites") {
                    WearFavoritesEditorScreen(live = live, onDone = { nav.popBackStack() }, onToast = ::showToast)
                }
                composable("alert_call/{callId}") { back ->
                    WearAlertCallDetailScreen(app = app, live = live, callId = dec(back.arguments?.getString("callId").orEmpty()), onBack = { nav.popBackStack() }, onToast = ::showToast)
                }
            }
        }

        // Crisp animated wrist feedback toast
        androidx.compose.animation.AnimatedVisibility(
            visible = toast != null,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(220), initialScale = 0.90f),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(160), targetScale = 0.92f),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(WearColors.SurfaceElevated.copy(alpha = 0.95f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = toast.orEmpty(),
                    color = WearColors.Ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Shared OLED Wear screen frame with curved TimeText, Vignette, PositionIndicator, and Rotary Crown scroll. */
@Composable
internal fun WearListScaffold(
    listState: ScalingLazyListState = rememberScalingLazyListState(),
    content: ScalingLazyListScope.() -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Scaffold(
        timeText = { TimeText() },
        vignette = { Vignette(vignettePosition = VignettePosition.TopAndBottom) },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(WearColors.Canvas)
                .rotaryScrollable(
                    behavior = RotaryScrollableDefaults.behavior(listState),
                    focusRequester = focusRequester,
                ),
            state = listState,
            contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 10.dp, end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
internal fun WearSectionHeader(title: String, subtitle: String? = null) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title.uppercase(),
            color = WearColors.Accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = WearColors.InkMuted,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun WearNavChip(
    label: String,
    secondary: String? = null,
    icon: ImageVector,
    tint: Color = WearColors.Accent,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            WearHaptics.click(ctx)
            onClick()
        },
        colors = ChipDefaults.chipColors(
            backgroundColor = WearColors.Surface,
            contentColor = WearColors.Ink,
            secondaryContentColor = WearColors.InkMuted,
            iconColor = tint,
        ),
        icon = {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(20.dp),
                tint = tint,
            )
        },
        label = {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        secondaryLabel = secondary?.let { sub ->
            { Text(sub, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        },
    )
}

// MARK: - 1. Home Quick Hub & Scenes

@Composable
private fun WearHomeScreen(
    app: WearHouseApp,
    live: WearLiveState,
    glance: com.houseconsole.wear.core.WearGlanceSnapshot,
    onNavigate: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val cfg = live.sharedConfig.entities
    val policy = live.activePolicy

    val rooms = remember(live.visibleAreas, live.visibleEntities, live.areaOf, cfg) {
        WearDomainResolver.rooms(live.visibleAreas, live.visibleEntities, live.areaOf, cfg)
    }
    val climates = remember(live.visibleEntities, cfg) { WearDomainResolver.climates(live.visibleEntities, cfg) }
    val vehicles = remember(live.visibleEntities, cfg) { WearDomainResolver.vehicles(live.visibleEntities, cfg) }
    val energy = remember(live.visibleEntities, cfg) { WearDomainResolver.energy(live.visibleEntities, cfg) }
    val security = remember(live.visibleEntities, cfg) { WearDomainResolver.security(live.visibleEntities, cfg) }
    val family = remember(live.visibleEntities, cfg) { WearDomainResolver.family(live.visibleEntities, cfg) }
    val scenes = remember(live.visibleEntities) { WearDomainResolver.scenes(live.visibleEntities) }
    val timers = remember(live.visibleEntities, cfg) { WearDomainResolver.timers(live.visibleEntities, cfg) }

    val lightsOn = remember(rooms) { rooms.sumOf { it.lightsOn } }
    val indoor = WearDomainResolver.indoorTemp(live.visibleEntities, cfg) ?: glance.indoorTempC
    val outdoor = WearDomainResolver.weatherTemp(live.visibleEntities, cfg) ?: glance.weatherTempC
    val primaryLock = security.locks.firstOrNull()
    val allowEnergy = !live.isLockedDown && WearAccessControl.isTabAllowed("Energy", policy)
    val allowEv = !live.isLockedDown && vehicles.isNotEmpty() && WearAccessControl.isTabAllowed("Vehicles", policy)
    val allowSecurity = !live.isLockedDown && WearAccessControl.isTabAllowed("Security", policy)
    val allowFamily = WearAccessControl.isTabAllowed("Family", policy)

    // #1 Predictive "Right Now" wrist quick action (adapts to time of day & live state; paused during Vacation Mode)
    var wearHour by remember(live.homeZone) { mutableIntStateOf(java.time.ZonedDateTime.now(live.homeZone).hour) }
    LaunchedEffect(live.homeZone) {
        while (true) {
            wearHour = java.time.ZonedDateTime.now(live.homeZone).hour
            delay(60_000L)
        }
    }
    val wearVacationActive = remember(live.visibleEntities) {
        live.visibleEntities.values.any { e ->
            (e.domain == "alarm_control_panel" && e.state.equals("armed_vacation", ignoreCase = true)) ||
                (e.domain in setOf("input_boolean", "binary_sensor") && e.isOn && ("vacation_mode" in e.id.lowercase() || "holiday_mode" in e.id.lowercase()))
        }
    }
    val coffeeEnt = remember(live.visibleEntities) {
        live.visibleEntities.values.firstOrNull {
            it.domain == "switch" && it.available && ("coffee" in it.id.lowercase() || "espresso" in it.id.lowercase())
        }
    }
    val wearPredictedAction: Triple<String, String, () -> Unit>? = remember(wearHour, wearVacationActive, lightsOn, coffeeEnt, live.isLockedDown, live.isRestricted) {
        if (wearVacationActive || live.isLockedDown || live.isRestricted) return@remember null
        when {
            wearHour in 5..10 && coffeeEnt != null && coffeeEnt.available && !coffeeEnt.isOn ->
                Triple("${coffeeEnt.name} On", "Right Now · Morning") {
                    scope.launch {
                        app.ha.callService(coffeeEnt.domain, "turn_on", listOf(coffeeEnt.id))
                        onToast("${coffeeEnt.name} on")
                    }
                }
            (wearHour >= 21 || wearHour <= 2) && lightsOn > 0 ->
                Triple("Goodnight Lights Off", "Right Now · $lightsOn lit") {
                    val ids = rooms.flatMap { it.lights }.filter { it.isOn }.map { it.id }
                    if (ids.isNotEmpty()) {
                        scope.launch {
                            app.ha.callService("light", "turn_off", ids)
                            onToast("All lights off")
                        }
                    }
                }
            else -> null
        }
    }

    val pushedAlert by app.doorbellAlert.collectAsState()
    val favPins = remember(ctx) { com.houseconsole.wear.core.WearFavoritesStore.loadPins(ctx) }
    val resolvedFavs = remember(live.visibleEntities, live.isRestricted, live.isLockedDown, favPins) {
        com.houseconsole.wear.core.WearFavoritesResolver.resolveSlots(live, favPins)
    }

    WearListScaffold {
        // Header + live status pill
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(
                                when (live.link) {
                                    WearLinkState.Online -> WearColors.Emerald
                                    WearLinkState.Connecting -> WearColors.Gold
                                    WearLinkState.Offline -> WearColors.Coral
                                },
                            ),
                    )
                    Text(
                        text = live.homeName,
                        color = WearColors.Ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                val tempLine = listOfNotNull(
                    indoor?.let { "In ${it.roundToInt()}°" },
                    outdoor?.let { "Weather ${it.roundToInt()}°" },
                    energy.batterySoc?.takeIf { allowEnergy }?.let { "Bat ${it.roundToInt()}%" },
                ).joinToString(" · ").ifBlank { if (live.link == WearLinkState.Online) "Connected" else "Connecting…" }
                Text(
                    text = tempLine,
                    color = WearColors.InkMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (allowEnergy && energy.freePower) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "FREE POWER",
                        color = WearColors.Emerald,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }

        if (wearPredictedAction != null) {
            item {
                WearNavChip(
                    label = wearPredictedAction.first,
                    secondary = wearPredictedAction.second,
                    icon = Icons.Filled.AutoAwesome,
                    tint = WearColors.Gold,
                    onClick = wearPredictedAction.third,
                )
            }
        }

        // Coordinated Alert Call / Doorbell Banner
        val activeAlertCall = if (!live.isLockedDown) live.haBrainState?.alertCalls?.active?.firstOrNull { it.state.isActive } else null
        val liveTriggerId = cfg.doorbellTrigger
        val liveRinging = liveTriggerId.isNotBlank() && live.visibleEntities[liveTriggerId]?.state in setOf("on", "detected", "ringing")
        val freshAlert = pushedAlert?.takeIf { System.currentTimeMillis() - it.timestampMs < 120_000L }
        val fallbackDoorbell = if (!live.isLockedDown && (freshAlert != null || liveRinging)) (freshAlert?.cameraName ?: "Front Door") else null
        if (!live.isLockedDown && (activeAlertCall != null || fallbackDoorbell != null)) {
            item {
                WearActiveAlertBanner(activeAlertCall, fallbackDoorbell, { onNavigate("alert_call/${enc(it)}") }, { onNavigate("doorbell") })
            }
        }
        if (resolvedFavs.isNotEmpty()) {
            item { WearFavoritesGrid2x2(app = app, favorites = resolvedFavs, onEdit = { onNavigate("favorites") }, onToast = onToast) }
        }
        val unlockedCount = if (allowSecurity) security.locks.count { it.state != "locked" } else 0
        if (unlockedCount > 0 || timers.isNotEmpty()) {
            item { WearWristGlanceStrip(unlockedCount, timers.size) { onNavigate("security") } }
        }

        // Quick Primary Lock (1-tap Lock, Hold-to-Confirm Unlock)
        if (allowSecurity && primaryLock != null) {
            item {
                val locked = primaryLock.state == "locked"
                if (locked) {
                    HoldToConfirmChip(
                        label = "Unlock ${primaryLock.name}", secondaryLabel = "Locked · Hold to unlock",
                        icon = Icons.Filled.Lock, accent = WearColors.Emerald,
                        onConfirmed = { scope.launch { app.ha.callService("lock", "unlock", listOf(primaryLock.id)).onSuccess { onToast("Unlocked ${primaryLock.name}") }.onFailure { onToast(it.message ?: "Failed") } } },
                    )
                } else {
                    WearNavChip(
                        label = "Lock ${primaryLock.name}", secondary = "Unlocked · Tap to lock",
                        icon = Icons.Filled.LockOpen, tint = WearColors.Coral,
                        onClick = { scope.launch { app.ha.callService("lock", "lock", listOf(primaryLock.id)).onSuccess { onToast("Locked ${primaryLock.name}") }.onFailure { onToast(it.message ?: "Failed") } } },
                    )
                }
            }
        }
        if (timers.isNotEmpty()) {
            item {
                val first = timers.first()
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(WearColors.Surface).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Filled.Timer, null, tint = WearColors.Gold, modifier = Modifier.size(16.dp))
                    Text(first.label, color = WearColors.Ink, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(first.remainingText, color = WearColors.Gold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Core Navigation Hubs
        if (WearAccessControl.isTabAllowed("Areas", policy) || WearAccessControl.isTabAllowed("Lights", policy)) {
            item { WearNavChip("Rooms & Lights", if (lightsOn > 0) "$lightsOn lit · ${rooms.size} rooms" else "${rooms.size} rooms", Icons.Filled.MeetingRoom, if (lightsOn > 0) WearColors.Gold else WearColors.Accent) { onNavigate("rooms") } }
        }
        if (climates.isNotEmpty() && WearAccessControl.isTabAllowed("Climate", policy)) {
            item {
                val active = climates.count { it.state != "off" }
                WearNavChip(
                    label = "Room Climate",
                    secondary = if (active > 0) "$active running" else indoor?.let { "Inside ${it.roundToInt()}${if (live.isFahrenheit) "°F" else "°C"}" } ?: "All off",
                    icon = Icons.Filled.Thermostat,
                    tint = WearColors.Accent,
                    onClick = { onNavigate("climate") },
                )
            }
        }
        if (allowEv) {
            item {
                val ev = vehicles.first()
                val sub = listOfNotNull(
                    ev.batteryPct?.let { "${it.roundToInt()}%" },
                    ev.rangeKm?.let { val u = if (live.isImperialDistance && ev.rangeUnit == "km") "mi" else ev.rangeUnit; "${(if (u == "mi" && ev.rangeUnit == "km") it * 0.621371 else it).roundToInt()} $u" },
                    ev.stateLabel,
                ).joinToString(" · ")
                WearNavChip(
                    label = ev.name,
                    secondary = sub.ifBlank { "Vehicle controls" },
                    icon = Icons.Filled.DirectionsCar,
                    tint = if (ev.stateLabel == "Charging") WearColors.Emerald else WearColors.Accent,
                    onClick = { onNavigate("ev") },
                )
            }
        }
        if (allowEnergy && (energy.hasAnyData || glance.batterySoc != null || glance.solarKw != null)) {
            item {
                val soc = energy.batterySoc ?: glance.batterySoc
                val sol = energy.solarKw ?: glance.solarKw
                val sub = listOfNotNull(
                    soc?.let { "Bat ${it.roundToInt()}%" },
                    sol?.let { "Sol ${WearDomainResolver.formatKw(it)}" },
                ).joinToString(" · ")
                WearNavChip(
                    label = "Energy",
                    secondary = sub.ifBlank { "Live power flow" },
                    icon = Icons.Filled.Bolt,
                    tint = WearColors.Emerald,
                    onClick = { onNavigate("energy") },
                )
            }
        }
        if (allowSecurity) {
            item {
                val sub = when {
                    security.unlockedCount > 0 -> "${security.unlockedCount} unlocked"
                    security.openDoorsWindows.isNotEmpty() -> "${security.openDoorsWindows.size} open"
                    security.allLocked -> "All locked"
                    else -> security.alarm?.state?.replace('_', ' ') ?: "Secure"
                }
                WearNavChip(
                    label = "Security",
                    secondary = sub,
                    icon = Icons.Filled.Security,
                    tint = if (security.unlockedCount > 0 || security.openDoorsWindows.isNotEmpty()) WearColors.Coral else WearColors.Emerald,
                    onClick = { onNavigate("security") },
                )
            }
        }
        if (allowFamily) {
            item {
                val homeCount = family.count { it.isHome }
                WearNavChip(
                    label = if (live.isRestricted) "Family" else "Family & Assist",
                    secondary = if (family.isNotEmpty()) "$homeCount at home" else "Presence & voice",
                    icon = Icons.Filled.Group,
                    tint = WearColors.Violet,
                    onClick = { onNavigate("family") },
                )
            }
        }

        // Quick Actions & Favorite Scenes
        if (!live.isRestricted && (lightsOn > 0 || scenes.isNotEmpty())) {
            item { WearSectionHeader("Quick Scenes") }
            if (lightsOn > 0) {
                item {
                    WearNavChip(
                        label = "All Lights Off",
                        secondary = "$lightsOn currently on",
                        icon = Icons.Filled.PowerSettingsNew,
                        tint = WearColors.Gold,
                        onClick = {
                            val litIds = rooms.flatMap { it.lights }.filter { it.isOn }.map { it.id }
                            scope.launch {
                                app.ha.callService("light", "turn_off", litIds.ifEmpty { listOf("all") })
                                    .onSuccess {
                                        WearHaptics.confirm(ctx)
                                        onToast("Turned off lights")
                                    }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            }
            items(scenes.take(5), key = { it.entityId }) { sc ->
                WearNavChip(
                    label = sc.name,
                    icon = Icons.Filled.AutoAwesome,
                    tint = WearColors.Violet,
                    onClick = {
                        scope.launch {
                            app.ha.callService("scene", "turn_on", listOf(sc.entityId))
                                .onSuccess { onToast("Activated ${sc.name}") }
                                .onFailure { onToast(it.message ?: "Failed") }
                        }
                    },
                )
            }
        }

            item {
                WearNavChip(
                    label = "Sync & Connection",
                    secondary = live.currentUser?.name ?: "Phone sync",
                    icon = Icons.Filled.Settings,
                    tint = WearColors.InkMuted,
                    onClick = { onNavigate("setup") },
                )
            }
        }
    }

@Composable
private fun WearDoorbellScreen(
    app: WearHouseApp,
    live: WearLiveState,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val alert by app.doorbellAlert.collectAsState()
    val cfg = live.sharedConfig.entities
    val replies = (alert?.quickReplies?.takeIf { it.isNotEmpty() }
        ?: cfg.doorbellQuickReplies.takeIf { it.isNotEmpty() }
        ?: listOf(
            "Just a moment — coming now!",
            "Please leave it at the door, thanks!",
            "Not home right now — please check back.",
        ))
    val porchLightId = alert?.porchLightId?.takeIf { it.isNotBlank() } ?: cfg.doorbellLight
    val speakerId = alert?.speakerEntityId?.takeIf { it.isNotBlank() } ?: cfg.doorbellSpeaker

    val pushedAlert by app.doorbellAlert.collectAsState()

    WearListScaffold {
        item {
            WearSectionHeader(
                title = alert?.cameraName ?: "Front Door",
                subtitle = "Doorbell Quick Replies",
            )
        }
        items(replies, key = { it }) { msg ->
            WearNavChip(
                label = msg,
                icon = Icons.AutoMirrored.Filled.Send,
                tint = WearColors.Accent,
                onClick = {
                    scope.launch {
                        app.ha.sendDoorbellQuickReply(msg, speakerId)
                            .onSuccess {
                                WearHaptics.confirm(ctx)
                                onToast("Sent reply")
                            }
                            .onFailure { onToast(it.message ?: "No speaker") }
                    }
                },
            )
        }
        if (porchLightId.isNotBlank() && porchLightId in live.visibleEntities) {
            val light = live.visibleEntities[porchLightId]!!
            item {
                WearNavChip(
                    label = if (light.isOn) "Porch Light Off" else "Porch Light On",
                    icon = Icons.Filled.Lightbulb,
                    tint = WearColors.Gold,
                    onClick = {
                        scope.launch {
                            app.ha.callService(light.domain, if (light.isOn) "turn_off" else "turn_on", listOf(light.id))
                                .onSuccess { onToast("Porch light updated") }
                        }
                    },
                )
            }
        }
        item {
            WearNavChip(
                label = "Dismiss",
                icon = Icons.Filled.Close,
                tint = WearColors.InkMuted,
                onClick = {
                    app.dismissDoorbellAlert()
                    onBack()
                },
            )
        }
    }
}

// MARK: - 2. Rooms, Lights (with Rotary Crown Dimmer), Covers & Switches

@Composable
private fun WearRoomsScreen(
    live: WearLiveState,
    onOpenRoom: (String) -> Unit,
) {
    val rooms = remember(live.visibleAreas, live.visibleEntities, live.areaOf, live.sharedConfig) {
        WearDomainResolver.rooms(live.visibleAreas, live.visibleEntities, live.areaOf, live.sharedConfig.entities)
    }

    WearListScaffold {
        item { WearSectionHeader("Rooms", "${rooms.size} areas") }
        if (rooms.isEmpty()) {
            item {
                Text(
                    text = if (live.link == WearLinkState.Online) "No rooms found" else "Loading rooms…",
                    color = WearColors.InkMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            items(rooms, key = { it.area.id }) { room ->
                val parts = buildList {
                    if (room.lightsOn > 0) add("${room.lightsOn} lit")
                    if (room.activeClimates > 0) add("AC on")
                    if (room.openCovers > 0) add("${room.openCovers} open")
                    if (isEmpty()) add("${room.totalControllable} devices")
                }
                WearNavChip(
                    label = room.area.name,
                    secondary = parts.joinToString(" · "),
                    icon = if (room.lightsOn > 0) Icons.Filled.Lightbulb else Icons.Filled.Home,
                    tint = if (room.lightsOn > 0) WearColors.Gold else WearColors.Accent,
                    onClick = { onOpenRoom(room.area.id) },
                )
            }
        }
    }
}

@Composable
private fun WearRoomDetailScreen(
    app: WearHouseApp,
    live: WearLiveState,
    areaId: String,
    onOpenLight: (String) -> Unit,
    onOpenClimate: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val rooms = remember(live.visibleAreas, live.visibleEntities, live.areaOf, live.sharedConfig) {
        WearDomainResolver.rooms(live.visibleAreas, live.visibleEntities, live.areaOf, live.sharedConfig.entities)
    }
    val room = rooms.firstOrNull { it.area.id == areaId }

    val pushedAlert by app.doorbellAlert.collectAsState()

    WearListScaffold {
        item { WearSectionHeader(room?.area?.name ?: "Room") }
        if (room == null) {
            item { Text("Room unavailable", color = WearColors.InkMuted, fontSize = 12.sp) }
            return@WearListScaffold
        }
        if (room.lights.isEmpty() && room.climates.isEmpty() && room.covers.isEmpty() && room.switches.isEmpty()) {
            item {
                Text(
                    text = "No controllable devices in this room",
                    color = WearColors.InkMuted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            return@WearListScaffold
        }

        if (room.lights.isNotEmpty()) {
            item { Text("Lights", color = WearColors.Gold, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            items(room.lights, key = { it.id }) { light ->
                val pct = light.intVal("brightness")?.let { ((it / 255.0) * 100.0).roundToInt() }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToggleChip(
                        modifier = Modifier.weight(1f),
                        checked = light.isOn,
                        onCheckedChange = { wantOn ->
                            WearHaptics.click(ctx)
                            scope.launch {
                                app.ha.callService("light", if (wantOn) "turn_on" else "turn_off", listOf(light.id))
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                        label = { Text(light.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = {
                            Text(
                                if (light.isOn) (pct?.let { "$it%" } ?: "On") else "Off",
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        toggleControl = { Switch(checked = light.isOn) },
                        colors = ToggleChipDefaults.toggleChipColors(
                            checkedStartBackgroundColor = WearColors.Gold.copy(alpha = 0.24f),
                            checkedEndBackgroundColor = WearColors.Surface,
                            uncheckedStartBackgroundColor = WearColors.Surface,
                            uncheckedEndBackgroundColor = WearColors.Surface,
                        ),
                    )
                    // Open rotary crown dimmer
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(WearColors.SurfaceElevated)
                            .clickable {
                                WearHaptics.click(ctx)
                                onOpenLight(light.id)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.Tune, contentDescription = "Dim", tint = WearColors.Gold, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (room.climates.isNotEmpty()) {
            item { Text("Climate", color = WearColors.Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            items(room.climates, key = { it.id }) { ac ->
                val curT = ac.dbl("current_temperature")?.let { "${it.roundToInt()}°" } ?: "—"
                val tgtT = ac.dbl("temperature")?.let { " → ${it.roundToInt()}°" } ?: ""
                WearNavChip(
                    label = ac.name,
                    secondary = "${ac.state.replaceFirstChar { it.uppercase() }} · $curT$tgtT",
                    icon = Icons.Filled.Thermostat,
                    tint = if (ac.state != "off") WearColors.Accent else WearColors.InkMuted,
                    onClick = { onOpenClimate(ac.id) },
                )
            }
        }

        if (room.covers.isNotEmpty()) {
            item { Text("Covers", color = WearColors.Emerald, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            items(room.covers, key = { it.id }) { cover ->
                val isOpen = cover.state == "open" || cover.state == "opening"
                val pos = cover.intVal("current_position")
                val sensitiveOpen = SensitiveActionPolicy.requiresHoldToConfirm(
                    domain = "cover",
                    service = "open_cover",
                    entityId = cover.id,
                    entityName = cover.name,
                    deviceClass = cover.str("device_class"),
                )
                if (!isOpen && sensitiveOpen) {
                    HoldToConfirmChip(
                        label = "Open ${cover.name}",
                        secondaryLabel = "Closed · Hold to open",
                        icon = Icons.Filled.Blinds,
                        accent = WearColors.Coral,
                        enabled = !live.isRestricted,
                        onConfirmed = {
                            scope.launch {
                                app.ha.callService("cover", "open_cover", listOf(cover.id))
                                    .onSuccess { onToast("Opening ${cover.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                } else {
                    WearNavChip(
                        label = cover.name,
                        secondary = if (isOpen) "Open${pos?.let { " $it%" } ?: ""} · Tap to close" else "Closed · Tap to open",
                        icon = Icons.Filled.Blinds,
                        tint = if (isOpen) WearColors.Gold else WearColors.Emerald,
                        onClick = {
                            scope.launch {
                                val svc = if (isOpen) "close_cover" else "open_cover"
                                app.ha.callService("cover", svc, listOf(cover.id))
                                    .onSuccess { onToast("${if (isOpen) "Closing" else "Opening"} ${cover.name}") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                    )
                }
            }
        }

        if (room.switches.isNotEmpty()) {
            item { Text("Switches & Fans", color = WearColors.InkMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            items(room.switches, key = { it.id }) { sw ->
                ToggleChip(
                    modifier = Modifier.fillMaxWidth(),
                    checked = sw.isOn,
                    onCheckedChange = { wantOn ->
                        WearHaptics.click(ctx)
                        scope.launch {
                            app.ha.callService(sw.domain, if (wantOn) "turn_on" else "turn_off", listOf(sw.id))
                                .onFailure { onToast(it.message ?: "Failed") }
                        }
                    },
                    label = { Text(sw.name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    toggleControl = { Switch(checked = sw.isOn) },
                    colors = ToggleChipDefaults.toggleChipColors(
                        checkedStartBackgroundColor = WearColors.Accent.copy(alpha = 0.22f),
                        checkedEndBackgroundColor = WearColors.Surface,
                        uncheckedStartBackgroundColor = WearColors.Surface,
                        uncheckedEndBackgroundColor = WearColors.Surface,
                    ),
                )
            }
        }
    }
}

/** OLED Rotary Crown / Bezel Light Brightness Dimmer (0–100%). */
@Composable
private fun WearLightDimmerScreen(
    app: WearHouseApp,
    live: WearLiveState,
    entityId: String,
    onToast: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val entity = live.visibleEntities[entityId]
    if (entity == null) {
        Scaffold(timeText = { TimeText() }) {
            Box(Modifier.fillMaxSize().background(WearColors.Canvas).padding(20.dp), contentAlignment = Alignment.Center) {
                Text("Light unavailable", color = WearColors.InkMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
        return
    }
    val livePct = if (entity.isOn) {
        entity.intVal("brightness")?.let { ((it / 255.0) * 100.0).roundToInt() } ?: 100
    } else 0

    var pct by remember(entityId) { mutableIntStateOf(livePct) }
    var userEditing by remember { mutableStateOf(false) }
    var rotaryAcc by remember(entityId) { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val latestPct by androidx.compose.runtime.rememberUpdatedState(pct)
    val latestEditing by androidx.compose.runtime.rememberUpdatedState(userEditing)
    LaunchedEffect(livePct) { if (!userEditing) pct = livePct }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun applyPct(next: Int) {
        val clamped = next.coerceIn(0, 100)
        if (clamped == pct) return
        pct = clamped
        userEditing = true
        WearHaptics.tick(ctx)
    }

    LaunchedEffect(pct, userEditing) {
        if (!userEditing) return@LaunchedEffect
        delay(240)
        if (pct <= 0) {
            app.ha.callService("light", "turn_off", listOf(entityId)).onFailure { onToast(it.message ?: "Failed") }
        } else {
            app.ha.callService(
                "light",
                "turn_on",
                listOf(entityId),
                buildJsonObject { put("brightness_pct", pct) },
            ).onFailure { onToast(it.message ?: "Failed") }
        }
        delay(400)
        userEditing = false
    }

    androidx.compose.runtime.DisposableEffect(entityId) {
        onDispose {
            if (latestEditing) {
                val p = latestPct
                app.scope.launch {
                    if (p <= 0) app.ha.callService("light", "turn_off", listOf(entityId))
                    else app.ha.callService("light", "turn_on", listOf(entityId), buildJsonObject { put("brightness_pct", p) })
                }
            }
        }
    }

    Scaffold(timeText = { TimeText() }) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearColors.Canvas)
                .onRotaryScrollEvent { ev ->
                    rotaryAcc += ev.verticalScrollPixels
                    val steps = (rotaryAcc / 36f).toInt()
                    if (steps != 0) {
                        rotaryAcc -= steps * 36f
                        applyPct(pct + steps * 5)
                    }
                    true
                }
                .focusRequester(focusRequester)
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            val animPct by androidx.compose.animation.core.animateFloatAsState(
                targetValue = pct / 100f,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.90f, stiffness = 260f),
                label = "wear_dimmer_pct",
            )
            Canvas(Modifier.fillMaxSize().padding(22.dp)) {
                val stroke = 6.dp.toPx()
                val pad = stroke / 2f
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                drawArc(
                    color = WearColors.SurfaceElevated,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                if (animPct > 0.005f) {
                    drawArc(
                        color = WearColors.Gold,
                        startAngle = 135f,
                        sweepAngle = 270f * animPct,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = entity.name,
                    color = WearColors.InkMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                Text(
                    text = if (pct == 0) "OFF" else "$pct%",
                    color = if (pct == 0) WearColors.InkMuted else WearColors.Gold,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
                Text("Turn crown to dim", color = WearColors.InkMuted, fontSize = 9.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundStepButton(Icons.Filled.Remove) { applyPct(pct - 10) }
                    RoundStepButton(
                        if (pct > 0) Icons.Filled.PowerSettingsNew else Icons.Filled.WbSunny,
                        tint = WearColors.Gold,
                    ) { applyPct(if (pct > 0) 0 else 80) }
                    RoundStepButton(Icons.Filled.Add) { applyPct(pct + 10) }
                }
            }
        }
    }
}

// MARK: - 3. Climate & Rotary Crown Thermostat Dial

@Composable
private fun WearClimateScreen(
    live: WearLiveState,
    onOpenClimate: (String) -> Unit,
) {
    val climates = remember(live.visibleEntities, live.sharedConfig) {
        WearDomainResolver.climates(live.visibleEntities, live.sharedConfig.entities)
    }

    WearListScaffold {
        item { WearSectionHeader("Climate", "${climates.count { it.state != "off" }} active") }
        if (climates.isEmpty()) {
            item { Text("No thermostats found", color = WearColors.InkMuted, fontSize = 12.sp) }
        } else {
            items(climates, key = { it.id }) { ac ->
                val cur = ac.dbl("current_temperature")?.let { "${it.roundToInt()}°" } ?: "—"
                val tgt = ac.dbl("temperature")?.let { " · Set ${String.format(java.util.Locale.US, "%.1f", it)}°" } ?: ""
                val offTimer = WearDomainResolver.climateAutoOffText(ac.id, live.visibleEntities)?.let { " · $it" } ?: ""
                WearNavChip(
                    label = ac.name,
                    secondary = "${ac.state.replaceFirstChar { it.uppercase() }} · $cur$tgt$offTimer",
                    icon = if (ac.state == "cool" || ac.state == "dry") Icons.Filled.AcUnit else Icons.Filled.Thermostat,
                    tint = when (ac.state) {
                        "cool", "dry" -> WearColors.Accent
                        "heat" -> WearColors.Coral
                        "off" -> WearColors.InkMuted
                        else -> WearColors.Emerald
                    },
                    onClick = { onOpenClimate(ac.id) },
                )
            }
        }
    }
}

@Composable
private fun WearClimateDialScreen(
    app: WearHouseApp,
    live: WearLiveState,
    entityId: String,
    onToast: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ac = live.visibleEntities[entityId]
    if (ac == null) {
        Scaffold(timeText = { TimeText() }) {
            Box(Modifier.fillMaxSize().background(WearColors.Canvas).padding(20.dp), contentAlignment = Alignment.Center) {
                Text("Thermostat unavailable", color = WearColors.InkMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
        return
    }
    val isFah = live.isFahrenheit || ac.str("temperature_unit")?.contains("F", ignoreCase = true) == true ||
        ((ac.dbl("min_temp") ?: 0.0) > 40.0 || (ac.dbl("max_temp") ?: 0.0) > 45.0)
    val stepT = ac.dbl("target_temp_step")?.takeIf { it.isFinite() && it > 0.0 } ?: if (isFah) 1.0 else 0.5
    val rawMinT = ac.dbl("min_temp")?.takeIf { it.isFinite() } ?: if (isFah) 50.0 else 16.0
    val rawMaxT = ac.dbl("max_temp")?.takeIf { it.isFinite() } ?: if (isFah) 90.0 else 30.0
    val minT = minOf(rawMinT, rawMaxT)
    val maxT = maxOf(rawMinT, rawMaxT).coerceAtLeast(minT + 1.0)
    val liveTarget = (ac.dbl("temperature")?.takeIf { it.isFinite() } ?: if (isFah) 72.0 else 22.0).coerceIn(minT, maxT)
    val currentT = ac.dbl("current_temperature")?.takeIf { it.isFinite() }
    val modes = ac.strings("hvac_modes").ifEmpty { listOf("off", "cool", "heat", "dry", "auto") }

    var target by remember(entityId) { mutableDoubleStateOf(liveTarget) }
    var editing by remember { mutableStateOf(false) }
    var rotaryAcc by remember(entityId) { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val latestTarget by androidx.compose.runtime.rememberUpdatedState(target)
    val latestEditing by androidx.compose.runtime.rememberUpdatedState(editing)
    LaunchedEffect(liveTarget) { if (!editing) target = liveTarget }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    fun adjustTemp(delta: Double) {
        val next = ((target + delta) / stepT).roundToInt() * stepT
        val clamped = next.coerceIn(minT, maxT)
        if (clamped == target) return
        target = clamped
        editing = true
        WearHaptics.tick(ctx)
    }

    LaunchedEffect(target, editing) {
        if (!editing) return@LaunchedEffect
        delay(300)
        app.ha.callService(
            "climate",
            "set_temperature",
            listOf(entityId),
            buildJsonObject { put("temperature", target) },
        ).onFailure { onToast(it.message ?: "Failed") }
        delay(400)
        editing = false
    }

    androidx.compose.runtime.DisposableEffect(entityId) {
        onDispose {
            if (latestEditing) {
                val tVal = latestTarget
                app.scope.launch {
                    app.ha.callService("climate", "set_temperature", listOf(entityId), buildJsonObject { put("temperature", tVal) })
                }
            }
        }
    }

    val dialAccent = when (ac.state) {
        "cool", "dry" -> WearColors.Accent
        "heat" -> WearColors.Coral
        "off" -> WearColors.InkMuted
        else -> WearColors.Emerald
    }
    val frac = ((target - minT) / (maxT - minT).coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)

    Scaffold(timeText = { TimeText() }) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WearColors.Canvas)
                .onRotaryScrollEvent { ev ->
                    rotaryAcc += ev.verticalScrollPixels
                    val steps = (rotaryAcc / 36f).toInt()
                    if (steps != 0) {
                        rotaryAcc -= steps * 36f
                        adjustTemp(steps * stepT)
                    }
                    true
                }
                .focusRequester(focusRequester)
                .focusable(),
            contentAlignment = Alignment.Center,
        ) {
            val animFrac by androidx.compose.animation.core.animateFloatAsState(
                targetValue = frac,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.90f, stiffness = 240f),
                label = "wear_clim_frac",
            )
            Canvas(Modifier.fillMaxSize().padding(22.dp)) {
                val stroke = 6.dp.toPx()
                val pad = stroke / 2f
                val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                drawArc(
                    color = WearColors.SurfaceElevated,
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = dialAccent,
                    startAngle = 135f,
                    sweepAngle = 270f * animFrac,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.padding(horizontal = 18.dp),
            ) {
                Text(
                    text = ac.name,
                    color = WearColors.InkMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (stepT >= 1.0 || target % 1.0 == 0.0) "${target.roundToInt()}°" else String.format(java.util.Locale.US, "%.1f°", target),
                    color = WearColors.Ink,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                )
                val autoOff = WearDomainResolver.climateAutoOffText(entityId, live.visibleEntities)
                Text(
                    text = listOfNotNull(
                        ac.state.uppercase(),
                        currentT?.let { "Now ${it.roundToInt()}°" },
                        autoOff,
                    ).joinToString(" · "),
                    color = dialAccent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundStepButton(Icons.Filled.Remove) { adjustTemp(-stepT) }
                    CompactChip(
                        onClick = {
                            WearHaptics.click(ctx)
                            val idx = modes.indexOf(ac.state).coerceAtLeast(0)
                            val nextMode = modes[(idx + 1) % modes.size]
                            scope.launch {
                                app.ha.callService(
                                    "climate",
                                    "set_hvac_mode",
                                    listOf(entityId),
                                    buildJsonObject { put("hvac_mode", nextMode) },
                                ).onSuccess { onToast("Mode: $nextMode") }
                                    .onFailure { onToast(it.message ?: "Failed") }
                            }
                        },
                        label = { Text("Mode", fontSize = 10.sp, maxLines = 1, softWrap = false) },
                        colors = ChipDefaults.chipColors(backgroundColor = WearColors.SurfaceElevated, contentColor = dialAccent),
                    )
                    RoundStepButton(Icons.Filled.Add) { adjustTemp(stepT) }
                }
            }
        }
    }
}

@Composable
private fun RoundStepButton(
    icon: ImageVector,
    tint: Color = WearColors.Ink,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(WearColors.SurfaceElevated)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

// MARK: - 4. Phone Auto-Sync & Standalone Manual Setup

@Composable
private fun WearSetupScreen(
    app: WearHouseApp,
    live: WearLiveState,
    isSignedIn: Boolean,
    onLaunchTextInput: (prompt: String, initial: String, onResult: (String) -> Unit) -> Unit,
    onToast: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by app.store.config.collectAsState()
    var syncing by remember { mutableStateOf(false) }
    var manualUrl by remember(cfg) { mutableStateOf(cfg.haRemoteUrl.ifBlank { cfg.haLocalUrl }) }
    var manualToken by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    val pushedAlert by app.doorbellAlert.collectAsState()

    WearListScaffold {
        item {
            WearSectionHeader(
                title = if (isSignedIn) "Sync & Status" else "House Control",
                subtitle = if (isSignedIn) (live.activeUrl.ifBlank { "Standby" }) else "Pair with phone or sign in",
            )
        }

        if (!isSignedIn) {
            item {
                Text(
                    text = "Open House Control on your phone to sync automatically, or tap Sync below.",
                    color = WearColors.InkMuted,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        } else {
            item {
                val roleNote = when {
                    live.isAdmin -> "Admin"
                    live.forcedKidMode -> "Child account"
                    live.activePolicy != null -> "Restricted"
                    else -> "Member"
                }
                Text(
                    text = "${live.currentUser?.name ?: "Signed in"} · $roleNote",
                    color = WearColors.Emerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }

        item {
            WearNavChip(
                label = if (syncing) "Syncing…" else "Sync from Phone",
                secondary = if (cfg.syncedFromPhone) "Auto-sync active" else "Zero-typing sign-in",
                icon = Icons.Filled.Sync,
                tint = WearColors.Emerald,
                onClick = {
                    if (syncing) return@WearNavChip
                    syncing = true
                    scope.launch {
                        WearPhoneSyncListener.requestSyncFromPhone(ctx)
                            .onSuccess { count ->
                                onToast(if (count > 0) "Requested sync from phone" else "Checked phone sync")
                            }
                            .onFailure { onToast("Phone not reachable") }
                        syncing = false
                    }
                },
            )
        }

        if (isSignedIn) {
            item {
                WearNavChip(
                    label = "Reconnect",
                    secondary = live.link.name,
                    icon = Icons.Filled.Refresh,
                    tint = WearColors.Accent,
                    onClick = {
                        app.ha.reconnect()
                        onToast("Reconnecting…")
                    },
                )
            }
        }

        // Standalone manual URL + Long-Lived Access Token fallback
        if (!live.forcedKidMode) {
            item { WearSectionHeader("Standalone Login") }
            item {
                WearNavChip(
                    label = "HA Server URL",
                    secondary = manualUrl.ifBlank { "Tap to enter URL" },
                    icon = Icons.Filled.Home,
                    tint = WearColors.Accent,
                    onClick = {
                        onLaunchTextInput("HA URL (https://...)", manualUrl) { entered ->
                            manualUrl = entered
                        }
                    },
                )
            }
            item {
                WearNavChip(
                    label = "Access Token",
                    secondary = if (manualToken.isBlank()) "Long-Lived Token" else "Token entered (${manualToken.length} chars)",
                    icon = Icons.Filled.Key,
                    tint = WearColors.Gold,
                    onClick = {
                        onLaunchTextInput("Long-Lived Access Token", manualToken) { entered ->
                            manualToken = entered
                        }
                    },
                )
            }
            if (manualUrl.isNotBlank() && manualToken.isNotBlank()) {
                item {
                    WearNavChip(
                        label = if (testing) "Connecting…" else "Connect Directly",
                        icon = Icons.Filled.Bolt,
                        tint = WearColors.Emerald,
                        onClick = {
                            if (testing) return@WearNavChip
                            testing = true
                            scope.launch {
                                app.ha.testConnection(manualUrl, manualToken)
                                    .onSuccess { homeName ->
                                        app.store.saveManualLogin(manualUrl, manualToken, homeName)
                                        app.ha.reconnect()
                                        WearHaptics.confirm(ctx)
                                        onToast("Connected to $homeName")
                                    }
                                    .onFailure { onToast(it.message ?: "Connection failed") }
                                testing = false
                            }
                        },
                    )
                }
            }
        }

        if (isSignedIn && !live.forcedKidMode) {
            item {
                HoldToConfirmChip(
                    label = "Sign Out",
                    secondaryLabel = "Hold to clear credentials",
                    icon = Icons.AutoMirrored.Filled.Logout,
                    accent = WearColors.Coral,
                    onConfirmed = {
                        app.ha.stopAndClear()
                        app.store.clearCredentials()
                        onToast("Signed out")
                    },
                )
            }
        }
    }
}

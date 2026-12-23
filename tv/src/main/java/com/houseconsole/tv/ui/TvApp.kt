package com.houseconsole.tv.ui

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.tv.TvHouseApp
import com.houseconsole.tv.core.TvAccessControl
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvHaClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class TvNavTab(val label: String, val icon: ImageVector, val accent: Color) {
    Home("Home", Icons.Filled.Home, TvColors.Sky),
    Cameras("Cameras", Icons.Filled.Videocam, TvColors.Blue),
    Rooms("Rooms", Icons.Filled.Lightbulb, TvColors.Amber),
    Energy("Energy & EV", Icons.Filled.Bolt, TvColors.Emerald),
    Climate("Climate", Icons.Filled.Thermostat, TvColors.Sky),
    Family("Family", Icons.Filled.Groups, TvColors.Teal),
    Settings("Settings", Icons.Filled.Settings, TvColors.InkMuted),
}

/**
 * Root Google TV / Android TV application shell:
 * - Shows `TvSetupScreen` (QR phone pairing + manual fallback) until signed in.
 * - Shows a Google TV-native collapsible left navigation rail + 10-foot living-room content pane.
 * - Supports instant & automatic idle-triggered Cinematic Ambient Screensaver overlay.
 */
@Composable
fun HouseTvRoot(
    app: TvHouseApp,
    lastInteractionMs: Long,
    openSettingsRequested: Boolean,
    onConsumeOpenSettings: () -> Unit,
    onAnyInteraction: () -> Unit,
) {
    val signedIn by app.store.signedIn.collectAsState()
    val live by app.ha.state.collectAsState()
    val ambientPrefs by app.store.ambientPrefs.collectAsState()

    if (!signedIn) {
        TvSetupScreen(app = app, onSignedIn = { onAnyInteraction() })
        return
    }

    var activeTab by remember { mutableStateOf(TvNavTab.Home) }
    var ambientActive by remember { mutableStateOf(false) }
    var ambientInitialMode by remember { mutableStateOf<String?>(null) }
    var railFocused by remember { mutableStateOf(false) }
    var dismissedPipAtMs by remember { mutableLongStateOf(0L) }
    var pipNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            pipNowMs = System.currentTimeMillis()
        }
    }

    val activeDoorbellPip = remember(live.visibleEntities, pipNowMs, dismissedPipAtMs) {
        TvDomainResolver.resolveDoorbellPipTrigger(live, nowMs = pipNowMs)
            ?.takeIf { it.triggeredAtMs > dismissedPipAtMs }
    }
    val allowedTabKeys = remember(live.activePolicy, live.personRole, live.currentUser, live.policyReady) {
        TvAccessControl.allowedTabKeys(live.activePolicy, live.personRole, live.isAdmin)
    }
    val visibleNavTabs = remember(allowedTabKeys) {
        TvNavTab.entries.filter { it.name in allowedTabKeys }
    }
    LaunchedEffect(visibleNavTabs) {
        if (visibleNavTabs.isNotEmpty() && activeTab !in visibleNavTabs) {
            activeTab = visibleNavTabs.first()
        }
    }

    LaunchedEffect(openSettingsRequested) {
        if (openSettingsRequested) {
            ambientActive = false
            activeTab = TvNavTab.Settings
            onConsumeOpenSettings()
        }
    }

    // Optional Auto-Ambient idle timer
    LaunchedEffect(ambientPrefs.autoAmbientIdleSec, lastInteractionMs, ambientActive) {
        val secs = ambientPrefs.autoAmbientIdleSec
        if (secs <= 0 || ambientActive) return@LaunchedEffect
        val waitMs = (secs * 1000L) - (System.currentTimeMillis() - lastInteractionMs)
        if (waitMs > 0L) delay(waitMs)
        if (System.currentTimeMillis() - lastInteractionMs >= secs * 1000L) {
            ambientInitialMode = null
            ambientActive = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (ambientActive) {
            BackHandler {
                ambientActive = false
                onAnyInteraction()
            }
            TvAmbientScreensaver(
                live = live,
                prefs = ambientPrefs,
                proxyImage = { p -> app.ha.proxyImage(p) },
                onExit = {
                    ambientActive = false
                    onAnyInteraction()
                },
                initialMode = ambientInitialMode,
            )
        } else {
            if (activeTab != TvNavTab.Home) {
                BackHandler { activeTab = TvNavTab.Home }
            }

            val railWidth by animateDpAsState(
                targetValue = if (railFocused) 186.dp else 68.dp,
                animationSpec = tween(200),
                label = "tv_rail_width",
            )

            // Overlay rail above fixed-padding content pane so D-pad expand/collapse never relayouts the 1080p pane!
            Box(Modifier.fillMaxSize().background(TvColors.Bg)) {
                // Main 10-foot content pane (fixed 68dp left gutter)
                Box(Modifier.fillMaxSize().padding(start = 68.dp)) {
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = { fadeIn(tween(260, easing = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) togetherWith fadeOut(tween(160)) },
                        label = "tv_tab_content",
                    ) { tab ->
                        when (tab) {
                            TvNavTab.Home -> TvDashboardScreen(
                                live = live,
                                ha = app.ha,
                                onNavigate = { dst -> if (dst in visibleNavTabs) activeTab = dst },
                                onLaunchAmbient = { mode ->
                                    ambientInitialMode = mode
                                    ambientActive = true
                                },
                            )
                            TvNavTab.Cameras -> TvCamerasScreen(live = live, ha = app.ha, prefs = ambientPrefs)
                            TvNavTab.Rooms -> TvRoomsScreen(live = live, ha = app.ha)
                            TvNavTab.Energy -> TvEnergyEvScreen(live = live, ha = app.ha)
                            TvNavTab.Climate -> TvClimateWeatherScreen(live = live, ha = app.ha)
                            TvNavTab.Family -> TvFamilySecurityScreen(live = live, ha = app.ha)
                            TvNavTab.Settings -> TvSettingsScreen(
                                app = app,
                                live = live,
                                onLaunchAmbient = {
                                    ambientInitialMode = null
                                    ambientActive = true
                                },
                                onSignedOut = {},
                            )
                        }
                    }
                }

                // Collapsible Google TV Left Navigation Rail (overlays cleanly with zero content relayout)
                Column(
                    Modifier
                        .width(railWidth)
                        .fillMaxHeight()
                        .background(TvColors.BgElevated)
                        .border(1.dp, TvColors.BorderSubtle)
                        .padding(horizontal = 10.dp, vertical = 20.dp)
                        .onFocusChanged { railFocused = it.hasFocus },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(TvColors.Sky.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Home, null, tint = TvColors.Sky, modifier = Modifier.size(18.dp))
                        }
                        if (railFocused) {
                            Text(
                                live.homeName,
                                style = TvType.h3,
                                color = TvColors.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    visibleNavTabs.forEach { tab ->
                        TvRailItem(
                            label = tab.label,
                            icon = tab.icon,
                            accent = tab.accent,
                            selected = activeTab == tab,
                            expanded = railFocused,
                            onClick = { activeTab = tab },
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    TvRailItem(
                        label = "Ambient",
                        icon = Icons.Filled.Nightlight,
                        accent = TvColors.Violet,
                        selected = false,
                        expanded = railFocused,
                        onClick = {
                            ambientInitialMode = null
                            ambientActive = true
                        },
                    )
                }
            }
        }

        // #4 Cross-Device Choreography: Doorbell & Front-Motion Live Camera PiP Overlay (even over Ambient!)
        AnimatedVisibility(
            visible = activeDoorbellPip != null,
            modifier = Modifier.align(Alignment.BottomEnd).padding(24.dp),
            enter = slideInHorizontally(tween(260)) { it } + fadeIn(tween(220)),
            exit = slideOutHorizontally(tween(220)) { it } + fadeOut(tween(180)),
        ) {
            activeDoorbellPip?.let { pip ->
                TvDoorbellPipCard(
                    event = pip,
                    ha = app.ha,
                    isRestricted = live.isRestricted,
                    onUnlock = pip.primaryLock?.takeIf { !live.isRestricted && it.state == "locked" }?.let { lk ->
                        {
                            scope.launch { app.ha.callService("lock", "unlock", lk.id) }
                        }
                    },
                    onOpenCameras = {
                        dismissedPipAtMs = pip.triggeredAtMs
                        ambientActive = false
                        if (TvNavTab.Cameras in visibleNavTabs) activeTab = TvNavTab.Cameras
                    },
                    onDismiss = { dismissedPipAtMs = pip.triggeredAtMs },
                    porchLight = live.visibleEntities.values.firstOrNull { e ->
                        e.domain == "light" && e.available &&
                            listOf("porch", "front", "entry", "door").any { kw -> kw in e.id.lowercase() || kw in e.name.lowercase() }
                    },
                    onQuickReply = { msg ->
                        if (!live.isRestricted) {
                            scope.launch {
                                val tts = live.visibleEntities.values.firstOrNull { it.domain == "tts" && it.available }
                                val entrySpeaker = live.visibleEntities.values.firstOrNull { e ->
                                    e.domain == "media_player" && e.available &&
                                        listOf("porch", "front", "door", "entry", "hall").any { kw -> kw in e.id.lowercase() || kw in e.name.lowercase() }
                                } ?: live.visibleEntities.values.firstOrNull { it.domain == "media_player" && it.available }
                                if (tts != null && entrySpeaker != null) {
                                    app.ha.callService(
                                        "tts",
                                        "speak",
                                        tts.id,
                                        mapOf(
                                            "media_player_entity_id" to kotlinx.serialization.json.JsonPrimitive(entrySpeaker.id),
                                            "message" to kotlinx.serialization.json.JsonPrimitive(msg),
                                        ),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun TvDoorbellPipCard(
    event: TvDomainResolver.TvDoorbellPipEvent,
    ha: TvHaClient,
    isRestricted: Boolean,
    onUnlock: (() -> Unit)?,
    onOpenCameras: () -> Unit,
    onDismiss: () -> Unit,
    porchLight: com.houseconsole.tv.core.TvEntity? = null,
    onQuickReply: (String) -> Unit = {},
) {
    var frame by remember(event.camera.entity.id) { mutableStateOf<ImageBitmap?>(null) }
    var sentReplyLabel by remember(event.triggeredAtMs) { mutableStateOf<String?>(null) }
    val replyScope = rememberCoroutineScope()
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(event.triggeredAtMs) {
        runCatching { primaryFocus.requestFocus() }
    }

    LaunchedEffect(event.camera.entity.id, event.triggeredAtMs) {
        while (true) {
            val bmp = withContext(Dispatchers.IO) {
                ha.proxyImage(event.camera.proxyPath)?.let { b ->
                    decodeTvSampledBitmap(b, maxW = 640, maxH = 360)
                }
            }
            if (bmp != null) frame = bmp
            delay(1_200L)
        }
    }

    Column(
        Modifier
            .width(340.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xF00B1120))
            .border(1.5.dp, TvColors.Sky.copy(alpha = 0.65f), RoundedCornerShape(20.dp))
            .padding(10.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(175.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF050811)),
        ) {
            if (frame != null) {
                Image(frame!!, event.camera.entity.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.Videocam, null, tint = TvColors.InkDim, modifier = Modifier.size(38.dp).align(Alignment.Center))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))),
            )
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xD9F25F58))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
                Text("FRONT DOOR LIVE", style = TvType.eyebrow.copy(fontSize = 9.5.sp), color = Color.White)
            }
            Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                Text(event.camera.entity.name, style = TvType.h3, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(event.triggerLabel, style = TvType.bodySm.copy(fontSize = 11.sp), color = Color.White.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onUnlock != null && !isRestricted) {
                TvHoldToConfirmCard(
                    onConfirmed = onUnlock,
                    accent = TvColors.Emerald,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f),
                ) { _, holding, _ ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Emerald, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (holding) "Hold…" else "Hold Unlock",
                            style = TvType.bodySm,
                            color = if (holding) TvColors.Amber else TvColors.Ink,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            TvFocusCard(
                onClick = onOpenCameras,
                accent = TvColors.Sky,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).focusRequester(primaryFocus),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Videocam, null, tint = TvColors.Sky, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Theater", style = TvType.bodySm, color = TvColors.Ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            TvFocusCard(
                onClick = onDismiss,
                accent = TvColors.InkMuted,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Filled.Close, "Dismiss", tint = TvColors.InkMuted, modifier = Modifier.size(16.dp))
            }
        }
        if (!isRestricted) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TvFocusCard(
                    onClick = {
                        onQuickReply("Just a moment, I will be right there.")
                        sentReplyLabel = "Be right there"
                    },
                    accent = TvColors.Sky,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (sentReplyLabel == "Be right there") "Sent ✓" else "Be right there",
                        style = TvType.bodySm.copy(fontSize = 11.sp),
                        color = if (sentReplyLabel == "Be right there") TvColors.Emerald else TvColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TvFocusCard(
                    onClick = {
                        onQuickReply("Thanks, please leave the parcel by the front door.")
                        sentReplyLabel = "Leave at door"
                    },
                    accent = TvColors.Violet,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (sentReplyLabel == "Leave at door") "Sent ✓" else "Leave at door",
                        style = TvType.bodySm.copy(fontSize = 11.sp),
                        color = if (sentReplyLabel == "Leave at door") TvColors.Emerald else TvColors.Ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (porchLight != null) {
                    TvFocusCard(
                        onClick = {
                            replyScope.launch { ha.callService("light", "toggle", porchLight.id) }
                        },
                        accent = TvColors.Amber,
                        active = porchLight.isOn,
                        contentPadding = PaddingValues(horizontal = 9.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Filled.Lightbulb,
                            "Porch Light",
                            tint = if (porchLight.isOn) TvColors.Amber else TvColors.InkMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvRailItem(
    label: String,
    icon: ImageVector,
    accent: Color,
    selected: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg by animateColorAsState(
        targetValue = when {
            focused -> accent.copy(alpha = 0.28f)
            selected -> accent.copy(alpha = 0.14f)
            else -> Color.Transparent
        },
        animationSpec = tween(160),
        label = "rail_bg",
    )
    val border by animateColorAsState(
        targetValue = if (focused) accent else Color.Transparent,
        animationSpec = tween(160),
        label = "rail_border",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(if (focused) 2.dp else 0.dp, border, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                if (native.action == KeyEvent.ACTION_DOWN &&
                    (native.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || native.keyCode == KeyEvent.KEYCODE_ENTER)
                ) {
                    onClick()
                    return@onPreviewKeyEvent true
                }
                false
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .focusable()
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = when {
                focused || selected -> accent
                else -> TvColors.InkMuted
            },
            modifier = Modifier.size(20.dp),
        )
        if (expanded) {
            Text(
                label,
                style = TvType.h3.copy(fontSize = 14.sp),
                color = if (focused || selected) TvColors.Ink else TvColors.InkMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

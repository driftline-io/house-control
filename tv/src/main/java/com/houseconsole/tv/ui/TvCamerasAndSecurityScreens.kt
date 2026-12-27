package com.houseconsole.tv.ui

import android.graphics.BitmapFactory
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Blinds
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.houseconsole.tv.core.TvAmbientPrefs
import com.houseconsole.tv.core.TvCameraSummary
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvHaClient
import com.houseconsole.tv.core.TvLiveState
import com.houseconsole.tv.core.TvUrlPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 10-foot Living-Room Security Camera Wall with Full-Screen Camera Theater
 * (Media3 ExoPlayer HLS live streaming with seamless high-rate snapshot fallback + quick lock control).
 */
@Composable
fun TvCamerasScreen(
    live: TvLiveState,
    ha: TvHaClient,
    prefs: TvAmbientPrefs,
) {
    val cameras = remember(live.visibleEntities, live.visibleAreas, live.areaOf, live.isRestricted) {
        if (live.isRestricted) emptyList()
        else TvDomainResolver.resolveCameras(live.visibleEntities, live.visibleAreas, live.areaOf)
    }
    var fullScreenIdx by remember { mutableStateOf<Int?>(null) }
    if (live.isRestricted && fullScreenIdx != null) fullScreenIdx = null

    val activeIdx = fullScreenIdx?.takeIf { !live.isRestricted && it in cameras.indices }
    if (activeIdx != null) {
        BackHandler { fullScreenIdx = null }
        TvCameraTheater(
            cameras = cameras,
            initialIndex = activeIdx,
            ha = ha,
            enableHls = prefs.enableHlsStreams,
            onClose = { fullScreenIdx = null },
        )
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 18.dp, start = 22.dp, end = 34.dp, bottom = 16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Column {
                Text("SECURITY CAMERAS", style = TvType.eyebrow, color = TvColors.Sky)
                Spacer(Modifier.height(2.dp))
                Text("${cameras.size} Camera${if (cameras.size == 1) "" else "s"}", style = TvType.h1, color = TvColors.Ink)
            }
            Text("Press OK on any camera for full-screen view", style = TvType.bodySm, color = TvColors.InkMuted)
        }
        Spacer(Modifier.height(14.dp))

        if (cameras.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Filled.Videocam, null, tint = TvColors.InkDim, modifier = Modifier.size(56.dp))
                    Text("No Home Assistant cameras found", style = TvType.h2, color = TvColors.InkMuted)
                    Text("Any camera.* entity in Home Assistant appears here automatically.", style = TvType.body, color = TvColors.InkDim)
                }
            }
        } else {
            val cols = if (cameras.size <= 4) 2 else 3
            LazyVerticalGrid(
                columns = GridCells.Fixed(cols),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(4.dp),
            ) {
                itemsIndexed(cameras, key = { _, c -> c.entity.id }) { idx, cam ->
                    TvCameraTile(
                        cam = cam,
                        ha = ha,
                        refreshSec = prefs.cameraRefreshSec.coerceIn(2, 15),
                        onClick = { fullScreenIdx = idx },
                    )
                }
            }
        }
    }
}

internal fun decodeTvSampledBitmap(bytes: ByteArray, maxW: Int = 960, maxH: Int = 540): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / sample > maxW || bounds.outHeight / sample > maxH) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
}

@Composable
private fun TvCameraTile(
    cam: TvCameraSummary,
    ha: TvHaClient,
    refreshSec: Int,
    onClick: () -> Unit,
) {
    var frame by remember(cam.entity.id) { mutableStateOf<ImageBitmap?>(null) }
    var fetchFailed by remember(cam.entity.id) { mutableStateOf(false) }

    LaunchedEffect(cam.entity.id, cam.proxyPath, refreshSec, cam.entity.available) {
        if (!cam.entity.available) {
            fetchFailed = true
            return@LaunchedEffect
        }
        while (true) {
            val bmp = withContext(Dispatchers.IO) {
                ha.proxyImage(cam.proxyPath)?.let { b -> decodeTvSampledBitmap(b, maxW = 640, maxH = 360) }
            }
            if (bmp != null) {
                frame = bmp
                fetchFailed = false
            } else {
                fetchFailed = true
            }
            delay(refreshSec * 1000L)
        }
    }

    val (badgeLabel, badgeColor) = resolveTvCameraBadge(cam.entity.available, frame != null, fetchFailed)

    TvFocusCard(
        onClick = onClick,
        accent = TvColors.Sky,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.fillMaxWidth().height(206.dp),
    ) {
        Box(Modifier.fillMaxSize().background(Color(0xFF0A0F1A))) {
            if (frame != null) {
                Image(frame!!, cam.entity.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Filled.Videocam, null, tint = TvColors.InkDim, modifier = Modifier.size(44.dp).align(Alignment.Center))
            }
            Box(Modifier.fillMaxWidth().height(74.dp).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)))))
            TvCameraStatusBadge(badgeLabel, badgeColor, Modifier.align(Alignment.TopStart).padding(12.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                Text(cam.entity.name, style = TvType.h3, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                cam.areaName?.let { area ->
                    Text(area, style = TvType.bodySm, color = Color.White.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun TvCameraTheater(
    cameras: List<TvCameraSummary>,
    initialIndex: Int,
    ha: TvHaClient,
    enableHls: Boolean,
    onClose: () -> Unit,
) {
    if (cameras.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    val ctx = LocalContext.current
    var idx by remember(initialIndex) { mutableIntStateOf(initialIndex) }
    val cam = cameras[idx.coerceIn(cameras.indices)]
    var hlsUrl by remember(cam.entity.id) { mutableStateOf<String?>(null) }
    var hlsFailed by remember(cam.entity.id) { mutableStateOf(false) }
    var hlsPlaying by remember(cam.entity.id) { mutableStateOf(false) }
    var snapshot by remember(cam.entity.id) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(cam.entity.id, enableHls) {
        hlsUrl = null
        hlsFailed = false
        hlsPlaying = false
        if (enableHls && cam.entity.available) {
            hlsUrl = ha.fetchCameraHlsUrl(cam.entity.id)
        }
    }

    // Crisp 1.2s snapshot feed (serves both as instant first frame while HLS buffers and seamless fallback)
    LaunchedEffect(cam.entity.id, hlsUrl, hlsFailed, cam.entity.available) {
        if (!cam.entity.available) return@LaunchedEffect
        while (hlsUrl == null || hlsFailed) {
            val bmp = withContext(Dispatchers.IO) {
                ha.proxyImage(cam.proxyPath)?.let { b -> decodeTvSampledBitmap(b, maxW = 1280, maxH = 720) }
            }
            if (bmp != null) snapshot = bmp
            delay(1200L)
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                val native = ev.nativeKeyEvent
                if (native.action == KeyEvent.ACTION_DOWN) {
                    when (native.keyCode) {
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            idx = (idx + 1) % cameras.size
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            idx = (idx - 1 + cameras.size) % cameras.size
                            return@onPreviewKeyEvent true
                        }
                        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                            onClose()
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            },
    ) {
        val liveHls = hlsUrl?.takeIf { url ->
            val base = ha.state.value.activeUrl
            TvUrlPolicy.sameOrigin(url, base) && (TvUrlPolicy.isLocalAddress(url) || url.startsWith("https://", ignoreCase = true))
        }
        if (liveHls != null && !hlsFailed) {
            val player = remember(liveHls) {
                val httpFactory = DefaultHttpDataSource.Factory()
                    .setAllowCrossProtocolRedirects(false)
                ExoPlayer.Builder(ctx)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                    .build()
                    .apply {
                        setMediaItem(MediaItem.fromUri(liveHls))
                        playWhenReady = true
                        volume = 0f
                        addListener(object : Player.Listener {
                            override fun onIsPlayingChanged(isPlaying: Boolean) {
                                hlsPlaying = isPlaying
                            }

                            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                hlsPlaying = false
                                hlsFailed = true
                            }
                        })
                        prepare()
                    }
            }
            DisposableEffect(player) {
                onDispose { player.release() }
            }
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        useController = false
                        this.player = player
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (snapshot != null) {
            Image(snapshot!!, cam.entity.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }

        // Top HUD bar
        val (hudLabel, hudColor) = resolveTvCameraBadge(
            available = cam.entity.available,
            hasFrame = snapshot != null,
            fetchFailed = false,
            isLiveHls = liveHls != null && !hlsFailed,
            hlsPlaying = hlsPlaying,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                .padding(horizontal = 44.dp, vertical = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(hudColor))
                Text(hudLabel, style = TvType.eyebrow.copy(fontSize = 11.sp), color = hudColor)
                Text(
                    buildString {
                        append(cam.entity.name)
                        cam.areaName?.takeIf { it.isNotBlank() }?.let { append(" · $it") }
                    },
                    style = TvType.h1,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                if (cameras.size > 1) "Camera ${idx + 1}/${cameras.size}  ·  ◄ / ► to switch  ·  Back to close"
                else "Back to close",
                style = TvType.bodySm,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * 10-foot Family Presence & Home Security (Locks, Alarm Panel, Entry Covers) screen.
 */
@Composable
fun TvFamilySecurityScreen(
    live: TvLiveState,
    ha: TvHaClient,
) {
    val scope = rememberCoroutineScope()
    val family = remember(live.visibleEntities) { TvDomainResolver.resolveFamily(live.visibleEntities) }
    val security = remember(live.visibleEntities, live.sharedConfig) {
        TvDomainResolver.resolveSecurity(live.visibleEntities, live.sharedConfig.entities)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 28.dp, bottom = 36.dp, start = 28.dp, end = 48.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        // Family Presence
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val homeCount = family.count { it.isHome }
                Text("FAMILY PRESENCE  ·  $homeCount OF ${family.size} HOME", style = TvType.eyebrow, color = TvColors.Teal)
                if (family.isEmpty()) {
                    Text("No Home Assistant person.* entities found.", style = TvType.body, color = TvColors.InkMuted)
                } else {
                    family.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            row.forEach { member ->
                                val col = if (member.isHome) TvColors.Emerald else TvColors.Sky
                                Row(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(20.dp))
                                        .background(TvColors.Surface)
                                        .border(1.dp, if (member.isHome) col.copy(alpha = 0.45f) else TvColors.Border, RoundedCornerShape(20.dp))
                                        .padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(
                                        Modifier.size(48.dp).clip(CircleShape).background(col.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(if (member.isHome) Icons.Filled.Home else Icons.Filled.Person, null, tint = col, modifier = Modifier.size(24.dp))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(member.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(member.state, style = TvType.bodySm, color = col, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        member.batteryPct?.let { b ->
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Icon(Icons.Filled.BatteryStd, null, tint = TvColors.InkMuted, modifier = Modifier.size(13.dp))
                                                Text("$b%", style = TvType.bodySm.copy(fontSize = 12.sp), color = TvColors.InkMuted)
                                            }
                                        }
                                    }
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }

        // Security Locks & Entry Covers
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("LOCKS & ENTRY ACCESS  ·  HOLD OK TO UNLOCK OR OPEN", style = TvType.eyebrow, color = TvColors.Emerald)
                val locks = security.locks
                if (locks.isEmpty() && security.entryCovers.isEmpty()) {
                    Text("No locks or entry covers configured.", style = TvType.body, color = TvColors.InkMuted)
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        locks.take(3).forEach { lock ->
                            val isLocked = lock.state == "locked"
                            if (isLocked && !live.isRestricted) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("lock", "unlock", lock.id) } },
                                    accent = TvColors.Emerald,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Lock, null, tint = TvColors.Emerald, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(lock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (holding) "Keep holding OK…" else "Locked · Hold OK to unlock", style = TvType.bodySm, color = if (holding) TvColors.Amber else TvColors.Emerald, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("lock", "lock", lock.id) } },
                                    accent = TvColors.Amber,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.LockOpen, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(lock.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Unlocked · Press OK to lock", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        security.entryCovers.take((3 - locks.size).coerceAtLeast(0)).forEach { cover ->
                            val isOpen = cover.state == "open" || cover.state == "opening"
                            if (!isOpen && !live.isRestricted) {
                                TvHoldToConfirmCard(
                                    onConfirmed = { scope.launch { ha.callService("cover", "open_cover", cover.id) } },
                                    accent = TvColors.Amber,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) { _, holding, _ ->
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Blinds, null, tint = TvColors.Sky, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(cover.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (holding) "Keep holding OK…" else "Closed · Hold OK to open", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            } else {
                                TvFocusCard(
                                    onClick = { scope.launch { ha.callService("cover", "close_cover", cover.id) } },
                                    accent = TvColors.Amber,
                                    active = true,
                                    modifier = Modifier.weight(1f).height(118.dp),
                                ) {
                                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                        Icon(Icons.Filled.Blinds, null, tint = TvColors.Amber, modifier = Modifier.size(26.dp))
                                        Column {
                                            Text(cover.name, style = TvType.h3, color = TvColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Open · Press OK to close", style = TvType.bodySm, color = TvColors.Amber, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        val used = (locks.size + security.entryCovers.size).coerceAtMost(3)
                        repeat(3 - used) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Alarm Control Panel
        security.alarm?.let { alarm ->
            item {
                val disarmed = alarm.state == "disarmed"
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("ALARM PANEL  ·  ${alarm.state.replace('_', ' ').uppercase()}", style = TvType.eyebrow, color = if (disarmed) TvColors.Sky else TvColors.Rose)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (disarmed) {
                            TvFocusCard(
                                onClick = { scope.launch { ha.callService("alarm_control_panel", "alarm_arm_home", alarm.id) } },
                                accent = TvColors.Emerald,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Emerald, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Arm Home", style = TvType.h3, color = TvColors.Ink)
                                        Text("Perimeter sensors active", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                            TvFocusCard(
                                onClick = { scope.launch { ha.callService("alarm_control_panel", "alarm_arm_away", alarm.id) } },
                                accent = TvColors.Amber,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Amber, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Arm Away", style = TvType.h3, color = TvColors.Ink)
                                        Text("Full house protection", style = TvType.bodySm, color = TvColors.InkMuted)
                                    }
                                }
                            }
                            Spacer(Modifier.weight(1f))
                        } else if (!live.isRestricted) {
                            TvHoldToConfirmCard(
                                onConfirmed = { scope.launch { ha.callService("alarm_control_panel", "alarm_disarm", alarm.id) } },
                                accent = TvColors.Rose,
                                modifier = Modifier.weight(1f).height(100.dp),
                            ) { _, holding, _ ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Icon(Icons.Filled.Shield, null, tint = TvColors.Rose, modifier = Modifier.size(28.dp))
                                    Column {
                                        Text("Disarm Alarm", style = TvType.h3, color = TvColors.Ink)
                                        Text(if (holding) "Keep holding OK…" else "Hold OK to disarm", style = TvType.bodySm, color = TvColors.Rose)
                                    }
                                }
                            }
                            Spacer(Modifier.weight(2f))
                        } else {
                            Text(
                                "Disarming is restricted in this profile.",
                                style = TvType.body,
                                color = TvColors.InkMuted,
                            )
                        }
                    }
                }
            }
        }
    }
}

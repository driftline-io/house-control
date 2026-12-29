package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun CameraWallDialog(
    cameras: List<Entity>,
    ha: HaSocket,
    still: suspend (String) -> ByteArray,
    onClose: () -> Unit,
) {
    var focusedCamId by remember { mutableStateOf<String?>(null) }
    val focusedCam = focusedCamId?.let { id -> cameras.firstOrNull { it.id == id } }
    var focusedMuted by remember(focusedCamId) { mutableStateOf(false) }
    var showEvents by remember { mutableStateOf(false) }
    var camEvents by remember { mutableStateOf<List<HaSocket.LogbookEntry>>(emptyList()) }
    var loadingEvents by remember { mutableStateOf(false) }

    LaunchedEffect(showEvents) {
        if (!showEvents) return@LaunchedEffect
        loadingEvents = true
        val now = System.currentTimeMillis()
        val raw = runCatching { ha.logbookEvents(now - 24 * 3_600_000L, now) }.getOrDefault(emptyList())
        val camWords = cameras.flatMap { c ->
            listOf(c.id.substringAfter('.').lowercase(), c.name.lowercase())
                .flatMap { it.split(Regex("[^a-z0-9]+")) }
                .filter { it.length >= 4 && it !in setOf("camera", "nest", "video", "stream") }
        }.toSet()
        camEvents = raw.filter { e ->
            val id = e.entityId?.lowercase().orEmpty()
            val name = e.name.lowercase()
            val msg = e.message.lowercase()
            val text = "$id $name $msg"
            id.startsWith("camera.") ||
                (id.startsWith("event.") && ("doorbell" in text || "chime" in text || "motion" in text || "person" in text)) ||
                (id.startsWith("binary_sensor.") && ("motion" in text || "person" in text || "doorbell" in text || "package" in text || "visitor" in text) &&
                    (camWords.isEmpty() || camWords.any { it in text } || "doorbell" in text || "front" in text || "backyard" in text || "street" in text))
        }.sortedByDescending { it.whenMs }.take(50)
        loadingEvents = false
    }

    Dialog(
        onDismissRequest = { if (focusedCamId != null) focusedCamId = null else onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val activeFocus = focusedCam
        if (activeFocus != null) {
            var live by remember(activeFocus.id) { mutableStateOf(false) }
            var failed by remember(activeFocus.id) { mutableStateOf(false) }
            var focusRetry by remember(activeFocus.id) { androidx.compose.runtime.mutableIntStateOf(0) }
            var focusFrame by remember(activeFocus.id) { mutableStateOf<ImageBitmap?>(null) }
            val monitoringOff = activeFocus.state.equals("off", ignoreCase = true)
            val supportsWebRtc by androidx.compose.runtime.produceState<Boolean?>(null, activeFocus.id) {
                value = "web_rtc" in runCatching { ha.cameraCapabilities(activeFocus.id) }.getOrDefault(emptySet())
            }
            LaunchedEffect(activeFocus.id, live, monitoringOff) {
                if (live || monitoringOff) return@LaunchedEffect
                while (true) {
                    val bmp = runCatching {
                        val bytes = still(activeFocus.id)
                        withContext(Dispatchers.Default) {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                        }
                    }.getOrNull()
                    if (bmp != null) focusFrame = bmp
                    delay(5_000)
                }
            }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (!failed && !monitoringOff && supportsWebRtc == true) {
                    androidx.compose.runtime.key(activeFocus.id, focusRetry) {
                        CameraWebRtcSurface(
                            entityId = activeFocus.id,
                            ha = ha,
                            muted = focusedMuted,
                            onLive = { live = it },
                            onFailed = { failed = true },
                            forceFresh = focusRetry > 0,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (!live) {
                    Box(Modifier.fillMaxSize().background(Color(0xFF0B0F17)), contentAlignment = Alignment.Center) {
                        focusFrame?.let { img ->
                            Image(bitmap = img, contentDescription = activeFocus.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xD9141A26))
                                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                                .then(
                                    if (failed) Modifier.clickable {
                                        CameraStreamPool.invalidate(activeFocus.id)
                                        focusRetry += 1
                                        failed = false
                                    } else Modifier
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!failed && !monitoringOff && supportsWebRtc == true) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(10.dp))
                            }
                            Text(when { monitoringOff -> "Monitoring off"; failed -> "Stream unavailable · Tap to retry"; else -> "Connecting live stream…" }, style = WcType.bodySm, color = Color.White)
                        }
                    }
                }
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(activeFocus.name, style = WcType.headlineSm, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (live) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF2FD494).copy(alpha = 0.22f)).padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF2FD494)))
                            Spacer(Modifier.width(6.dp))
                            Text("LIVE", style = WcType.label, color = Color(0xFF2FD494), maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(10.dp))
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable { focusedMuted = !focusedMuted },
                            contentAlignment = Alignment.Center,
                        ) { Icon(if (focusedMuted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp, "Mute", tint = Color.White, modifier = Modifier.size(20.dp)) }
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable { focusedCamId = null },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.FullscreenExit, "Back to grid", tint = Color.White, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }
            }
        } else {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF090A0C))
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Videocam, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (showEvents) "Camera events" else "Cameras", style = WcType.headlineSm, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (showEvents) "Last 24h motion & doorbell activity · tap to view live" else "Live feeds · tap any camera for fullscreen & audio",
                            style = WcType.bodySm.copy(fontSize = 12.sp),
                            color = Color.White.copy(alpha = 0.65f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (showEvents) Color(0xFF588DFF) else Color.White.copy(alpha = 0.14f))
                            .clickable { showEvents = !showEvents }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (showEvents) Icons.Filled.Videocam else Icons.Filled.History, null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (showEvents) "Live" else "Events", style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }

                if (showEvents) {
                    val zone = LocalHomeZone.current
                    if (loadingEvents) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                        }
                    } else if (camEvents.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text("No camera or doorbell events in the last 24 hours.", style = WcType.bodySm, color = Color.White.copy(alpha = 0.65f))
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            items(
                                camEvents.indices.toList(),
                                key = { idx -> val ev = camEvents[idx]; "${idx}_${ev.entityId}_${ev.whenMs}_${ev.name}" },
                            ) { idx ->
                                val ev = camEvents[idx]
                                val matchCam = remember(ev, cameras) {
                                    val txt = "${ev.entityId.orEmpty()} ${ev.name}".lowercase()
                                    cameras.firstOrNull { c ->
                                        val slug = c.id.substringAfter('.').lowercase()
                                        slug in txt || c.name.lowercase() in txt ||
                                            c.name.lowercase().split(' ').filter { it.length >= 4 }.any { it in txt }
                                    } ?: cameras.firstOrNull()
                                }
                                val isDoorbell = "doorbell" in "${ev.entityId} ${ev.name}".lowercase()
                                val dotColor = if (isDoorbell) Color(0xFFF2AE30) else Color(0xFF4DB6F2)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp))
                                        .clickable(enabled = matchCam != null) {
                                            matchCam?.let {
                                                showEvents = false
                                                focusedCamId = it.id
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(9.dp).clip(CircleShape).background(dotColor))
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(ev.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(ev.message, style = WcType.bodySm.copy(fontSize = 12.sp), color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            Instant.ofEpochMilli(ev.whenMs).atZone(zone).format(ACTIVITY_TIME),
                                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                            color = Color.White.copy(alpha = 0.6f),
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                        if (matchCam != null) {
                                            Text("Live ›", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFF649EFF), maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (cameras.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text("No cameras configured in Home Assistant.", style = WcType.bodySm, color = Color.White.copy(alpha = 0.65f))
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 260.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        itemsIndexed(cameras, key = { _, c -> c.id }) { idx, cam ->
                            CameraWallTile(cam = cam, ha = ha, still = still, startDelayMs = idx * 700L) {
                                focusedCamId = cam.id
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Bounded in-memory camera preview LRU cleared on sign-out/account switch. */
internal object CameraWallPreviewCache {
    private val cache = object : LinkedHashMap<String, ImageBitmap>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 24
    }
    @Synchronized fun get(entityId: String): ImageBitmap? = cache[entityId]
    @Synchronized fun put(entityId: String, bmp: ImageBitmap) { cache[entityId] = bmp }
    @Synchronized fun clear() { cache.clear() }
}

@Composable
internal fun CameraWallTile(
    cam: Entity,
    ha: HaSocket,
    still: suspend (String) -> ByteArray,
    startDelayMs: Long = 0L,
    onClick: () -> Unit,
) {
    var live by remember(cam.id) { mutableStateOf(false) }
    var failed by remember(cam.id) { mutableStateOf(false) }
    var supportsWebRtc by remember(cam.id) { mutableStateOf<Boolean?>(null) }
    var attempt by remember(cam.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    var lastError by remember(cam.id) { mutableStateOf<String?>(null) }
    var frame by remember(cam.id) { mutableStateOf(CameraWallPreviewCache.get(cam.id)) }
    val monitoringOff = cam.state.equals("off", ignoreCase = true)

    LaunchedEffect(cam.id) {
        val caps = runCatching { ha.cameraCapabilities(cam.id) }.getOrNull().orEmpty()
        supportsWebRtc = caps.isEmpty() || "web_rtc" in caps
    }

    val maxAutoRetries = 3
    val isRateLimited = remember(lastError) {
        val e = lastError?.lowercase().orEmpty()
        "429" in e || "rate" in e || "quota" in e || "exhausted" in e || "too many" in e
    }

    // Automatic exponential backoff retries (4s, 10s, 20s) for Nest SDM rate-limit windows
    LaunchedEffect(cam.id, failed, attempt, supportsWebRtc) {
        if (supportsWebRtc == false) return@LaunchedEffect
        if (failed && attempt < maxAutoRetries) {
            val backoffMs = when (attempt) {
                0 -> 4_000L
                1 -> 10_000L
                else -> 20_000L
            }
            delay(backoffMs)
            CameraStreamPool.invalidate(cam.id)
            attempt += 1
            failed = false
        }
    }

    LaunchedEffect(cam.id, live, monitoringOff) {
        if (live || monitoringOff) return@LaunchedEffect
        while (true) {
            val bmp = runCatching {
                val bytes = still(cam.id)
                withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            }.getOrNull()
            if (bmp != null) { frame = bmp; CameraWallPreviewCache.put(cam.id, bmp) }
            delay(5_000)
        }
    }

    val tileClick: () -> Unit = {
        if (failed) {
            CameraStreamPool.invalidate(cam.id)
            attempt += 1
            failed = false
            live = false
            lastError = null
        } else {
            onClick()
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0B0F17))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(18.dp))
            .clickable(onClick = tileClick),
    ) {
        if (!failed && !monitoringOff && supportsWebRtc == true) {
            androidx.compose.runtime.key(cam.id, attempt) {
                CameraWebRtcSurface(
                    entityId = cam.id,
                    ha = ha,
                    muted = true,
                    onLive = { live = it },
                    onFailed = { failed = true },
                    onErrorMessage = { lastError = it },
                    modifier = Modifier.fillMaxSize(),
                    startDelayMs = if (attempt == 0) startDelayMs else 0L,
                    forceFresh = attempt > 0,
                )
            }
        }
        if (!live) {
            val img = frame
            val exhausted = failed && attempt >= maxAutoRetries
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0F17)), contentAlignment = Alignment.Center) {
                if (img != null && !(monitoringOff && android.os.Build.VERSION.SDK_INT < 31)) {
                    Image(bitmap = img, contentDescription = cam.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().then(if (monitoringOff) Modifier.blur(16.dp) else Modifier))
                }
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(Color(0xD9141A26)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!exhausted && !monitoringOff) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White.copy(alpha = 0.85f))
                        Spacer(Modifier.width(8.dp))
                    }
                    val statusText = when {
                        monitoringOff -> "Monitoring off"
                        exhausted -> "Tap to retry"
                        failed && isRateLimited -> "Rate limited · retrying…"
                        failed -> "Retrying…"
                        else -> "Connecting…"
                    }
                    Text(statusText, style = WcType.bodySm.copy(fontSize = 12.sp), color = Color.White.copy(alpha = 0.9f))
                }
            }
        }
        // Transparent click overlay above WebView so tapping any tile opens fullscreen (or retries if failed)
        Box(Modifier.fillMaxSize().clickable(onClick = tileClick))
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (live) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFF2FD494)))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    cam.name,
                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Fullscreen, "Fullscreen", tint = Color.White, modifier = Modifier.size(17.dp)) }
            }
        }
    }
}

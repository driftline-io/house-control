package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.NvrClipRepository
import com.houseconsole.app.core.NvrEventClip
import com.houseconsole.app.core.NvrEventKind
import com.houseconsole.app.core.NvrTimelineMath
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CameraClipSessionState(
    initialClipEpochMs: Long?,
) {
    var clipMode by mutableStateOf(initialClipEpochMs != null)
    var clips by mutableStateOf<List<NvrEventClip>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var selectedClip by mutableStateOf<NvrEventClip?>(null)
    var filterKind by mutableStateOf(NvrEventKind.ALL)
    var scrubFrac by androidx.compose.runtime.mutableFloatStateOf(1f)
    var clipFailed by mutableStateOf(false)
    var clipThumb by mutableStateOf<ImageBitmap?>(null)
    var refreshNonce by androidx.compose.runtime.mutableIntStateOf(0)

    fun retryLoad() {
        refreshNonce++
    }
}

@Composable
fun rememberCameraClipSession(
    entityId: String,
    cameraName: String,
    ha: HaSocket?,
    initialClipEpochMs: Long? = null,
    pinnedFrigateUrl: String = "",
): CameraClipSessionState {
    val state = remember(entityId, initialClipEpochMs, pinnedFrigateUrl) { CameraClipSessionState(initialClipEpochMs) }
    LaunchedEffect(entityId, ha, pinnedFrigateUrl, state.refreshNonce) {
        if (ha == null) return@LaunchedEffect
        state.loading = true
        state.error = null
        val nowMs = System.currentTimeMillis()
        val res = runCatching {
            NvrClipRepository.loadClipsForCameraResult(
                ha = ha,
                cameraEntityId = entityId,
                cameraName = cameraName,
                pinnedFrigateUrl = pinnedFrigateUrl,
                nowMs = nowMs,
                forceRefresh = state.refreshNonce > 0,
            )
        }.getOrElse { err ->
            com.houseconsole.app.core.NvrClipsLoadResult(
                clips = emptyList(),
                error = err.message ?: "Failed to load recorded clips",
                hadSuccessfulSource = false,
            )
        }
        state.clips = res.clips
        state.error = res.error
        state.loading = false
        val targetTs = initialClipEpochMs
        val pick = if (targetTs != null) {
            NvrTimelineMath.clipNearEpoch(res.clips, targetTs) ?: res.clips.firstOrNull()
        } else {
            res.clips.firstOrNull()
        }
        state.selectedClip = pick
        if (pick != null && pick.startMs > 0L) {
            state.scrubFrac = NvrTimelineMath.epochMsToFraction(pick.startMs, nowMs)
        } else if (targetTs != null) {
            state.scrubFrac = NvrTimelineMath.epochMsToFraction(targetTs, nowMs)
        }
    }
    LaunchedEffect(state.selectedClip?.id, ha, pinnedFrigateUrl) {
        state.clipFailed = false
        state.clipThumb = null
        val clip = state.selectedClip ?: return@LaunchedEffect
        if (ha != null && clip.snapshotUrl.isNotBlank()) {
            val raw = runCatching { NvrClipRepository.loadSnapshotBytes(ha, clip, pinnedFrigateUrl) }.getOrNull()
            if (raw != null) {
                state.clipThumb = withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap()
                }
            }
        }
    }
    return state
}

@Composable
fun CameraClipModeBar(
    showClips: Boolean,
    clipCount: Int,
    loading: Boolean,
    onSelectLive: () -> Unit,
    onSelectClips: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ModeTogglePill(
            label = "Live Stream",
            selected = !showClips,
            accent = Color(0xFF0E7C52),
            onClick = onSelectLive,
            modifier = Modifier.weight(1f),
        )
        ModeTogglePill(
            label = if (loading) "Loading Clips…" else if (clipCount > 0) "Recorded Clips ($clipCount)" else "Recorded Clips",
            selected = showClips,
            accent = t.accent,
            onClick = onSelectClips,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ModeTogglePill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) accent else t.sunken)
            .border(1.dp, if (selected) accent else t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = WcType.label.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
            color = if (selected) t.onAccent else t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun CameraClipTimelinePanel(
    clips: List<NvrEventClip>,
    selectedClip: NvrEventClip?,
    filterKind: NvrEventKind,
    onSelectKind: (NvrEventKind) -> Unit,
    scrubFrac: Float,
    onScrubFrac: (Float) -> Unit,
    nowMs: Long,
    ha: HaSocket?,
    onSelectClip: (NvrEventClip) -> Unit,
    onJumpToLive: () -> Unit,
    pinnedFrigateUrl: String = "",
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val filtered = remember(clips, filterKind) {
        if (filterKind == NvrEventKind.ALL) clips else clips.filter { it.kind == filterKind }
    }
    val buckets = remember(filtered, nowMs) { NvrTimelineMath.bucketDensity(filtered, nowMs) }
    val filterOptions = listOf(NvrEventKind.ALL, NvrEventKind.PERSON, NvrEventKind.VEHICLE, NvrEventKind.PACKAGE, NvrEventKind.PET)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(t.surface)
            .border(1.dp, t.border, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("24H CLIP TIMELINE", style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 0.8.sp), color = t.accent, modifier = Modifier.weight(1f))
            Text("Muted by default", style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF0E7C52).copy(alpha = 0.16f))
                    .clickable(onClick = onJumpToLive)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Jump to Live", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = Color(0xFF0E7C52))
            }
        }

        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            filterOptions.forEach { k ->
                val sel = k == filterKind
                Row(
                    Modifier
                        .heightIn(min = 40.dp)
                        .clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.sunken)
                        .clickable { onSelectKind(k) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(k.icon, if (sel) t.onAccent else t.inkMuted, Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(k.label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink)
                }
            }
        }

        // 48dp interactive density scrubber with aligned -24h/-18h/-12h/-6h/Now ticks
        Column(Modifier.fillMaxWidth()) {
            val accentColor = t.accent
            val trackColor = t.border
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(t.sunken)
                    .pointerInput(Unit) {
                        detectTapGestures { pos -> onScrubFrac((pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)) }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            onScrubFrac((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp)) {
                    val midY = size.height * 0.5f
                    drawLine(trackColor, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 3f)
                    listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { f ->
                        val x = f * size.width
                        drawLine(trackColor, Offset(x, midY - 6f), Offset(x, midY + 6f), strokeWidth = 2f)
                    }
                    val maxCount = (buckets.maxOfOrNull { it.count } ?: 1).coerceAtLeast(1)
                    val bw = size.width / buckets.size.coerceAtLeast(1)
                    buckets.forEachIndexed { idx, b ->
                        if (b.count > 0) {
                            val h = (b.count.toFloat() / maxCount.toFloat()).coerceIn(0.25f, 1f) * (size.height * 0.78f)
                            val x = idx * bw + bw * 0.5f
                            val c = when (b.dominantKind) {
                                NvrEventKind.PERSON -> WcTokens.Amber
                                NvrEventKind.VEHICLE -> accentColor
                                NvrEventKind.PACKAGE -> Color(0xFF8B5CF6)
                                else -> Color(0xFF10B981)
                            }
                            drawLine(c, Offset(x, midY - h * 0.5f), Offset(x, midY + h * 0.5f), strokeWidth = (bw * 0.6f).coerceIn(3f, 8f))
                        }
                    }
                    val hx = scrubFrac.coerceIn(0f, 1f) * size.width
                    drawLine(accentColor, Offset(hx, 0f), Offset(hx, size.height), strokeWidth = 4f)
                    drawCircle(accentColor, radius = 8f, center = Offset(hx, midY))
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("-24h", "-18h", "-12h", "-6h", "Now").forEach { lbl ->
                    Text(lbl, style = WcType.bodySm.copy(fontSize = 10.sp), color = t.inkDim)
                }
            }
        }

        if (errorMessage != null && onRetry != null) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFFD93832).copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(errorMessage, style = WcType.bodySm, color = Color(0xFFD93832), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Box(
                    Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50)).background(t.accent).clickable(onClick = onRetry).padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Retry", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.onAccent)
                }
            }
        }
        if (filtered.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "No recorded ${if (filterKind == NvrEventKind.ALL) "" else "${filterKind.label.lowercase()} "}clips in the last 24 hours.",
                    style = WcType.bodySm,
                    color = t.inkMuted,
                    modifier = Modifier.weight(1f),
                )
                if (onRetry != null && errorMessage == null) {
                    Box(
                        Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).clickable(onClick = onRetry).padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Refresh", style = WcType.label.copy(fontSize = 11.sp), color = t.ink) }
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                items(filtered, key = { it.id }) { clip ->
                    NvrClipCard(clip = clip, selected = selectedClip?.id == clip.id, ha = ha, pinnedFrigateUrl = pinnedFrigateUrl, onClick = { onSelectClip(clip) })
                }
            }
        }
    }
}

@Composable
private fun NvrClipCard(
    clip: NvrEventClip,
    selected: Boolean,
    ha: HaSocket?,
    pinnedFrigateUrl: String = "",
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    var thumb by remember(clip.id) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(clip.id, ha, pinnedFrigateUrl) {
        if (ha == null || clip.snapshotUrl.isBlank()) return@LaunchedEffect
        val raw = runCatching { NvrClipRepository.loadSnapshotBytes(ha, clip, pinnedFrigateUrl) }.getOrNull() ?: return@LaunchedEffect
        thumb = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(raw, 0, raw.size)?.asImageBitmap() }
    }
    Column(
        Modifier
            .width(152.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) t.accent.copy(alpha = 0.14f) else t.sunken)
            .border(1.5.dp, if (selected) t.accent else t.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(76.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF0F131B)),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(thumb!!, clip.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                MdiIcon(clip.kind.icon, Color.White.copy(alpha = 0.7f), Modifier.size(22.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            MdiIcon(clip.kind.icon, if (selected) t.accent else t.inkMuted, Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text(clip.label, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Text(
            buildString {
                append(NvrTimelineMath.formatClockTime(clip.startMs))
                if (clip.zone.isNotBlank()) append(" · ${clip.zone}")
            },
            style = WcType.bodySm.copy(fontSize = 10.5.sp),
            color = t.inkMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun CameraClipSection(
    clipState: CameraClipSessionState,
    ha: HaSocket,
    onPlayLive: () -> Unit,
    pinnedFrigateUrl: String = "",
) {
    val nowMs = remember(clipState.clips.size, clipState.filterKind) { System.currentTimeMillis() }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CameraClipModeBar(
            showClips = clipState.clipMode,
            clipCount = clipState.clips.size,
            loading = clipState.loading,
            onSelectLive = {
                clipState.clipMode = false
                onPlayLive()
            },
            onSelectClips = {
                clipState.clipMode = true
                if (clipState.selectedClip == null) clipState.selectedClip = clipState.clips.firstOrNull()
            },
        )
        if (clipState.clipMode) {
            CameraClipTimelinePanel(
                clips = clipState.clips,
                selectedClip = clipState.selectedClip,
                filterKind = clipState.filterKind,
                onSelectKind = { kind ->
                    clipState.filterKind = kind
                    val list = if (kind == NvrEventKind.ALL) clipState.clips else clipState.clips.filter { it.kind == kind }
                    if (clipState.selectedClip !in list) clipState.selectedClip = list.firstOrNull()
                },
                scrubFrac = clipState.scrubFrac,
                onScrubFrac = { frac ->
                    clipState.scrubFrac = frac
                    val pool = if (clipState.filterKind == NvrEventKind.ALL) clipState.clips else clipState.clips.filter { it.kind == clipState.filterKind }
                    NvrTimelineMath.clipNearEpoch(pool, NvrTimelineMath.fractionToEpochMs(frac, nowMs))?.let {
                        clipState.selectedClip = it
                    }
                },
                nowMs = nowMs,
                ha = ha,
                onSelectClip = { clip ->
                    clipState.selectedClip = clip
                    if (clip.startMs > 0L) {
                        clipState.scrubFrac = NvrTimelineMath.epochMsToFraction(clip.startMs, nowMs)
                    }
                },
                onJumpToLive = {
                    clipState.clipMode = false
                    onPlayLive()
                },
                pinnedFrigateUrl = pinnedFrigateUrl,
                errorMessage = clipState.error,
                onRetry = { clipState.retryLoad() },
            )
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun CameraClipVideoPlayer(
    clip: NvrEventClip?,
    ha: HaSocket?,
    muted: Boolean,
    fallbackStill: ImageBitmap?,
    state: CameraClipSessionState,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var ready by remember(clip?.id) { mutableStateOf(false) }
    var clipExoRef by remember(clip?.id) { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
    LaunchedEffect(muted, clipExoRef) { clipExoRef?.volume = if (muted) 0f else 1f }

    Box(Modifier.fillMaxSize().background(Color(0xFF0B0F17)), contentAlignment = Alignment.Center) {
        if (clip != null && !state.clipFailed) {
            val factory = remember(ctx, ha) {
                val ok = ha?.buildMediaDataSourceClient()
                    ?: okhttp3.OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
                androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                    androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(ok),
                )
            }
            val player = remember(clip.id, clip.clipUrl, factory) {
                androidx.media3.exoplayer.ExoPlayer.Builder(ctx).setMediaSourceFactory(factory).build().apply {
                    volume = 0f
                    addListener(object : androidx.media3.common.Player.Listener {
                        override fun onPlaybackStateChanged(s: Int) {
                            if (s == androidx.media3.common.Player.STATE_READY) ready = true
                        }
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            ready = false
                            state.clipFailed = true
                        }
                    })
                    setMediaItem(androidx.media3.common.MediaItem.fromUri(clip.clipUrl))
                    prepare()
                    playWhenReady = true
                }.also { clipExoRef = it }
            }
            DisposableEffect(player) { onDispose { clipExoRef = null; player.release() } }
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { c -> androidx.media3.ui.PlayerView(c).apply { this.player = player; useController = true } },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (!ready) {
            val img = state.clipThumb ?: fallbackStill
            img?.let { Image(it, clip?.label ?: "Clip preview", Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.65f) }
            if (clip != null && !state.clipFailed) {
                CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.5.dp)
            } else {
                Text(
                    if (clip == null) "Select a recorded event below" else "Clip playback unavailable — showing event snapshot",
                    style = WcType.bodySm,
                    color = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

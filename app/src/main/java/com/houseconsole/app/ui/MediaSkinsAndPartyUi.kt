package com.houseconsole.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.houseconsole.app.media.MusicAssistantClient
import com.houseconsole.app.media.MusicAssistantClient.MaChildItem
import com.houseconsole.app.media.MusicAssistantClient.MaLibraryItem
import com.houseconsole.app.media.MusicAssistantClient.MaPartyState
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.core.net.toUri

private val SPINE_PALETTE = listOf(
    Color(0xFF2E5B7D), Color(0xFF7D3B46), Color(0xFF2C6B5B), Color(0xFF6B532B),
    Color(0xFF4D427A), Color(0xFF8C4A2F), Color(0xFF315E63), Color(0xFF5D4037),
)

private fun spineColorFor(seed: String): Color =
    SPINE_PALETTE[abs(seed.hashCode()) % SPINE_PALETTE.size]

private fun fmtDurSec(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

/**
 * Clean-room opt-in Retro Shelf / Tape Deck / Valve Radio media skins (all animations strictly
 * frozen when [LocalMotionLevel] is [MotionLevel.STILL]) plus MA Party Mode Jukebox overlay.
 */
@Composable
fun RetroMediaSkinContainer(
    library: Map<String, List<MaLibraryItem>>,
    connected: Boolean,
    playing: Boolean,
    selectedPlayerId: String,
    maClient: MusicAssistantClient,
    onToast: (String) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val tabs = remember { listOf("album" to "Albums", "playlist" to "Playlists", "podcast" to "Podcasts", "audiobook" to "Books", "radio" to "Radio") }
    var activeKind by remember { mutableStateOf("album") }
    var selectedItem by remember { mutableStateOf<MaLibraryItem?>(null) }
    var children by remember { mutableStateOf<List<MaChildItem>>(emptyList()) }
    var presetIndex by remember { mutableIntStateOf(0) }
    val items = library[activeKind].orEmpty()

    androidx.compose.runtime.LaunchedEffect(activeKind, items.firstOrNull()?.key) {
        if (activeKind in setOf("playlist", "podcast", "audiobook") && selectedItem == null) {
            val first = items.firstOrNull() ?: return@LaunchedEffect
            selectedItem = first
            children = maClient.fetchChildren(first)
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!connected) {
            WcCard(padding = 14.dp) {
                Text("Connect Music Assistant in Settings or below to load CD spines, cassettes, podcasts, audiobooks & valve radio presets.", style = WcType.bodySm, color = t.inkMuted)
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEach { (kind, lbl) ->
                val sel = activeKind == kind
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(if (sel) t.accent else t.sunken)
                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50))
                        .clickable { activeKind = kind; selectedItem = null; children = emptyList() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(lbl, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                }
            }
        }
        when (activeKind) {
            "album" -> RetroCdShelfView(
                albums = items,
                selectedKey = selectedItem?.key,
                onSelect = { item ->
                    selectedItem = item
                    scope.launch { children = maClient.fetchChildren(item) }
                },
                onPlay = { uri ->
                    scope.launch {
                        val ok = maClient.playUri(selectedPlayerId, uri)
                        onToast(if (ok) "Playing album" else "Select an active player")
                    }
                },
                children = if (selectedItem?.kind == "album") children else emptyList(),
            )
            "playlist" -> RetroTapeDeckView(
                playlists = items,
                activePlaylist = selectedItem?.takeIf { it.kind == "playlist" } ?: items.firstOrNull(),
                playing = playing,
                tracks = if (selectedItem?.kind == "playlist") children else emptyList(),
                onSelect = { pl ->
                    selectedItem = pl
                    scope.launch { children = maClient.fetchChildren(pl) }
                },
                onPlay = { uri ->
                    scope.launch {
                        val ok = maClient.playUri(selectedPlayerId, uri)
                        onToast(if (ok) "Playing cassette" else "Select an active player")
                    }
                },
            )
            "radio" -> RetroRadioDialView(
                stations = items,
                selectedIndex = presetIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0)),
                onTune = { idx, st ->
                    presetIndex = idx
                    scope.launch {
                        val ok = maClient.playUri(selectedPlayerId, st.uri)
                        onToast(if (ok) "Tuned to ${st.title}" else "Select an active player")
                    }
                },
            )
            else -> RichPodcastAudiobookSheet(
                kind = activeKind,
                items = items,
                selectedItem = selectedItem?.takeIf { it.kind == activeKind },
                children = if (selectedItem?.kind == activeKind) children else emptyList(),
                onSelect = { it ->
                    selectedItem = it
                    scope.launch { children = maClient.fetchChildren(it) }
                },
                onPlay = { uri, startSec ->
                    scope.launch {
                        val ok = maClient.playUri(selectedPlayerId, uri, startSec)
                        onToast(if (ok) "Playing" else "Select an active player")
                    }
                },
                onSkip = { delta ->
                    scope.launch { maClient.skipRelative(selectedPlayerId, delta) }
                },
            )
        }
    }
}

@Composable
fun RetroCdShelfView(
    albums: List<MaLibraryItem>,
    selectedKey: String?,
    children: List<MaChildItem> = emptyList(),
    onSelect: (MaLibraryItem) -> Unit,
    onPlay: (String) -> Unit,
) {
    val t = LocalWc.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (albums.isEmpty()) {
            Text("No albums in Music Assistant library yet.", style = WcType.bodySm, color = t.inkMuted)
            return
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF1A1F26)).border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp)).horizontalScroll(rememberScrollState()).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            albums.take(60).forEach { alb ->
                val sel = alb.key == selectedKey
                val bg = spineColorFor(alb.key)
                Column(
                    Modifier.width(if (sel) 66.dp else 44.dp).height(148.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Brush.verticalGradient(listOf(bg.copy(alpha = 0.95f), bg.copy(alpha = 0.72f))))
                        .border(if (sel) 2.dp else 1.dp, if (sel) Color(0xFFFFD166) else Color.White.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                        .clickable { onSelect(alb) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val hiRes = alb.qualityBadge.contains("HI-RES") || alb.qualityBadge.contains("FLAC")
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.dp)).background(if (hiRes) Color(0xFF2FD494) else Color(0xFF60A5FA)))
                    Text(alb.title, style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp), color = Color.White, maxLines = 4, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    Text(alb.year?.toString() ?: alb.qualityBadge.take(4), style = WcType.label.copy(fontSize = 8.5.sp), color = Color.White.copy(alpha = 0.75f), maxLines = 1)
                }
            }
        }
        val active = albums.firstOrNull { it.key == selectedKey }
        if (active != null) {
            WcCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(active.title, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(active.subtitle, active.qualityBadge).filter { it.isNotBlank() }.joinToString(" · "), style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted)
                    }
                    Box(Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable { onPlay(active.uri) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text("Play", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.onAccent)
                    }
                }
                if (children.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    children.take(12).forEach { tr ->
                        Row(Modifier.fillMaxWidth().clickable { onPlay(tr.uri) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${tr.index}. ${tr.title}", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(fmtDurSec(tr.durationSec), style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RetroTapeDeckView(
    playlists: List<MaLibraryItem>,
    activePlaylist: MaLibraryItem?,
    playing: Boolean,
    tracks: List<MaChildItem> = emptyList(),
    onSelect: (MaLibraryItem) -> Unit,
    onPlay: (String) -> Unit,
) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val spinAngle = if (!isStill && playing) {
        val inf = rememberInfiniteTransition(label = "reel")
        inf.animateFloat(0f, 360f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "reel_ang").value
    } else 0f
    val vuPulse = if (!isStill && playing) {
        val inf = rememberInfiniteTransition(label = "vu")
        inf.animateFloat(0.25f, 0.9f, infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse), label = "vu_lvl").value
    } else if (playing) 0.55f else 0.1f

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Cassette deck chassis
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF2B323C), Color(0xFF1A1F26))))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp)).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(activePlaylist?.title ?: "Select a cassette", style = WcType.body.copy(fontWeight = FontWeight.Bold), color = Color(0xFFF3F6FB), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (activePlaylist != null) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFE07A2F)).clickable { onPlay(activePlaylist.uri) }.padding(horizontal = 12.dp, vertical = 5.dp)) {
                        Text("Play", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = Color.White)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(72.dp)) {
                drawRoundRect(Color(0xFF11151B), Offset.Zero, size, CornerRadius(14f, 14f))
                val r = size.height * 0.32f
                listOf(size.width * 0.3f, size.width * 0.7f).forEach { cx ->
                    val cy = size.height * 0.5f
                    rotate(spinAngle, Offset(cx, cy)) {
                        drawCircle(Color(0xFFD8DEE9), radius = r, center = Offset(cx, cy), style = Stroke(width = 5f))
                        for (k in 0..2) {
                            rotate(k * 120f, Offset(cx, cy)) {
                                drawLine(Color(0xFFD8DEE9), Offset(cx, cy - r * 0.85f), Offset(cx, cy - r * 0.2f), strokeWidth = 4f)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                val barWeights = listOf(0.55f, 0.85f, 0.7f, 0.95f, 0.65f, 0.8f, 0.5f, 0.75f)
                barWeights.forEachIndexed { idx, w ->
                    val h = (16f * vuPulse * w).coerceIn(3f, 16f)
                    val col = if (idx >= 6) Color(0xFFEF4444) else if (idx >= 4) Color(0xFFF59E0B) else Color(0xFF22C55E)
                    Box(Modifier.weight(1f).height(h.dp).clip(RoundedCornerShape(2.dp)).background(col))
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            playlists.take(30).forEach { pl ->
                val sel = pl.key == activePlaylist?.key
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (sel) spineColorFor(pl.key) else t.sunken)
                        .border(1.dp, if (sel) Color(0xFFFFD166) else t.border, RoundedCornerShape(10.dp))
                        .clickable { onSelect(pl) }.padding(horizontal = 12.dp, vertical = 8.dp),
                ) { Text(pl.title, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink, maxLines = 1) }
            }
        }
        tracks.take(10).forEach { tr ->
            Row(Modifier.fillMaxWidth().clickable { onPlay(tr.uri) }.padding(horizontal = 6.dp, vertical = 3.dp)) {
                Text(tr.title, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(fmtDurSec(tr.durationSec), style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RetroRadioDialView(
    stations: List<MaLibraryItem>,
    selectedIndex: Int,
    onTune: (Int, MaLibraryItem) -> Unit,
) {
    val t = LocalWc.current
    val isStill = LocalMotionLevel.current == MotionLevel.STILL
    val frac = if (stations.size > 1) selectedIndex.toFloat() / (stations.size - 1).toFloat() else 0.5f
    val animatedFrac by animateFloatAsState(
        targetValue = frac,
        animationSpec = if (isStill) snap() else Motion.SpringFocus,
        label = "radio_needle",
    )
    val dialGlow = if (!isStill) Color(0xFFFFC15E) else Color(0xFFE0A44D)

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF3E2D1C), Color(0xFF21170E))))
                .border(1.dp, Color(0xFFD99B43).copy(alpha = 0.45f), RoundedCornerShape(18.dp)).padding(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Radio, null, tint = dialGlow, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stations.getOrNull(selectedIndex)?.title ?: "No stations saved", style = WcType.body.copy(fontWeight = FontWeight.Bold), color = Color(0xFFFFF3DC), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                drawRoundRect(Color(0xFF1A120A), Offset.Zero, size, CornerRadius(10f, 10f))
                for (i in 0..16) {
                    val x = size.width * (0.06f + 0.88f * (i / 16f))
                    val major = i % 4 == 0
                    drawLine(dialGlow.copy(alpha = if (major) 0.9f else 0.45f), Offset(x, if (major) 8f else 16f), Offset(x, size.height - 8f), strokeWidth = if (major) 2.5f else 1.5f)
                }
                val nx = size.width * (0.06f + 0.88f * animatedFrac)
                drawLine(Color(0xFFEF4444), Offset(nx, 2f), Offset(nx, size.height - 2f), strokeWidth = 5f)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            stations.take(12).forEachIndexed { idx, st ->
                val sel = idx == selectedIndex
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (sel) Color(0xFFD99B43) else t.sunken)
                        .border(1.dp, if (sel) Color(0xFFFFD166) else t.border, RoundedCornerShape(10.dp))
                        .clickable { onTune(idx, st) }.padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text(st.title, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) Color(0xFF1F140A) else t.ink, maxLines = 1) }
            }
        }
    }
}

@Composable
fun RichPodcastAudiobookSheet(
    kind: String,
    items: List<MaLibraryItem>,
    selectedItem: MaLibraryItem?,
    children: List<MaChildItem>,
    onSelect: (MaLibraryItem) -> Unit,
    onPlay: (uri: String, startSec: Int) -> Unit,
    onSkip: (deltaSec: Int) -> Unit,
) {
    val t = LocalWc.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.isEmpty()) {
            Text("No ${if (kind == "podcast") "podcasts" else "audiobooks"} found in Music Assistant.", style = WcType.bodySm, color = t.inkMuted)
            return
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items.take(30).forEach { it ->
                val sel = it.key == selectedItem?.key
                Column(
                    Modifier.width(126.dp).clip(RoundedCornerShape(12.dp)).background(if (sel) spineColorFor(it.key) else t.sunken)
                        .border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(12.dp))
                        .clickable { onSelect(it) }.padding(10.dp),
                ) {
                    Text(it.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sub = if (kind == "audiobook" && it.resumePositionSec > 0) "Resume ${fmtDurSec(it.resumePositionSec)}" else it.subtitle.ifBlank { "${it.totalEpisodes} eps" }
                    Text(sub, style = WcType.label.copy(fontSize = 10.sp), color = if (sel) Color.White.copy(alpha = 0.8f) else t.inkMuted, maxLines = 1)
                }
            }
        }
        val active = selectedItem ?: items.first()
        WcCard(padding = 12.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(active.title, style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (kind == "audiobook" && active.resumePositionSec > 0) {
                        Text("Resume from ${fmtDurSec(active.resumePositionSec)}", style = WcType.label.copy(fontSize = 10.5.sp), color = t.accent)
                    }
                }
                if (kind == "podcast") {
                    Row(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { onSkip(-15) }.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.FastRewind, "Back 15s", tint = t.ink, modifier = Modifier.size(14.dp)); Text("-15s", style = WcType.label, color = t.ink)
                    }
                    Row(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { onSkip(30) }.padding(horizontal = 8.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("+30s", style = WcType.label, color = t.ink); Icon(Icons.Filled.FastForward, "Forward 30s", tint = t.ink, modifier = Modifier.size(14.dp))
                    }
                }
                Box(Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable { onPlay(active.uri, if (kind == "audiobook") active.resumePositionSec else 0) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(if (kind == "audiobook" && active.resumePositionSec > 0) "Resume" else "Play", style = WcType.label.copy(fontWeight = FontWeight.Bold), color = t.onAccent)
                }
            }
            children.take(12).forEach { ch ->
                Row(Modifier.fillMaxWidth().clickable { onPlay(ch.uri.ifBlank { active.uri }, ch.startSec) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ch.title, style = WcType.bodySm.copy(fontSize = 12.sp), color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(fmtDurSec(ch.durationSec), style = WcType.label.copy(fontSize = 10.sp), color = t.inkDim)
                }
            }
        }
    }
}

/** Guest-safe full-screen Party Mode Jukebox overlay for MA Party Plugin sessions. */
@Composable
fun PartyJukeboxOverlay(
    party: MaPartyState,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF141326), Color(0xFF0B0E17))))
                .statusBarsPadding().navigationBarsPadding().padding(24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.QueueMusic, null, tint = Color(0xFFFFC15E), modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text(party.partyName, style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = Color.White, modifier = Modifier.weight(1f))
                Box(Modifier.size(38.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            party.nowPlaying?.let { np ->
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.08f)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(22.dp)).padding(20.dp)) {
                    Text("NOW PLAYING", style = WcType.label.copy(letterSpacing = 1.6.sp), color = Color(0xFFFFC15E))
                    Spacer(Modifier.height(6.dp))
                    Text(np.title, style = WcType.headlineSm.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold), color = Color.White)
                    if (np.artist.isNotBlank()) Text(np.artist, style = WcType.body, color = Color.White.copy(alpha = 0.72f))
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (np.isGuestRequest) Text("Guest request", style = WcType.label, color = Color(0xFF0B0E17), modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF2FD494)).padding(horizontal = 10.dp, vertical = 4.dp))
                        if (np.isBoosted) Text("Boosted", style = WcType.label, color = Color(0xFF0B0E17), modifier = Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFFFC15E)).padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
            if (party.partyUrl.isNotBlank()) {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.06f)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Join the Party Queue", style = WcType.body.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    Text(party.partyUrl, style = WcType.bodySm, color = Color(0xFF93C5FD), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    var copied by remember { mutableStateOf(false) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF588DFF)).clickable {
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Party URL", party.partyUrl))
                                copied = true
                            }.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.ContentCopy, null, tint = Color.White, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                            Text(if (copied) "Copied!" else "Copy link", style = WcType.bodySm, color = Color.White)
                        }
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.14f)).clickable {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, party.partyUrl.toUri())) }
                            }.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.OpenInNew, null, tint = Color.White, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                            Text("Open", style = WcType.bodySm, color = Color.White)
                        }
                    }
                }
            }
            if (party.upNext.isNotEmpty()) {
                Text("UP NEXT", style = WcType.label.copy(letterSpacing = 1.4.sp), color = Color.White.copy(alpha = 0.6f))
                party.upNext.forEach { s ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (s.artist.isNotBlank()) Text(s.artist, style = WcType.label, color = Color.White.copy(alpha = 0.6f), maxLines = 1)
                        }
                        if (s.isBoosted) Text("Boosted", style = WcType.label, color = Color(0xFFFFC15E))
                        else if (s.isGuestRequest) Text("Guest", style = WcType.label, color = Color(0xFF2FD494))
                    }
                }
            }
        }
    }
}

/** Inline Music Assistant direct-link configuration row inside MediaLibraryDialog. */
@Composable
fun MusicAssistantQuickConfigSheet(
    enabled: Boolean,
    url: String,
    hasToken: Boolean,
    onSave: (enabled: Boolean, url: String, token: String) -> Unit,
) {
    val t = LocalWc.current
    var on by remember(enabled) { mutableStateOf(enabled) }
    var addr by remember(url) { mutableStateOf(url) }
    var tok by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(t.sunken).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Direct Music Assistant Link", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = { on = it })
        }
        OutlinedTextField(value = addr, onValueChange = { addr = it }, label = { Text("MA URL (https or local LAN http)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            value = tok,
            onValueChange = { tok = it },
            label = { Text(if (hasToken) "Token saved (leave blank to keep)" else "Long-lived MA token") },
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.clip(RoundedCornerShape(50)).background(t.accent).clickable { onSave(on, addr.trim(), tok.trim()) }.padding(horizontal = 14.dp, vertical = 7.dp)) {
            Text("Save & Connect", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.onAccent)
        }
    }
}

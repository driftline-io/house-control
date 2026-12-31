package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

@Composable
fun MediaLibraryDialog(
    entities: Map<String, Entity>,
    initialPlayerId: String?,
    ha: HaSocket,
    proxyArt: suspend (String) -> ByteArray,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val app = remember(ctx) { ctx.applicationContext as com.houseconsole.app.HouseApp }
    val appCfg by app.config.config.collectAsStateWithLifecycle()
    val maConnected by app.musicAssistant.connected.collectAsStateWithLifecycle()
    val maLibrary by app.musicAssistant.library.collectAsStateWithLifecycle()
    val maParty by app.musicAssistant.party.collectAsStateWithLifecycle()
    val maError by app.musicAssistant.lastError.collectAsStateWithLifecycle()
    val isHaAdmin by app.ha.isAdmin.collectAsStateWithLifecycle()
    val canEditMa = isHaAdmin && !app.ha.isRestrictedOrChildSession()
    var showMaConfig by remember { mutableStateOf(false) }
    var showPartyOverlay by remember { mutableStateOf(false) }
    var skinMode by remember(appCfg.mediaDisplaySkin) { mutableStateOf(appCfg.mediaDisplaySkin) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        app.musicAssistant.setBrowsingActive(true)
        onDispose { app.musicAssistant.setBrowsingActive(false) }
    }
    val players = remember(entities) {
        entities.values.filter { it.domain == "media_player" && it.available }
            .sortedWith(compareByDescending<Entity> { it.state == "playing" }.thenBy { it.name.lowercase() })
    }
    var selectedPlayerId by remember(initialPlayerId, players) {
        mutableStateOf(
            initialPlayerId?.takeIf { id -> players.any { it.id == id } }
                ?: players.firstOrNull()?.id.orEmpty(),
        )
    }

    data class Crumb(val title: String, val type: String?, val id: String?)
    val stack = remember { mutableStateListOf(Crumb("Library", null, null)) }
    var currentNode by remember { mutableStateOf<HaSocket.MediaBrowseItem?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var statusToast by remember { mutableStateOf<String?>(null) }

    val top = stack.lastOrNull()
    LaunchedEffect(selectedPlayerId, top?.type, top?.id) {
        if (selectedPlayerId.isBlank()) return@LaunchedEffect
        loading = true
        errorMsg = null
        val res = runCatching { ha.browseMedia(selectedPlayerId, top?.type, top?.id) }
        currentNode = res.getOrNull()
        if (res.isFailure) errorMsg = res.exceptionOrNull()?.message ?: "This speaker does not expose a browsable library"
        loading = false
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Header
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (stack.size > 1) {
                        Box(
                            Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable { stack.removeAt(stack.lastIndex) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = t.ink, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                    } else {
                        Icon(Icons.Filled.LibraryMusic, null, tint = Color(0xFFCE4D69), modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(currentNode?.title?.ifBlank { top?.title ?: "Music Library" } ?: (top?.title ?: "Music Library"), style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stack.size > 1) {
                            Text(stack.joinToString(" › ") { it.title }, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Box(Modifier.size(32.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(17.dp))
                    }
                }

                // Target speaker selector
                if (players.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        players.forEach { p ->
                            val sel = p.id == selectedPlayerId
                            Box(
                                Modifier.clip(RoundedCornerShape(50))
                                    .background(if (sel) Color(0xFFCE4D69) else t.sunken)
                                    .border(1.dp, if (sel) Color(0xFFCE4D69) else t.border, RoundedCornerShape(50))
                                    .clickable {
                                        selectedPlayerId = p.id
                                        stack.clear()
                                        stack.add(Crumb("Library", null, null))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(p.name, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                            }
                        }
                    }
                }

                // Skin & Direct MA Controls
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("modern" to "Modern", "retro_shelf" to "Shelf & Hi-Fi").forEach { (id, lbl) ->
                        val sel = skinMode == id
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (sel) t.accent else t.sunken).border(1.dp, if (sel) t.accent else t.border, RoundedCornerShape(50)).clickable {
                            skinMode = id
                            app.config.update { it.copy(mediaDisplaySkin = id) }
                        }.padding(horizontal = 11.dp, vertical = 5.dp)) {
                            Text(lbl, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = if (sel) t.onAccent else t.ink, maxLines = 1, softWrap = false)
                        }
                    }
                    if (canEditMa) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (maConnected) Color(0xFF119B67).copy(alpha = 0.16f) else t.sunken).border(1.dp, if (maConnected) Color(0xFF119B67) else t.border, RoundedCornerShape(50)).clickable { showMaConfig = !showMaConfig }.padding(horizontal = 11.dp, vertical = 5.dp)) {
                            Text(if (maConnected) "MA Linked" else "Link MA", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = if (maConnected) Color(0xFF119B67) else t.inkMuted, maxLines = 1, softWrap = false)
                        }
                    }
                    if (maParty?.active == true && appCfg.partyJukeboxEnabled) {
                        Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFFFC15E)).clickable { showPartyOverlay = true }.padding(horizontal = 11.dp, vertical = 5.dp)) {
                            Text("Party Jukebox", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold), color = Color(0xFF1F140A), maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (showMaConfig && canEditMa) {
                    MusicAssistantQuickConfigSheet(
                        enabled = appCfg.musicAssistantEnabled,
                        url = appCfg.musicAssistantUrl,
                        hasToken = app.musicAssistant.hasToken(),
                        onSave = { en, url, tok ->
                            if (tok.isNotBlank()) app.musicAssistant.saveToken(tok)
                            app.config.update { it.copy(musicAssistantEnabled = en, musicAssistantUrl = url) }
                            app.musicAssistant.connectIfEnabled(en, url, appCfg.partyJukeboxEnabled)
                            showMaConfig = false
                            statusToast = when {
                                !en -> "Direct MA disabled"
                                !com.houseconsole.app.media.MusicAssistantClient.isAllowedMaUrl(url) -> "Invalid MA URL — use HTTPS or local LAN HTTP"
                                else -> "Connecting to Music Assistant…"
                            }
                        },
                    )
                }
                maError?.let { err ->
                    Text(err, style = WcType.label, color = t.alert)
                }
                statusToast?.let { msg ->
                    Text(msg, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium), color = Color(0xFF119B67))
                }
                if (showPartyOverlay && maParty != null) {
                    PartyJukeboxOverlay(party = maParty!!, onDismiss = { showPartyOverlay = false })
                }

                // Body
                Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 240.dp, max = 500.dp)) {
                    if (skinMode == "retro_shelf") {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            RetroMediaSkinContainer(
                                library = maLibrary,
                                connected = maConnected,
                                playing = entities[selectedPlayerId]?.state == "playing",
                                selectedPlayerId = app.musicAssistant.resolveQueueId(selectedPlayerId, entities[selectedPlayerId]?.name) ?: selectedPlayerId,
                                maClient = app.musicAssistant,
                                onToast = { statusToast = it },
                            )
                        }
                    } else when {
                        players.isEmpty() -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "No available speakers or media players found.",
                                style = WcType.bodySm,
                                color = t.inkMuted,
                                textAlign = TextAlign.Center,
                            )
                        }
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                        }
                        errorMsg != null -> Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(errorMsg!!, style = WcType.bodySm, color = t.inkMuted, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text("Try selecting a supported smart speaker or streaming player above.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim, textAlign = TextAlign.Center)
                        }
                        currentNode == null || currentNode!!.children.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No items in this folder.", style = WcType.bodySm, color = t.inkMuted)
                        }
                        else -> {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                currentNode!!.children.forEach { item ->
                                    BrowseItemRow(
                                        item = item,
                                        proxyArt = proxyArt,
                                        onOpen = {
                                            if (item.canExpand) {
                                                stack.add(Crumb(item.title, item.mediaContentType, item.mediaContentId))
                                            } else if (item.canPlay && selectedPlayerId.isNotBlank()) {
                                                scope.launch {
                                                    runCatching { ha.playMedia(selectedPlayerId, item.mediaContentType, item.mediaContentId) }
                                                        .onSuccess { statusToast = "Playing \"${item.title}\" on ${entities[selectedPlayerId]?.name ?: "speaker"}" }
                                                        .onFailure { statusToast = "Playback failed: ${it.message}" }
                                                }
                                            }
                                        },
                                        onPlay = if (item.canPlay && selectedPlayerId.isNotBlank()) {
                                            {
                                                scope.launch {
                                                    runCatching { ha.playMedia(selectedPlayerId, item.mediaContentType, item.mediaContentId) }
                                                        .onSuccess { statusToast = "Playing \"${item.title}\" on ${entities[selectedPlayerId]?.name ?: "speaker"}" }
                                                        .onFailure { statusToast = "Playback failed: ${it.message}" }
                                                }
                                            }
                                        } else null,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowseItemRow(
    item: HaSocket.MediaBrowseItem,
    proxyArt: suspend (String) -> ByteArray,
    onOpen: () -> Unit,
    onPlay: (() -> Unit)?,
) {
    val t = LocalWc.current
    var thumb by remember(item.thumbnail) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(item.thumbnail) {
        val url = item.thumbnail ?: return@LaunchedEffect
        thumb = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (url.startsWith("http://") || url.startsWith("https://")) {
                    sharedMediaThumbHttp.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.bytes() else null }
                } else {
                    proxyArt(url)
                }
                bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
            }.getOrNull()
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.sunken)
            .border(1.dp, t.border, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(t.surface),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(thumb!!, item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Icon(
                    if (item.canExpand) Icons.Filled.Folder else Icons.Filled.MusicNote,
                    null,
                    tint = if (item.canExpand) t.accent else Color(0xFFCE4D69),
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val cls = item.mediaClass.replace('_', ' ').replaceFirstChar { it.uppercase() }
            if (cls.isNotBlank()) {
                Text(cls, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkMuted, maxLines = 1)
            }
        }
        if (onPlay != null) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(0xFFCE4D69).copy(alpha = 0.16f)).clickable(onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.PlayArrow, "Play", tint = Color(0xFFCE4D69), modifier = Modifier.size(20.dp))
            }
        }
    }
}

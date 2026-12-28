package com.houseconsole.app.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

data class MediaDevice(val id: String, val name: String, val kind: String)

/** media-tab.js mediaDevices: one entry per real device (the best of its copies), groups and the dashboard left out, the car too. */
fun mediaDevices(entities: Map<String, Entity>, deviceOf: Map<String, HaSocket.Device>): List<MediaDevice> {
    fun key(n: String) = n.lowercase().replace(Regex("\\[[^\\]]*\\]"), " ").replace(Regex("\\.[a-z0-9]{5,}$"), "").replace(Regex("^lge?\\s+"), "").replace(Regex("[’']"), "").replace(Regex("\\s+"), " ").trim().replace(Regex("^lge?\\s+"), "")
    val score = mapOf("playing" to 50, "paused" to 45, "buffering" to 45, "on" to 40, "idle" to 30, "standby" to 20, "off" to 10)
    data class C(val id: String, val name: String, val score: Int, var kind: String)
    val by = LinkedHashMap<String, C>()
    val cfg = com.houseconsole.app.core.Endpoints.currentConfig()
    for (e in entities.values.filter { it.domain == "media_player" && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id) }) {
        val dev = deviceOf[e.id]
        if (dev != null && (Regex("group", RegexOption.IGNORE_CASE).containsMatchIn(dev.model ?: "") || Regex("dashboard display", RegexOption.IGNORE_CASE).containsMatchIn(dev.model ?: "") || dev.manufacturer == "Music Assistant")) continue
        val name = dev?.name?.takeIf { it.isNotBlank() } ?: e.name
        val k = key(name).ifEmpty { continue }
        val s = if (e.state == "unavailable" || e.state == "unknown") -1 else (score[e.state] ?: 25) + 1
        val text = "${dev?.model ?: ""} ${dev?.name ?: ""} ${e.name}"
        val kind = if ((e.attrs["device_class"] as? JsonPrimitive)?.content == "tv" || Regex("\\btv\\b|chromecast|streamer|oled|webos", RegexOption.IGNORE_CASE).containsMatchIn(text)) "tv"
            else if (Regex("tablet|hub|display|mac|laptop|phone", RegexOption.IGNORE_CASE).containsMatchIn(text)) "other" else "speaker"
        val cur = by[k]
        val pick = if (cur == null || s > cur.score) C(e.id, name.replace(Regex("\\[[^\\]]*\\]\\s*"), "").replace(Regex("\\.[A-Z0-9]{5,}$"), ""), s, kind) else cur
        pick.kind = if (cur?.kind == "tv" || kind == "tv") "tv" else cur?.kind ?: kind
        by[k] = pick
    }
    return by.values.filter { it.score >= 0 }.map { MediaDevice(it.id, it.name, it.kind) }.sortedBy { it.name.lowercase() }
}

interface MediaActions {
    fun call(id: String, service: String)
    fun volume(id: String, v: Float)
    fun mute(id: String, muted: Boolean)
    fun selectSource(id: String, source: String) {}
    fun selectSoundMode(id: String, mode: String) {}
    fun join(leaderId: String, memberIds: List<String>) {}
    fun unjoin(memberId: String) {}
}

private object ArtworkCache {
    private val map = object : LinkedHashMap<String, ImageBitmap>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 16
    }
    @Synchronized fun get(url: String): ImageBitmap? = map[url]
    @Synchronized fun put(url: String, bmp: ImageBitmap) { map[url] = bmp }
    @Synchronized fun clear() { map.clear() }
}

fun clearMediaArtworkCache() { ArtworkCache.clear(); BlurredArtworkCache.clear() }

private object BlurredArtworkCache {
    private val map = object : LinkedHashMap<String, ImageBitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 24
    }
    @Synchronized fun get(url: String): ImageBitmap? = map[url]
    @Synchronized fun put(url: String, bmp: ImageBitmap) { map[url] = bmp }
    @Synchronized fun clear() { map.clear() }
}

/** Loads a one-shot pre-blurred backdrop for an HA entity_picture (zero per-frame GPU blur). */
@Composable
fun rememberBlurredArtwork(url: String?, loader: (suspend (String) -> ByteArray)?): ImageBitmap? {
    var bmp by remember(url) { mutableStateOf(url?.let { BlurredArtworkCache.get(it) }) }
    LaunchedEffect(url, loader) {
        if (url.isNullOrBlank() || loader == null) { bmp = null; return@LaunchedEffect }
        BlurredArtworkCache.get(url)?.let { bmp = it; return@LaunchedEffect }
        val decoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val b = loader(url)
                if (b.isEmpty()) null else createBlurredBackdrop(b, targetSize = 80, radius = 4, passes = 3)
            }.getOrNull()
        }
        if (decoded != null) BlurredArtworkCache.put(url, decoded)
        bmp = decoded
    }
    return bmp
}

/** Loads an HA entity_picture (e.g. album or TV art) lazily, cached in memory to prevent scroll flicker/jumps. */
@Composable
fun rememberArtwork(url: String?, loader: (suspend (String) -> ByteArray)?): ImageBitmap? {
    var bmp by remember(url) { mutableStateOf(url?.let { ArtworkCache.get(it) }) }
    LaunchedEffect(url, loader) {
        if (url.isNullOrBlank() || loader == null) { bmp = null; return@LaunchedEffect }
        ArtworkCache.get(url)?.let { bmp = it; return@LaunchedEffect }
        val decoded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                val b = loader(url)
                if (b.isEmpty()) return@runCatching null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 640 || bounds.outHeight / sample > 640) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) ArtworkCache.put(url, decoded)
        bmp = decoded
    }
    return bmp
}

private fun fmtMediaSecs(secs: Int): String {
    val s = secs.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%d:%02d".format(m, r)
}

/** Animated 4-bar equalizer waveform shown while a media player is actively playing. */
@Composable
fun MediaEqualizer(color: Color, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val bars = if (reduced) listOf(0.5f, 0.85f, 0.45f, 0.72f) else {
        val inf = rememberInfiniteTransition(label = "eq")
        listOf(
            inf.animateFloat(0.25f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "eq0").value,
            inf.animateFloat(0.95f, 0.2f, infiniteRepeatable(tween(560, easing = LinearEasing), RepeatMode.Reverse), label = "eq1").value,
            inf.animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(370, easing = LinearEasing), RepeatMode.Reverse), label = "eq2").value,
            inf.animateFloat(0.8f, 0.25f, infiniteRepeatable(tween(490, easing = LinearEasing), RepeatMode.Reverse), label = "eq3").value,
        )
    }
    Row(modifier.height(12.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        bars.forEach { h -> Box(Modifier.width(2.5.dp).height((12f * h).dp).clip(RoundedCornerShape(50)).background(color)) }
    }
}

/** Live animated playback progress bar (exact HA position/duration when known, or shimmering wave for live streams). */
@Composable
fun MediaProgressBar(e: Entity, accent: Color, modifier: Modifier = Modifier) {
    val t = LocalWc.current
    val playing = e.state == "playing"
    val dur = e.double("media_duration")?.takeIf { it > 0.0 }
    val basePos = e.double("media_position")
    val updatedAtMs = remember(e.attrs["media_position_updated_at"]) {
        (e.attrs["media_position_updated_at"] as? JsonPrimitive)?.content?.let {
            runCatching { java.time.OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
        }
    }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(playing, e.id, basePos, updatedAtMs) {
        nowMs = System.currentTimeMillis()
        while (playing) {
            kotlinx.coroutines.delay(250)
            nowMs = System.currentTimeMillis()
        }
    }

    val shimmer = if (playing && !LocalReducedMotion.current) {
        val inf = rememberInfiniteTransition(label = "media_wave")
        val s by inf.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.35f,
            animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Restart),
            label = "shimmer",
        )
        s
    } else {
        -0.35f
    }

    Column(modifier.fillMaxWidth()) {
        if (dur != null && basePos != null) {
            val elapsed = if (playing && updatedAtMs != null) {
                (basePos + ((nowMs - updatedAtMs).coerceAtLeast(0L) / 1000.0)).coerceIn(0.0, dur)
            } else {
                basePos.coerceIn(0.0, dur)
            }
            val frac = (elapsed / dur).toFloat().coerceIn(0f, 1f)
            Canvas(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50))) {
                drawRect(t.ink.copy(alpha = if (t.dark) 0.14f else 0.10f))
                val fillW = size.width * frac
                if (fillW > 0f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(accent.copy(alpha = 0.72f), accent),
                            startX = 0f,
                            endX = fillW,
                        ),
                        size = androidx.compose.ui.geometry.Size(fillW, size.height),
                    )
                    if (playing) {
                        val sx = fillW * shimmer
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent),
                                startX = sx - 40f,
                                endX = sx + 40f,
                            ),
                            size = androidx.compose.ui.geometry.Size(fillW, size.height),
                        )
                    }
                }
            }
            Spacer(Modifier.height(5.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    fmtMediaSecs(elapsed.toInt()),
                    style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = t.inkMuted,
                )
                Text(
                    fmtMediaSecs(dur.toInt()),
                    style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = t.inkMuted,
                )
            }
        } else if (playing) {
            // Indeterminate smooth pulse wave for streams without duration
            Canvas(Modifier.fillMaxWidth().height(3.5.dp).clip(RoundedCornerShape(50))) {
                drawRect(t.ink.copy(alpha = if (t.dark) 0.14f else 0.10f))
                val cx = size.width * shimmer
                val band = size.width * 0.38f
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.Transparent, accent.copy(alpha = 0.85f), Color.Transparent),
                        startX = cx - band / 2f,
                        endX = cx + band / 2f,
                    ),
                )
            }
        }
    }
}

private fun cleanMediaStr(raw: String?): String? =
    raw?.trim()?.takeIf {
        it.isNotEmpty() &&
            !it.equals("undefined", true) &&
            !it.equals("null", true) &&
            !it.equals("none", true) &&
            !it.equals("unknown", true)
    }

/** The Media tab: Tunet Bento media cards with playing devices first and blurred album-art glass surfaces. */
@Composable
fun MediaTab(
    entities: Map<String, Entity>,
    devices: List<MediaDevice>,
    act: MediaActions,
    image: (suspend (String) -> ByteArray)? = null,
    onOpen: ((String) -> Unit)? = null,
    kioskEnabled: Boolean = false,
    onLaunchYouTubeMusic: (() -> Unit)? = null,
    areaOf: Map<String, String> = emptyMap(),
    currentRoomAreaId: String? = null,
    currentRoomName: String? = null,
    onBrowseLibrary: ((String?) -> Unit)? = null,
    areas: List<com.houseconsole.app.ha.Area> = emptyList(),
    onFlickThrowAudio: ((srcSpeakerId: String, dstSpeakerId: String, dstAreaId: String, dstAreaName: String) -> Unit)? = null,
) {
    val t = LocalWc.current
    var showThrowRing by remember { mutableStateOf(false) }
    val ytMedia by com.houseconsole.app.kiosk.KioskMediaMonitorService.mediaState.collectAsState()
    val ytControls by com.houseconsole.app.kiosk.KioskMediaMonitorService.transportControls.collectAsState()
    val sorted = remember(devices, entities) {
        devices.sortedWith(
            compareByDescending<MediaDevice> { entities[it.id]?.state == "playing" }
                .thenByDescending { entities[it.id]?.state !in setOf("off", "standby", "unavailable") }
                .thenBy { it.name.lowercase() },
        )
    }
    val displayDevices = rememberDelayedOrder(sorted, keyOf = { it.id })
    val playingCount = sorted.count { entities[it.id]?.state == "playing" } + if (ytMedia?.isPlaying == true) 1 else 0
    val hasYouTube = (kioskEnabled && onLaunchYouTubeMusic != null) || ytMedia != null
    TabGrid(360.dp, 14.dp) {
        if (displayDevices.isEmpty() && !hasYouTube) {
            item(span = FullLine, key = "media_empty") {
                WcCard(padding = 24.dp) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        MdiIcon("speaker-off", t.inkMuted, Modifier.size(34.dp))
                        Spacer(Modifier.height(10.dp))
                        Text("No media players found", style = WcType.headlineSm, color = t.ink)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Speakers, TVs, and media players connected to Home Assistant will appear here.",
                            style = WcType.bodySm,
                            color = t.inkMuted,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            item(span = FullLine) {
                Row(Modifier.rise().fillMaxWidth().padding(top = 4.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "MEDIA PLAYERS",
                        style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold),
                        color = t.inkMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (onFlickThrowAudio != null && sorted.any { entities[it.id]?.state == "playing" } && sorted.size >= 2) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .clickable { showThrowRing = true }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text(
                                "Flick to Room",
                                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = t.accent,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    if (onBrowseLibrary != null && sorted.isNotEmpty()) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFCE4D69).copy(alpha = 0.14f))
                                .clickable { onBrowseLibrary(sorted.firstOrNull()?.id) }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text(
                                "Browse Library",
                                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = Color(0xFFCE4D69),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (playingCount == 0) "IDLE" else "$playingCount PLAYING",
                        style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold),
                        color = if (playingCount > 0) Color(0xFFCE4D69) else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            if (hasYouTube) {
                item(key = "kiosk_youtube_music") {
                    YouTubeMusicCard(ytMedia, ytControls, onLaunchYouTubeMusic)
                }
            }
            if (sorted.isNotEmpty()) {
                item(span = FullLine, key = "speaker_grouping") {
                    SpeakerGroupingCard(
                        entities = entities,
                        devices = sorted,
                        areaOf = areaOf,
                        currentRoomAreaId = currentRoomAreaId,
                        currentRoomName = currentRoomName,
                        onJoin = { leader, members -> act.join(leader, members) },
                        onUnjoin = { member -> act.unjoin(member) },
                        onVolume = { id, v -> act.volume(id, v) },
                    )
                }
            }
            items(displayDevices, key = { it.id }) { d ->
                Box(
                    Modifier.animateItem(
                        placementSpec = androidx.compose.animation.core.spring(
                            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                            stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                        ),
                    ),
                ) {
                    MediaCard(entities[d.id] ?: return@Box, d, act, image, onOpen?.let { fn -> { fn(d.id) } })
                }
            }
        }
    }
    if (showThrowRing && onFlickThrowAudio != null) {
        val activePlayer = sorted.firstOrNull { entities[it.id]?.state == "playing" } ?: sorted.firstOrNull()
        val areaNameById = remember(areas) { areas.associate { it.id to it.name } }
        val targets = remember(sorted, areaOf, areaNameById, activePlayer) {
            sorted.filter { it.id != activePlayer?.id }.map { dev ->
                val aid = areaOf[dev.id].orEmpty()
                ThrowRoomTarget(
                    areaId = aid,
                    areaName = areaNameById[aid] ?: dev.name,
                    speakerId = dev.id,
                )
            }
        }
        if (activePlayer != null && targets.isNotEmpty()) {
            FlickToRoomThrowRing(
                originLabel = currentRoomName ?: activePlayer.name,
                targets = targets,
                onThrow = { target ->
                    showThrowRing = false
                    onFlickThrowAudio(activePlayer.id, target.speakerId, target.areaId, target.areaName)
                },
                onDismiss = { showThrowRing = false },
            )
        } else {
            showThrowRing = false
        }
    }
}

/** Inline YouTube Music card with blurred artwork glass backdrop. */
@Composable
private fun YouTubeMusicCard(
    media: com.houseconsole.app.kiosk.KioskMediaMonitorService.MediaSnapshot?,
    controls: android.media.session.MediaController.TransportControls?,
    onLaunch: (() -> Unit)?,
) {
    val t = LocalWc.current
    val playing = media?.isPlaying == true
    val artBmp = remember(media?.artwork) { media?.artwork?.asImageBitmap() }
    val blurredBmp by androidx.compose.runtime.produceState<ImageBitmap?>(null, media?.artwork) {
        val src = media?.artwork ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            createBlurredBackdrop(src, targetSize = 80, radius = 4, passes = 3)
        }
    }
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.rise().fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.border, shape),
    ) {
        if (blurredBmp != null) {
            Image(blurredBmp!!, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = if (t.dark) 0.42f else 0.22f)
            Box(
                Modifier.matchParentSize().background(
                    Brush.horizontalGradient(
                        listOf(
                            if (t.dark) Color(0xCC0D1119) else Color(0xDDFFFFFF),
                            if (t.dark) Color(0x990D1119) else Color(0xAAFFFFFF),
                        ),
                    ),
                ),
            )
        }
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (onLaunch != null) Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = androidx.compose.material3.ripple(bounded = true, color = t.ink),
                        onClick = onLaunch,
                    ) else Modifier
                )
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(14.dp))
                        .background(if (playing) Color(0xFFCE4D69).copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artBmp != null) Image(artBmp, "YouTube Music", Modifier.size(54.dp), contentScale = ContentScale.Crop)
                    else MdiIcon("youtube-music", if (playing) t.ink else t.inkMuted, Modifier.size(22.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "YOUTUBE MUSIC",
                        style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                        color = if (playing) Color(0xFFCE4D69) else t.inkMuted,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        cleanMediaStr(media?.title) ?: "YouTube Music",
                        style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = cleanMediaStr(media?.artist) ?: if (playing) "Playing on this tablet" else "Tap to open"
                    Text(sub, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (onLaunch != null) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(onClick = onLaunch).padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Open",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
            if (media != null && controls != null) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { controls.skipToPrevious() }, contentAlignment = Alignment.Center) {
                        MdiIcon("skip-previous", t.ink, Modifier.size(20.dp))
                    }
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.ink).clickable {
                        if (playing) controls.pause() else controls.play()
                    }, contentAlignment = Alignment.Center) {
                        MdiIcon(if (playing) "pause" else "play", if (t.dark) Color.Black else Color.White, Modifier.size(22.dp))
                    }
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { controls.skipToNext() }, contentAlignment = Alignment.Center) {
                        MdiIcon("skip-next", t.ink, Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** A media device's Tunet-style Bento card with blurred album art when active. */
@Composable
fun MediaCard(
    e: Entity,
    d: MediaDevice,
    act: MediaActions,
    image: (suspend (String) -> ByteArray)? = null,
    onOpen: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val on = e.state !in setOf("off", "standby", "unavailable")
    val playing = e.state == "playing"
    fun a(k: String) = cleanMediaStr(e.str(k))
    val art = rememberArtwork(e.str("entity_picture"), image)
    val blurredArt = rememberBlurredArtwork(e.str("entity_picture"), image)
    val shape = RoundedCornerShape(24.dp)
    val title = a("media_title") ?: a("app_name") ?: a("source")
    val artist = a("media_artist")
    val mediaTint = if (playing) Color(0xFFCE4D69) else if (on) t.accent else t.inkMuted

    Box(
        Modifier.rise().fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.border, shape),
    ) {
        if (blurredArt != null && on) {
            Image(blurredArt, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, alpha = if (t.dark) 0.42f else 0.22f)
            Box(
                Modifier.matchParentSize().background(
                    Brush.horizontalGradient(
                        listOf(
                            if (t.dark) Color(0xCC0D1119) else Color(0xDDFFFFFF),
                            if (t.dark) Color(0x990D1119) else Color(0xAAFFFFFF),
                        ),
                    ),
                ),
            )
        }
        Column(
            Modifier.fillMaxWidth()
                .then(
                    if (onOpen != null) Modifier.clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = androidx.compose.material3.ripple(bounded = true, color = t.ink),
                        onClick = onOpen,
                    ) else Modifier
                )
                .padding(18.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(if (art != null && on) 54.dp else 40.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) mediaTint.copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    if (art != null && on) Image(art, d.name, Modifier.size(54.dp), contentScale = ContentScale.Crop)
                    else MdiIcon(if (d.kind == "tv") "television" else if (d.kind == "speaker") "speaker" else "tablet", mediaTint, Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            d.name.uppercase(),
                            style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
                            color = mediaTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (playing) {
                            Spacer(Modifier.width(7.dp))
                            MediaEqualizer(mediaTint)
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        title ?: e.state.replaceFirstChar(Char::uppercase),
                        style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                        color = t.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artist != null) {
                        Text(artist, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.size(38.dp).clip(CircleShape)
                        .background(if (on) mediaTint else t.sunken)
                        .border(1.dp, if (on) Color.Transparent else t.border, CircleShape)
                        .clickable { act.call(d.id, "toggle") },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("power", if (on) Color.White else t.ink, Modifier.size(18.dp)) }
            }
            if (on) {
                MediaProgressBar(e, mediaTint, Modifier.padding(top = 12.dp))
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { act.call(d.id, "media_previous_track") }, contentAlignment = Alignment.Center) {
                        MdiIcon("skip-previous", t.ink, Modifier.size(20.dp))
                    }
                    Box(Modifier.size(46.dp).clip(CircleShape).background(t.ink).clickable { act.call(d.id, "media_play_pause") }, contentAlignment = Alignment.Center) {
                        MdiIcon(if (playing) "pause" else "play", if (t.dark) Color.Black else Color.White, Modifier.size(22.dp))
                    }
                    Box(Modifier.size(42.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { act.call(d.id, "media_next_track") }, contentAlignment = Alignment.Center) {
                        MdiIcon("skip-next", t.ink, Modifier.size(20.dp))
                    }
                }
                e.double("volume_level")?.let { v ->
                    var drag by remember(d.id) { mutableStateOf<Float?>(null) }
                    val muted = (e.attrs["is_volume_muted"] as? JsonPrimitive)?.content == "true"
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).clip(CircleShape).clickable { act.mute(d.id, !muted) }, contentAlignment = Alignment.Center) {
                            MdiIcon(if (muted) "volume-off" else "volume-high", t.inkMuted, Modifier.size(19.dp))
                        }
                        BubbleSlider(
                            value = drag ?: v.toFloat(),
                            onValueChange = { drag = it },
                            modifier = Modifier.weight(1f).padding(start = 4.dp),
                            onValueChangeFinished = { drag?.let { act.volume(d.id, it) }; drag = null },
                            colors = SliderDefaults.colors(thumbColor = mediaTint, activeTrackColor = mediaTint, inactiveTrackColor = t.sunken),
                            bubbleColor = mediaTint,
                            active = drag != null,
                            formatValue = { "${Math.round(it * 100f)}%" },
                        )
                    }
                }
            }
        }
    }
}

/** Rich slide-up control sheet for any media player (TV, speaker, music player). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MediaSheet(
    e: Entity,
    act: MediaActions,
    image: (suspend (String) -> ByteArray)? = null,
    handoffTargets: List<Entity> = emptyList(),
    onHandoff: ((Entity) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    val on = e.state !in setOf("off", "standby", "unavailable")
    val playing = e.state == "playing"
    fun a(k: String) = cleanMediaStr(e.str(k))
    val art = rememberArtwork(a("entity_picture"), image)
    val isTv = a("device_class") == "tv" || Regex("\\btv\\b|oled|webos|chromecast|streamer", RegexOption.IGNORE_CASE).containsMatchIn("${e.id} ${e.name}")
    val title = a("media_title") ?: a("app_name") ?: a("source") ?: e.state.replaceFirstChar(Char::uppercase)
    val subtitle = listOfNotNull(a("media_artist"), a("media_album_name"), a("app_name")?.takeIf { it != title }).joinToString(" · ")
    val sources = e.strings("source_list")
    val curSource = a("source")
    val soundModes = e.strings("sound_mode_list")
    val curSoundMode = a("sound_mode")

    ModalBottomSheet(onDismissRequest = onClose, containerColor = t.surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp)
                .padding(bottom = 24.dp),
        ) {
            // Top device header + power toggle
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (playing) t.accent.copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    if (art != null) Image(art, e.name, Modifier.size(72.dp), contentScale = ContentScale.Crop)
                    else MdiIcon(if (isTv) "television" else "speaker", if (playing) t.accent else t.ink, Modifier.size(32.dp))
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.name.uppercase(), style = WcType.label, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            e.state.replaceFirstChar(Char::uppercase),
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = if (playing) Color.White else t.inkMuted,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (playing) t.accent else t.sunken)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(title, style = WcType.headlineSm, color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(subtitle, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(if (on) t.accent else t.sunken)
                        .clickable { act.call(e.id, "toggle") },
                    contentAlignment = Alignment.Center,
                ) {
                    MdiIcon("power", if (on) Color.White else t.ink, Modifier.size(22.dp))
                }
            }

            // Transport controls
            var showLyrics by remember(e.id) { mutableStateOf(false) }
            val trackTitle = a("media_title").orEmpty()
            val trackArtist = a("media_artist").orEmpty()
            val lyricsResult = rememberLyricsLookup(e, trackTitle, trackArtist, enabled = trackTitle.isNotBlank())
            Row(
                Modifier.fillMaxWidth().padding(top = 22.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(t.sunken).clickable { act.call(e.id, "media_previous_track") },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("skip-previous", t.ink, Modifier.size(24.dp)) }

                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(if (on) t.accent else t.sunken)
                        .clickable { act.call(e.id, "media_play_pause") },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon(if (playing) "pause" else "play", if (on) Color.White else t.ink, Modifier.size(30.dp)) }

                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(t.sunken).clickable { act.call(e.id, "media_next_track") },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("skip-next", t.ink, Modifier.size(24.dp)) }

                Box(
                    Modifier.size(52.dp).clip(CircleShape).background(t.sunken).clickable { act.call(e.id, "media_stop") },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("stop", t.ink, Modifier.size(22.dp)) }
            }

            if (lyricsResult != null) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (showLyrics) Color(0xFFCE4D69) else t.sunken)
                            .border(1.dp, if (showLyrics) Color(0xFFCE4D69) else t.border, RoundedCornerShape(50))
                            .clickable { showLyrics = !showLyrics }
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                    ) {
                        Text(
                            if (showLyrics) "Hide Lyrics" else "Show Lyrics",
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = if (showLyrics) Color.White else t.ink,
                        )
                    }
                }
                if (showLyrics) {
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(t.sunken)
                            .padding(12.dp),
                    ) {
                        LyricsPanel(
                            entity = e,
                            title = trackTitle,
                            artist = trackArtist,
                            lightOnDark = false,
                            modifier = Modifier.fillMaxWidth().height(186.dp),
                            preloaded = lyricsResult,
                        )
                    }
                }
            }

            // Volume slider
            e.double("volume_level")?.let { v ->
                var drag by remember(e.id) { mutableStateOf<Float?>(null) }
                val muted = a("is_volume_muted") == "true"
                val shown = drag ?: v.toFloat()
                Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("VOLUME", style = WcType.label, color = t.inkMuted, modifier = Modifier.weight(1f))
                    Text(if (muted) "Muted" else "${(shown * 100).toInt()}%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(t.sunken).clickable { act.mute(e.id, !muted) }, contentAlignment = Alignment.Center) {
                        MdiIcon(if (muted) "volume-off" else "volume-high", if (muted) t.alert else t.ink, Modifier.size(22.dp))
                    }
                    BubbleSlider(
                        value = shown,
                        onValueChange = { drag = it },
                        modifier = Modifier.weight(1f).padding(start = 10.dp),
                        onValueChangeFinished = { drag?.let { act.volume(e.id, it) }; drag = null },
                        colors = SliderDefaults.colors(thumbColor = t.accent, activeTrackColor = t.accent, inactiveTrackColor = t.sunken),
                        bubbleColor = t.accent,
                        active = drag != null,
                        formatValue = { "${Math.round(it * 100f)}%" },
                    )
                }
            }

            // #4 Follow-Me Audio Handoff ("Throw Music to Room")
            if (playing && onHandoff != null && handoffTargets.isNotEmpty()) {
                Text("THROW AUDIO TO ANOTHER ROOM", style = WcType.label, color = t.inkMuted, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    handoffTargets.take(8).forEach { target ->
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.accent.copy(alpha = 0.14f))
                                .border(1.dp, t.accent.copy(alpha = 0.36f), RoundedCornerShape(50))
                                .clickable {
                                    onHandoff(target)
                                    onClose()
                                }
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MdiIcon("speaker", t.accent, Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                target.name,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            // Source / Input selector
            if (sources.isNotEmpty()) {
                Text("SOURCE", style = WcType.label, color = t.inkMuted, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources.forEach { src ->
                        val sel = src == curSource
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) t.accent else t.sunken)
                                .then(if (sel) Modifier else Modifier.border(1.dp, t.border, RoundedCornerShape(12.dp)))
                                .clickable { act.selectSource(e.id, src) }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            Text(src, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            // Sound mode selector
            if (soundModes.isNotEmpty()) {
                Text("SOUND MODE", style = WcType.label, color = t.inkMuted, modifier = Modifier.padding(top = 18.dp, bottom = 10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    soundModes.forEach { sm ->
                        val sel = sm == curSoundMode
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (sel) t.accent else t.sunken)
                                .clickable { act.selectSoundMode(e.id, sm) }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                        ) {
                            Text(sm, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = if (sel) Color.White else t.ink)
                        }
                    }
                }
            }
        }
    }
}

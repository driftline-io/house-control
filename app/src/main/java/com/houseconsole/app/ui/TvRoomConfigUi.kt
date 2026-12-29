package com.houseconsole.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.window.Dialog
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.core.ha.CoreTvAndMediaControl
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvFavoriteBookmark
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomSpec
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TvActionPill(label: String, icon: String, bg: Color, fg: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, fg, Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun TvBookmarkPlate(bm: TvFavoriteBookmark, onClick: () -> Unit) {
    val t = LocalWc.current
    val neutralBg = if (t.dark) Color(0xFFE7EAF0) else t.sunken
    val plateInk = if (t.dark) Color(0xFF151820) else t.ink
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(neutralBg)
            .border(1.dp, t.border, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bm.number.isNotBlank()) {
            Text(bm.number, style = WcType.label.copy(fontSize = 10.5.sp, fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold), color = t.ev)
            Spacer(Modifier.width(6.dp))
        }
        Text(bm.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = plateInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Admin dialog to bundle TV + Streamer Media + Remote + AVR Audio + HDMI Input + CEC wake + volume limit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvRoomConfigDialog(
    state: TvRoomsState,
    areas: List<Area>,
    entities: Map<String, Entity>,
    onSave: (TvRoomsState) -> Unit,
    onDismiss: () -> Unit,
) {
    val t = LocalWc.current
    var name by remember { mutableStateOf("") }
    var areaId by remember { mutableStateOf(areas.firstOrNull()?.id.orEmpty()) }
    var tvEntity by remember { mutableStateOf("") }
    var streamerMedia by remember { mutableStateOf("") }
    var streamerRemote by remember { mutableStateOf("") }
    var audioEntity by remember { mutableStateOf("") }
    var tvSource by remember { mutableStateOf("") }
    var streamerType by remember { mutableStateOf("apple_tv") }
    var cecWake by remember { mutableStateOf(false) }
    var guidePip by remember { mutableStateOf(false) }
    var volLimit by remember { androidx.compose.runtime.mutableIntStateOf(75) }
    val mediaChoices = remember(entities) { entities.values.filter { it.domain == "media_player" }.sortedBy { it.name.lowercase() } }
    val remoteChoices = remember(entities) { entities.values.filter { it.domain == "remote" }.sortedBy { it.name.lowercase() } }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(t.surface).padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Configure Room TV Bundle", style = WcType.headlineSm, color = t.ink)
            state.rooms.forEach { r ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${r.name} (${r.streamerType})", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                    Box(Modifier.clickable { onSave(state.copy(rooms = state.rooms.filterNot { it.roomId == r.roomId })) }) {
                        MdiIcon("close", t.alert, Modifier.size(18.dp))
                    }
                }
            }
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Room TV Name (e.g. Living Room TV)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            EntityPickerMenu("Area", areas.map { it.id to it.name }, areaId) { areaId = it }
            EntityPickerMenu("TV Screen (media_player)", mediaChoices.map { it.id to it.name }, tvEntity) { tvEntity = it }
            EntityPickerMenu("Streamer Media", mediaChoices.map { it.id to it.name }, streamerMedia) { streamerMedia = it }
            EntityPickerMenu("Streamer Remote", remoteChoices.map { it.id to it.name }, streamerRemote) { streamerRemote = it }
            EntityPickerMenu("AVR Audio (optional)", mediaChoices.map { it.id to it.name }, audioEntity) { audioEntity = it }
            OutlinedTextField(value = tvSource, onValueChange = { tvSource = it }, label = { Text("TV HDMI Input (optional, e.g. HDMI 1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CoreTvAndMediaControl.STREAMER_TYPES.forEach { st ->
                    val sel = streamerType == st
                    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(if (sel) t.ev else t.sunken).clickable { streamerType = st }.padding(horizontal = 8.dp, vertical = 5.dp)) {
                        Text(st.replace('_', ' '), style = WcType.label.copy(fontSize = 10.sp), color = if (sel) Color.White else t.ink)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Max Vol: $volLimit%", style = WcType.bodySm.copy(fontFeatureSettings = "tnum"), color = t.ink, modifier = Modifier.weight(1f))
                TvActionPill("−", "minus", t.sunken, t.ink) { volLimit = (volLimit - 5).coerceIn(10, 100) }
                Spacer(Modifier.width(6.dp))
                TvActionPill("+", "plus", t.sunken, t.ink) { volLimit = (volLimit + 5).coerceIn(10, 100) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("HDMI-CEC cold-wake cycle", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                Switch(checked = cecWake, onCheckedChange = { cecWake = it })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Guide Picture-in-Picture action", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                Switch(checked = guidePip, onCheckedChange = { guidePip = it })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvActionPill("Close", "close", t.sunken, t.ink, Modifier.weight(1f), onDismiss)
                TvActionPill("Add TV Room", "check", t.ev, Color.White, Modifier.weight(1f)) {
                    val cleanName = name.trim().ifBlank { areas.firstOrNull { it.id == areaId }?.name?.plus(" TV") ?: "Room TV" }
                    val rid = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "tv_room" }
                    val next = TvRoomSpec(
                        roomId = rid, areaId = areaId, name = cleanName, streamerType = streamerType,
                        tvEntity = tvEntity, streamerMedia = streamerMedia, streamerRemote = streamerRemote,
                        audioEntity = audioEntity, tvSource = tvSource.trim(),
                        tvWakeViaStreamerCec = cecWake, guidePipEnabled = guidePip, volumeLimitPct = volLimit,
                    )
                    onSave(state.copy(rooms = state.rooms.filterNot { it.roomId == rid } + next))
                    name = ""
                }
            }
        }
    }
}

@Composable
private fun EntityPickerMenu(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    val t = LocalWc.current
    var open by remember { mutableStateOf(false) }
    val curLabel = options.firstOrNull { it.first == selected }?.second ?: "None"
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).clickable { open = true }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$label: $curLabel", style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            MdiIcon("chevron-down", t.inkMuted, Modifier.size(18.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("None") }, onClick = { onSelect(""); open = false })
            options.forEach { (id, nm) ->
                DropdownMenuItem(text = { Text("$nm ($id)") }, onClick = { onSelect(id); open = false })
            }
        }
    }
}

/** Inline YouTube Music card extracted from Media.kt so Media.kt stays well below its baseline cap. */
@Composable
internal fun YouTubeMusicCard(
    media: com.houseconsole.app.kiosk.KioskMediaMonitorService.MediaSnapshot?,
    controls: android.media.session.MediaController.TransportControls?,
    onLaunch: (() -> Unit)?,
) {
    val t = LocalWc.current
    val playing = media?.isPlaying == true
    val artBmp = remember(media?.artwork) { media?.artwork?.asImageBitmap() }
    val blurredBmp by produceState<ImageBitmap?>(null, media?.artwork) {
        val src = media?.artwork ?: return@produceState
        value = withContext(Dispatchers.Default) { createBlurredBackdrop(src, targetSize = 80, radius = 4, passes = 3) }
    }
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.rise().fillMaxWidth().clip(shape).background(t.surface).border(1.dp, t.border, shape)) {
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
        Column(Modifier.fillMaxWidth().then(if (onLaunch != null) Modifier.clickable(onClick = onLaunch) else Modifier).padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(if (playing) t.ev.copy(alpha = 0.16f) else t.sunken),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artBmp != null) Image(artBmp, "YouTube Music", Modifier.size(54.dp), contentScale = ContentScale.Crop)
                    else MdiIcon("youtube-music", if (playing) t.ink else t.inkMuted, Modifier.size(22.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("YOUTUBE MUSIC", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold), color = if (playing) t.ev else t.inkMuted)
                    Text(cleanMediaStr(media?.title) ?: "YouTube Music", style = WcType.body.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = cleanMediaStr(media?.artist) ?: if (playing) "Playing on this tablet" else "Tap to open"
                    Text(sub, style = WcType.bodySm.copy(fontSize = 12.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (media != null && controls != null) {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { controls.skipToPrevious() }, contentAlignment = Alignment.Center) { MdiIcon("skip-previous", t.ink, Modifier.size(20.dp)) }
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.ink).clickable { if (playing) controls.pause() else controls.play() }, contentAlignment = Alignment.Center) { MdiIcon(if (playing) "pause" else "play", if (t.dark) Color.Black else Color.White, Modifier.size(22.dp)) }
                    Box(Modifier.size(48.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { controls.skipToNext() }, contentAlignment = Alignment.Center) { MdiIcon("skip-next", t.ink, Modifier.size(20.dp)) }
                }
            }
        }
    }
}

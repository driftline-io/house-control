package com.houseconsole.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.HaTvRoomClient
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.house
import com.houseconsole.core.ha.CoreTvAndMediaControl
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvFavoriteBookmark
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomSpec
import com.houseconsole.core.ha.CoreTvAndMediaControl.TvSleepTimerState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/** Clean TV Rooms section rendered above speakers in MediaTab with observed/inferred power truth and sleep timers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TvRoomsOverviewSection(
    rooms: List<TvRoomSpec>,
    householdFavorites: List<TvFavoriteBookmark>,
    sleepTimers: Map<String, TvSleepTimerState>,
    entities: Map<String, Entity>,
    uiMode: String,
    isAdmin: Boolean,
    onOpenRemote: (TvRoomSpec) -> Unit,
    onQuickCommand: (TvRoomSpec, String, JsonPrimitive?) -> Unit,
    onOpenConfig: () -> Unit,
) {
    val t = LocalWc.current
    val simpleOrSenior = uiMode == AppConfig.UI_MODE_SIMPLE || uiMode == AppConfig.UI_MODE_SENIOR
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("television-play", t.ev, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
            Text("TV ROOMS", style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold), color = t.inkMuted, modifier = Modifier.weight(1f))
            if (isAdmin) {
                Box(Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50)).clickable { onOpenConfig() }.padding(horizontal = 11.dp, vertical = 5.dp)) {
                    Text(if (rooms.isEmpty()) "+ Add TV Room" else "Configure TVs", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cols = if (maxWidth >= 600.dp && rooms.size >= 2) 2 else 1
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rooms.chunked(cols).forEach { rowRooms ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowRooms.forEach { room ->
                            val tvState = room.tvEntity.takeIf { it.isNotBlank() }?.let { entities[it]?.state }
                            val streamerEnt = room.streamerMedia.takeIf { it.isNotBlank() }?.let { entities[it] }
                            val truth = CoreTvAndMediaControl.resolveTvPowerTruth(room, tvState, streamerEnt?.state)
                            val sleep = sleepTimers[room.roomId]
                            val minsLeft = sleep?.let { ((it.fireAtMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L) }
                            val sub = streamerEnt?.str("app_name") ?: streamerEnt?.str("media_title") ?: HouseholdCopy.formatStreamerType(room.streamerType)
                            Box(Modifier.weight(1f)) {
                                if (simpleOrSenior) {
                                    TvQuickCompactCard(room, truth, CoreTvAndMediaControl.effectiveFavorites(room, householdFavorites), { a, p -> onQuickCommand(room, a, p) }, { onOpenRemote(room) })
                                } else {
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(t.surface)
                                            .border(1.dp, if (truth.streamerAwakeWhileTvOff) t.alert.copy(alpha = 0.5f) else t.border, RoundedCornerShape(22.dp))
                                            .clickable { onOpenRemote(room) }.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(if (truth.isOn == true) t.ev.copy(alpha = 0.16f) else t.sunken), contentAlignment = Alignment.Center) {
                                            MdiIcon(if (truth.isOn == false) "television-off" else "television", if (truth.isOn == true) t.ev else t.inkMuted, Modifier.size(22.dp))
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text(room.name.ifBlank { room.roomId }, style = WcType.headlineSm, color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                                                val pillColor = if (truth.streamerAwakeWhileTvOff) t.alert else if (truth.isOn == true) t.ev else t.inkMuted
                                                Text(truth.statusLabel, style = WcType.label.copy(fontSize = 10.sp), color = if (truth.isOn == true || truth.streamerAwakeWhileTvOff) Color.White else t.inkMuted, modifier = Modifier.clip(RoundedCornerShape(50)).background(if (truth.isOn == true || truth.streamerAwakeWhileTvOff) pillColor else t.sunken).padding(horizontal = 8.dp, vertical = 2.dp))
                                                if (minsLeft != null) Text("Sleep ${minsLeft}m", style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"), color = t.accent, modifier = Modifier.clip(RoundedCornerShape(50)).background(t.accent.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp))
                                                Text(sub, style = WcType.bodySm, color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Box(Modifier.size(38.dp).clip(CircleShape).background(if (truth.isOn == true) t.ev else t.sunken).clickable { onQuickCommand(room, if (truth.isOn == true) "power_off" else "power_on", null) }, contentAlignment = Alignment.Center) {
                                            MdiIcon("power", if (truth.isOn == true) Color.White else t.ink, Modifier.size(18.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (rowRooms.size < cols) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** Accessible high-legibility TV card for Simple, Senior, and Guest sessions. */
@Composable
fun TvQuickCompactCard(
    room: TvRoomSpec,
    truth: CoreTvAndMediaControl.TvPowerTruth,
    favorites: List<TvFavoriteBookmark>,
    onCommand: (String, JsonPrimitive?) -> Unit,
    onOpenFull: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    WcCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MdiIcon("television", if (truth.isOn == true) t.ev else t.inkMuted, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(room.name.ifBlank { room.roomId }, style = WcType.headlineSm, color = t.ink)
                Text(truth.statusLabel, style = WcType.bodySm, color = if (truth.streamerAwakeWhileTvOff) t.alert else t.inkMuted)
            }
            if (onOpenFull != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.sunken).clickable { onOpenFull() }.padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Text("Remote", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink) }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvActionPill("Power", "power", if (truth.isOn == true) t.ev else t.sunken, if (truth.isOn == true) Color.White else t.ink, Modifier.weight(1f)) {
                onCommand(if (truth.isOn == true) "power_off" else "power_on", null)
            }
            TvActionPill("Play/Pause", "play", t.sunken, t.ink, Modifier.weight(1f)) {
                onCommand("key", JsonPrimitive("play_pause"))
            }
            TvActionPill("Vol −", "minus", t.sunken, t.ink, Modifier.weight(1f)) {
                onCommand("volume_step", JsonPrimitive(-room.volumeStepPct))
            }
            TvActionPill("Vol +", "plus", t.sunken, t.ink, Modifier.weight(1f)) {
                onCommand("volume_step", JsonPrimitive(room.volumeStepPct))
            }
        }
        if (favorites.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                favorites.take(4).forEach { bm ->
                    TvBookmarkPlate(bm) { onCommand("favorite", JsonPrimitive(bm.id)) }
                }
            }
        }
    }
}

/** 3-mode TV Remote Sheet (`Remote | Favorites | 123`) on phone, dual-pane on tablet, with debounced volume & sleep timers. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun TvRemoteSheet(
    room: TvRoomSpec,
    householdFavorites: List<TvFavoriteBookmark>,
    sleepTimer: TvSleepTimerState?,
    entities: Map<String, Entity>,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onUpdateFavorites: ((List<TvFavoriteBookmark>) -> Unit)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val app = remember { ctx.house }
    val scope = rememberCoroutineScope()
    val motionLevel = LocalMotionLevel.current
    var modeTab by remember { androidx.compose.runtime.mutableIntStateOf(0) } // 0=Remote, 1=Favorites, 2=123
    var digitOsd by remember { mutableStateOf("") }
    var lastStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(digitOsd) {
        if (digitOsd.isNotEmpty()) {
            delay(2400L)
            digitOsd = ""
        }
    }

    val tvEnt = room.tvEntity.takeIf { it.isNotBlank() }?.let { entities[it] }
    val stEnt = room.streamerMedia.takeIf { it.isNotBlank() }?.let { entities[it] }
    val audioEnt = (room.audioEntity.ifBlank { room.tvEntity }.ifBlank { room.streamerMedia }).takeIf { it.isNotBlank() }?.let { entities[it] }
    val truth = CoreTvAndMediaControl.resolveTvPowerTruth(room, tvEnt?.state, stEnt?.state)
    val favorites = remember(room, householdFavorites) { CoreTvAndMediaControl.effectiveFavorites(room, householdFavorites) }
    val sources = tvEnt?.strings("source_list").orEmpty()
    val curSource = tvEnt?.str("source")
    val nowMinuteMs = clockMinute()
    val minsLeft = sleepTimer?.let { ((it.fireAtMs - nowMinuteMs) / 60_000L).coerceAtLeast(1L) }

    DisposableEffect(audioEnt?.id) {
        val id = audioEnt?.id
        onDispose { if (!id.isNullOrBlank()) app.irVolumeController.stopRamp(id) }
    }

    fun sendCmd(action: String, param: JsonPrimitive? = null) {
        scope.launch {
            HaTvRoomClient.dispatchTvCommand(app.ha, room, action, param).onFailure {
                lastStatus = it.message ?: "Command failed"
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = t.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(room.name.ifBlank { room.roomId }, style = WcType.headlineSm, color = t.ink)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(truth.statusLabel, style = WcType.bodySm, color = if (truth.streamerAwakeWhileTvOff) t.alert else t.inkMuted)
                        if (minsLeft != null) {
                            Text("Sleep in ${minsLeft}m", style = WcType.label.copy(fontFeatureSettings = "tnum"), color = t.accent)
                        }
                    }
                }
                if (truth.streamerAwakeWhileTvOff && room.tvWakeViaStreamerCec) {
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(t.alert).clickable { sendCmd("power_on", null) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) { Text("Wake TV (HDMI)", style = WcType.label.copy(fontSize = 11.sp), color = Color.White) }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(if (truth.isOn == true) t.ev else t.sunken)
                        .clickable { sendCmd(if (truth.isOn == true) "power_off" else "power_on", null) },
                    contentAlignment = Alignment.Center,
                ) { MdiIcon("power", if (truth.isOn == true) Color.White else t.ink, Modifier.size(20.dp)) }
            }

            if (digitOsd.isNotEmpty()) {
                val content: @Composable () -> Unit = {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(t.ink).padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("CHANNEL", style = WcType.label, color = if (t.dark) Color.Black.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.7f))
                        Text(digitOsd, style = WcType.headlineMd.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold), color = if (t.dark) Color.Black else Color.White)
                    }
                }
                if (motionLevel == MotionLevel.STILL) content()
                else AnimatedVisibility(visible = true, enter = fadeIn(), exit = fadeOut()) { content() }
            }

            lastStatus?.let { msg ->
                Text(msg, style = WcType.bodySm, color = t.alert)
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wideTablet = maxWidth >= 560.dp
                if (!wideTablet) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Remote", "Favorites", "123").forEachIndexed { idx, title ->
                                val sel = modeTab == idx
                                Box(
                                    Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                        .background(if (sel) t.ev else t.sunken)
                                        .clickable { modeTab = idx }
                                        .padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Text(title, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = if (sel) Color.White else t.ink) }
                            }
                        }
                        when (modeTab) {
                            0 -> TvRemotePadPane(room, audioEnt, sources, curSource, minsLeft, onSend = ::sendCmd, onDebouncedVol = { v ->
                                audioEnt?.let { app.volumeCoordinator.enqueueVolume(it.id, v, limitPct = room.volumeLimitPct) }
                            }, onIrStep = { id, dir, ramp -> if (ramp) app.irVolumeController.startRamp(id, dir) else { app.irVolumeController.step(id, dir); ({}) } })
                            1 -> TvFavoritesPane(room, favorites, isAdmin, onSelect = { bm -> sendCmd("favorite", JsonPrimitive(bm.id)) }, onUpdateFavorites = onUpdateFavorites)
                            else -> TvKeypadPane(onDigit = { d ->
                                digitOsd = (digitOsd + d).take(7)
                                sendCmd("key", JsonPrimitive(d))
                            }, onAction = { a ->
                                if (a == "enter" && digitOsd.isNotEmpty()) {
                                    sendCmd("digits", JsonPrimitive(digitOsd))
                                    digitOsd = ""
                                } else {
                                    if (a == "clear") digitOsd = "" else sendCmd("key", JsonPrimitive(a))
                                }
                            })
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            TvRemotePadPane(room, audioEnt, sources, curSource, minsLeft, onSend = ::sendCmd, onDebouncedVol = { v ->
                                audioEnt?.let { app.volumeCoordinator.enqueueVolume(it.id, v, limitPct = room.volumeLimitPct) }
                            }, onIrStep = { id, dir, ramp -> if (ramp) app.irVolumeController.startRamp(id, dir) else { app.irVolumeController.step(id, dir); ({}) } })
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("FAVORITES & KEYPAD", style = WcType.label, color = t.inkMuted)
                            TvFavoritesPane(room, favorites, isAdmin, onSelect = { bm -> sendCmd("favorite", JsonPrimitive(bm.id)) }, onUpdateFavorites = onUpdateFavorites)
                            TvKeypadPane(onDigit = { d ->
                                digitOsd = (digitOsd + d).take(7)
                                sendCmd("key", JsonPrimitive(d))
                            }, onAction = { a ->
                                if (a == "enter" && digitOsd.isNotEmpty()) {
                                    sendCmd("digits", JsonPrimitive(digitOsd))
                                    digitOsd = ""
                                } else {
                                    if (a == "clear") digitOsd = "" else sendCmd("key", JsonPrimitive(a))
                                }
                            })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TvRemotePadPane(
    room: TvRoomSpec,
    audioEnt: Entity?,
    sources: List<String>,
    curSource: String?,
    sleepMinsLeft: Long?,
    onSend: (String, JsonPrimitive?) -> Unit,
    onDebouncedVol: (Float) -> Unit,
    onIrStep: ((String, Int, Boolean) -> (() -> Unit))? = null,
) {
    val t = LocalWc.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { onSend("key", JsonPrimitive("up")) },
            contentAlignment = Alignment.Center,
        ) { MdiIcon("chevron-up", t.ink, Modifier.size(26.dp)) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { onSend("key", JsonPrimitive("left")) },
                contentAlignment = Alignment.Center,
            ) { MdiIcon("chevron-left", t.ink, Modifier.size(26.dp)) }
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(t.ev)
                    .combinedClickable(onClick = { onSend("key", JsonPrimitive("select")) }, onLongClick = { onSend("key", JsonPrimitive("select_hold")) }),
                contentAlignment = Alignment.Center,
            ) { Text("OK", style = WcType.headlineSm.copy(fontWeight = FontWeight.Bold), color = Color.White) }
            Box(
                Modifier.size(56.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { onSend("key", JsonPrimitive("right")) },
                contentAlignment = Alignment.Center,
            ) { MdiIcon("chevron-right", t.ink, Modifier.size(26.dp)) }
        }
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(t.sunken).border(1.dp, t.border, CircleShape).clickable { onSend("key", JsonPrimitive("down")) },
            contentAlignment = Alignment.Center,
        ) { MdiIcon("chevron-down", t.ink, Modifier.size(26.dp)) }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvActionPill("Back", "chevron-left", t.sunken, t.ink, Modifier.weight(1f)) { onSend("key", JsonPrimitive("back")) }
            TvActionPill("Home", "home", t.sunken, t.ink, Modifier.weight(1f)) { onSend("key", JsonPrimitive("home")) }
            TvActionPill(if (room.guidePipEnabled) "Guide (PiP)" else "Guide", "menu", t.sunken, t.ink, Modifier.weight(1f)) { onSend("key", JsonPrimitive("guide")) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvActionPill("Play/Pause", "play", t.sunken, t.ink, Modifier.weight(1f)) { onSend("key", JsonPrimitive("play_pause")) }
            TvActionPill("Last Ch", "television-play", t.sunken, t.ink, Modifier.weight(1f)) { onSend("key", JsonPrimitive("last")) }
            if (room.defaultChannel.isNotBlank()) {
                TvActionPill("Watch Live", "television", t.accent.copy(alpha = 0.16f), t.accent, Modifier.weight(1f)) {
                    onSend("digits", JsonPrimitive(room.defaultChannel))
                }
            }
        }

        audioEnt?.double("volume_level")?.let { vol ->
            var drag by remember(audioEnt.id) { mutableStateOf<Float?>(null) }
            val muted = audioEnt.str("is_volume_muted") == "true"
            val maxRatio = room.volumeLimitPct.coerceIn(10, 100) / 100f
            val shown = (drag ?: vol.toFloat()).coerceIn(0f, maxRatio)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(t.sunken).clickable { onSend("mute", JsonPrimitive(!muted)) }, contentAlignment = Alignment.Center) {
                    MdiIcon(if (muted) "volume-off" else "volume-high", if (muted) t.alert else t.ink, Modifier.size(18.dp))
                }
                BubbleSlider(
                    value = shown,
                    valueRange = 0f..maxRatio,
                    onValueChange = { drag = it; onDebouncedVol(it) },
                    onValueChangeFinished = { drag?.let { onDebouncedVol(it) }; drag = null },
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    colors = SliderDefaults.colors(thumbColor = t.ev, activeTrackColor = t.ev, inactiveTrackColor = t.sunken),
                    bubbleColor = t.ev,
                    active = drag != null,
                    formatValue = { "${(it * 100f).roundToInt()}%" },
                )
                Text("${room.volumeLimitPct}% max", style = WcType.label.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"), color = t.inkDim)
            }
        }
        if (audioEnt != null && onIrStep != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(-1 to "Vol − (Hold)", 1 to "Vol + (Hold)").forEach { (dir, lbl) ->
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(12.dp))
                        .pointerInput(audioEnt.id, dir) { detectTapGestures(onPress = { val stop = onIrStep(audioEnt.id, dir, true); try { tryAwaitRelease() } finally { stop() } }) }
                        .padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(lbl, style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                    }
                }
            }
        }

        Text("SLEEP TIMER (SERVER)", style = WcType.label, color = t.inkMuted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 120).forEach { mins ->
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(10.dp))
                        .clickable { onSend("sleep_timer", JsonPrimitive(mins)) }.padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text("${mins}m", style = WcType.bodySm.copy(fontFeatureSettings = "tnum"), color = t.ink) }
            }
            if (sleepMinsLeft != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(t.alert.copy(alpha = 0.14f))
                        .clickable { onSend("clear_sleep_timer", null) }.padding(horizontal = 12.dp, vertical = 7.dp),
                ) { Text("Cancel (${sleepMinsLeft}m)", style = WcType.bodySm, color = t.alert) }
            }
        }

        if (sources.isNotEmpty()) {
            Text("HDMI / INPUT", style = WcType.label, color = t.inkMuted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { src ->
                    val sel = src == curSource
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel) t.ev else t.sunken)
                            .clickable { onSend("source", JsonPrimitive(src)) }.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) { Text(src, style = WcType.bodySm, color = if (sel) Color.White else t.ink) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvFavoritesPane(
    room: TvRoomSpec,
    favorites: List<TvFavoriteBookmark>,
    isAdmin: Boolean,
    onSelect: (TvFavoriteBookmark) -> Unit,
    onUpdateFavorites: ((List<TvFavoriteBookmark>) -> Unit)?,
) {
    val t = LocalWc.current
    var adding by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    var targetInput by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (favorites.isEmpty()) {
            Text("No favorites yet (${room.favoritesMode} mode).", style = WcType.bodySm, color = t.inkMuted)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                favorites.forEach { bm -> TvBookmarkPlate(bm) { onSelect(bm) } }
            }
        }
        if (isAdmin && onUpdateFavorites != null) {
            if (!adding) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable { adding = true }.padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Text("+ Add Channel / App / YouTube", style = WcType.label, color = t.ink) }
            } else {
                OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("Name (e.g. ABC, Netflix)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = targetInput, onValueChange = { targetInput = it }, label = { Text("Channel #, Package ID, or YouTube URL/ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvActionPill("Save", "check", t.ev, Color.White, Modifier.weight(1f)) {
                        val nm = nameInput.trim(); val tgt = targetInput.trim()
                        val ytId = CoreTvAndMediaControl.extractYoutubeVideoId(tgt)
                        val kind = when {
                            ytId != null -> "youtube"
                            tgt.all { it.isDigit() || it == '.' } && tgt.isNotBlank() -> "channel"
                            CoreTvAndMediaControl.isSafeAppTarget(tgt) -> "app"
                            else -> ""
                        }
                        if (nm.isNotBlank() && kind.isNotBlank()) {
                            val next = TvFavoriteBookmark(
                                id = "fav_${nm.lowercase().replace(Regex("[^a-z0-9]+"), "_")}",
                                name = nm,
                                kind = kind,
                                target = ytId ?: tgt,
                                number = if (kind == "channel") tgt else "",
                            )
                            onUpdateFavorites((room.customFavorites + next).distinctBy { it.id })
                            adding = false; nameInput = ""; targetInput = ""
                        }
                    }
                    TvActionPill("Cancel", "close", t.sunken, t.ink, Modifier.weight(1f)) { adding = false }
                }
            }
        }
    }
}

@Composable
private fun TvKeypadPane(onDigit: (String) -> Unit, onAction: (String) -> Unit) {
    val t = LocalWc.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(".", "0", "Clear")).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(t.sunken).border(1.dp, t.border, RoundedCornerShape(14.dp))
                            .clickable { if (key == "Clear") onAction("clear") else onDigit(key) }.padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(key, style = WcType.headlineSm.copy(fontFeatureSettings = "tnum"), color = t.ink) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvActionPill("Ch −", "chevron-down", t.sunken, t.ink, Modifier.weight(1f)) { onAction("channel_down") }
            TvActionPill("Enter", "check", t.ev, Color.White, Modifier.weight(1f)) { onAction("enter") }
            TvActionPill("Ch +", "chevron-up", t.sunken, t.ink, Modifier.weight(1f)) { onAction("channel_up") }
        }
    }
}

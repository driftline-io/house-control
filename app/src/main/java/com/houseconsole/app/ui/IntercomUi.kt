package com.houseconsole.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardVoice
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Reply
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.TabletAndroid
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Target destination & broadcast options for an Intercom / Voice Broadcast message. */
data class IntercomTarget(
    val id: String, // "all", "occupied", "devices", "custom", or single entity id
    val label: String,
    val isDeviceOnly: Boolean = false,
    val isAll: Boolean = false,
    val isOccupied: Boolean = false,
    val flashLights: Boolean = false,
    val speakerIds: List<String> = emptyList(),
    val personIds: List<String> = emptyList(),
    val includeDevices: Boolean = false,
    val playChime: Boolean = true,
    val volumeLevel: Float? = null,
    val duckAndResume: Boolean = true,
)

/**
 * Upgraded Intercom & Voice Broadcast Card on Overview (Multi-Room + Family Voice):
 *  - Multi-select any combination of Speakers, Wall Tablet, Occupied Rooms, All Speakers, or Family Members
 *  - Hold-to-Talk walkie-talkie OR Tap-to-Record (up to 60s) with local Preview / Discard / Broadcast review
 *  - Pre-broadcast PA chime, broadcast volume override slider (auto-restored), smart duck/resume, & flash lights
 *  - Recent broadcasts history with 1-tap local replay & re-broadcast
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun IntercomCard(
    entities: Map<String, Entity>,
    occupiedRoomNames: List<String> = emptyList(),
    platformOf: Map<String, String> = emptyMap(),
    deviceOf: Map<String, HaSocket.Device> = emptyMap(),
    areaOf: Map<String, String> = emptyMap(),
    selfPersonId: String? = null,
    allowFamilyTargets: Boolean = true,
    history: List<BroadcastHistoryEntry> = emptyList(),
    onPlayHistoryClip: ((BroadcastHistoryEntry) -> Unit)? = null,
    onRebroadcastHistory: (suspend (target: IntercomTarget, entry: BroadcastHistoryEntry) -> String)? = null,
    onSendText: suspend (target: IntercomTarget, message: String) -> String,
    onSendVoice: suspend (target: IntercomTarget, clip: RecordedVoiceClip) -> String,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    val cfg = Endpoints.currentConfig()
    val indigo = Color(0xFF6366F1)
    val emerald = Color(0xFF119B67)

    val speakers = remember(entities, cfg, platformOf, deviceOf, areaOf) {
        EntityResolver.intercomSpeakers(cfg, entities, platformOf, deviceOf, areaOf)
    }
    val people = remember(entities, selfPersonId, allowFamilyTargets) {
        if (!allowFamilyTargets) emptyList()
        else EntityResolver.people(entities).filterNot { p -> !selfPersonId.isNullOrBlank() && p.id.equals(selfPersonId, ignoreCase = true) }
    }
    val hasBroadcast = remember(entities, cfg) { EntityResolver.broadcastScript(cfg, entities) != null }
    val homeZone = LocalHomeZone.current
    val etiquette = remember(entities, homeZone) {
        com.houseconsole.app.core.HouseIntelligence.audioEtiquette(entities, java.time.ZonedDateTime.now(homeZone))
    }

    // Target selection state: either a quick preset ("occupied", "all", "devices", "family")
    // OR a custom multi-selection of individual speakers, Wall Tablet, and/or family members!
    var presetId by remember(speakers.isNotEmpty(), hasBroadcast) {
        mutableStateOf(if (hasBroadcast || speakers.isNotEmpty()) "occupied" else "devices")
    }
    var pickedSpeakers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickedPeople by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pickedDevices by remember { mutableStateOf(false) }

    var flashLights by remember { mutableStateOf(false) }
    var audioOpts by remember { mutableStateOf(IntercomBroadcastPrefs.load(ctx)) }
    var showVolumeSlider by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }

    fun updateAudioOpts(next: BroadcastAudioOptions) {
        audioOpts = next
        IntercomBroadcastPrefs.save(ctx, next)
    }

    val isCustomMulti = pickedSpeakers.isNotEmpty() || pickedPeople.isNotEmpty() || pickedDevices
    val selected: IntercomTarget = remember(
        presetId, pickedSpeakers, pickedPeople, pickedDevices, speakers, people, occupiedRoomNames, flashLights, audioOpts,
    ) {
        if (isCustomMulti) {
            val spNames = speakers.filter { it.id in pickedSpeakers }.map { it.name }
            val ppNames = people.filter { it.id in pickedPeople }.map { it.name.substringBefore(' ') }
            val parts = buildList {
                if (spNames.size == 1) add(spNames.first())
                else if (spNames.size > 1) add("${spNames.size} speakers")
                if (pickedDevices) add("Tablet")
                if (ppNames.size == 1) add(ppNames.first())
                else if (ppNames.size > 1) add("${ppNames.size} people")
            }
            val label = parts.joinToString(" + ").ifBlank { "Selected" }
            IntercomTarget(
                id = "custom",
                label = label,
                isDeviceOnly = pickedDevices && pickedSpeakers.isEmpty() && pickedPeople.isEmpty(),
                flashLights = flashLights,
                speakerIds = pickedSpeakers.toList(),
                personIds = pickedPeople.toList(),
                includeDevices = pickedDevices,
                playChime = audioOpts.playChime,
                volumeLevel = audioOpts.volumeLevel,
                duckAndResume = audioOpts.duckAndResume,
            )
        } else {
            when (presetId) {
                "all" -> IntercomTarget(
                    id = "all",
                    label = "All Speakers",
                    isAll = true,
                    includeDevices = true,
                    flashLights = flashLights,
                    playChime = audioOpts.playChime,
                    volumeLevel = audioOpts.volumeLevel,
                    duckAndResume = audioOpts.duckAndResume,
                )
                "devices" -> IntercomTarget(
                    id = "devices",
                    label = "Wall Tablet",
                    isDeviceOnly = true,
                    includeDevices = true,
                    flashLights = flashLights,
                    playChime = audioOpts.playChime,
                    volumeLevel = audioOpts.volumeLevel,
                    duckAndResume = audioOpts.duckAndResume,
                )
                "family" -> IntercomTarget(
                    id = "family",
                    label = "Family Chat",
                    personIds = listOf(FamilyMessaging.FAMILY_GROUP_ID),
                    flashLights = false,
                    playChime = false,
                    volumeLevel = null,
                    duckAndResume = false,
                )
                else -> {
                    val occLabel = if (occupiedRoomNames.isNotEmpty()) "Occupied (${occupiedRoomNames.size})" else "Occupied rooms"
                    IntercomTarget(
                        id = "occupied",
                        label = occLabel,
                        isOccupied = true,
                        flashLights = flashLights,
                        playChime = audioOpts.playChime,
                        volumeLevel = audioOpts.volumeLevel,
                        duckAndResume = audioOpts.duckAndResume,
                    )
                }
            }
        }
    }

    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendingLabel by remember { mutableStateOf<String?>(null) }
    var statusBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // message to isError

    val recorder = remember { VoiceNoteRecorder(ctx) }
    val previewPlayer = remember { IntercomPlaybackEngine(ctx) }
    var recording by remember { mutableStateOf(false) }
    var holdToTalkMode by remember { mutableStateOf(false) }
    var recordSecs by remember { mutableIntStateOf(0) }
    var pendingClip by remember { mutableStateOf<RecordedVoiceClip?>(null) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewProgress by remember { mutableFloatStateOf(0f) }
    val waveBars = remember { mutableStateListOf(0.15f, 0.25f, 0.2f, 0.35f, 0.2f, 0.3f, 0.18f, 0.22f, 0.28f, 0.18f, 0.24f, 0.2f) }

    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            previewPlayer.release()
        }
    }

    LaunchedEffect(statusBanner) {
        val banner = statusBanner ?: return@LaunchedEffect
        runCatching { bringIntoViewRequester.bringIntoView() }
        delay(if (banner.second) 8_000L else 5_000L)
        if (statusBanner == banner) statusBanner = null
    }

    fun readableSendError(err: Throwable): String {
        val raw = err.message.orEmpty()
        return when {
            err is kotlinx.coroutines.TimeoutCancellationException || raw.contains("Timed out", ignoreCase = true) ->
                "Home Assistant timed out — check connection or speaker"
            raw.contains("Not connected", ignoreCase = true) ->
                "Not connected to Home Assistant"
            raw.isNotBlank() -> raw.take(120)
            else -> "Couldn't send announcement"
        }
    }

    fun sendVoiceClip(clip: RecordedVoiceClip) {
        previewPlayer.stopAudio()
        previewPlaying = false
        previewProgress = 0f
        pendingClip = null
        val dest = selected
        sending = true
        sendingLabel = "Broadcasting voice (${VoiceWaveformHelper.formatDurationMs(clip.durationMs)}) to ${dest.label}…"
        statusBanner = null
        scope.launch {
            runCatching { onSendVoice(dest, clip) }
                .onSuccess { summary ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusBanner = summary.ifBlank { "Voice sent to ${dest.label}" } to false
                }
                .onFailure { err ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusBanner = readableSendError(err) to true
                }
            sending = false
            sendingLabel = null
        }
    }

    fun startVoiceRecording(holdMode: Boolean = false) {
        previewPlayer.stopAudio()
        previewPlaying = false
        pendingClip = null
        recorder.start()
            .onSuccess {
                recording = true
                holdToTalkMode = holdMode
                recordSecs = 0
                statusBanner = null
            }
            .onFailure { err ->
                recording = false
                holdToTalkMode = false
                statusBanner = (err.message?.take(80) ?: "Microphone unavailable") to true
            }
    }

    fun stopRecordingToReview() {
        recording = false
        holdToTalkMode = false
        val clip = recorder.stopClip()
        if (clip == null) {
            statusBanner = "Speak a bit longer to record" to true
        } else {
            pendingClip = clip
            previewPlaying = false
            previewProgress = 0f
        }
    }

    fun finishAndSendVoice() {
        recording = false
        holdToTalkMode = false
        val clip = recorder.stopClip()
        if (clip == null) {
            statusBanner = "Hold or speak a bit longer to send" to true
            return
        }
        sendVoiceClip(clip)
    }

    LaunchedEffect(recording) {
        if (!recording) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (recording) {
            val curAmp = recorder.amplitude()
            waveBars.removeAt(0)
            waveBars.add(curAmp)
            recordSecs = ((System.currentTimeMillis() - t0) / 1000L).toInt()
            if (recordSecs >= 59) {
                if (holdToTalkMode) finishAndSendVoice() else stopRecordingToReview()
                break
            }
            delay(95L)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording(holdMode = false)
        else statusBanner = "Microphone permission needed for voice intercom" to true
    }

    val dictateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            if (!spoken.isNullOrBlank()) {
                text = spoken.take(300)
                statusBanner = null
            }
        }
    }

    val msg = text.trim().replace(Regex("\\s+"), " ").take(300)
    fun sendTextNow() {
        val toSend = text.trim().replace(Regex("\\s+"), " ").take(300)
        if (toSend.isEmpty() || sending) return
        val dest = selected
        keyboardController?.hide()
        focusManager.clearFocus()
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        sending = true
        sendingLabel = "Sending to ${dest.label}…"
        statusBanner = null
        scope.launch {
            runCatching { bringIntoViewRequester.bringIntoView() }
            runCatching { onSendText(dest, toSend) }
                .onSuccess { summary ->
                    text = ""
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusBanner = summary.ifBlank { "Sent to ${dest.label}" } to false
                }
                .onFailure { err ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    statusBanner = readableSendError(err) to true
                }
            sending = false
            sendingLabel = null
        }
    }

    val hasSpeakerTarget = !selected.isDeviceOnly && (selected.isAll || selected.isOccupied || selected.speakerIds.isNotEmpty())
    val timeFmt = remember(homeZone) { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).withZone(homeZone) }

    WcCard(
        modifier = Modifier.bringIntoViewRequester(bringIntoViewRequester),
        padding = 18.dp,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(t.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.Campaign, null, tint = t.accent, modifier = Modifier.size(19.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("INTERCOM & VOICE BROADCAST", style = WcType.label.copy(fontSize = 11.5.sp, letterSpacing = 1.2.sp), color = t.inkMuted)
                Text(
                    etiquette.label ?: "Voice or text to speakers, tablet & family",
                    style = WcType.bodySm.copy(fontSize = 12.sp),
                    color = if (etiquette.label != null) WcTokens.Amber else t.inkDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (history.isNotEmpty() && !sending) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (showHistory) t.accent.copy(alpha = 0.16f) else t.sunken)
                        .border(1.dp, if (showHistory) t.accent.copy(alpha = 0.4f) else t.border, RoundedCornerShape(50))
                        .clickable { showHistory = !showHistory }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Filled.History, null, tint = if (showHistory) t.accent else t.inkMuted, modifier = Modifier.size(13.dp))
                    Text(
                        "${history.size}",
                        style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (showHistory) t.accent else t.inkMuted,
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            when {
                sending -> {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent.copy(alpha = 0.16f))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(10.dp),
                            strokeWidth = 1.6.dp,
                            color = t.accent,
                        )
                        Text(
                            "Sending…",
                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = t.accent,
                        )
                    }
                }
                statusBanner != null -> {
                    val (_, isErr) = statusBanner!!
                    val badgeCol = if (isErr) t.alert else emerald
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(badgeCol.copy(alpha = 0.16f))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (isErr) "Failed" else "✓ Sent",
                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = badgeCol,
                        )
                    }
                }
            }
        }

        // Target selector strip: Presets + Multi-selectable Speakers + Wall Tablet + Family Members
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (hasBroadcast || speakers.isNotEmpty()) {
                val occActive = !isCustomMulti && presetId == "occupied"
                val occLabel = if (occupiedRoomNames.isNotEmpty()) "Occupied (${occupiedRoomNames.size})" else "Occupied"
                TargetChipPill(
                    label = occLabel,
                    icon = Icons.Filled.Campaign,
                    active = occActive,
                    activeColor = t.accent,
                    enabled = !recording && !sending,
                    onClick = {
                        pickedSpeakers = emptySet(); pickedPeople = emptySet(); pickedDevices = false
                        presetId = "occupied"
                    },
                )
                val allActive = !isCustomMulti && presetId == "all"
                TargetChipPill(
                    label = "All Speakers",
                    icon = Icons.Filled.Campaign,
                    active = allActive,
                    activeColor = t.accent,
                    enabled = !recording && !sending,
                    onClick = {
                        pickedSpeakers = emptySet(); pickedPeople = emptySet(); pickedDevices = false
                        presetId = "all"
                    },
                )
            }

            val tabletActive = (!isCustomMulti && presetId == "devices") || pickedDevices
            TargetChipPill(
                label = "Wall Tablet",
                icon = Icons.Filled.TabletAndroid,
                active = tabletActive,
                activeColor = t.accent,
                enabled = !recording && !sending,
                onClick = {
                    if (isCustomMulti) {
                        pickedDevices = !pickedDevices
                    } else if (presetId == "devices") {
                        pickedDevices = false
                        presetId = if (hasBroadcast || speakers.isNotEmpty()) "occupied" else "devices"
                    } else {
                        pickedSpeakers = emptySet(); pickedPeople = emptySet(); pickedDevices = false
                        presetId = "devices"
                    }
                },
            )

            if (allowFamilyTargets && people.isNotEmpty()) {
                val famActive = !isCustomMulti && presetId == "family"
                TargetChipPill(
                    label = "Family Chat",
                    icon = Icons.Filled.Person,
                    active = famActive,
                    activeColor = indigo,
                    enabled = !recording && !sending,
                    onClick = {
                        pickedSpeakers = emptySet(); pickedPeople = emptySet(); pickedDevices = false
                        presetId = "family"
                    },
                )
            }

            // Multi-selectable individual speakers
            speakers.take(12).forEach { sp ->
                val active = sp.id in pickedSpeakers
                TargetChipPill(
                    label = sp.name,
                    icon = if (active) Icons.Filled.Check else Icons.Filled.Speaker,
                    active = active,
                    activeColor = t.accent,
                    enabled = !recording && !sending,
                    onClick = {
                        pickedSpeakers = if (active) pickedSpeakers - sp.id else pickedSpeakers + sp.id
                    },
                )
            }

            // Multi-selectable individual family members (sends voice/text directly to them!)
            people.take(8).forEach { person ->
                val active = person.id in pickedPeople
                TargetChipPill(
                    label = person.name.substringBefore(' '),
                    icon = if (active) Icons.Filled.Check else Icons.Filled.Person,
                    active = active,
                    activeColor = indigo,
                    enabled = !recording && !sending,
                    onClick = {
                        pickedPeople = if (active) pickedPeople - person.id else pickedPeople + person.id
                    },
                )
            }
        }

        // Broadcast options & quick phrases strip (Chime, Volume, Duck/Resume, Flash Lights, Quick Phrases)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasSpeakerTarget) {
                // Pre-broadcast chime toggle
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (audioOpts.playChime) t.accent.copy(alpha = 0.16f) else t.sunken)
                        .border(1.dp, if (audioOpts.playChime) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                        .clickable(enabled = !sending) { updateAudioOpts(audioOpts.copy(playChime = !audioOpts.playChime)) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.NotificationsActive,
                        null,
                        tint = if (audioOpts.playChime) t.accent else t.inkMuted,
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (audioOpts.playChime) "Chime" else "No chime",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (audioOpts.playChime) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (audioOpts.playChime) t.accent else t.inkMuted,
                    )
                }

                // Broadcast volume pill (toggles inline volume slider)
                val volActive = audioOpts.volumeLevel != null || showVolumeSlider
                val volLabel = audioOpts.volumeLevel?.let { "Vol ${(it * 100).roundToInt()}%" } ?: "Vol: Auto"
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (volActive) t.accent.copy(alpha = 0.16f) else t.sunken)
                        .border(1.dp, if (volActive) t.accent.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                        .clickable(enabled = !sending) { showVolumeSlider = !showVolumeSlider }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.VolumeUp, null, tint = if (volActive) t.accent else t.inkMuted, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        volLabel,
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (volActive) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (volActive) t.accent else t.inkMuted,
                    )
                }

                // Smart duck & resume toggle
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (audioOpts.duckAndResume) emerald.copy(alpha = 0.15f) else t.sunken)
                        .border(1.dp, if (audioOpts.duckAndResume) emerald.copy(alpha = 0.45f) else t.border, RoundedCornerShape(50))
                        .clickable(enabled = !sending) { updateAudioOpts(audioOpts.copy(duckAndResume = !audioOpts.duckAndResume)) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (audioOpts.duckAndResume) "Resume media" else "No resume",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (audioOpts.duckAndResume) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (audioOpts.duckAndResume) emerald else t.inkMuted,
                    )
                }

                // Flash lights for headphones
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (flashLights) WcTokens.Amber.copy(alpha = 0.18f) else t.sunken)
                        .border(1.dp, if (flashLights) WcTokens.Amber.copy(alpha = 0.5f) else t.border, RoundedCornerShape(50))
                        .clickable(enabled = !sending) { flashLights = !flashLights }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("lightbulb-on", if (flashLights) WcTokens.Amber else t.inkMuted, Modifier.size(13.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        if (flashLights) "Flash: ON" else "Flash lights",
                        style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = if (flashLights) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (flashLights) WcTokens.Amber else t.inkMuted,
                    )
                }
            }
            listOf("Dinner's ready!", "Time to go!").forEach { quickMsg ->
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(t.sunken)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable(enabled = !sending && !recording) {
                            val dest = selected
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            sending = true
                            sendingLabel = "Sending \"$quickMsg\" to ${dest.label}…"
                            statusBanner = null
                            scope.launch {
                                runCatching { onSendText(dest, quickMsg) }
                                    .onSuccess { summary ->
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        statusBanner = summary.ifBlank { "\"$quickMsg\" sent to ${dest.label}" } to false
                                    }
                                    .onFailure { err ->
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        statusBanner = readableSendError(err) to true
                                    }
                                sending = false
                                sendingLabel = null
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(quickMsg, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = t.ink)
                }
            }
        }

        // Expandable broadcast volume slider row
        AnimatedVisibility(visible = showVolumeSlider && hasSpeakerTarget) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Broadcast vol",
                    style = WcType.label.copy(fontSize = 11.sp),
                    color = t.inkMuted,
                    maxLines = 1,
                    softWrap = false,
                )
                Slider(
                    value = audioOpts.volumeLevel ?: 0.65f,
                    onValueChange = { v -> updateAudioOpts(audioOpts.copy(volumeLevel = v.coerceIn(0.20f, 1.0f))) },
                    valueRange = 0.20f..1.0f,
                    colors = SliderDefaults.colors(thumbColor = t.accent, activeTrackColor = t.accent),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (audioOpts.volumeLevel == null) t.accent else t.surface)
                        .border(1.dp, t.border, RoundedCornerShape(50))
                        .clickable { updateAudioOpts(audioOpts.copy(volumeLevel = null)) }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Auto",
                        style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                        color = if (audioOpts.volumeLevel == null) Color.White else t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        // Expandable Recent Broadcasts history panel (replay locally or re-broadcast!)
        AnimatedVisibility(visible = showHistory && history.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(t.sunken)
                    .border(1.dp, t.border, RoundedCornerShape(14.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("RECENT BROADCASTS", style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.sp), color = t.inkMuted)
                history.take(6).forEach { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(t.surface)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            if (entry.mediaContentId != null) Icons.Filled.GraphicEq else Icons.Filled.Campaign,
                            null,
                            tint = t.accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.message.ifBlank { "Voice (${VoiceWaveformHelper.formatDurationSec(entry.durationSec)})" },
                                style = WcType.bodySm.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                buildList {
                                    add(entry.targetLabel)
                                    if (entry.totalCount > 0) add("${entry.succeededCount}/${entry.totalCount} played")
                                    add(timeFmt.format(Instant.ofEpochMilli(entry.timestamp)))
                                }.joinToString(" · "),
                                style = WcType.label.copy(fontSize = 10.sp),
                                color = t.inkDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (entry.mediaContentId != null && onPlayHistoryClip != null) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(t.accent.copy(alpha = 0.14f))
                                    .clickable { onPlayHistoryClip(entry) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.PlayArrow, "Play", tint = t.accent, modifier = Modifier.size(16.dp)) }
                        }
                        if (onRebroadcastHistory != null) {
                            Box(
                                Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(t.sunken)
                                    .clickable(enabled = !sending) {
                                        val dest = selected
                                        sending = true
                                        sendingLabel = "Re-broadcasting to ${dest.label}…"
                                        statusBanner = null
                                        scope.launch {
                                            runCatching { onRebroadcastHistory(dest, entry) }
                                                .onSuccess { s -> statusBanner = s.ifBlank { "Re-sent to ${dest.label}" } to false }
                                                .onFailure { e -> statusBanner = readableSendError(e) to true }
                                            sending = false
                                            sendingLabel = null
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Replay, "Re-broadcast", tint = t.inkMuted, modifier = Modifier.size(15.dp)) }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        when {
            recording -> {
                // Live voice recording bar with scrolling equalizer waveform + Cancel / Review / Send
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.alert.copy(alpha = 0.14f))
                        .border(1.dp, t.alert.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.surface).clickable {
                            recording = false
                            holdToTalkMode = false
                            recorder.cancel()
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Cancel", tint = t.inkMuted, modifier = Modifier.size(18.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        Modifier.weight(1f).height(26.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(t.alert))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            VoiceWaveformHelper.formatDurationSec(recordSecs),
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                            color = t.alert,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.width(4.dp))
                        waveBars.take(10).forEach { level ->
                            val h by animateFloatAsState(targetValue = (level * 22f).coerceIn(4f, 22f), animationSpec = tween(80), label = "bar")
                            Box(Modifier.width(3.dp).height(h.dp).clip(RoundedCornerShape(2.dp)).background(t.alert))
                        }
                    }
                    if (!holdToTalkMode) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(t.surface)
                                .border(1.dp, t.border, CircleShape)
                                .clickable { stopRecordingToReview() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Stop, "Stop and preview", tint = t.ink, modifier = Modifier.size(17.dp)) }
                        Spacer(Modifier.width(6.dp))
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.alert)
                                .clickable { finishAndSendVoice() }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Send, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Send", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                        }
                    } else {
                        Spacer(Modifier.width(6.dp))
                        Text("Release", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.alert, maxLines = 1, softWrap = false)
                    }
                }
            }
            pendingClip != null -> {
                // Preview / Review bar before broadcasting (listen back, discard, or send!)
                val clip = pendingClip!!
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(t.accent.copy(alpha = 0.10f))
                        .border(1.dp, t.accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(t.surface)
                            .clickable {
                                previewPlayer.stopAudio()
                                previewPlaying = false
                                previewProgress = 0f
                                pendingClip = null
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.DeleteOutline, "Discard", tint = t.inkMuted, modifier = Modifier.size(18.dp)) }

                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(t.accent)
                            .clickable {
                                if (previewPlaying) {
                                    previewPlayer.stopAudio()
                                    previewPlaying = false
                                    previewProgress = 0f
                                } else {
                                    previewPlaying = true
                                    previewProgress = 0f
                                    previewPlayer.playLocalBytes(
                                        key = "intercom_preview",
                                        bytes = clip.bytes,
                                        fileExtension = clip.fileExtension,
                                        withChime = false,
                                        onProgress = { p -> previewProgress = p },
                                        onDone = {
                                            previewPlaying = false
                                            previewProgress = 0f
                                        },
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (previewPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            if (previewPlaying) "Stop preview" else "Play preview",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }

                    // Recorded waveform with playback progress fill
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            Modifier.fillMaxWidth().height(20.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val bars = clip.waveform.ifEmpty { VoiceWaveformHelper.resampleWaveform(emptyList(), 18) }
                            bars.forEachIndexed { idx, lvl ->
                                val barFrac = (idx + 1).toFloat() / bars.size.toFloat()
                                val filled = previewPlaying && barFrac <= previewProgress
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(((lvl / 100f) * 18f).coerceIn(3f, 18f).dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(if (filled) t.accent else t.accent.copy(alpha = 0.38f)),
                                )
                            }
                        }
                        Text(
                            "${VoiceWaveformHelper.formatDurationMs(clip.durationMs)} · Ready for ${selected.label}",
                            style = WcType.label.copy(fontSize = 10.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable(enabled = !sending) { sendVoiceClip(clip) }
                            .padding(horizontal = 13.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Send, null, tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Send", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1, softWrap = false)
                    }
                }
            }
            else -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier
                            .weight(1f)
                            .alpha(if (sending) 0.65f else 1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(16.dp))
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            if (text.isEmpty()) Text("Say to ${selected.label}…", style = WcType.bodySm.copy(fontSize = 14.5.sp), color = t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            BasicTextField(
                                value = text,
                                onValueChange = {
                                    text = it.take(300)
                                    if (statusBanner?.second == true) statusBanner = null
                                },
                                enabled = !sending,
                                textStyle = WcType.bodySm.copy(fontSize = 14.5.sp, color = t.ink),
                                cursorBrush = SolidColor(t.accent),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = { sendTextNow() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { st ->
                                        if (st.isFocused) {
                                            scope.launch {
                                                delay(160)
                                                runCatching { bringIntoViewRequester.bringIntoView() }
                                                delay(240)
                                                runCatching { bringIntoViewRequester.bringIntoView() }
                                            }
                                        }
                                    },
                            )
                        }
                        // Quick Speech-to-Text dictation icon
                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !sending) {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak announcement for ${selected.label}")
                                    }
                                    runCatching { dictateLauncher.launch(intent) }.onFailure {
                                        statusBanner = "Speech-to-text unavailable on this device" to true
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.KeyboardVoice, "Dictate", tint = t.inkMuted, modifier = Modifier.size(18.dp)) }
                    }

                    when {
                        sending -> {
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(t.accent.copy(alpha = 0.78f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.2.dp,
                                    color = Color.White,
                                )
                            }
                        }
                        msg.isNotEmpty() -> {
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(t.accent)
                                    .clickable { sendTextNow() },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Send, "Send", tint = Color.White, modifier = Modifier.size(20.dp)) }
                        }
                        else -> {
                            // Dual-mode Voice Button: Tap = hands-free record & review; Hold >350ms = walkie-talkie quick broadcast!
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(t.accent)
                                    .pointerInput(ctx) {
                                        awaitEachGesture {
                                            awaitFirstDown(requireUnconsumed = false)
                                            val hasPerm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                            if (!hasPerm) {
                                                waitForUpOrCancellation()
                                                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                                return@awaitEachGesture
                                            }
                                            val downAt = System.currentTimeMillis()
                                            var startedHold = false
                                            val holdJob = scope.launch {
                                                delay(320L)
                                                startedHold = true
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                startVoiceRecording(holdMode = true)
                                            }
                                            val up = waitForUpOrCancellation()
                                            holdJob.cancel()
                                            val heldMs = System.currentTimeMillis() - downAt
                                            if (startedHold) {
                                                if (up != null) finishAndSendVoice() else {
                                                    recording = false
                                                    holdToTalkMode = false
                                                    recorder.cancel()
                                                }
                                            } else if (up != null && heldMs < 350L) {
                                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                startVoiceRecording(holdMode = false)
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Mic, "Tap to record or hold to talk", tint = Color.White, modifier = Modifier.size(21.dp)) }
                        }
                    }
                }
            }
        }

        val liveFeedback = when {
            sending -> Triple(sendingLabel ?: "Sending to ${selected.label}…", t.accent, null as Boolean?)
            statusBanner != null -> {
                val (sText, isErr) = statusBanner!!
                Triple(sText, if (isErr) t.alert else Color(0xFF119B67), isErr)
            }
            else -> null
        }
        if (liveFeedback != null) {
            val (fbText, fbCol, isErr) = liveFeedback
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(fbCol.copy(alpha = 0.12f))
                    .border(1.dp, fbCol.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                    .clickable(enabled = !sending) { statusBanner = null }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (isErr) {
                    null -> CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = fbCol,
                    )
                    true -> Icon(Icons.Filled.ErrorOutline, null, tint = fbCol, modifier = Modifier.size(16.dp))
                    false -> Icon(Icons.Filled.CheckCircle, null, tint = fbCol, modifier = Modifier.size(16.dp))
                }
                Text(
                    fbText,
                    style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    color = fbCol,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * Floating Incoming Intercom Banner shown on Wall Tablet / Phones when another household device sends
 * a voice clip or announcement over `house_console_intercom`.
 */
@Composable
fun IncomingIntercomBanner(
    event: HaSocket.IntercomEvent?,
    onReplay: (HaSocket.IntercomEvent) -> Unit,
    onQuickReply: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    var showReplyInput by remember(event?.id) { mutableStateOf(false) }
    var replyText by remember(event?.id) { mutableStateOf("") }

    LaunchedEffect(event?.id, showReplyInput) {
        if (event != null && !showReplyInput) {
            delay(25_000L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = event != null,
        modifier = modifier,
        enter = fadeIn(tween(200)) + slideInVertically(tween(240)) { -it },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it },
    ) {
        val ev = event ?: return@AnimatedVisibility
        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(if (t.dark) Color(0xF5151C28) else Color(0xF5111827))
                .border(1.dp, t.accent.copy(alpha = 0.5f), RoundedCornerShape(22.dp))
                .padding(14.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(t.accent.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (ev.mediaContentId != null) Icons.Filled.GraphicEq else Icons.Filled.Campaign,
                        null,
                        tint = t.accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "INTERCOM · ${ev.sender.uppercase()}",
                        style = WcType.label.copy(fontSize = 10.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold),
                        color = t.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        ev.message.ifBlank { "Voice message" },
                        style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium),
                        color = Color.White,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { onReplay(ev) },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.PlayArrow, "Replay", tint = Color.White, modifier = Modifier.size(19.dp)) }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable { showReplyInput = !showReplyInput },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Reply, "Reply", tint = Color.White, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.width(6.dp))
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Close, "Dismiss", tint = Color.White.copy(alpha = 0.75f), modifier = Modifier.size(17.dp)) }
            }

            if (showReplyInput) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (replyText.isEmpty()) Text("Reply to ${ev.sender}…", style = WcType.bodySm, color = Color.White.copy(alpha = 0.5f))
                        BasicTextField(
                            value = replyText,
                            onValueChange = { replyText = it.take(240) },
                            textStyle = WcType.bodySm.copy(color = Color.White),
                            cursorBrush = SolidColor(t.accent),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = {
                                val r = replyText.trim()
                                if (r.isNotEmpty()) {
                                    onQuickReply(r)
                                    onDismiss()
                                }
                            }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (replyText.isNotBlank()) t.accent else Color.White.copy(alpha = 0.12f))
                            .clickable(enabled = replyText.isNotBlank()) {
                                onQuickReply(replyText.trim())
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Send, "Send", tint = Color.White, modifier = Modifier.size(17.dp)) }
                }
            }
        }
    }
}

/**
 * Dialog to edit Doorbell Quick-Reply phrases & pick the Doorbell Speaker, Reply Script, and Porch Light.
 * Saves directly to `EntityConfig` (auto-synced across all household devices).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DoorbellQuickReplyEditorDialog(
    initialConfig: EntityConfig,
    entities: Map<String, Entity>,
    onSave: (EntityConfig) -> Unit,
    onClose: () -> Unit,
) {
    val t = LocalWc.current
    var cameraId by remember(initialConfig) { mutableStateOf(initialConfig.doorbellCamera) }
    var triggerId by remember(initialConfig) { mutableStateOf(initialConfig.doorbellTrigger) }
    var speakerId by remember(initialConfig) { mutableStateOf(initialConfig.doorbellSpeaker) }
    var scriptId by remember(initialConfig) { mutableStateOf(initialConfig.doorbellReplyScript) }
    var lightId by remember(initialConfig) { mutableStateOf(initialConfig.doorbellLight) }
    val replies = remember(initialConfig) {
        mutableStateListOf<String>().apply {
            addAll(EntityResolver.doorbellQuickReplies(Endpoints.currentConfig().copy(entities = initialConfig)))
        }
    }
    var newPhrase by remember { mutableStateOf("") }

    val cameraOptions = remember(entities) { EntityResolver.cameras(entities) }
    val triggerOptions = remember(entities) { EntityResolver.doorbellTriggerCandidates(entities) }
    val speakerOptions = remember(entities) { EntityResolver.intercomSpeakers(Endpoints.currentConfig(), entities) }
    val lightOptions = remember(entities) {
        entities.values.filter { it.domain == "light" && it.available }.sortedBy { it.name.lowercase() }
    }
    val scriptOptions = remember(entities) {
        entities.values.filter { it.domain == "script" && it.available }.sortedBy { it.name.lowercase() }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onClose).padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(t.surface)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null) {}
                    .padding(20.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Doorbell Replies & Audio", style = WcType.headlineSm, color = t.ink)
                        Text("Synced across phone & wall tablet", style = WcType.bodySm.copy(fontSize = 12.sp), color = t.inkMuted)
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onClose),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "Close", tint = t.ink, modifier = Modifier.size(18.dp)) }
                }

                Spacer(Modifier.height(14.dp))
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    // Quick reply phrases
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("QUICK REPLY BUTTONS", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                        replies.forEachIndexed { idx, phrase ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(t.sunken).padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(phrase, style = WcType.bodySm, color = t.ink, modifier = Modifier.weight(1f))
                                if (replies.size > 1) {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        "Remove",
                                        tint = t.inkMuted,
                                        modifier = Modifier.size(18.dp).clickable { replies.removeAt(idx) },
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newPhrase,
                                onValueChange = { newPhrase = it.take(80) },
                                placeholder = { Text("Add quick reply…", style = WcType.bodySm) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (newPhrase.isNotBlank()) t.accent else t.sunken)
                                    .clickable(enabled = newPhrase.isNotBlank()) {
                                        replies.add(newPhrase.trim())
                                        newPhrase = ""
                                    },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Add, "Add", tint = if (newPhrase.isNotBlank()) Color.White else t.inkMuted, modifier = Modifier.size(20.dp)) }
                        }
                    }

                    // Doorbell camera selector
                    if (cameraOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("DOORBELL CAMERA", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChipChoice("Auto", cameraId.isBlank()) { cameraId = "" }
                                cameraOptions.take(10).forEach { cam ->
                                    ChipChoice(cam.name, cameraId == cam.id) { cameraId = cam.id }
                                }
                            }
                        }
                    }

                    // Doorbell ring trigger sensor selector
                    if (triggerOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("RING TRIGGER SENSOR (EVENT / BINARY SENSOR)", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChipChoice("Auto", triggerId.isBlank()) { triggerId = "" }
                                triggerOptions.take(10).forEach { tr ->
                                    ChipChoice(tr.name, triggerId == tr.id) { triggerId = tr.id }
                                }
                            }
                        }
                    }

                    // Speaker selector
                    if (speakerOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("DOORBELL / ENTRY SPEAKER", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChipChoice("Auto", speakerId.isBlank()) { speakerId = "" }
                                speakerOptions.take(10).forEach { sp ->
                                    ChipChoice(sp.name, speakerId == sp.id) { speakerId = sp.id }
                                }
                            }
                        }
                    }

                    // Porch light selector
                    if (lightOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("PORCH / ENTRY LIGHT", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChipChoice("Auto", lightId.isBlank()) { lightId = "" }
                                lightOptions.filter { e ->
                                    val low = "${e.id.lowercase()} ${e.name.lowercase()}"
                                    listOf("porch", "front", "entry", "door", "garden", "outside", "exterior", "verand").any { it in low }
                                }.ifEmpty { lightOptions.take(8) }.take(10).forEach { lt ->
                                    ChipChoice(lt.name, lightId == lt.id) { lightId = lt.id }
                                }
                            }
                        }
                    }

                    // Optional custom reply script
                    if (scriptOptions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("CUSTOM REPLY SCRIPT (OPTIONAL)", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ChipChoice("None", scriptId.isBlank()) { scriptId = "" }
                                scriptOptions.take(8).forEach { sc ->
                                    ChipChoice(sc.name, scriptId == sc.id) { scriptId = sc.id }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.accent)
                        .clickable {
                            onSave(
                                initialConfig.copy(
                                    doorbellCamera = cameraId,
                                    doorbellTrigger = triggerId,
                                    doorbellSpeaker = speakerId,
                                    doorbellReplyScript = scriptId,
                                    doorbellLight = lightId,
                                    doorbellQuickReplies = replies.map { it.trim() }.filter { it.isNotEmpty() },
                                ),
                            )
                            onClose()
                        }
                        .padding(vertical = 13.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, null, tint = Color.White, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Doorbell Setup", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetChipPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    activeColor: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (active) activeColor else t.sunken)
            .border(1.dp, if (active) activeColor else t.border, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            tint = if (active) Color.White else t.inkMuted,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium),
            color = if (active) Color.White else t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChipChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) t.accent else t.sunken)
            .border(1.dp, if (selected) t.accent else t.border, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
            color = if (selected) Color.White else t.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

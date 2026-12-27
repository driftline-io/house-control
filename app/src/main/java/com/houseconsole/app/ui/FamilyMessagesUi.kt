package com.houseconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.houseconsole.app.family.FamilyMemberStatus
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.family.MotionState
import com.houseconsole.app.family.RoadEta
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Lightweight per-device store for unread tracking across Family Chat threads. */
object FamilyChatReadStore {
    private const val PREFS = "family_chat_reads"

    fun loadAll(context: Context): Map<String, Long> {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return sp.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
    }

    fun markRead(context: Context, threadKey: String, ts: Long) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cur = sp.getLong(threadKey, 0L)
        if (ts > cur) {
            sp.edit().putLong(threadKey, ts).apply()
        }
    }
}

private data class ChatThreadSummary(
    val peerId: String,
    val title: String,
    val subtitle: String,
    val initials: String,
    val icon: String?,
    val accent: Color,
    val lastMessage: FamilyMessage?,
    val unreadCount: Int,
    val pushReady: Boolean,
    val isAway: Boolean,
    val isDriving: Boolean,
)

@Composable
internal fun FamilyMessagesPanel(
    members: List<FamilyMemberStatus>,
    entities: Map<String, Entity>,
    notifyServices: Set<String>,
    messages: List<FamilyMessage>,
    selfPersonId: String,
    thisDeviceId: String,
    isTabletMode: Boolean,
    roadEtas: Map<String, RoadEta>,
    lastReadByThread: Map<String, Long>,
    activePeerId: String?,
    onSelectPeer: (String?) -> Unit,
    onMarkThreadRead: (String, Long) -> Unit,
    onRefresh: suspend () -> Unit,
    onSendMessage: suspend (recipientId: String, recipientName: String, text: String) -> Result<FamilyMessage>,
    onSendVoiceMessage: (suspend (recipientId: String, recipientName: String, clip: RecordedVoiceClip) -> Result<FamilyMessage>)? = null,
    onResolveVoiceUrl: (suspend (String) -> String?)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val voicePlayer = remember { IntercomPlaybackEngine(ctx) }
    var playingMsgId by remember { mutableStateOf<String?>(null) }
    var loadingMsgId by remember { mutableStateOf<String?>(null) }
    var playProgress by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose { voicePlayer.release() }
    }

    fun toggleVoiceBubble(msg: FamilyMessage) {
        if (playingMsgId == msg.id) {
            voicePlayer.stopAudio()
            playingMsgId = null
            playProgress = 0f
            return
        }
        voicePlayer.stopAudio()
        playingMsgId = null
        playProgress = 0f
        if (msg.audioMediaId.isNotBlank() && onResolveVoiceUrl != null) {
            loadingMsgId = msg.id
            scope.launch {
                val url = runCatching { onResolveVoiceUrl(msg.audioMediaId) }.getOrNull()
                loadingMsgId = null
                if (!url.isNullOrBlank()) {
                    playingMsgId = msg.id
                    playProgress = 0f
                    voicePlayer.playAudioUrl(
                        url = url,
                        key = msg.id,
                        withChime = false,
                        onProgress = { p -> if (playingMsgId == msg.id) playProgress = p },
                        onDone = {
                            if (playingMsgId == msg.id) {
                                playingMsgId = null
                                playProgress = 0f
                            }
                        },
                    )
                } else if (msg.audioBase64.isNotBlank()) {
                    playingMsgId = msg.id
                    playProgress = 0f
                    voicePlayer.playBase64Audio(
                        key = msg.id,
                        base64 = msg.audioBase64,
                        withChime = false,
                        onProgress = { p -> if (playingMsgId == msg.id) playProgress = p },
                        onDone = {
                            if (playingMsgId == msg.id) {
                                playingMsgId = null
                                playProgress = 0f
                            }
                        },
                    )
                }
            }
        } else if (msg.audioBase64.isNotBlank()) {
            playingMsgId = msg.id
            playProgress = 0f
            voicePlayer.playBase64Audio(
                key = msg.id,
                base64 = msg.audioBase64,
                withChime = false,
                onProgress = { p -> if (playingMsgId == msg.id) playProgress = p },
                onDone = {
                    if (playingMsgId == msg.id) {
                        playingMsgId = null
                        playProgress = 0f
                    }
                },
            )
        }
    }
    val blue = Color(0xFF1684C4)
    val indigo = Color(0xFF6366F1)
    val emerald = Color(0xFF119B67)
    val zone = LocalHomeZone.current
    val timeFmt = remember(zone) { DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).withZone(zone) }
    val dayFmt = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }

    val threads = remember(members, entities, notifyServices, messages, selfPersonId, lastReadByThread, isTabletMode, roadEtas) {
        buildList {
            // 1. Everyone (Family group chat)
            val famMsgs = FamilyMessaging.messagesForThread(messages, selfPersonId, FamilyMessaging.FAMILY_GROUP_ID)
            val famKey = FamilyMessaging.FAMILY_GROUP_ID
            val famPush = FamilyMessaging.resolveNotifyServices(
                FamilyMessaging.FAMILY_GROUP_ID, selfPersonId, entities, notifyServices,
            ).isNotEmpty()
            add(
                ChatThreadSummary(
                    peerId = FamilyMessaging.FAMILY_GROUP_ID,
                    title = "Family Chat",
                    subtitle = "Everyone (${members.size.coerceAtLeast(1)})",
                    initials = "ALL",
                    icon = "account-group",
                    accent = indigo,
                    lastMessage = famMsgs.lastOrNull(),
                    unreadCount = FamilyMessaging.unreadCountForPeer(
                        messages, selfPersonId, FamilyMessaging.FAMILY_GROUP_ID,
                        lastReadByThread[famKey] ?: 0L, thisDeviceId, isTabletMode,
                    ),
                    pushReady = famPush,
                    isAway = false,
                    isDriving = false,
                ),
            )

            // 2. Home Tablet (shown on phones so away members can message the wall screen directly)
            if (!isTabletMode) {
                val homeMsgs = FamilyMessaging.messagesForThread(messages, selfPersonId, FamilyMessaging.HOME_ID)
                val homeKey = FamilyMessaging.threadKey(selfPersonId, FamilyMessaging.HOME_ID)
                add(
                    ChatThreadSummary(
                        peerId = FamilyMessaging.HOME_ID,
                        title = "Home Tablet",
                        subtitle = "Wall console at home",
                        initials = "H",
                        icon = "home-variant",
                        accent = emerald,
                        lastMessage = homeMsgs.lastOrNull(),
                        unreadCount = FamilyMessaging.unreadCountForPeer(
                            messages, selfPersonId, FamilyMessaging.HOME_ID,
                            lastReadByThread[homeKey] ?: 0L, thisDeviceId, isTabletMode,
                        ),
                        pushReady = true,
                        isAway = false,
                        isDriving = false,
                    ),
                )
            }

            // 3. Individual family members (excluding self)
            val peopleThreads = members
                .filterNot { it.personId.equals(selfPersonId, ignoreCase = true) }
                .map { m ->
                    val dmMsgs = FamilyMessaging.messagesForThread(messages, selfPersonId, m.personId)
                    val dmKey = FamilyMessaging.threadKey(selfPersonId, m.personId)
                    val eta = roadEtas[m.personId]
                    val locSub = when {
                        m.isPaused -> "Location paused"
                        m.motionState == MotionState.DRIVING ->
                            eta?.let { "Driving · ${it.durationMin}m home" } ?: "Driving"
                        m.inHomeZone -> "Home"
                        !m.placeName.isNullOrBlank() -> m.placeName
                        else -> eta?.let { "Away · ${it.durationMin}m home" } ?: "Away"
                    }
                    val pushReady = FamilyMessaging.resolveNotifyServices(
                        m.personId, selfPersonId, entities, notifyServices,
                    ).isNotEmpty()
                    val accent = runCatching { Color(android.graphics.Color.parseColor(m.accentHex)) }.getOrDefault(blue)
                    ChatThreadSummary(
                        peerId = m.personId,
                        title = m.name,
                        subtitle = locSub,
                        initials = m.initials,
                        icon = null,
                        accent = accent,
                        lastMessage = dmMsgs.lastOrNull(),
                        unreadCount = FamilyMessaging.unreadCountForPeer(
                            messages, selfPersonId, m.personId,
                            lastReadByThread[dmKey] ?: 0L, thisDeviceId, isTabletMode,
                        ),
                        pushReady = pushReady,
                        isAway = !m.inHomeZone,
                        isDriving = m.motionState == MotionState.DRIVING,
                    )
                }
                .sortedWith(compareByDescending<ChatThreadSummary> { it.unreadCount > 0 }.thenByDescending { it.lastMessage?.ts ?: 0L }.thenBy { it.title.lowercase() })
            addAll(peopleThreads)
        }
    }

    val activeThread = remember(activePeerId, threads) {
        activePeerId?.let { id -> threads.firstOrNull { it.peerId.equals(id, ignoreCase = true) } }
    }

    if (activeThread == null) {
        var refreshing by remember { mutableStateOf(false) }
        val dockBottom = LocalBottomDockClearance.current
        LazyColumn(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp + dockBottom),
        ) {
            item(key = "msg_list_hdr") {
                WcCard(padding = 14.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(indigo.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("message", indigo, Modifier.size(19.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Family Messages",
                                style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                            )
                            Text(
                                "Direct & group chat · synced across consoles with phone push",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(t.sunken)
                                .clickable(enabled = !refreshing) {
                                    scope.launch {
                                        refreshing = true
                                        runCatching { onRefresh() }
                                        refreshing = false
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (refreshing) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = t.accent)
                            } else {
                                Icon(Icons.Filled.Refresh, "Refresh messages", tint = t.ink, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            items(threads, key = { "thr_${it.peerId}" }) { thread ->
                val last = thread.lastMessage
                WcCard(padding = 14.dp, onClick = { onSelectPeer(thread.peerId) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(thread.accent.copy(alpha = 0.18f))
                                .border(1.5.dp, thread.accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thread.icon != null) {
                                MdiIcon(thread.icon, thread.accent, Modifier.size(20.dp))
                            } else {
                                Text(
                                    thread.initials,
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                                    color = thread.accent,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    thread.title,
                                    style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                                    color = t.ink,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (last != null) {
                                    Text(
                                        timeFmt.format(Instant.ofEpochMilli(last.ts)),
                                        style = WcType.label.copy(fontSize = 10.5.sp),
                                        color = if (thread.unreadCount > 0) t.accent else t.inkDim,
                                    )
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val preview = if (last != null) {
                                    val prefix = if (last.senderPersonId.equals(selfPersonId, ignoreCase = true) && last.senderDeviceId == thisDeviceId) {
                                        "You: "
                                    } else if (thread.peerId == FamilyMessaging.FAMILY_GROUP_ID) {
                                        "${last.senderName.substringBefore(' ')}: "
                                    } else {
                                        ""
                                    }
                                    val body = if (last.isVoiceNote) "🎤 ${last.text.ifBlank { FamilyMessaging.voiceNoteSummaryText(last.audioDurationSec) }}" else last.text
                                    "$prefix$body"
                                } else {
                                    thread.subtitle
                                }
                                Text(
                                    preview,
                                    style = WcType.bodySm.copy(
                                        fontSize = 12.sp,
                                        fontWeight = if (thread.unreadCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                                    ),
                                    color = if (thread.unreadCount > 0) t.ink else t.inkMuted,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (thread.unreadCount > 0) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(t.accent)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${thread.unreadCount}",
                                            style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
                                            color = Color.White,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    } else {
        // Active conversation view
        val threadKey = FamilyMessaging.threadKey(selfPersonId, activeThread.peerId)
        val threadMessages = remember(messages, selfPersonId, activeThread.peerId) {
            FamilyMessaging.messagesForThread(messages, selfPersonId, activeThread.peerId)
        }
        val listState = rememberLazyListState()
        var draft by remember(activeThread.peerId) { mutableStateOf("") }
        var sending by remember { mutableStateOf(false) }
        var sendError by remember(activeThread.peerId) { mutableStateOf<String?>(null) }

        val recorder = remember { VoiceNoteRecorder(ctx) }
        var recording by remember(activeThread.peerId) { mutableStateOf(false) }
        var holdMode by remember(activeThread.peerId) { mutableStateOf(false) }
        var recordSecs by remember(activeThread.peerId) { mutableIntStateOf(0) }
        var pendingVoice by remember(activeThread.peerId) { mutableStateOf<RecordedVoiceClip?>(null) }
        val liveBars = remember { mutableStateListOf(0.15f, 0.25f, 0.2f, 0.35f, 0.2f, 0.3f, 0.18f, 0.22f, 0.28f, 0.18f) }

        DisposableEffect(activeThread.peerId) {
            onDispose { recorder.cancel() }
        }

        fun submitVoice(clip: RecordedVoiceClip) {
            val sender = onSendVoiceMessage ?: return
            if (sending) return
            if (playingMsgId == "chat_preview") {
                voicePlayer.stopAudio()
                playingMsgId = null
                playProgress = 0f
            }
            pendingVoice = null
            sending = true
            sendError = null
            scope.launch {
                sender(activeThread.peerId, activeThread.title, clip)
                    .onSuccess {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onMarkThreadRead(threadKey, it.ts)
                    }
                    .onFailure { err ->
                        sendError = err.message?.take(120) ?: "Couldn't send voice message"
                    }
                sending = false
            }
        }

        fun startChatRecording(isHold: Boolean) {
            voicePlayer.stopAudio()
            playingMsgId = null
            pendingVoice = null
            recorder.start()
                .onSuccess {
                    recording = true
                    holdMode = isHold
                    recordSecs = 0
                    sendError = null
                }
                .onFailure { err ->
                    recording = false
                    holdMode = false
                    sendError = err.message?.take(90) ?: "Microphone unavailable"
                }
        }

        fun stopChatRecordingToReview() {
            recording = false
            holdMode = false
            val clip = recorder.stopClip()
            if (clip == null) {
                sendError = "Speak a bit longer to record a voice note"
            } else {
                pendingVoice = clip
            }
        }

        fun finishChatVoiceNow() {
            recording = false
            holdMode = false
            val clip = recorder.stopClip()
            if (clip == null) {
                sendError = "Hold or speak a bit longer to send"
            } else {
                submitVoice(clip)
            }
        }

        LaunchedEffect(recording) {
            if (!recording) return@LaunchedEffect
            val t0 = System.currentTimeMillis()
            while (recording) {
                val a = recorder.amplitude()
                liveBars.removeAt(0)
                liveBars.add(a)
                recordSecs = ((System.currentTimeMillis() - t0) / 1000L).toInt()
                if (recordSecs >= 59) {
                    if (holdMode) finishChatVoiceNow() else stopChatRecordingToReview()
                    break
                }
                delay(95L)
            }
        }

        val chatMicPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startChatRecording(isHold = false)
            else sendError = "Microphone permission is needed for voice messages"
        }

        // Mark conversation read whenever opened or a new message arrives
        LaunchedEffect(threadKey, threadMessages.lastOrNull()?.ts) {
            val latestTs = maxOf(System.currentTimeMillis(), threadMessages.lastOrNull()?.ts ?: 0L)
            onMarkThreadRead(threadKey, latestTs)
            if (threadMessages.isNotEmpty()) {
                runCatching { listState.animateScrollToItem(threadMessages.lastIndex) }
            }
        }

        fun submit(text: String) {
            val clean = text.trim()
            if (clean.isEmpty() || sending) return
            sending = true
            sendError = null
            scope.launch {
                onSendMessage(activeThread.peerId, activeThread.title, clean)
                    .onSuccess {
                        if (text == draft) draft = ""
                        onMarkThreadRead(threadKey, it.ts)
                    }
                    .onFailure { err ->
                        sendError = err.message?.take(120) ?: "Couldn't send message"
                    }
                sending = false
            }
        }

        val today = remember(zone) { LocalDate.now(zone) }
        val quickChips = remember(activeThread.peerId, activeThread.isAway, activeThread.isDriving) {
            FamilyMessaging.quickMessagesFor(activeThread.peerId, activeThread.isAway, activeThread.isDriving)
        }

        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Thread header
            WcCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable { onSelectPeer(null) }
                            .padding(end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon("chevron-left", blue, Modifier.size(20.dp))
                    }
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(activeThread.accent.copy(alpha = 0.18f))
                            .border(1.5.dp, activeThread.accent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (activeThread.icon != null) {
                            MdiIcon(activeThread.icon, activeThread.accent, Modifier.size(17.dp))
                        } else {
                            Text(
                                activeThread.initials,
                                style = WcType.label.copy(fontWeight = FontWeight.Bold),
                                color = activeThread.accent,
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            activeThread.title,
                            style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildList {
                                add(activeThread.subtitle)
                                if (activeThread.peerId != FamilyMessaging.HOME_ID) {
                                    add(if (activeThread.pushReady) "Phone push ready" else "In-app")
                                }
                            }.joinToString(" · "),
                            style = WcType.bodySm.copy(fontSize = 11.sp),
                            color = t.inkMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Messages list
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(20.dp)),
            ) {
                if (threadMessages.isEmpty()) {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MdiIcon("message", t.inkDim, Modifier.size(28.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Start a conversation with ${activeThread.title}",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (activeThread.pushReady && activeThread.peerId != FamilyMessaging.HOME_ID) {
                                "Messages sync in House Control and send an instant push notification to their phone."
                            } else {
                                "Messages appear immediately in House Control across your household."
                            },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = t.inkMuted,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(threadMessages.indices.toList(), key = { idx -> threadMessages[idx].id }) { idx ->
                            val msg = threadMessages[idx]
                            val prev = threadMessages.getOrNull(idx - 1)
                            val msgDay = Instant.ofEpochMilli(msg.ts).atZone(zone).toLocalDate()
                            val prevDay = prev?.let { Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate() }
                            if (msgDay != prevDay) {
                                val dayText = when (msgDay) {
                                    today -> "Today"
                                    today.minusDays(1) -> "Yesterday"
                                    else -> dayFmt.format(msgDay)
                                }
                                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        dayText,
                                        style = WcType.label.copy(fontSize = 10.sp),
                                        color = t.inkDim,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(t.sunken)
                                            .padding(horizontal = 10.dp, vertical = 3.dp),
                                    )
                                }
                            }

                            val isMine = msg.senderPersonId.equals(selfPersonId, ignoreCase = true) ||
                                (thisDeviceId.isNotBlank() && msg.senderDeviceId == thisDeviceId)
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
                            ) {
                                Column(
                                    modifier = Modifier.widthIn(max = 310.dp),
                                    horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                                ) {
                                    if (!isMine && activeThread.peerId == FamilyMessaging.FAMILY_GROUP_ID) {
                                        Text(
                                            msg.senderName,
                                            style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                            color = t.inkMuted,
                                            modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
                                        )
                                    }
                                    Box(
                                        Modifier
                                            .clip(
                                                RoundedCornerShape(
                                                    topStart = 16.dp,
                                                    topEnd = 16.dp,
                                                    bottomStart = if (isMine) 16.dp else 4.dp,
                                                    bottomEnd = if (isMine) 4.dp else 16.dp,
                                                ),
                                            )
                                            .background(if (isMine) t.accent else t.sunken)
                                            .then(if (!isMine) Modifier.border(1.dp, t.border, RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp)) else Modifier)
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                    ) {
                                        if (msg.isVoiceNote) {
                                            val isPlayingThis = playingMsgId == msg.id
                                            val isLoadingThis = loadingMsgId == msg.id
                                            val fg = if (isMine) Color.White else t.ink
                                            val barActive = if (isMine) Color.White else t.accent
                                            val barIdle = if (isMine) Color.White.copy(alpha = 0.40f) else t.accent.copy(alpha = 0.34f)
                                            val bars = msg.audioWaveform.ifEmpty { VoiceWaveformHelper.resampleWaveform(emptyList(), 18) }
                                            Row(
                                                Modifier
                                                    .widthIn(min = 190.dp, max = 270.dp)
                                                    .clickable { toggleVoiceBubble(msg) },
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                            ) {
                                                Box(
                                                    Modifier
                                                        .size(34.dp)
                                                        .clip(CircleShape)
                                                        .background(if (isMine) Color.White.copy(alpha = 0.22f) else t.accent.copy(alpha = 0.16f)),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    when {
                                                        isLoadingThis -> CircularProgressIndicator(
                                                            modifier = Modifier.size(16.dp),
                                                            strokeWidth = 2.dp,
                                                            color = barActive,
                                                        )
                                                        isPlayingThis -> Icon(Icons.Filled.Stop, "Stop", tint = barActive, modifier = Modifier.size(18.dp))
                                                        else -> Icon(Icons.Filled.PlayArrow, "Play voice note", tint = barActive, modifier = Modifier.size(20.dp))
                                                    }
                                                }
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                    Row(
                                                        Modifier.fillMaxWidth().height(20.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        bars.take(18).forEachIndexed { bIdx, lvl ->
                                                            val frac = (bIdx + 1).toFloat() / bars.take(18).size.toFloat()
                                                            val filled = isPlayingThis && frac <= playProgress
                                                            Box(
                                                                Modifier
                                                                    .weight(1f)
                                                                    .height(((lvl / 100f) * 18f).coerceIn(3f, 18f).dp)
                                                                    .clip(RoundedCornerShape(2.dp))
                                                                    .background(if (filled) barActive else barIdle),
                                                            )
                                                        }
                                                    }
                                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                        Text(
                                                            VoiceWaveformHelper.formatDurationSec(msg.audioDurationSec.coerceAtLeast(1)),
                                                            style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                                            color = fg.copy(alpha = 0.85f),
                                                        )
                                                        Spacer(Modifier.weight(1f))
                                                        Text(
                                                            if (isPlayingThis) "Playing…" else "Voice note",
                                                            style = WcType.label.copy(fontSize = 10.sp),
                                                            color = fg.copy(alpha = 0.72f),
                                                        )
                                                    }
                                                }
                                            }
                                        } else {
                                            Text(
                                                msg.text,
                                                style = WcType.bodySm.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
                                                color = if (isMine) Color.White else t.ink,
                                            )
                                        }
                                    }
                                    Row(
                                        Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            timeFmt.format(Instant.ofEpochMilli(msg.ts)),
                                            style = WcType.label.copy(fontSize = 9.5.sp),
                                            color = t.inkDim,
                                        )
                                        if (isMine && msg.pushSent) {
                                            Text(
                                                "· Push sent",
                                                style = WcType.label.copy(fontSize = 9.5.sp),
                                                color = emerald,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Context-aware 1-tap quick message chips
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                quickChips.forEach { q ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.surface)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable(enabled = !sending) { submit(q) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(q, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink)
                    }
                }
            }

            if (!sendError.isNullOrBlank()) {
                Text(sendError!!, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.alert)
            }

            // Composer bar (text + tap/hold voice note recorder with preview)
            when {
                recording -> {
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
                                holdMode = false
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
                            liveBars.take(10).forEach { lvl ->
                                val h by animateFloatAsState(targetValue = (lvl * 22f).coerceIn(4f, 22f), animationSpec = tween(80), label = "fbar")
                                Box(Modifier.width(3.dp).height(h.dp).clip(RoundedCornerShape(2.dp)).background(t.alert))
                            }
                        }
                        if (!holdMode) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(t.surface)
                                    .border(1.dp, t.border, CircleShape)
                                    .clickable { stopChatRecordingToReview() },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.Filled.Stop, "Preview", tint = t.ink, modifier = Modifier.size(17.dp)) }
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(t.alert)
                                    .clickable { finishChatVoiceNow() },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Icons.AutoMirrored.Filled.Send, "Send voice", tint = Color.White, modifier = Modifier.size(18.dp)) }
                        } else {
                            Spacer(Modifier.width(6.dp))
                            Text("Release", style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = t.alert, maxLines = 1, softWrap = false)
                        }
                    }
                }
                pendingVoice != null -> {
                    val clip = pendingVoice!!
                    val isPrevPlaying = playingMsgId == "chat_preview"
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
                                    if (isPrevPlaying) {
                                        voicePlayer.stopAudio()
                                        playingMsgId = null
                                        playProgress = 0f
                                    }
                                    pendingVoice = null
                                },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.DeleteOutline, "Discard", tint = t.inkMuted, modifier = Modifier.size(18.dp)) }

                        Box(
                            Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(t.accent)
                                .clickable {
                                    if (isPrevPlaying) {
                                        voicePlayer.stopAudio()
                                        playingMsgId = null
                                        playProgress = 0f
                                    } else {
                                        playingMsgId = "chat_preview"
                                        playProgress = 0f
                                        voicePlayer.playLocalBytes(
                                            key = "chat_preview",
                                            bytes = clip.bytes,
                                            fileExtension = clip.fileExtension,
                                            withChime = false,
                                            onProgress = { p -> if (playingMsgId == "chat_preview") playProgress = p },
                                            onDone = {
                                                if (playingMsgId == "chat_preview") {
                                                    playingMsgId = null
                                                    playProgress = 0f
                                                }
                                            },
                                        )
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (isPrevPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                                if (isPrevPlaying) "Stop" else "Preview",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                Modifier.fillMaxWidth().height(18.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val bars = clip.waveform.ifEmpty { VoiceWaveformHelper.resampleWaveform(emptyList(), 18) }
                                bars.forEachIndexed { idx, lvl ->
                                    val filled = isPrevPlaying && ((idx + 1).toFloat() / bars.size.toFloat()) <= playProgress
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .height(((lvl / 100f) * 16f).coerceIn(3f, 16f).dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(if (filled) t.accent else t.accent.copy(alpha = 0.36f)),
                                    )
                                }
                            }
                            Text(
                                "${VoiceWaveformHelper.formatDurationMs(clip.durationMs)} · Voice note to ${activeThread.title}",
                                style = WcType.label.copy(fontSize = 10.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(t.accent)
                                .clickable(enabled = !sending) { submitVoice(clip) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.AutoMirrored.Filled.Send, "Send voice note", tint = Color.White, modifier = Modifier.size(18.dp)) }
                    }
                }
                else -> {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { if (it.length <= FamilyMessaging.MAX_TEXT_LENGTH) draft = it },
                            placeholder = { Text("Message ${activeThread.title}…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { submit(draft) }),
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                        )
                        val canSendText = draft.isNotBlank() && !sending
                        when {
                            sending -> {
                                Box(
                                    Modifier.size(46.dp).clip(CircleShape).background(t.accent.copy(alpha = 0.78f)),
                                    contentAlignment = Alignment.Center,
                                ) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) }
                            }
                            canSendText || onSendVoiceMessage == null -> {
                                Box(
                                    Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(if (canSendText) t.accent else t.sunken)
                                        .border(1.dp, if (canSendText) Color.Transparent else t.border, CircleShape)
                                        .clickable(enabled = canSendText) { submit(draft) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Send,
                                        "Send message",
                                        tint = if (canSendText) Color.White else t.inkDim,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                            else -> {
                                // Tap to record & preview, or hold >350ms to walkie-talkie send!
                                Box(
                                    Modifier
                                        .size(46.dp)
                                        .clip(CircleShape)
                                        .background(t.accent)
                                        .pointerInput(ctx, activeThread.peerId) {
                                            awaitEachGesture {
                                                awaitFirstDown(requireUnconsumed = false)
                                                val hasPerm = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                                if (!hasPerm) {
                                                    waitForUpOrCancellation()
                                                    chatMicPerm.launch(Manifest.permission.RECORD_AUDIO)
                                                    return@awaitEachGesture
                                                }
                                                val downAt = System.currentTimeMillis()
                                                var startedHold = false
                                                val holdJob = scope.launch {
                                                    delay(320L)
                                                    startedHold = true
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    startChatRecording(isHold = true)
                                                }
                                                val up = waitForUpOrCancellation()
                                                holdJob.cancel()
                                                val heldMs = System.currentTimeMillis() - downAt
                                                if (startedHold) {
                                                    if (up != null) finishChatVoiceNow() else {
                                                        recording = false
                                                        holdMode = false
                                                        recorder.cancel()
                                                    }
                                                } else if (up != null && heldMs < 350L) {
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    startChatRecording(isHold = false)
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Filled.Mic, "Record voice message", tint = Color.White, modifier = Modifier.size(21.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Top-of-screen live notification banner shown on any tab when another family member messages you.
 * Includes 1-tap quick reply chips and a button to jump straight into their Family Chat thread.
 */
@Composable
fun IncomingFamilyMessageBanner(
    message: FamilyMessage?,
    onOpenChat: (FamilyMessage) -> Unit,
    onQuickReply: (FamilyMessage, String) -> Unit,
    onPlayVoice: ((FamilyMessage) -> Unit)? = null,
    isPlayingVoice: Boolean = false,
    selfName: String = "Family",
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = LocalWc.current
    val indigo = Color(0xFF6366F1)

    LaunchedEffect(message?.id, isPlayingVoice) {
        if (message != null && !isPlayingVoice) {
            delay(18_000L)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = message != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        val m = message ?: return@AnimatedVisibility
        val isGroup = m.recipientPersonId == FamilyMessaging.FAMILY_GROUP_ID
        val initials = m.senderName.trim().split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifBlank { "F" }

        Column(
            Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(if (t.dark) Color(0xF2141822) else Color(0xFAFFFFFF))
                .border(1.5.dp, indigo.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                .clickable { onOpenChat(m) }
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(indigo.copy(alpha = 0.18f))
                        .border(1.5.dp, indigo, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (m.isVoiceNote) {
                        Icon(Icons.Filled.GraphicEq, null, tint = indigo, modifier = Modifier.size(19.dp))
                    } else {
                        Text(initials, style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = indigo)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (isGroup) "${m.senderName} · Family" else m.senderName,
                            style = WcType.bodySm.copy(fontWeight = FontWeight.Bold),
                            color = t.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            if (m.isVoiceNote) "VOICE NOTE" else "MESSAGE",
                            style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                            color = indigo,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    Text(
                        if (m.isVoiceNote) "🎤 ${m.text.ifBlank { FamilyMessaging.voiceNoteSummaryText(m.audioDurationSec) }}" else m.text,
                        style = WcType.bodySm.copy(fontSize = 13.5.sp),
                        color = t.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(28.dp).clip(CircleShape).background(t.sunken).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, "Dismiss", tint = t.inkMuted, modifier = Modifier.size(15.dp))
                }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (com.houseconsole.app.core.HouseholdDFeatures.isCallFamilyAlert(m)) {
                    Box(Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF119B67)).clickable { onQuickReply(m, com.houseconsole.app.core.HouseholdDFeatures.buildComingReply(selfName)) }.padding(horizontal = 11.dp, vertical = 6.dp)) {
                        Text("I'm on my way!", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), color = Color.White)
                    }
                }
                if (m.isVoiceNote && onPlayVoice != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.accent)
                            .clickable { onPlayVoice(m) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            if (isPlayingVoice) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            if (isPlayingVoice) "Stop" else "Play",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                    }
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(indigo)
                        .clickable { onOpenChat(m) }
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Text("Open chat", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                }
                FamilyMessaging.quickReplies().forEach { reply ->
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(t.sunken)
                            .border(1.dp, t.border, RoundedCornerShape(50))
                            .clickable { onQuickReply(m, reply) }
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                    ) {
                        Text(reply, style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium), color = t.ink)
                    }
                }
            }
        }
    }
}

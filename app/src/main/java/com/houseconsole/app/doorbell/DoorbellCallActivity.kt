package com.houseconsole.app.doorbell

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.house
import com.houseconsole.app.ui.CameraSheet
import com.houseconsole.app.ui.GuestModePrefs
import com.houseconsole.app.ui.MdiIcon
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.app.ui.WcType
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZonedDateTime

/**
 * Dedicated full-screen lock-screen doorbell call UI that wakes over the keyguard so users can
 * immediately watch the live feed, listen, talk (via WebRTC, porch speaker voice reply, or 1-tap
 * Google Home fallback for Google Nest SDM doorbells), and hang up back to the lock screen.
 *
 * Physical door unlocks always prompt [KeyguardManager.requestDismissKeyguard] first.
 */
class DoorbellCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val cameraId = intent?.getStringExtra(EXTRA_CAMERA_ID).orEmpty()
        val cameraName = intent?.getStringExtra(EXTRA_CAMERA_NAME).orEmpty().ifBlank { "Doorbell" }
        val isTest = intent?.getBooleanExtra(EXTRA_IS_TEST, false) == true

        if (cameraId.isBlank()) {
            DoorbellCallNotifier.cancelCall(this)
            finish()
            return
        }

        val app = applicationContext.house
        if (app.auth.signedIn.value && app.config.current.hasHaUrl) {
            app.ha.start()
        }
        val googleHomeIntent = DoorbellCallNotifier.googleHomeLaunchIntent(packageManager)

        setContent {
            val entities by app.ha.entities.collectAsState()
            val appConfig by app.config.config.collectAsState()
            val homeZone by app.ha.homeZone.collectAsState()
            val scope = rememberCoroutineScope()

            val guestState = remember { GuestModePrefs.load(this@DoorbellCallActivity) }
            val allowControls = !guestState.active && !app.ha.isRestrictedOrChildSession()
            val primaryLock = remember(appConfig, entities) { EntityResolver.primaryLock(appConfig, entities) }
            val doorLocked = primaryLock?.let { it.state == "locked" }
            val porchLight = remember(appConfig, entities) { EntityResolver.doorbellLight(appConfig, entities) }
            val doorbellSpeaker = remember(appConfig, entities) { EntityResolver.doorbellSpeaker(appConfig, entities) }
            val doorbellReplyScript = remember(appConfig, entities) { EntityResolver.doorbellReplyScript(appConfig, entities) }
            val broadcastScript = remember(appConfig, entities) { EntityResolver.broadcastScript(appConfig, entities) }
            val quickReplies = remember(appConfig) {
                appConfig.entities.doorbellQuickReplies.ifEmpty {
                    listOf(
                        "Just a moment — coming to the door!",
                        "Please leave it at the door, thanks!",
                    )
                }
            }
            val replyTargetLabel = remember(doorbellReplyScript, doorbellSpeaker, broadcastScript) {
                when {
                    doorbellReplyScript != null -> "Script reply"
                    doorbellSpeaker != null -> doorbellSpeaker.name
                    broadcastScript != null -> "Home speakers"
                    else -> "Wall Tablet"
                }
            }
            val nowZoned = ZonedDateTime.now(homeZone)
            val quietHour = DoorbellCallPolicy.isQuietHour(nowZoned.hour)
            val napActive = LifeEventModesEngine.activeModes(appConfig, System.currentTimeMillis())
                .any { it.kind == LifeEventModesEngine.KIND_NAP }
            val ringSoundOk = appConfig.entities.doorbellRingSound &&
                !(appConfig.entities.whisperNightMode && (quietHour || napActive))

            WcTheme(tokens = WcTokens.Dark, homeZone = homeZone) {
                Box(Modifier.fillMaxSize().background(Color(0xFF0B0D11))) {
                    CameraSheet(
                        name = if (isTest) "$cameraName (Test)" else cameraName,
                        entityId = cameraId,
                        still = { e -> app.ha.cameraStill(e) },
                        streamUrl = { e -> app.ha.cameraStreamUrl(e) },
                        ha = app.ha,
                        isDoorbell = true,
                        doorbellAlert = true,
                        doorbellTwoWayEnabled = appConfig.entities.doorbellTwoWayTalk && allowControls,
                        doorbellAutoUnmuteOnAnswer = appConfig.entities.doorbellAutoUnmuteOnAnswer,
                        doorbellRingSound = ringSoundOk,
                        doorbellAutoDismissSec = appConfig.entities.doorbellAutoDismissSec,
                        doorLocked = doorLocked,
                        onDoorLockToggle = if (primaryLock != null && allowControls) { lock ->
                            val doToggle = {
                                scope.launch {
                                    runCatching {
                                        app.ha.callService("lock", if (lock) "lock" else "unlock", primaryLock.id)
                                    }
                                }
                            }
                            if (lock) {
                                doToggle()
                            } else {
                                runAfterKeyguardUnlock { doToggle() }
                            }
                        } else null,
                        porchLight = porchLight,
                        onPorchLightToggle = if (porchLight != null && allowControls) ({
                            scope.launch {
                                runCatching { app.ha.callService("light", "toggle", porchLight.id) }
                            }
                        }) else null,
                        quickReplies = if (allowControls) quickReplies else emptyList(),
                        replyTargetLabel = if (allowControls) replyTargetLabel else null,
                        onSendQuickReply = if (allowControls) ({ msg ->
                            val ttsId = EntityResolver.primaryTtsEntity(entities)?.id
                            when {
                                doorbellReplyScript != null -> app.ha.service(
                                    "script",
                                    doorbellReplyScript.removePrefix("script."),
                                    JsonObject(mapOf("message" to JsonPrimitive(msg))),
                                )
                                doorbellSpeaker != null -> app.ha.speakTts(listOf(doorbellSpeaker.id), msg, ttsId)
                                broadcastScript != null -> app.ha.service(
                                    "script",
                                    broadcastScript.removePrefix("script."),
                                    JsonObject(mapOf("message" to JsonPrimitive(msg))),
                                )
                                else -> app.ha.service(
                                    "script",
                                    "broadcast_message",
                                    buildJsonObject { put("message", msg) },
                                )
                            }
                        }) else null,
                        onSendVoiceReply = if (allowControls) ({ bytes ->
                            val mediaId = app.ha.uploadLocalMedia("doorbell_reply_${System.currentTimeMillis()}.m4a", bytes, "audio/mp4")
                            if (doorbellSpeaker != null) {
                                app.ha.playMediaAnnounce(listOf(doorbellSpeaker.id), mediaId, "audio/mp4")
                            } else {
                                val allSpeakers = EntityResolver.intercomSpeakers(appConfig, entities).map { it.id }
                                if (allSpeakers.isNotEmpty()) {
                                    app.ha.playMediaAnnounce(allSpeakers, mediaId, "audio/mp4")
                                }
                            }
                        }) else null,
                        onClose = { hangUpAndFinish() },
                    )

                    // #4 Optional 1-tap Door / Gate opener + Google Home talk-back fallback
                    val openerEntity = appConfig.entities.doorbellOpenerEntity.trim()
                        .takeIf { it.isNotBlank() && entities.containsKey(it) && allowControls }
                    val openerLabel = appConfig.entities.doorbellOpenerLabel.trim().ifBlank { "Open Door" }
                    if (openerEntity != null || (googleHomeIntent != null && allowControls)) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (openerEntity != null) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xEE18864B))
                                        .clickable {
                                            // Always require keyguard unlock for any door/gate opener relay (lock.*, cover.*, switch.*, script.*, button.*).
                                            runAfterKeyguardUnlock {
                                                if (!allowControls) return@runAfterKeyguardUnlock
                                                scope.launch {
                                                    val domain = openerEntity.substringBefore('.')
                                                    val svc = when (domain) {
                                                        "lock" -> "unlock"
                                                        "cover" -> "open_cover"
                                                        "button" -> "press"
                                                        else -> "turn_on"
                                                    }
                                                    runCatching { app.ha.callService(domain, svc, openerEntity) }
                                                }
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    MdiIcon(
                                        if (openerEntity.startsWith("cover.")) "gate-open" else "lock-open-outline",
                                        Color.White,
                                        Modifier.size(15.dp),
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        openerLabel,
                                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                        color = Color.White,
                                    )
                                }
                            }
                            if (googleHomeIntent != null && allowControls) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(Color(0xDD17202E))
                                        .clickable {
                                            runAfterKeyguardUnlock {
                                                runCatching {
                                                    startActivity(googleHomeIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                                }
                                                hangUpAndFinish()
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    MdiIcon("microphone", Color(0xFF5292F5), Modifier.size(15.dp))
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        "Talk in Google Home",
                                        style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                        color = Color(0xFFF1F5F9),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        DoorbellCallNotifier.cancelCall(this)
        super.onDestroy()
    }

    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun runAfterKeyguardUnlock(action: () -> Unit) {
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            km.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        action()
                    }
                },
            )
        } else {
            action()
        }
    }

    private fun hangUpAndFinish() {
        DoorbellCallNotifier.cancelCall(this)
        finishAndRemoveTask()
    }

    companion object {
        private const val EXTRA_CAMERA_ID = "camera_id"
        private const val EXTRA_CAMERA_NAME = "camera_name"
        private const val EXTRA_IS_TEST = "is_test"

        fun createIntent(
            context: Context,
            cameraId: String,
            cameraName: String,
            isTest: Boolean = false,
        ): Intent = Intent(context, DoorbellCallActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_NO_USER_ACTION
            putExtra(EXTRA_CAMERA_ID, cameraId)
            putExtra(EXTRA_CAMERA_NAME, cameraName)
            putExtra(EXTRA_IS_TEST, isTest)
        }
    }
}

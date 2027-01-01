package com.houseconsole.app

import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import com.houseconsole.app.core.ConsoleNavController
import com.houseconsole.app.ui.ConsoleSettings

data class PendingFamilyChatNav(val peerId: String, val messageId: String? = null, val nonce: Long = 0L)

/**
 * Activity-scoped state coordinator extracted from [MainActivity].
 * Survives configuration changes and centralizes navigation intents, room-return highlight state,
 * ambient/wall display state, wake-bloom coordinates, and device-local console preferences.
 */
class MainConsoleCoordinator : ViewModel() {
    val focus = mutableStateOf<String?>(null)
    val targetSection = mutableStateOf<String?>(null)
    val lastReturnedAreaId = mutableStateOf<String?>(null)

    val open3d = mutableStateOf(false)
    val in3dMode = mutableStateOf(false)
    val wallMode = mutableStateOf(false)

    val ambientMode = mutableStateOf(true)
    val ambientActive = mutableStateOf(false)
    val ambientPreview = mutableStateOf(false)

    @Volatile var ambientEnteredAtMs: Long = 0L
    @Volatile var wakeSwallowUntilMs: Long = 0L
    val wakeBloomOrigin = mutableStateOf<Offset?>(null)

    val settingsOpen = mutableStateOf(false)
    val settingsCategory = mutableStateOf("hub")
    val focusAmbientSettings = mutableStateOf(false)

    val setupOpen = mutableStateOf(false)
    val setupInitialStep = mutableIntStateOf(0)
    val pendingPairLink = mutableStateOf<String?>(null)

    val lastTouchMs = mutableLongStateOf(System.currentTimeMillis())
    val consoleSettings = mutableStateOf(ConsoleSettings())
    val navController = ConsoleNavController()
    val dismissedAttentionIds = mutableStateOf<Set<String>>(emptySet())
    val pendingFamilyChat = mutableStateOf<PendingFamilyChatNav?>(null)
    private var familyChatNonce = 0L

    private var prefsLoaded = false

    fun hydrateIfNeeded(prefs: SharedPreferences) {
        if (prefsLoaded) return
        prefsLoaded = true
        ambientMode.value = prefs.getBoolean("ambient", true)
        lastTouchMs.longValue = System.currentTimeMillis()
        consoleSettings.value = loadConsoleSettings(prefs)
    }

    fun loadConsoleSettings(prefs: SharedPreferences): ConsoleSettings = ConsoleSettings(
        theme = prefs.getString("theme", "auto") ?: "auto",
        rightNow = prefs.getBoolean("rightNow", true),
        resetAt = prefs.getLong("resetAt", 0L),
        hidden = prefs.getStringSet("hidden", emptySet())?.toSet() ?: emptySet(),
        liveOverviewCameraIds = prefs.getStringSet("liveOverviewCameraIds", emptySet())?.toSet() ?: emptySet(),
    )

    fun saveConsoleSettings(prefs: SharedPreferences, settings: ConsoleSettings) {
        consoleSettings.value = settings
        prefs.edit {
            putString("theme", settings.theme)
            putBoolean("rightNow", settings.rightNow)
            putLong("resetAt", settings.resetAt)
            putStringSet("hidden", settings.hidden)
            putStringSet("liveOverviewCameraIds", settings.liveOverviewCameraIds)
        }
    }

    fun saveAmbientMode(prefs: SharedPreferences, enabled: Boolean) {
        ambientMode.value = enabled
        prefs.edit { putBoolean("ambient", enabled) }
        if (!enabled) {
            ambientPreview.value = false
            ambientActive.value = false
        }
    }

    fun recordTouch(nowMs: Long = System.currentTimeMillis()) {
        lastTouchMs.longValue = nowMs
    }

    /**
     * Captures the swallowed wake-touch origin for the radial bloom when waking from Ambient.
     * Returns `true` if the event should be swallowed.
     */
    fun handleWakeTouchOrSwallow(
        x: Float,
        y: Float,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!ambientActive.value && nowMs < wakeSwallowUntilMs) {
            wakeBloomOrigin.value = Offset(x, y)
            return true
        }
        lastTouchMs.longValue = nowMs
        return false
    }

    fun openArea(areaId: String) {
        lastReturnedAreaId.value = null
        navController.openAreaState.value = areaId
    }

    fun closeAreaToGrid(): String? {
        val closing = navController.openAreaState.value
        if (!closing.isNullOrBlank()) {
            lastReturnedAreaId.value = closing
        }
        navController.openAreaState.value = null
        return closing
    }

    fun clearReturnedAreaHighlight() {
        lastReturnedAreaId.value = null
    }

    fun wakeFromAmbient(swallowWakeTouch: Boolean, nowMs: Long = System.currentTimeMillis()) {
        lastTouchMs.longValue = nowMs
        if (swallowWakeTouch) wakeSwallowUntilMs = nowMs + 350L
        ambientPreview.value = false
        ambientActive.value = false
    }

    fun dismissAttention(id: String) {
        if (id.isNotBlank()) dismissedAttentionIds.value = dismissedAttentionIds.value + id
    }

    fun pruneDismissedAttention(activeIds: Set<String>) {
        val cur = dismissedAttentionIds.value
        val pruned = cur.intersect(activeIds)
        if (pruned != cur) dismissedAttentionIds.value = pruned
    }

    fun openFamilyChat(peerId: String, messageId: String? = null) {
        if (peerId.isNotBlank()) {
            familyChatNonce += 1L
            pendingFamilyChat.value = PendingFamilyChatNav(peerId = peerId, messageId = messageId, nonce = familyChatNonce)
        }
    }

    fun clearPendingFamilyChat() { pendingFamilyChat.value = null }
}

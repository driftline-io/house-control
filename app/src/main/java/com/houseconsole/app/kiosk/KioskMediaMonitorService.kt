package com.houseconsole.app.kiosk

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.content.ContextCompat
import com.houseconsole.app.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

/**
 * Watches `com.google.android.apps.youtube.music` via `MediaSessionManager`.
 *
 * When `kiosk_mode_enabled` is `true`:
 * - Returns `MainActivity` to the foreground if playback is not `STATE_PLAYING` for 60 seconds.
 * - Immediately returns `MainActivity` to the foreground on `ACTION_SCREEN_OFF` if playback is not `STATE_PLAYING`,
 *   so the tablet wakes directly to the House console.
 * - Exposes active track metadata (`title`, `artist`, `artwork`, `isPlaying`) and `TransportControls`
 *   via `StateFlow`s for optional inline UI.
 *
 * When `kiosk_mode_enabled` is `false`, takes zero foreground-redirect actions.
 */
class KioskMediaMonitorService : NotificationListenerService() {

    data class MediaSnapshot(
        val title: String?,
        val artist: String?,
        val artwork: Bitmap?,
        val isPlaying: Boolean,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var watchedController: MediaController? = null
    private var screenOffReceiverRegistered = false
    private var listenerRegistered = false
    private var returnScheduled = false
    private var returnedForCurrentIdle = false

    private val returnToMainRunnable = Runnable {
        returnScheduled = false
        if (!KioskPreferences.isEnabled(this)) return@Runnable
        if (!isCurrentlyPlaying() && !returnedForCurrentIdle) {
            returnedForCurrentIdle = true
            bringMainActivityToFront("paused/idle for 60s")
        }
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishState(watchedController)
            evaluateReturnSchedule()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishState(watchedController)
        }

        override fun onSessionDestroyed() {
            detachController()
            publishState(null)
            evaluateReturnSchedule()
        }
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindYouTubeMusicController(controllers)
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action != Intent.ACTION_SCREEN_OFF) return
            if (!KioskPreferences.isEnabled(this@KioskMediaMonitorService)) return
            if (!isCurrentlyPlaying()) {
                cancelReturnTimerInternal()
                returnedForCurrentIdle = true
                bringMainActivityToFront("screen off while not playing")
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = WeakReference(this)
        registerScreenOffReceiver()
        startSessionWatching()
    }

    override fun onListenerDisconnected() {
        cleanup()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun startSessionWatching() {
        val msm = getSystemService(MediaSessionManager::class.java) ?: return
        mediaSessionManager = msm
        val listenerComponent = ComponentName(this, KioskMediaMonitorService::class.java)
        runCatching {
            if (!listenerRegistered) {
                msm.addOnActiveSessionsChangedListener(sessionsChangedListener, listenerComponent, mainHandler)
                listenerRegistered = true
            }
            bindYouTubeMusicController(msm.getActiveSessions(listenerComponent))
        }.onFailure { e ->
            Log.w(TAG, "Unable to attach MediaSessionManager listener", e)
        }
    }

    private fun bindYouTubeMusicController(controllers: List<MediaController>?) {
        val ytController = controllers?.firstOrNull { it.packageName == KioskLockManager.YOUTUBE_MUSIC_PACKAGE }
        if (ytController?.sessionToken == watchedController?.sessionToken) {
            publishState(ytController)
            evaluateReturnSchedule()
            return
        }
        detachController()
        if (ytController != null) {
            watchedController = ytController
            runCatching { ytController.registerCallback(controllerCallback, mainHandler) }
        }
        publishState(ytController)
        evaluateReturnSchedule()
    }

    private fun detachController() {
        watchedController?.let { controller ->
            runCatching { controller.unregisterCallback(controllerCallback) }
        }
        watchedController = null
    }

    private fun publishState(controller: MediaController?) {
        if (controller == null) {
            _mediaState.value = null
            _transportControls.value = null
            return
        }
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
        val artwork = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING

        _mediaState.value = MediaSnapshot(
            title = title,
            artist = artist,
            artwork = artwork,
            isPlaying = playing,
        )
        _transportControls.value = controller.transportControls
    }

    private fun isCurrentlyPlaying(): Boolean =
        watchedController?.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun evaluateReturnSchedule() {
        if (!KioskPreferences.isEnabled(this)) {
            cancelReturnTimerInternal()
            return
        }
        if (isCurrentlyPlaying()) {
            returnedForCurrentIdle = false
            cancelReturnTimerInternal()
        } else if (!returnedForCurrentIdle && !returnScheduled) {
            returnScheduled = true
            mainHandler.postDelayed(returnToMainRunnable, AUTO_RETURN_DELAY_MS)
        }
    }

    private fun onYouTubeMusicLaunchedInternal() {
        mainHandler.post {
            returnedForCurrentIdle = false
            cancelReturnTimerInternal()
            evaluateReturnSchedule()
        }
    }

    private fun cancelReturnTimerInternal() {
        mainHandler.removeCallbacks(returnToMainRunnable)
        returnScheduled = false
    }

    private fun bringMainActivityToFront(reason: String) {
        Log.i(TAG, "Returning MainActivity to foreground ($reason)")
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching { startActivity(intent) }.onFailure { e ->
            Log.w(TAG, "Failed to bring MainActivity to front", e)
        }
    }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        ContextCompat.registerReceiver(this, screenOffReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        screenOffReceiverRegistered = true
    }

    private fun cleanup() {
        cancelReturnTimerInternal()
        mainHandler.removeCallbacksAndMessages(null)
        detachController()
        if (listenerRegistered) {
            runCatching { mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
            listenerRegistered = false
        }
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        _mediaState.value = null
        _transportControls.value = null
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
    }

    companion object {
        private const val TAG = "KioskMediaMonitor"
        private const val AUTO_RETURN_DELAY_MS = 60_000L

        private val _mediaState = MutableStateFlow<MediaSnapshot?>(null)
        val mediaState: StateFlow<MediaSnapshot?> = _mediaState.asStateFlow()

        private val _transportControls = MutableStateFlow<MediaController.TransportControls?>(null)
        val transportControls: StateFlow<MediaController.TransportControls?> = _transportControls.asStateFlow()

        @Volatile
        private var activeInstance: WeakReference<KioskMediaMonitorService>? = null

        fun cancelPendingReturn() {
            activeInstance?.get()?.let { svc ->
                svc.mainHandler.post { svc.cancelReturnTimerInternal() }
            }
        }

        fun notifyYouTubeMusicLaunched() {
            activeInstance?.get()?.onYouTubeMusicLaunchedInternal()
        }
    }
}

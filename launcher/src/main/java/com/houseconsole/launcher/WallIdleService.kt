package com.houseconsole.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Lightweight touch-inactivity watchdog (reads zero screen text/content).
 *
 * When enabled in Android Accessibility, tracks the timestamp of the last tap/scroll/window switch
 * so that if someone leaves YouTube Music or Home Assistant sitting open and walks away, the tablet
 * automatically brings House Console back to the foreground after the configured idle timeout (default 30s).
 *
 * Never interrupts Android Settings, Play Store, or package/permission dialogs.
 */
class WallIdleService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var lastInteractionElapsedMs: Long = 0L
    @Volatile private var currentForegroundPkg: String = ""
    private var receiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_ON) {
                lastInteractionElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            try {
                checkIdleReturn()
            } catch (t: Throwable) {
                Log.w(TAG, "Idle check failed: ${t.message}")
            }
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
        lastInteractionElapsedMs = SystemClock.elapsedRealtime()
        if (!receiverRegistered) {
            runCatching {
                val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("UnspecifiedRegisterReceiverFlag")
                    registerReceiver(screenReceiver, filter)
                }
                receiverRegistered = true
            }
        }
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, POLL_MS)
        Log.i(TAG, "WallIdleService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString().orEmpty()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg.isNotBlank()) {
            // Ignore transient input-method or system overlay popups when tracking foreground app
            if (!pkg.contains("inputmethod") && pkg != "com.android.systemui") {
                if (pkg != currentForegroundPkg) {
                    currentForegroundPkg = pkg
                    lastInteractionElapsedMs = SystemClock.elapsedRealtime()
                }
            }
            return
        }
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
            -> {
                lastInteractionElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(tickRunnable)
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    private fun checkIdleReturn() {
        val idleSec = LauncherPrefs.idleSeconds(this)
        if (idleSec <= 0 || !LauncherPrefs.returnFromOtherApps(this)) return

        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        val pkg = currentForegroundPkg
        if (pkg.isBlank()) return
        val housePkg = LauncherPrefs.resolveHousePackage(this)

        // Never interrupt House Console itself, the launcher (which has its own visible countdown), or admin tools.
        if (pkg == housePkg || pkg == packageName || pkg in LauncherPrefs.NEVER_INTERRUPT_PACKAGES) return

        if (LauncherPrefs.waitWhileMusicPlays(this)) {
            val am = getSystemService(AudioManager::class.java)
            if (am?.isMusicActive == true) {
                lastInteractionElapsedMs = SystemClock.elapsedRealtime()
                return
            }
        }

        val elapsedMs = SystemClock.elapsedRealtime() - lastInteractionElapsedMs
        if (elapsedMs >= idleSec * 1_000L) {
            Log.i(TAG, "Idle ${elapsedMs / 1000}s in $pkg -> returning to $housePkg")
            lastInteractionElapsedMs = SystemClock.elapsedRealtime()
            if (LauncherPrefs.launchHouseConsole(this)) {
                currentForegroundPkg = housePkg
            }
        }
    }

    companion object {
        private const val TAG = "WallIdleService"
        private const val POLL_MS = 1_000L

        @Volatile
        var isRunning: Boolean = false
            private set
    }
}

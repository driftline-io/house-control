package com.houseconsole.app.doorbell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import androidx.core.content.edit
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityResolver
import androidx.core.net.toUri

/**
 * Device-local preferences for the opt-in background doorbell listener so enabling lock-screen
 * wake on a phone never forces a persistent foreground notification onto tablets or other devices.
 */
object DoorbellCallPrefs {
    private const val PREFS_NAME = "doorbell_lock_screen"
    private const val KEY_ENABLED = "listener_enabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_ENABLED, enabled) }
    }
}

/** Pure JVM-testable gating rules for lock-screen doorbell ring alerts. */
object DoorbellCallPolicy {
    const val RING_COOLDOWN_MS = 8_000L

    data class RingCheckResult(
        val hydrated: Boolean,
        val lastChime: String?,
        val shouldFire: Boolean,
    )

    fun evaluateRing(
        hydrated: Boolean,
        lastChime: String?,
        currentChime: String?,
        entitiesNonEmpty: Boolean,
        config: AppConfig,
        isTabletMode: Boolean,
        hasDoorbellCamera: Boolean,
        isRestricted: Boolean,
    ): RingCheckResult {
        if (!hydrated) {
            return if (entitiesNonEmpty) {
                RingCheckResult(hydrated = true, lastChime = currentChime, shouldFire = false)
            } else {
                RingCheckResult(hydrated = false, lastChime = lastChime, shouldFire = false)
            }
        }
        if (currentChime == null || currentChime == lastChime) {
            return RingCheckResult(hydrated = true, lastChime = lastChime, shouldFire = false)
        }
        val allowed = EntityResolver.shouldShowDoorbellPopup(
            config = config,
            isTabletMode = isTabletMode,
            hasDoorbellCamera = hasDoorbellCamera,
            isRestricted = isRestricted,
        )
        return RingCheckResult(hydrated = true, lastChime = currentChime, shouldFire = allowed)
    }

    fun shouldFireCallNotification(nowMs: Long, lastFiredMs: Long, isTest: Boolean = false): Boolean {
        if (isTest) return true
        if (lastFiredMs <= 0L) return true
        return (nowMs - lastFiredMs) >= RING_COOLDOWN_MS
    }

    fun isQuietHour(hourOfDay: Int): Boolean = hourOfDay >= 22 || hourOfDay < 7

    /** Evaluates whether the doorbell call should ring audibly across Whisper/Nap, Quiet Hours & panel night-knock settings. */
    fun shouldRingAudibly(
        config: AppConfig,
        now: java.time.ZonedDateTime = java.time.ZonedDateTime.now(),
        nowMs: Long = System.currentTimeMillis(),
        panelInNightMode: Boolean = com.houseconsole.app.kiosk.WallPanelRuntime.isPanelNightNow,
        knockAtNight: Boolean = true,
    ): Boolean {
        val quietHour = isQuietHour(now.hour) ||
            com.houseconsole.app.core.QuietHoursPolicy.shouldMuteDoorbell(config.entities.quietHours, now)
        val napActive = com.houseconsole.app.core.LifeEventModesEngine.activeModes(config, nowMs)
            .any { it.kind == com.houseconsole.app.core.LifeEventModesEngine.KIND_NAP }
        return com.houseconsole.core.ha.CoreWallPanelPolicy.shouldPlayDoorbellKnock(
            globalRingSound = config.entities.doorbellRingSound,
            quietHourOrNap = quietHour || napActive,
            whisperNightMode = config.entities.whisperNightMode,
            panelInNightMode = panelInNightMode,
            knockAtNight = knockAtNight,
        )
    }
}

/**
 * Posts high-priority `CATEGORY_CALL` full-screen notifications that wake a locked phone directly
 * into [DoorbellCallActivity], and manages Android 14+ full-screen intent permission checks.
 */
object DoorbellCallNotifier {
    const val CALL_CHANNEL_ID = "doorbell_calls"
    const val LISTENER_CHANNEL_ID = "doorbell_listener"
    const val CALL_NOTIF_ID = 4401
    const val LISTENER_NOTIF_ID = 4402

    const val ACTION_HANG_UP = "com.houseconsole.app.doorbell.ACTION_HANG_UP"
    const val ACTION_STOP_LISTENER = "com.houseconsole.app.doorbell.ACTION_STOP_LISTENER"
    const val GOOGLE_HOME_PACKAGE = "com.google.android.apps.chromecast.app"

    @Volatile private var lastFiredMs: Long = 0L

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CALL_CHANNEL_ID) == null) {
            val ringUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val callChannel = NotificationChannel(
                CALL_CHANNEL_ID,
                "Incoming Doorbell Calls",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Full-screen live video alerts when someone presses your doorbell"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 400L, 250L, 400L)
                if (ringUri != null) setSound(ringUri, attrs)
            }
            nm.createNotificationChannel(callChannel)
        }
        if (nm.getNotificationChannel(LISTENER_CHANNEL_ID) == null) {
            val listenerChannel = NotificationChannel(
                LISTENER_CHANNEL_ID,
                "Doorbell Background Listener",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Keeps a local Home Assistant connection ready to wake this phone on doorbell rings"
                setShowBadge(false)
            }
            nm.createNotificationChannel(listenerChannel)
        }
    }

    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.canUseFullScreenIntent()
    }

    fun openFullScreenIntentSettings(context: Context) {
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = "package:${context.packageName}".toUri()
            }
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun googleHomeLaunchIntent(pm: PackageManager): Intent? =
        runCatching { pm.getLaunchIntentForPackage(GOOGLE_HOME_PACKAGE) }.getOrNull()

    fun showIncomingCall(
        context: Context,
        cameraId: String,
        cameraName: String,
        isTest: Boolean = false,
        playSound: Boolean = true,
    ) {
        val now = System.currentTimeMillis()
        if (!DoorbellCallPolicy.shouldFireCallNotification(now, lastFiredMs, isTest)) return
        lastFiredMs = now
        ensureChannels(context)

        val callIntent = DoorbellCallActivity.createIntent(
            context = context,
            cameraId = cameraId,
            cameraName = cameraName,
            isTest = isTest,
        )
        val fullScreenPi = PendingIntent.getActivity(
            context,
            101,
            callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangUpIntent = Intent(context, DoorbellCallActionReceiver::class.java).apply {
            action = ACTION_HANG_UP
        }
        val hangUpPi = PendingIntent.getBroadcast(
            context,
            102,
            hangUpIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(if (isTest) "Test: $cameraName" else "$cameraName ringing")
            .setContentText("Tap to watch live, talk, or hang up")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000L)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(0, "Answer", fullScreenPi)
            .addAction(0, "Hang up", hangUpPi)

        if (!playSound) {
            builder.setSilent(true)
        }

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(CALL_NOTIF_ID, builder.build()) }
    }

    fun cancelCall(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(CALL_NOTIF_ID)
    }

    fun showIncomingAlertCall(
        context: Context,
        callId: String,
        preset: String,
        title: String,
        body: String,
        cameraId: String = "",
        singleScreen: Boolean = false,
        playSound: Boolean = true,
        isTest: Boolean = false,
        traceEnabled: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        if (!DoorbellCallPolicy.shouldFireCallNotification(now, lastFiredMs, isTest)) return
        lastFiredMs = now
        ensureChannels(context)
        val callIntent = DoorbellCallActivity.createIntent(
            context = context,
            cameraId = cameraId,
            cameraName = title,
            isTest = isTest,
            callId = callId,
            preset = preset,
            title = title,
            body = body,
            singleScreen = singleScreen,
            audioOutput = AlertCallLatencyTracer.defaultAudioOutput(context),
            traceEnabled = traceEnabled,
        )
        val fullScreenPi = PendingIntent.getActivity(
            context,
            103,
            callIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val hangUpPi = PendingIntent.getBroadcast(
            context,
            104,
            Intent(context, DoorbellCallActionReceiver::class.java).apply { action = ACTION_HANG_UP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(if (isTest) "Test: $title" else title)
            .setContentText(body.ifBlank { "Tap to view details and respond" })
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000L)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .addAction(0, if (singleScreen) "Confirm" else "Answer", fullScreenPi)
            .addAction(0, if (singleScreen) "Decline" else "Hang up", hangUpPi)
        if (!playSound) builder.setSilent(true)
        context.getSystemService(NotificationManager::class.java)?.let { nm ->
            runCatching { nm.notify(CALL_NOTIF_ID, builder.build()) }
            if (callId.isNotBlank() && traceEnabled) AlertCallLatencyTracer.mark(callId, "notified")
        }
    }

    fun showAnsweredElsewhereNotice(context: Context, title: String, notice: String) {
        ensureChannels(context)
        val notif = NotificationCompat.Builder(context, LISTENER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(title.ifBlank { "Alert update" })
            .setContentText(notice)
            .setAutoCancel(true)
            .setSilent(true)
            .setTimeoutAfter(12_000L)
            .build()
        context.getSystemService(NotificationManager::class.java)?.let { nm ->
            runCatching { nm.notify(CALL_NOTIF_ID + 10, notif) }
        }
    }

    fun buildListenerNotification(context: Context): Notification {
        ensureChannels(context)
        val openPi = PendingIntent.getActivity(
            context,
            201,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopPi = PendingIntent.getBroadcast(
            context,
            202,
            Intent(context, DoorbellCallActionReceiver::class.java).apply {
                action = ACTION_STOP_LISTENER
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, LISTENER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("Doorbell listener active")
            .setContentText("Ready to show live video over the lock screen")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(openPi)
            .addAction(0, "Stop", stopPi)
            .build()
    }
}

/** Handles notification action taps (Hang Up / Stop Listener) without spinning up an Activity. */
class DoorbellCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            DoorbellCallNotifier.ACTION_HANG_UP -> {
                DoorbellCallNotifier.cancelCall(context)
            }
            DoorbellCallNotifier.ACTION_STOP_LISTENER -> {
                DoorbellCallPrefs.setEnabled(context, false)
                DoorbellListenerService.stop(context)
            }
        }
    }
}

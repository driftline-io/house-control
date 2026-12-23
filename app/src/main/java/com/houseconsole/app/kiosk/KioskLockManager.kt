package com.houseconsole.app.kiosk

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.house

/**
 * Coordinates Kiosk Mode lifecycle:
 * - Toggling the `KioskHomeAlias` HOME launcher component
 * - Configuring Device Owner Lock Task packages/features (or Standard Screen Pinning fallback)
 * - Starting/stopping `MotionWakeService` and cancelling pending media auto-return timers
 * - Launching YouTube Music inside Lock Task Mode
 */
object KioskLockManager {
    private const val TAG = "KioskLockManager"
    const val YOUTUBE_MUSIC_PACKAGE = "com.google.android.apps.youtube.music"
    const val HOME_ASSISTANT_PACKAGE = "io.homeassistant.companion.android"
    private const val HOME_ALIAS_CLASS = "com.houseconsole.app.KioskHomeAlias"

    data class Status(
        val enabled: Boolean,
        val isDeviceOwner: Boolean,
        val isLockTaskActive: Boolean,
        val hasCameraPermission: Boolean,
        val hasNotificationListener: Boolean,
    )

    fun isDeviceOwner(context: Context): Boolean {
        if (!BuildConfig.KIOSK_EDITION) return false
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        return runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)
    }

    fun isLockTaskActive(context: Context): Boolean {
        val am = context.getSystemService(ActivityManager::class.java) ?: return false
        return am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE
    }

    fun hasCameraPermission(context: Context): Boolean =
        BuildConfig.KIOSK_EDITION &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun isNotificationListenerEnabled(context: Context): Boolean {
        if (!BuildConfig.KIOSK_EDITION) return false
        val component = ComponentName(context, KioskMediaMonitorService::class.java)
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm != null && runCatching { nm.isNotificationListenerAccessGranted(component) }.getOrDefault(false)) {
            return true
        }
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val expectedFull = "${context.packageName}/${KioskMediaMonitorService::class.java.name}"
        val expectedShort = "${context.packageName}/.kiosk.KioskMediaMonitorService"
        return flat.split(':').any { it == expectedFull || it == expectedShort }
    }

    /**
     * Opens Android's Notification Access screen. Temporarily exits Lock Task / Screen Pinning
     * first so Android doesn't silently block launching the Settings app; `applyOnResume` will
     * re-engage Kiosk lock as soon as the user navigates back.
     */
    fun openNotificationAccessSettings(activity: Activity): Boolean {
        if (isLockTaskActive(activity)) {
            stopLockTaskSafe(activity)
        }
        MotionWakeService.yieldForExternalApp {
            runCatching {
                activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }.onFailure {
                runCatching {
                    activity.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", activity.packageName, null)
                        },
                    )
                }
            }
        }
        return true
    }

    fun status(context: Context): Status = Status(
        enabled = KioskPreferences.isEnabled(context),
        isDeviceOwner = isDeviceOwner(context),
        isLockTaskActive = isLockTaskActive(context),
        hasCameraPermission = hasCameraPermission(context),
        hasNotificationListener = isNotificationListenerEnabled(context),
    )

    /** Applies or clears always-on and lock-screen flags on MainActivity based on Kiosk preferences. */
    fun applyWindowFlags(activity: Activity, kioskEnabled: Boolean) {
        activity.setShowWhenLocked(kioskEnabled)
        activity.setTurnScreenOn(kioskEnabled)
        val keepOn = kioskEnabled && KioskPreferences.isKeepScreenOn(activity)
        if (keepOn) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else if (!activity.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false)) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    /** Enables Kiosk Mode: always-on screen (if enabled), optional Lock Task pinning, and MotionWakeService. */
    fun enableKioskMode(activity: Activity) {
        if (!BuildConfig.KIOSK_EDITION) return
        activity.house.kioskPrefs.setEnabled(true)
        applyWindowFlags(activity, true)
        val pin = KioskPreferences.isPinAppEnabled(activity)
        setHomeAliasEnabled(activity, pin)
        if (pin) {
            configureDeviceOwnerLockTask(activity)
            startLockTaskSafe(activity)
        } else {
            stopLockTaskSafe(activity)
        }
        if (hasCameraPermission(activity)) {
            startMotionWakeService(activity)
        }
    }

    /** Cleanly exits Kiosk Mode: stops Lock Task, disables HOME alias, stops MotionWakeService, cancels timers. */
    fun disableKioskMode(activity: Activity) {
        activity.house.kioskPrefs.setEnabled(false)
        KioskMediaMonitorService.cancelPendingReturn()
        stopMotionWakeService(activity)
        stopLockTaskSafe(activity)
        setHomeAliasEnabled(activity, false)
        applyWindowFlags(activity, false)
    }

    /** Updates the always-on screen preference and applies window flags immediately. */
    fun setKeepScreenOn(activity: Activity, keepOn: Boolean) {
        activity.house.kioskPrefs.setKeepScreenOn(keepOn)
        applyWindowFlags(activity, KioskPreferences.isEnabled(activity))
    }

    /** Updates optional Android Screen Pinning / Lock Task and engages or releases it immediately. */
    fun setPinApp(activity: Activity, pin: Boolean) {
        activity.house.kioskPrefs.setPinApp(pin)
        if (!KioskPreferences.isEnabled(activity)) return
        setHomeAliasEnabled(activity, pin)
        if (pin) {
            configureDeviceOwnerLockTask(activity)
            startLockTaskSafe(activity)
        } else {
            stopLockTaskSafe(activity)
        }
    }

    /**
     * Called from MainActivity.onResume(). Completely no-op when `kiosk_mode_enabled` is false
     * so phones never trigger Lock Task, keep-screen-on, launcher changes, or background services.
     */
    fun applyOnResume(activity: Activity) {
        if (!BuildConfig.KIOSK_EDITION || !KioskPreferences.isEnabled(activity)) return
        applyWindowFlags(activity, true)
        val pin = KioskPreferences.isPinAppEnabled(activity)
        setHomeAliasEnabled(activity, pin)
        if (pin) {
            configureDeviceOwnerLockTask(activity)
            if (!isLockTaskActive(activity)) {
                startLockTaskSafe(activity)
            }
        } else if (isLockTaskActive(activity)) {
            stopLockTaskSafe(activity)
        }
        if (hasCameraPermission(activity)) {
            startMotionWakeService(activity)
        }
    }

    fun openAndroidSettings(activity: Activity): Boolean {
        if (isLockTaskActive(activity)) {
            stopLockTaskSafe(activity)
        }
        MotionWakeService.yieldForExternalApp {
            runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
        return true
    }

    /**
     * Launches the Home Assistant companion app cleanly from Kiosk Mode.
     */
    fun launchHomeAssistant(context: Context): Boolean = launchCompanionApp(context, HOME_ASSISTANT_PACKAGE, notifyMediaReturn = false)

    /**
     * Launches YouTube Music. Releases the front camera first so Android Face Unlock works cleanly
     * if the device is locked behind the Kiosk overlay.
     */
    fun launchYouTubeMusic(context: Context): Boolean = launchCompanionApp(context, YOUTUBE_MUSIC_PACKAGE, notifyMediaReturn = true)

    private fun launchCompanionApp(context: Context, packageName: String, notifyMediaReturn: Boolean): Boolean {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        MotionWakeService.yieldForExternalApp {
            runCatching {
                if (KioskPreferences.isEnabled(context)) {
                    if (notifyMediaReturn) KioskMediaMonitorService.notifyYouTubeMusicLaunched()
                    if (isDeviceOwner(context)) {
                        configureDeviceOwnerLockTask(context)
                        val options = ActivityOptions.makeBasic().apply {
                            setLockTaskEnabled(true)
                        }
                        context.startActivity(launchIntent, options.toBundle())
                    } else {
                        (context as? Activity)?.let { stopLockTaskSafe(it) }
                        context.startActivity(launchIntent)
                    }
                } else {
                    context.startActivity(launchIntent)
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to launch $packageName", e)
            }
        }
        return true
    }

    fun startMotionWakeService(context: Context) {
        if (!BuildConfig.KIOSK_EDITION || !KioskPreferences.isEnabled(context) || !hasCameraPermission(context)) return
        val pres = KioskPreferences.readPresence(context)
        val needsService = pres.enabled && (MotionWakeService.isCameraWakeEnabled(pres.wakeMode) || pres.publishHaSensors)
        if (!needsService) {
            stopMotionWakeService(context)
            return
        }
        val intent = Intent(context, MotionWakeService::class.java)
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }.onFailure { e ->
            Log.w(TAG, "Failed to start MotionWakeService", e)
        }
    }

    fun stopMotionWakeService(context: Context) {
        if (!BuildConfig.KIOSK_EDITION) return
        runCatching {
            context.stopService(Intent(context, MotionWakeService::class.java))
        }
    }

    private fun setHomeAliasEnabled(context: Context, enabled: Boolean) {
        if (!BuildConfig.KIOSK_EDITION) return
        val component = ComponentName(context.packageName, HOME_ALIAS_CLASS)
        val desired = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        runCatching {
            val current = context.packageManager.getComponentEnabledSetting(component)
            if (current != desired) {
                context.packageManager.setComponentEnabledSetting(
                    component,
                    desired,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to set KioskHomeAlias enabled=$enabled", e)
        }
    }

    private fun configureDeviceOwnerLockTask(context: Context) {
        if (!isDeviceOwner(context)) return
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        val admin = KioskAdminReceiver.componentName(context)
        runCatching {
            dpm.setLockTaskPackages(admin, arrayOf(context.packageName, YOUTUBE_MUSIC_PACKAGE, HOME_ASSISTANT_PACKAGE))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                dpm.setLockTaskFeatures(admin, DevicePolicyManager.LOCK_TASK_FEATURE_NONE)
            }
        }.onFailure { e ->
            Log.w(TAG, "Failed to configure Device Owner Lock Task", e)
        }
    }

    private fun startLockTaskSafe(activity: Activity) {
        runCatching {
            activity.startLockTask()
        }.onFailure { e ->
            Log.w(TAG, "startLockTask failed", e)
        }
    }

    private fun stopLockTaskSafe(activity: Activity) {
        runCatching {
            if (isLockTaskActive(activity)) {
                activity.stopLockTask()
            }
        }.onFailure { e ->
            Log.w(TAG, "stopLockTask failed", e)
        }
    }
}

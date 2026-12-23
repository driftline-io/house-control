package com.houseconsole.app.kiosk

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Device Owner / Device Admin receiver for full Lock Task lockdown on dedicated tablets.
 * Never forces Lock Task on its own when `kiosk_mode_enabled` is false.
 */
class KioskAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "KioskAdminReceiver enabled")
    }

    override fun onLockTaskModeEntering(context: Context, intent: Intent, pkg: String) {
        super.onLockTaskModeEntering(context, intent, pkg)
        Log.i(TAG, "Entering Lock Task mode for $pkg")
    }

    override fun onLockTaskModeExiting(context: Context, intent: Intent) {
        super.onLockTaskModeExiting(context, intent)
        Log.i(TAG, "Exiting Lock Task mode")
    }

    companion object {
        private const val TAG = "KioskAdminReceiver"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, KioskAdminReceiver::class.java)
    }
}

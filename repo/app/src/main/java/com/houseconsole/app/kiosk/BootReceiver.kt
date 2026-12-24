package com.houseconsole.app.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.houseconsole.app.MainActivity

/**
 * Auto-launches MainActivity on boot only when Kiosk Mode is explicitly enabled.
 * Does nothing when `kiosk_mode_enabled` is false.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isBoot = action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        val isReplaced = action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!isBoot && !isReplaced) return
        // The House Brain keeps running after reboots/updates on its designated device
        runCatching { com.houseconsole.app.assistant.BrainService.sync(context) }
        if (!KioskPreferences.isEnabled(context)) return

        val launch = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        runCatching { context.startActivity(launch) }
    }
}

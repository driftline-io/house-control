package com.houseconsole.app.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.house

/**
 * Keeps the app process (and so the [AssistantEngine]) alive on the device chosen as the House Brain,
 * so the house keeps thinking, acting on trusted automations, running today's plan and notifying
 * family phones even when nobody is looking at the screen.
 */
class BrainService : Service() {

    companion object {
        private const val CHANNEL = "house_brain"
        private const val NOTIF_ID = 4711

        fun sync(context: Context) {
            val app = context.applicationContext
            val enabled = app.house.assistant.brainEnabled()
            val intent = Intent(app, BrainService::class.java)
            runCatching {
                if (enabled) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent) else app.startService(intent)
                } else {
                    app.stopService(intent)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        }
        house.assistant.start()
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && mgr?.getNotificationChannel(CHANNEL) == null) {
            mgr?.createNotificationChannel(
                NotificationChannel(CHANNEL, "House brain", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Keeps the household assistant running on this device"
                    setShowBadge(false)
                },
            )
        }
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle("House brain is running")
            .setContentText("Watching over the home, running today's plan and trusted automations")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(pi)
            .build()
    }
}

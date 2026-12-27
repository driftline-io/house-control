package com.houseconsole.app.core

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.house
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * #3 Device-Local Offline Alarm Scheduler:
 * Uses `AlarmManager.setAlarmClock` so enabled [LocalAlarm]s wake the wall tablet and ring
 * even in Doze mode, after app kill/reboot, or when Wi-Fi and Home Assistant are completely offline.
 */
object LocalAlarmScheduler {
    const val ACTION_FIRE = "com.houseconsole.app.action.LOCAL_ALARM_FIRE"
    const val EXTRA_ALARM_ID = "alarm_id"
    const val EXTRA_ALARM_LABEL = "alarm_label"
    private const val REQ_CODE = 42099
    private const val CHANNEL_ID = "house_offline_alarms"
    private const val NOTIF_ID = 42099
    private const val MAX_RING_MS = 120_000L

    @Volatile
    private var activeRingtone: Ringtone? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val autoStopRunnable = Runnable { stopActiveRingtone() }

    fun sync(context: Context, alarms: List<LocalAlarm>, zoneId: ZoneId = ZoneId.systemDefault()) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val next = OfflineAlarmMath.nextScheduledAlarm(alarms, ZonedDateTime.now(zoneId))
        if (next == null) {
            am.cancel(firePendingIntent(context, "", ""))
            return
        }
        val (alarm, triggerMs) = next
        val firePi = firePendingIntent(context, alarm.id, alarm.label)
        val showPi = PendingIntent.getActivity(
            context,
            REQ_CODE + 1,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) {
            try {
                val info = AlarmManager.AlarmClockInfo(triggerMs, showPi)
                am.setAlarmClock(info, firePi)
                return
            } catch (_: SecurityException) {
                // Fall back to inexact Doze-safe alarm below if exact-alarm permission was revoked.
            }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, firePi)
    }

    fun startRingtone(context: Context) {
        stopActiveRingtone()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ?: return
        runCatching {
            val rt = RingtoneManager.getRingtone(context.applicationContext, uri) ?: return@runCatching
            rt.audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= 28) rt.isLooping = true
            rt.play()
            activeRingtone = rt
            mainHandler.removeCallbacks(autoStopRunnable)
            mainHandler.postDelayed(autoStopRunnable, MAX_RING_MS)
        }
    }

    fun stopActiveRingtone(context: Context? = null) {
        mainHandler.removeCallbacks(autoStopRunnable)
        runCatching { activeRingtone?.stop() }
        activeRingtone = null
        context?.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    fun postRingingNotification(context: Context, alarmId: String, label: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Offline Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Device-local alarms that ring even when Wi-Fi or Home Assistant is offline."
                    setSound(null, null)
                },
            )
        }
        val openPi = PendingIntent.getActivity(
            context,
            REQ_CODE + 2,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_ALARM_ID, alarmId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle(label.ifBlank { "House Alarm" })
            .setContentText("Ringing locally · works offline")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(openPi, true)
            .setContentIntent(openPi)
            .build()
        runCatching { nm.notify(NOTIF_ID, notif) }
    }

    private fun firePendingIntent(context: Context, alarmId: String, label: String): PendingIntent {
        val intent = Intent(context, LocalAlarmReceiver::class.java)
            .setAction(ACTION_FIRE)
            .putExtra(EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_ALARM_LABEL, label)
        return PendingIntent.getBroadcast(
            context,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class LocalAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.house
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            LocalAlarmScheduler.sync(context, app.kioskPrefs.alarms.value, app.ha.homeZone.value)
            return
        }
        val pm = context.getSystemService(PowerManager::class.java)
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "houseconsole:local_alarm")
        runCatching { wl?.acquire(15_000L) }
        try {
            val alarmId = intent.getStringExtra(LocalAlarmScheduler.EXTRA_ALARM_ID).orEmpty()
            val label = intent.getStringExtra(LocalAlarmScheduler.EXTRA_ALARM_LABEL).orEmpty().ifBlank { "House Alarm" }
            LocalAlarmScheduler.postRingingNotification(context, alarmId, label)
            LocalAlarmScheduler.startRingtone(context)
            // Schedule the subsequent alarm occurrence so repeating alarms keep firing reliably.
            LocalAlarmScheduler.sync(context, app.kioskPrefs.alarms.value, app.ha.homeZone.value)
        } finally {
            runCatching { if (wl?.isHeld == true) wl.release() }
        }
    }
}

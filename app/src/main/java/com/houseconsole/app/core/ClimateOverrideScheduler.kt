package com.houseconsole.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.house
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Schedules a Doze-capable [AlarmManager.setAndAllowWhileIdle] wakeup for the earliest upcoming
 * timed [ClimateOverride] (e.g. Auto-Off 1h / 2h / 4h, Boost, Dry, Eco) so the timer still
 * executes even if the user locks their phone or closes `MainActivity`.
 */
object ClimateOverrideScheduler {
    private const val ACTION_EXPIRE = "com.houseconsole.app.action.CLIMATE_OVERRIDE_EXPIRE"
    private const val REQ_CODE = 42091

    fun sync(context: Context, overrides: List<ClimateOverride>, nowMs: Long = System.currentTimeMillis()) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context)
        val nextUntil = overrides.filter { it.untilMs > nowMs }.minOfOrNull { it.untilMs }
        if (nextUntil == null) {
            am.cancel(pi)
            return
        }
        val triggerAt = maxOf(nextUntil, nowMs + 1_000L)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ClimateOverrideExpiryReceiver::class.java).setAction(ACTION_EXPIRE)
        return PendingIntent.getBroadcast(
            context,
            REQ_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class ClimateOverrideExpiryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.house
        app.scope.launch {
            try {
                if (app.auth.signedIn.value && app.config.current.setupComplete && app.config.current.hasHaUrl) {
                    if (app.ha.link.value != HaSocket.Link.Online) {
                        app.ha.start()
                        withTimeoutOrNull(12_000L) {
                            app.ha.link.first { it == HaSocket.Link.Online }
                        }
                    }
                    app.assistant.evaluateExpiredClimateOverrides(System.currentTimeMillis() + 2_000L)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

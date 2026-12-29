package com.houseconsole.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.houseconsole.app.HouseApp
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.house
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Schedules a Doze-capable wakeup for the earliest upcoming timed [ClimateOverride]
 * (Auto-Off 1h / 2h / 4h, Boost, Dry, Eco), merges active overrides across shared-config sync,
 * and falls back to HA REST service calls when the WebSocket is offline during wakeup.
 */
object ClimateOverrideScheduler {
    private const val ACTION_EXPIRE = "com.houseconsole.app.action.CLIMATE_OVERRIDE_EXPIRE"
    private const val REQ_CODE = 42091
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    /** Merges active local overrides with remote shared config so non-admin sync never wipes running timers. */
    fun mergeActiveOverrides(
        local: List<ClimateOverride>,
        remote: List<ClimateOverride>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<ClimateOverride> {
        val byEntity = LinkedHashMap<String, ClimateOverride>()
        remote.filter { it.untilMs > nowMs }.forEach { byEntity[it.entityId] = it }
        local.filter { it.untilMs > nowMs }.forEach { ov ->
            val existing = byEntity[ov.entityId]
            if (existing == null || ov.startedAtMs > existing.startedAtMs) {
                byEntity[ov.entityId] = ov
            }
        }
        return byEntity.values.toList()
    }

    fun sync(context: Context, overrides: List<ClimateOverride>, nowMs: Long = System.currentTimeMillis()) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(context)
        val nextUntil = overrides.filter { it.untilMs > nowMs }.minOfOrNull { it.untilMs }
        if (nextUntil == null) {
            am.cancel(pi)
            return
        }
        val triggerAt = maxOf(nextUntil, nowMs + 1_000L)
        scheduleWakeup(am, triggerAt, pi)
    }

    fun scheduleRetry(context: Context, delayMs: Long = 60_000L) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = System.currentTimeMillis() + delayMs.coerceAtLeast(5_000L)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent(context))
    }

    private fun scheduleWakeup(am: AlarmManager, triggerAt: Long, pi: PendingIntent) {
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
        if (canExact) {
            runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
                .onSuccess { return }
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
    }

    internal suspend fun executeRestoreForOverride(app: HouseApp, ov: ClimateOverride): Boolean {
        return runCatching {
            if (ov.restoreMode.equals("off", ignoreCase = true)) {
                val curEnt = app.ha.entities.value[ov.entityId]
                if (curEnt != null && curEnt.state.equals("off", ignoreCase = true)) return@runCatching true
                if (curEnt != null && "off" !in curEnt.strings("hvac_modes")) {
                    app.ha.callService("climate", "turn_off", ov.entityId)
                } else {
                    runCatching { app.ha.executeServiceCalls(ClimateIntelligence.buildRestoreCalls(ov)) }
                        .onFailure { app.ha.callService("climate", "turn_off", ov.entityId) }
                }
            } else {
                app.ha.executeServiceCalls(ClimateIntelligence.buildRestoreCalls(ov))
            }
            true
        }.getOrDefault(false)
    }

    private suspend fun postHaService(
        app: HouseApp,
        base: String,
        token: String,
        domain: String,
        service: String,
        body: JsonObject,
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${base.trimEnd('/')}/api/services/$domain/$service")
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody(JSON_MEDIA))
                .build()
            app.http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    internal suspend fun executeExpiredViaRest(app: HouseApp, nowMs: Long = System.currentTimeMillis()): Boolean {
        val expired = ClimateIntelligence.expiredOverrides(app.config.current.entities.climateOverrides, nowMs)
        if (expired.isEmpty()) return true
        val base = runCatching { Endpoints.ha(app.http) }.getOrNull().orEmpty()
        val token = runCatching { app.auth.token() }.getOrNull().orEmpty()
        if (base.isBlank() || token.isBlank()) return false
        val succeededKeys = mutableSetOf<String>()
        for (ov in expired) {
            val ok = if (ov.restoreMode.equals("off", ignoreCase = true)) {
                postHaService(app, base, token, "climate", "turn_off", buildJsonObject { put("entity_id", ov.entityId) }) ||
                    postHaService(app, base, token, "climate", "set_hvac_mode", buildJsonObject { put("entity_id", ov.entityId); put("hvac_mode", "off") })
            } else {
                val mode = ov.restoreMode.lowercase().ifBlank { "off" }
                val modeOk = postHaService(app, base, token, "climate", "set_hvac_mode", buildJsonObject { put("entity_id", ov.entityId); put("hvac_mode", mode) })
                val temp = ov.restoreTemp
                if (modeOk && temp != null && mode !in setOf("off", "dry", "fan_only")) {
                    postHaService(app, base, token, "climate", "set_temperature", buildJsonObject { put("entity_id", ov.entityId); put("temperature", temp) })
                } else modeOk
            }
            if (ok) succeededKeys += "${ov.entityId}:${ov.untilMs}"
        }
        if (succeededKeys.isNotEmpty()) {
            app.config.update { cfg ->
                cfg.copy(entities = cfg.entities.copy(climateOverrides = cfg.entities.climateOverrides.filterNot { "${it.entityId}:${it.untilMs}" in succeededKeys }))
            }
        }
        sync(app, app.config.current.entities.climateOverrides, nowMs)
        return succeededKeys.size == expired.size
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
                        withTimeoutOrNull(6_500L) {
                            app.ha.link.first { it == HaSocket.Link.Online }
                        }
                    }
                    val evalMs = System.currentTimeMillis() + 2_000L
                    if (app.ha.link.value == HaSocket.Link.Online) {
                        app.assistant.evaluateExpiredClimateOverrides(evalMs)
                    } else {
                        ClimateOverrideScheduler.executeExpiredViaRest(app, evalMs)
                    }
                    val remainingExpired = ClimateIntelligence.expiredOverrides(
                        app.config.current.entities.climateOverrides,
                        System.currentTimeMillis() + 2_000L,
                    )
                    if (remainingExpired.isNotEmpty()) {
                        ClimateOverrideScheduler.scheduleRetry(context, 60_000L)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

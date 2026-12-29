package com.houseconsole.app.widget

import android.app.KeyguardManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.RemoteViews
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.HouseApp
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.core.EnergyNow
import com.houseconsole.app.ui.GuestModePrefs
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.areaSummaries
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale
import androidx.core.net.toUri

/**
 * Internal non-exported receiver handling widget button PendingIntents so external apps cannot spoof
 * lock, lights, or routine broadcasts. Never invokes `lock.unlock` from a widget tap.
 */
class HouseWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            HouseStatusWidgetProvider.ACTION_REFRESH -> HouseStatusWidgetProvider.updateAll(context)
            EnergyMiniWidgetProvider.ACTION_REFRESH -> EnergyMiniWidgetProvider.updateAll(context)
            CameraMiniWidgetProvider.ACTION_REFRESH -> CameraMiniWidgetProvider.refreshAll(context, goAsync())
            HouseStatusWidgetProvider.ACTION_ALL_LIGHTS_OFF -> handleAllLightsOff(context)
            HouseStatusWidgetProvider.ACTION_LOCK_DOOR,
            HouseStatusWidgetProvider.ACTION_TOGGLE_LOCK -> handleLockOnly(context)
            HouseStatusWidgetProvider.ACTION_ONE_BUTTON -> handleOneButton(context)
        }
    }

    private fun isPrivilegedWidgetSession(context: Context, app: HouseApp): Boolean {
        val km = context.getSystemService(KeyguardManager::class.java)
        if (km?.isKeyguardLocked == true) return false
        if (GuestModePrefs.load(context).active) return false
        if (app.ha.isRestrictedOrChildSession()) return false
        return true
    }

    private fun handleOneButton(context: Context) {
        val app = context.applicationContext as? HouseApp ?: return
        if (!isPrivilegedWidgetSession(context, app)) return
        val pending = goAsync()
        app.scope.launch {
            try {
                runCatching { app.assistant.runStoredOneButton() }
                delay(800)
                HouseStatusWidgetProvider.updateAll(context)
            } finally {
                pending.finish()
            }
        }
    }

    private fun handleAllLightsOff(context: Context) {
        val app = context.applicationContext as? HouseApp ?: return
        if (!isPrivilegedWidgetSession(context, app)) return
        val pending = goAsync()
        app.scope.launch {
            try {
                val entities = app.ha.accessibleEntities()
                val areas = app.ha.accessibleAreas()
                val areaOf = app.ha.areaOf.value
                val targetIds = if (areas.isNotEmpty()) {
                    areaSummaries(entities, areas, areaOf)
                        .flatMap { it.lightIds }
                        .filter { entities[it]?.on == true }
                } else {
                    entities.values
                        .filter { it.domain == "light" && !it.attrs.containsKey("entity_id") && it.on }
                        .map { it.id }
                }
                targetIds.forEach { id ->
                    runCatching { app.ha.service("light", "turn_off", buildJsonObject { put("entity_id", id) }) }
                }
                delay(700)
                HouseStatusWidgetProvider.updateAll(context)
            } finally {
                pending.finish()
            }
        }
    }

    /** Lock-only from home-screen widgets — never unlocks a door without interactive user auth in the app. */
    private fun handleLockOnly(context: Context) {
        val app = context.applicationContext as? HouseApp ?: return
        if (!isPrivilegedWidgetSession(context, app)) return
        val pending = goAsync()
        app.scope.launch {
            try {
                val cfg = app.config.current
                val lock = EntityResolver.primaryLock(cfg, app.ha.accessibleEntities())
                if (lock != null && lock.state != "locked") {
                    runCatching { app.ha.service("lock", "lock", buildJsonObject { put("entity_id", lock.id) }) }
                    delay(800)
                }
                HouseStatusWidgetProvider.updateAll(context)
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Glanceable Android Home Screen Widget with Bento status tiles (Lights, Battery/Climate, Door),
 * live home subtitle (people home, load, weather), and 1-tap quick actions.
 */
class HouseStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.houseconsole.app.widget.ACTION_REFRESH"
        const val ACTION_ALL_LIGHTS_OFF = "com.houseconsole.app.widget.ACTION_ALL_LIGHTS_OFF"
        const val ACTION_LOCK_DOOR = "com.houseconsole.app.widget.ACTION_LOCK_DOOR"
        const val ACTION_TOGGLE_LOCK = "com.houseconsole.app.widget.ACTION_TOGGLE_LOCK"
        const val ACTION_ONE_BUTTON = "com.houseconsole.app.widget.ACTION_ONE_BUTTON"

        private const val COLOR_TEXT_LIGHT = 0xFFF4F5F7.toInt()
        private const val COLOR_TEXT_MUTED = 0xFF8A8F98.toInt()
        private const val COLOR_AMBER = 0xFFF2AE30.toInt()
        private const val COLOR_EMERALD = 0xFF34D399.toInt()

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, HouseStatusWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            for (id in ids) mgr.updateAppWidget(id, views)
        }

        private fun deepLinkIntent(context: Context, uriStr: String, requestCode: Int): PendingIntent {
            val uri = uriStr.toUri()
            val intent = Intent(Intent.ACTION_VIEW, uri, context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun broadcastIntent(context: Context, action: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, HouseWidgetActionReceiver::class.java).apply { this.action = action }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_house_status)
            val app = context.applicationContext as? HouseApp
            val cfg = app?.config?.current ?: Endpoints.currentConfig()
            val restrictedOrGuest = app?.ha?.isRestrictedOrChildSession() == true || GuestModePrefs.load(context).active
            val entities = app?.ha?.accessibleEntities().orEmpty()

            val homeName = EntityResolver.homeName(cfg, entities)
            val temp = EntityResolver.currentWeatherTemp(cfg, entities)
            val weatherTemp = temp?.let { "${Math.round(it)}°" } ?: "—"
            val condition = EntityResolver.currentWeatherCondition(cfg, entities)
                ?.replace('-', ' ')
                ?.replace('_', ' ')
                ?.replaceFirstChar { it.titlecase(Locale.getDefault()) }

            val people = EntityResolver.people(entities)
            val homeCount = people.count { it.state.equals("home", ignoreCase = true) }

            val areas = app?.ha?.areas?.value.orEmpty()
            val areaOf = app?.ha?.areaOf?.value.orEmpty()
            val (lightsOn, totalLights) = if (areas.isNotEmpty()) {
                val summaries = areaSummaries(entities, areas, areaOf)
                summaries.sumOf { it.lightsOn } to summaries.sumOf { it.lights }
            } else {
                val roomLights = entities.values.filter { it.domain == "light" && it.available && !it.attrs.containsKey("entity_id") }
                roomLights.count { it.on } to roomLights.size
            }
            val energy = EnergyNow(entities)
            val primaryLock = EntityResolver.primaryLock(cfg, entities)
            val activeAc = entities.values.count { it.domain == "climate" && it.state != "off" && it.available }

            // Header title + live subtitle
            views.setTextViewText(R.id.widget_title, homeName)
            views.setTextViewText(R.id.widget_temp, weatherTemp)

            val subtitleParts = buildList {
                if (people.isNotEmpty()) {
                    add(if (homeCount == 0) "Away" else "$homeCount home")
                }
                energy.loadKw?.let { add(String.format(Locale.US, "%.1f kW", it)) }
                if (!condition.isNullOrBlank()) add(condition)
            }
            views.setTextViewText(
                R.id.widget_subtitle,
                if (subtitleParts.isNotEmpty()) subtitleParts.joinToString(" · ") else "Tap to open console"
            )

            // 1. Lights tile
            views.setTextViewText(R.id.widget_lights_val, if (lightsOn == 0) "All off" else "$lightsOn on")
            views.setTextViewText(
                R.id.widget_lights_sub,
                when {
                    totalLights == 0 -> "No lights"
                    lightsOn == 0 -> "$totalLights ready"
                    else -> "of $totalLights lights"
                }
            )
            views.setTextColor(R.id.widget_lights_val, if (lightsOn > 0) COLOR_AMBER else COLOR_TEXT_LIGHT)
            views.setInt(
                R.id.widget_pill_lights,
                "setBackgroundResource",
                if (lightsOn > 0) R.drawable.widget_tile_amber else R.drawable.widget_pill_bg
            )

            // 2. Battery / Climate tile
            val soc = energy.soc
            if (soc != null) {
                val socPct = Math.round(soc).toInt()
                val lowBatt = socPct <= 20
                views.setTextViewText(R.id.widget_energy_lbl, "BATTERY")
                views.setTextViewText(R.id.widget_energy_val, "$socPct%")
                val energySub = when {
                    (energy.solarKw ?: 0.0) >= 0.15 -> String.format(Locale.US, "Solar %.1f kW", energy.solarKw)
                    (energy.batteryKw ?: 0.0) > 0.1 -> String.format(Locale.US, "Chg %.1f kW", energy.batteryKw)
                    (energy.batteryKw ?: 0.0) < -0.1 -> String.format(Locale.US, "Use %.1f kW", -(energy.batteryKw ?: 0.0))
                    energy.loadKw != null -> String.format(Locale.US, "Load %.1f kW", energy.loadKw)
                    else -> "Standby"
                }
                views.setTextViewText(R.id.widget_energy_sub, energySub)
                views.setTextColor(R.id.widget_energy_val, if (lowBatt) COLOR_AMBER else COLOR_EMERALD)
                views.setInt(
                    R.id.widget_pill_energy,
                    "setBackgroundResource",
                    if (lowBatt) R.drawable.widget_tile_amber else R.drawable.widget_tile_emerald
                )
            } else {
                views.setTextViewText(R.id.widget_energy_lbl, "CLIMATE")
                views.setTextViewText(R.id.widget_energy_val, if (activeAc == 0) "Off" else "$activeAc on")
                views.setTextViewText(R.id.widget_energy_sub, if (activeAc == 0) "All idle" else "Active zones")
                views.setTextColor(R.id.widget_energy_val, if (activeAc > 0) COLOR_EMERALD else COLOR_TEXT_LIGHT)
                views.setInt(
                    R.id.widget_pill_energy,
                    "setBackgroundResource",
                    if (activeAc > 0) R.drawable.widget_tile_emerald else R.drawable.widget_pill_bg
                )
            }

            // 3. Door / Security tile (lock-only from widget; when already locked, open Security tab for interactive unlock)
            if (primaryLock != null && !restrictedOrGuest) {
                val locked = primaryLock.state == "locked"
                views.setTextViewText(R.id.widget_status_lbl, "DOOR")
                views.setTextViewText(R.id.widget_status_val, if (locked) "Locked" else "Unlocked")
                views.setTextViewText(R.id.widget_status_sub, primaryLock.name.ifBlank { "Front door" })
                views.setTextColor(R.id.widget_status_val, if (locked) COLOR_EMERALD else COLOR_AMBER)
                views.setInt(
                    R.id.widget_pill_status,
                    "setBackgroundResource",
                    if (locked) R.drawable.widget_tile_emerald else R.drawable.widget_tile_amber
                )
                if (locked) {
                    views.setTextViewText(R.id.widget_act_lock, "Security")
                    views.setOnClickPendingIntent(
                        R.id.widget_act_lock,
                        deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/security", 22)
                    )
                } else {
                    views.setTextViewText(R.id.widget_act_lock, "Lock Door")
                    views.setOnClickPendingIntent(R.id.widget_act_lock, broadcastIntent(context, ACTION_LOCK_DOOR, 22))
                }
            } else {
                views.setTextViewText(R.id.widget_status_lbl, "CLIMATE")
                views.setTextViewText(R.id.widget_status_val, if (activeAc == 0) "Off" else "$activeAc on")
                views.setTextViewText(R.id.widget_status_sub, if (activeAc == 0) "All idle" else "Running")
                views.setTextColor(R.id.widget_status_val, if (activeAc > 0) COLOR_EMERALD else COLOR_TEXT_LIGHT)
                views.setInt(
                    R.id.widget_pill_status,
                    "setBackgroundResource",
                    if (activeAc > 0) R.drawable.widget_tile_emerald else R.drawable.widget_pill_bg
                )
                views.setTextViewText(R.id.widget_act_lock, "Climate")
                views.setOnClickPendingIntent(
                    R.id.widget_act_lock,
                    deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/climate", 22)
                )
            }

            // Action strip: Lights Off state tint
            views.setTextViewText(R.id.widget_act_lights_off, if (lightsOn > 0) "Lights Off" else "Lights")
            views.setTextColor(R.id.widget_act_lights_off, if (lightsOn > 0) COLOR_AMBER else COLOR_TEXT_MUTED)
            views.setOnClickPendingIntent(
                R.id.widget_act_lights_off,
                if (lightsOn > 0) {
                    broadcastIntent(context, ACTION_ALL_LIGHTS_OFF, 21)
                } else {
                    deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/lights", 21)
                }
            )

            // Click bindings
            views.setOnClickPendingIntent(R.id.widget_root, deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/overview", 10))
            views.setOnClickPendingIntent(R.id.widget_pill_lights, deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/lights", 11))
            views.setOnClickPendingIntent(
                R.id.widget_pill_energy,
                deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/${if (soc != null) "energy" else "climate"}", 12)
            )
            views.setOnClickPendingIntent(R.id.widget_pill_status, deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/overview", 13))
            views.setOnClickPendingIntent(R.id.widget_refresh, broadcastIntent(context, ACTION_REFRESH, 14))
            views.setOnClickPendingIntent(R.id.widget_act_3d, deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/areas", 23))
            val oneLabel = if (!restrictedOrGuest) app?.let { runCatching { it.assistant.storedOneButtonLabel() }.getOrNull() } else null
            if (!oneLabel.isNullOrBlank()) {
                views.setTextViewText(R.id.widget_act_energy, "✦ ${oneLabel.take(16)}")
                views.setTextColor(R.id.widget_act_energy, COLOR_EMERALD)
                views.setOnClickPendingIntent(R.id.widget_act_energy, broadcastIntent(context, ACTION_ONE_BUTTON, 25))
            } else {
                views.setTextViewText(R.id.widget_act_energy, "Energy")
                views.setTextColor(R.id.widget_act_energy, COLOR_TEXT_LIGHT)
                views.setOnClickPendingIntent(R.id.widget_act_energy, deepLinkIntent(context, "${BuildConfig.AUTH_SCHEME}://console/energy", 24))
            }

            return views
        }
    }
}

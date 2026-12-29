package com.houseconsole.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.HouseApp
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.EnergyNow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import androidx.core.net.toUri

/** Compact 2x1 / 2x2 Solar, Battery & House Load home-screen widget. */
class EnergyMiniWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = buildViews(context)
        for (id in appWidgetIds) appWidgetManager.updateAppWidget(id, views)
    }

    companion object {
        const val ACTION_REFRESH = "com.houseconsole.app.widget.ENERGY_MINI_REFRESH"

        fun updateAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, EnergyMiniWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val views = buildViews(context)
            for (id in ids) mgr.updateAppWidget(id, views)
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_energy_mini)
            val app = context.applicationContext as? HouseApp
            val guestActive = com.houseconsole.app.ui.GuestModePrefs.load(context).active
            val entities = if (!guestActive && app?.ha?.isTabAllowedNow(com.houseconsole.app.ui.Tab.Energy) == true && app.ha.isRestrictedOrChildSession().not()) {
                app.ha.accessibleEntities()
            } else emptyMap()
            val cfg = Endpoints.currentConfig()
            val x = EnergyNow(entities, cfg)
            val solar = x.solarKw?.let { "${"%.1f".format(Locale.US, it.coerceAtLeast(0.0))} kW" } ?: "—"
            val soc = x.soc?.let { "${it.roundToInt()}%" } ?: "—"
            val load = x.loadKw?.let { "${"%.1f".format(Locale.US, it.coerceAtLeast(0.0))} kW" } ?: "—"
            val batState = when {
                (x.batteryKw ?: 0.0) > 0.1 -> "Charging"
                (x.batteryKw ?: 0.0) < -0.1 -> "Using"
                else -> "Steady"
            }
            views.setTextViewText(R.id.mini_solar_val, solar)
            views.setTextViewText(R.id.mini_bat_val, soc)
            views.setTextViewText(R.id.mini_bat_sub, batState)
            views.setTextViewText(R.id.mini_load_val, load)

            val openIntent = Intent(Intent.ACTION_VIEW, "${BuildConfig.AUTH_SCHEME}://console/energy".toUri(), context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            views.setOnClickPendingIntent(
                R.id.mini_energy_root,
                PendingIntent.getActivity(context, 41, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            val refIntent = Intent(context, HouseWidgetActionReceiver::class.java).apply { action = ACTION_REFRESH }
            views.setOnClickPendingIntent(
                R.id.mini_energy_refresh,
                PendingIntent.getBroadcast(context, 42, refIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
            )
            return views
        }
    }
}

/** Compact 2x2 Live Camera Snapshot widget with tap-to-refresh and tap-to-open Security Wall. */
class CameraMiniWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refreshAsync(context, appWidgetIds, goAsync())
    }

    companion object {
        const val ACTION_REFRESH = "com.houseconsole.app.widget.CAMERA_MINI_REFRESH"

        fun refreshAll(context: Context, pendingResult: PendingResult? = null) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, CameraMiniWidgetProvider::class.java))
            if (ids.isEmpty()) {
                pendingResult?.finish()
                return
            }
            refreshAsync(context, ids, pendingResult)
        }

        private fun refreshAsync(context: Context, ids: IntArray, pendingResult: PendingResult? = null) {
            val app = context.applicationContext as? HouseApp
            if (app == null) {
                pendingResult?.finish()
                return
            }
            app.scope.launch {
                try {
                    val allowed = app.ha.isTabAllowedNow(com.houseconsole.app.ui.Tab.Security) &&
                        !app.ha.isRestrictedOrChildSession() &&
                        !com.houseconsole.app.ui.GuestModePrefs.load(context).active
                    val cam = if (allowed) {
                        app.ha.accessibleEntities().values
                            .filter { it.domain == "camera" && it.available }
                            .sortedBy { if ("doorbell" in it.id.lowercase() || "front" in it.id.lowercase()) 0 else 1 }
                            .firstOrNull()
                    } else null
                    val bmp: Bitmap? = if (cam != null) {
                        com.houseconsole.core.ha.suspendRunCatching {
                            val bytes = app.ha.cameraStill(cam.id)
                            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                        }.getOrNull()
                    } else null

                    val views = RemoteViews(context.packageName, R.layout.widget_camera_mini)
                    val ts = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
                        .format(Instant.now().atZone(ZoneId.systemDefault())).lowercase()
                    views.setTextViewText(R.id.mini_cam_title, cam?.name ?: "Security Camera")
                    views.setTextViewText(R.id.mini_cam_time, if (!allowed) "Restricted" else if (bmp != null) "Updated $ts" else "Tap to view")
                    if (bmp != null) views.setImageViewBitmap(R.id.mini_cam_img, bmp)

                    val openIntent = Intent(Intent.ACTION_VIEW, "${BuildConfig.AUTH_SCHEME}://console/security".toUri(), context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    }
                    views.setOnClickPendingIntent(
                        R.id.mini_cam_root,
                        PendingIntent.getActivity(context, 43, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                    )
                    val refIntent = Intent(context, HouseWidgetActionReceiver::class.java).apply { action = ACTION_REFRESH }
                    views.setOnClickPendingIntent(
                        R.id.mini_cam_refresh,
                        PendingIntent.getBroadcast(context, 44, refIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                    )
                    val mgr = AppWidgetManager.getInstance(context)
                    for (id in ids) mgr.updateAppWidget(id, views)
                } finally {
                    pendingResult?.finish()
                }
            }
        }
    }
}

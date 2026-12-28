package com.houseconsole.app.family

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import com.houseconsole.app.house
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Adaptive battery-smart foreground location service built natively into House Console.
 *
 * - Stationary: low-power 3 min / 80 m updates (minimal battery impact)
 * - Walking (2.5–15 km/h): 20 s / 25 m updates
 * - Driving (>= 15 km/h) or 15-min Live Boost: 4 s / 15 m high-accuracy GPS + Doppler speed
 * - Passive piggybacking (`PASSIVE_PROVIDER`): receives free high-accuracy fixes whenever any other
 *   app on the phone (Maps, Waze, Android Auto, etc.) warms up the GPS — zero extra battery cost
 * - Offline ring buffer persists fixes locally while no signal and flushes when back online
 */
class FamilyTrackerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var locationManager: LocationManager? = null
    private var tickerJob: Job? = null
    private var currentMode: AdaptiveMode = AdaptiveMode.STATIONARY
    private var lastMovingMs: Long = 0L
    private var lastAcceptedLoc: Location? = null
    private var lastAcceptedMs: Long = 0L

    enum class AdaptiveMode(val label: String, val minTimeMs: Long, val minDistM: Float) {
        STATIONARY("Stationary", 180_000L, 80f),
        WALKING("Walking", 20_000L, 25f),
        DRIVING("Driving (Live)", 4_000L, 15f),
    }

    private val locationListener = LocationListener { loc ->
        handleLocation(loc, passive = false)
    }

    private val passiveListener = LocationListener { loc ->
        handleLocation(loc, passive = true)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!hasLocationPermission()) {
            applicationContext.house.familyLocator.reportTrackerPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Adaptive tracking · Stationary")
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        val boosted = intent?.action == ACTION_BOOST || applicationContext.house.familyLocator.isLiveBoostActive()
        switchMode(if (boosted) AdaptiveMode.DRIVING else AdaptiveMode.STATIONARY, force = true)
        startTicker()

        if (intent?.action == ACTION_PING_NOW) {
            requestImmediateFix()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        tickerJob?.cancel()
        runCatching { locationManager?.removeUpdates(locationListener) }
        runCatching { locationManager?.removeUpdates(passiveListener) }
        serviceScope.cancel()
        applicationContext.house.familyLocator.onTrackerServiceStopped()
        super.onDestroy()
    }

    private fun hasFineLocation(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasLocationPermission(): Boolean {
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return hasFineLocation() || coarse
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            while (isActive) {
                delay(5_000L)
                val mgr = applicationContext.house.familyLocator
                mgr.updatePermissionSnapshot(hasFineLocation(), hasBackgroundLocation())
                val now = System.currentTimeMillis()
                val pauseUntil = mgr.trackerStatus.value.pausedUntilMs
                if (pauseUntil > 0L && now >= pauseUntil) {
                    // Auto-resume when temporary pause expires (dispatch LocationManager calls on Main)
                    mgr.setLocalPauseUntil(0L)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        switchMode(AdaptiveMode.STATIONARY, force = true)
                        requestImmediateFix()
                    }
                    continue
                }
                if (mgr.isLocallyPaused(now)) {
                    val nm = getSystemService(NotificationManager::class.java)
                    val untilTxt = FamilyLocatorCore.formatPauseUntil(pauseUntil, now)
                    nm?.notify(NOTIF_ID, buildNotification("Location paused $untilTxt"))
                    continue
                }
                val boosted = mgr.isLiveBoostActive(now)
                if (!boosted && currentMode != AdaptiveMode.STATIONARY && now - lastMovingMs > 180_000L) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { switchMode(AdaptiveMode.STATIONARY) }
                } else if (boosted && currentMode != AdaptiveMode.DRIVING) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { switchMode(AdaptiveMode.DRIVING) }
                }
                mgr.flushBufferedFixes()
            }
        }
    }

    private fun requestImmediateFix() {
        val lm = locationManager ?: return
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return
        val provider = bestProvider(lm) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, mainExecutor) { loc ->
                    if (loc != null) handleLocation(loc, passive = false, forceAccept = true)
                }
            } else {
                @Suppress("DEPRECATION")
                lm.getLastKnownLocation(provider)?.let { handleLocation(it, passive = false, forceAccept = true) }
            }
        }
    }

    private fun bestProvider(lm: LocationManager): String? = when {
        hasFineLocation() && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) && currentMode == AdaptiveMode.DRIVING -> LocationManager.GPS_PROVIDER
        Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
        hasFineLocation() && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
        lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
        else -> null
    }

    private fun switchMode(next: AdaptiveMode, force: Boolean = false) {
        if (!force && next == currentMode) return
        currentMode = next
        val lm = locationManager ?: return
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return

        val bg = hasBackgroundLocation()
        applicationContext.house.familyLocator.updatePermissionSnapshot(fine, bg)

        runCatching { lm.removeUpdates(locationListener) }
        runCatching { lm.removeUpdates(passiveListener) }

        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
                // Also attach hardware GPS when driving/boosted with Fine Location for sharper Doppler speed
                if (fine && next == AdaptiveMode.DRIVING && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    add(LocationManager.GPS_PROVIDER)
                }
            } else {
                if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
            }
        }
        providers.forEach { p ->
            runCatching {
                lm.requestLocationUpdates(p, next.minTimeMs, next.minDistM, locationListener, Looper.getMainLooper())
            }
        }

        // Always attach PASSIVE_PROVIDER to receive free high-accuracy fixes whenever another app warms up GPS
        if (lm.allProviders.contains(LocationManager.PASSIVE_PROVIDER)) {
            runCatching {
                lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 4_000L, 10f, passiveListener, Looper.getMainLooper())
            }
        }

        // Grab an immediate warm last-known fix if none has been recorded yet so the map updates right away
        if (lastAcceptedLoc == null) {
            val seed = listOfNotNull(
                if (fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull() else null,
                if (Build.VERSION.SDK_INT >= 31 && lm.isProviderEnabled(LocationManager.FUSED_PROVIDER)) runCatching { lm.getLastKnownLocation(LocationManager.FUSED_PROVIDER) }.getOrNull() else null,
                if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull() else null,
                runCatching { lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull(),
            ).maxByOrNull { it.time }
            if (seed != null) handleLocation(seed, passive = true, forceAccept = true)
        }

        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIF_ID, buildNotification("Adaptive tracking · ${next.label}"))
        applicationContext.house.familyLocator.onTrackerModeChanged(next.label)
    }

    private fun handleLocation(loc: Location, passive: Boolean = false, forceAccept: Boolean = false) {
        val nowMs = System.currentTimeMillis()
        val mgr = applicationContext.house.familyLocator
        if (mgr.isLocallyPaused(nowMs)) return
        val prev = lastAcceptedLoc
        val elapsedMs = nowMs - lastAcceptedMs
        val spdKmh = if (loc.hasSpeed() && loc.speed >= 0f) loc.speed * 3.6 else null

        if (!forceAccept && prev != null) {
            val movedM = prev.distanceTo(loc)
            val muchSharper = loc.hasAccuracy() && prev.hasAccuracy() && loc.accuracy <= prev.accuracy * 0.6f && loc.accuracy < 35f
            val movingSpeed = (spdKmh ?: 0.0) >= FamilyLocatorCore.WALKING_LIVE_KMH
            // Deduplicate rapid passive/dual-provider echoes while immediately accepting real movement or sharper fixes
            if (passive) {
                if (elapsedMs < 8_000L && !muchSharper) return
                if (movedM < 12f && !muchSharper && !movingSpeed && elapsedMs < 90_000L) return
            } else if (elapsedMs < 2_500L && movedM < 8f && !muchSharper) {
                return
            }
        }
        lastAcceptedLoc = Location(loc)
        lastAcceptedMs = nowMs

        val battMgr = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val battPct = battMgr?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

        val fix = GpsPoint(
            lat = loc.latitude,
            lon = loc.longitude,
            epochSec = (if (loc.time > 0L) loc.time else nowMs) / 1000.0,
            speedKmh = spdKmh,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy.toDouble() else null,
            batteryPct = battPct,
            altitudeM = if (loc.hasAltitude()) loc.altitude else null,
            bearingDeg = if (loc.hasBearing()) loc.bearing.toDouble() else null,
        )

        val boosted = mgr.isLiveBoostActive(nowMs)
        val spd = spdKmh ?: 0.0
        when {
            boosted || spd >= FamilyLocatorCore.DRIVING_LIVE_KMH -> {
                lastMovingMs = nowMs
                switchMode(AdaptiveMode.DRIVING)
            }
            spd >= FamilyLocatorCore.WALKING_LIVE_KMH -> {
                lastMovingMs = nowMs
                switchMode(AdaptiveMode.WALKING)
            }
        }

        mgr.recordAndPublishLocalFix(fix, fromPassive = passive)
        evaluateHomeGeofence(fix)
    }

    private fun evaluateHomeGeofence(fix: GpsPoint) {
        if (fix.accuracyM != null && fix.accuracyM > 220.0) return
        val app = applicationContext.house
        val ents = app.ha.entities.value
        val homeZone = ents["zone.home"] ?: return
        val homeLat = homeZone.double("latitude") ?: return
        val homeLon = homeZone.double("longitude") ?: return
        val radiusM = homeZone.double("radius") ?: 100.0
        val geoPrefs = getSharedPreferences("family_geofence", Context.MODE_PRIVATE)
        val wasInside = if (geoPrefs.contains("inside_home")) geoPrefs.getBoolean("inside_home", false) else null
        val eval = HomeGeofenceEvaluator.evaluate(fix.lat, fix.lon, homeLat, homeLon, radiusM, wasInside)
        geoPrefs.edit().putBoolean("inside_home", eval.insideHome).apply()
        if (eval.transition == HomeGeofenceEvaluator.Transition.NONE) return

        val nowMs = System.currentTimeMillis()
        val cfg = app.config.current
        if (eval.transition == HomeGeofenceEvaluator.Transition.EXITED) {
            val lastExitMs = geoPrefs.getLong("last_exit_notify_ms", 0L)
            if (nowMs - lastExitMs < 15 * 60_000L) return
            val report = com.houseconsole.app.core.HouseholdLivingEngine.evaluatePreFlightCheck(
                config = cfg,
                entities = ents,
                areaOf = app.ha.areaOf.value,
                nowMs = nowMs,
            )
            if (!report.allClear) {
                geoPrefs.edit().putLong("last_exit_notify_ms", nowMs).apply()
                com.houseconsole.app.core.LiveProgressNotifier.postAlert(
                    context = this,
                    title = "Leaving Home · Pre-Flight Check",
                    body = "${report.headline}: ${report.items.joinToString(" · ") { it.title }}",
                )
            }
        } else if (eval.transition == HomeGeofenceEvaluator.Transition.ENTERED) {
            val lastEnterMs = geoPrefs.getLong("last_enter_notify_ms", 0L)
            if (nowMs - lastEnterMs < 15 * 60_000L) return
            val da = cfg.entities.departureArrival
            if (!da.autoLatePathway) return
            val haUser = app.ha.currentUser.value
            val isAdmin = app.ha.isAdmin.value
            val hasPolicy = com.houseconsole.app.core.UserAccessControl.resolveActivePolicy(
                haUser?.id,
                haUser?.name,
                isAdmin,
                cfg.entities.userAccessPolicies,
            ) != null
            if (!isAdmin || app.ha.isRestrictedOrChildSession() || hasPolicy) return
            val peopleHomeCount = com.houseconsole.app.core.EntityResolver.people(ents).count { it.state.equals("home", ignoreCase = true) }
            val hour = java.time.ZonedDateTime.now(app.ha.homeZone.value).hour
            val arrival = com.houseconsole.app.core.HouseholdLivingEngine.buildArrivalChoreography(
                config = cfg,
                entities = ents,
                isFirstHome = peopleHomeCount == 0,
                hourOfDay = hour,
            )
            if (arrival.calls.isNotEmpty()) {
                geoPrefs.edit().putLong("last_enter_notify_ms", nowMs).apply()
                serviceScope.launch {
                    runCatching { app.ha.executeServiceCalls(arrival.calls) }
                }
                com.houseconsole.app.core.LiveProgressNotifier.postAlert(
                    context = this,
                    title = "Welcome Home",
                    body = arrival.label,
                )
            }
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val ch = NotificationChannel(CHANNEL_ID, "Family Location Tracking", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Adaptive battery-smart GPS location for Family Locator."
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(this, 42, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setContentTitle("House Control · Family Locator")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "family_locator_tracking"
        private const val NOTIF_ID = 4208
        const val ACTION_START = "com.houseconsole.app.family.START"
        const val ACTION_STOP = "com.houseconsole.app.family.STOP"
        const val ACTION_BOOST = "com.houseconsole.app.family.BOOST"
        const val ACTION_PING_NOW = "com.houseconsole.app.family.PING_NOW"

        fun start(context: Context, action: String = ACTION_START) {
            val i = Intent(context, FamilyTrackerService::class.java).setAction(action)
            ContextCompat.startForegroundService(context, i)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FamilyTrackerService::class.java))
        }
    }
}

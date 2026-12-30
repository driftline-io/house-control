package com.houseconsole.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.ha.Auth
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** The app's one of everything: config store, HTTP client, sign-in, Home Assistant socket, updater. */
class HouseApp : Application() {
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, err ->
            android.util.Log.e("HouseApp", "Uncaught background coroutine error", err)
        },
    )
    val secrets by lazy { Secrets(this) }
    val config by lazy { AppConfigStore(this, secrets) }
    val tlsManager by lazy { com.houseconsole.app.core.TofuTlsManager(com.houseconsole.app.core.TlsPinStore(secrets)) }
    val optimisticOverlay by lazy { com.houseconsole.app.ha.OptimisticStateOverlay() }
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS) // (a dead Wi-Fi link is noticed, and the socket reconnects)
            .sslSocketFactory(tlsManager.sslSocketFactory, tlsManager.trustManager)
            .hostnameVerifier(tlsManager.hostnameVerifier)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                if (req.url.scheme.equals("http", ignoreCase = true) && !Endpoints.isLocalAddress(req.url.toString())) {
                    throw java.io.IOException("Blocked cleartext HTTP request to non-local host: ${req.url.host}")
                }
                chain.proceed(req)
            }
            .build()
    }
    val auth by lazy { Auth(this, http, secrets, config) }
    val ha by lazy { HaSocket(scope, http, auth, java.io.File(filesDir, "ha-cache.json"), secrets, optimisticOverlay) }
    val updater by lazy { Updater(this, http, auth) }
    val plans by lazy { com.houseconsole.app.house.PlanRepo(this, http, auth) }
    val positioning by lazy { com.houseconsole.app.positioning.RoomPositioningManager(this, scope) }
    val kioskPrefs by lazy { com.houseconsole.app.kiosk.KioskPreferences(this, secrets) }
    val tabletSensors by lazy { com.houseconsole.app.kiosk.TabletSensorPublisher(this, ha, kioskPrefs) { isWallModeActive() } }
    val nxtpaperBridge by lazy { com.houseconsole.app.kiosk.TclNxtpaperBridge(this, scope, ha, isWallMode = { isWallModeActive() }, isUiForeground = { isUiForeground }) }
    val gemma by lazy { com.houseconsole.app.ai.OnDeviceGemmaManager(this, scope) }
    val assistant by lazy { com.houseconsole.app.assistant.AssistantEngine(this) }
    val familyLocator by lazy { com.houseconsole.app.family.FamilyLocatorManager(this) }
    val wearSync by lazy { com.houseconsole.wear.WearSyncBridge(this) }
    val wled by lazy { com.houseconsole.app.ha.WledControllerCoordinator(this) }
    val musicAssistant by lazy { com.houseconsole.app.media.MusicAssistantClient(scope, http, secrets) }
    val irVolumeController by lazy {
        com.houseconsole.app.core.MediaControlEngine.IrAmpVolumeController(scope) { entityId, dir, steps ->
            repeat(steps) {
                ha.callService("media_player", if (dir > 0) "volume_up" else "volume_down", entityId)
            }
        }
    }
    val volumeCoordinator by lazy {
        com.houseconsole.app.core.MediaControlEngine.MediaVolumeCoordinator(scope) { entityId, level ->
            ha.callService(
                "media_player",
                "volume_set",
                entityId,
                kotlinx.serialization.json.buildJsonObject {
                    put("volume_level", kotlinx.serialization.json.JsonPrimitive(level.toDouble()))
                },
            )
        }
    }
    @Volatile var isUiForeground: Boolean = false
        private set

    fun isWallModeActive(): Boolean =
        getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false)
    val audioEndpoint by lazy { com.houseconsole.app.audio.TabletAudioEndpoint(this, secrets, scope) }
    fun ensureLanIntercomPsk(): String {
        val homeSlug = config.current.homeName.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        val scopedKey = if (homeSlug.isNotEmpty()) "lan_intercom_psk_$homeSlug" else "lan_intercom_psk"
        return secrets.get(scopedKey)?.takeIf { it.isNotBlank() }
            ?: secrets.get("lan_intercom_psk")?.takeIf { it.isNotBlank() }?.also { if (scopedKey != "lan_intercom_psk") secrets.put(scopedKey, it) }
            ?: com.houseconsole.core.ha.IntercomPskAuth.generatePsk().also { secrets.put(scopedKey, it) }
    }

    val lanPeers by lazy {
        val devId = runCatching {
            android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().ifBlank { "tablet" }
        com.houseconsole.app.intercom.LanPeerIntercomManager(
            context = this,
            scope = scope,
            selfDeviceId = devId,
            selfDisplayName = { android.os.Build.MODEL.ifBlank { "House Control" } },
            selfRoomName = { positioning.detectedRoom.value?.roomName.orEmpty() },
            videoCapable = BuildConfig.KIOSK_EDITION,
            pskProvider = { ensureLanIntercomPsk() },
        )
    }

    override fun onCreate() {
        super.onCreate()
        Endpoints.init(this, config)
        com.houseconsole.app.ui.EntityRecencyStore.init(this)
        com.houseconsole.app.core.LocalAlarmScheduler.sync(this, kioskPrefs.alarms.value)
        com.houseconsole.app.core.CrashTelemetry.install(
            context = this,
            versionName = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            platform = if (BuildConfig.KIOSK_EDITION) "android-kiosk" else "android-phone",
        )
        registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            private var startedActivities = 0
            override fun onActivityCreated(a: android.app.Activity, s: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) {
                if (startedActivities == 0) {
                    isUiForeground = true
                    nxtpaperBridge.syncDemand()
                    assistant.onForegroundChanged(true)
                    com.houseconsole.app.core.CrashTelemetry.addBreadcrumb("lifecycle", "Foregrounded ${a::class.java.simpleName}")
                }
                startedActivities++
            }
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0) {
                    isUiForeground = false
                    nxtpaperBridge.syncDemand()
                    wled.stopDiscovery()
                    wled.stopMusicSync()
                    com.houseconsole.app.core.CrashTelemetry.addBreadcrumb("lifecycle", "Backgrounded cleanly")
                    com.houseconsole.app.core.CrashTelemetry.markCleanBackground()
                }
            }
            override fun onActivitySaveInstanceState(a: android.app.Activity, outState: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        if (config.current.crashTelemetryEnabled) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.houseconsole.app.core.CrashTelemetry.uploadPendingIfEnabled(http, config.current)
            }
        }
        // Home or away decided again whenever the network changes, and the connection made afresh over the right one
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Endpoints.reset()
                if (auth.signedIn.value && config.current.hasHaUrl) ha.reconnect()
            }
            override fun onLost(network: Network) { Endpoints.reset() }
        })
        // The system installer's answers to a user-initiated update (it may want the person to confirm)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val installStatus = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)
                val statusMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                updater.onInstallStatus(installStatus, statusMsg)
                if (installStatus == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    @Suppress("DEPRECATION") val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }, IntentFilter(Updater.ACTION_STATUS), ContextCompat.RECEIVER_NOT_EXPORTED)
        if (auth.signedIn.value && config.current.setupComplete && config.current.hasHaUrl) {
            val gm = com.houseconsole.app.ui.GuestModePrefs.load(this)
            if (gm.active) {
                ha.updateAccessContext(
                    policy = null,
                    personRole = com.houseconsole.app.core.PersonRole.UNSPECIFIED,
                    guestActive = true,
                    guestAreaIds = gm.allowedAreaIds,
                )
            }
            ha.start()
        }
        assistant.start()
        familyLocator.start()
        tabletSensors.start()
        nxtpaperBridge.start()
        wearSync.start()
        com.houseconsole.app.doorbell.DoorbellListenerService.sync(this)
        com.houseconsole.app.core.ClimateOverrideScheduler.sync(this, config.current.entities.climateOverrides)
        com.houseconsole.app.core.LocalMcpGateway.syncRuntime(this, scope)
        com.houseconsole.app.core.CarBluetoothParkReceiver.registerSafe(this, config)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            com.houseconsole.app.ui.CameraStreamPool.releaseAllDetached()
            com.houseconsole.app.ui.clearMediaArtworkCache()
        }
    }
}

val Context.house: HouseApp get() = applicationContext as HouseApp

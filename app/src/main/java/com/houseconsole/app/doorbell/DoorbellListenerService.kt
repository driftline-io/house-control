package com.houseconsole.app.doorbell

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.house
import com.houseconsole.app.ui.GuestModePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/**
 * Opt-in local-first foreground listener that keeps Home Assistant's WebSocket alive when the
 * phone is locked/backgrounded so doorbell rings immediately wake the screen via [DoorbellCallNotifier].
 *
 * Uses zero cloud push services or Firebase keys; users can stop it anytime from Settings or the
 * persistent notification shade action.
 */
class DoorbellListenerService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watchJob: Job? = null
    private var hydrated = false
    private var lastChime: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        DoorbellCallNotifier.ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !DoorbellCallPrefs.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = DoorbellCallNotifier.buildListenerNotification(this)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                DoorbellCallNotifier.LISTENER_NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(DoorbellCallNotifier.LISTENER_NOTIF_ID, notif)
        }

        startWatching()
        return START_STICKY
    }

    private fun startWatching() {
        if (watchJob?.isActive == true) return
        val app = applicationContext.house
        if (app.auth.signedIn.value && app.config.current.setupComplete && app.config.current.hasHaUrl) {
            app.ha.start()
        }
        watchJob = serviceScope.launch {
            combine(app.ha.entities, app.config.config) { entities, cfg ->
                entities to cfg
            }.collect { (entities, cfg) ->
                if (!DoorbellCallPrefs.isEnabled(this@DoorbellListenerService)) {
                    stopSelf()
                    return@collect
                }
                val cam = EntityResolver.doorbellCamera(cfg, entities)
                val chime = EntityResolver.doorbellChimeState(cfg, entities)
                val guestActive = GuestModePrefs.load(this@DoorbellListenerService).active
                val restricted = guestActive || app.ha.isRestrictedOrChildSession()
                val isTabletMode = resources.configuration.smallestScreenWidthDp >= 600

                val res = DoorbellCallPolicy.evaluateRing(
                    hydrated = hydrated,
                    lastChime = lastChime,
                    currentChime = chime,
                    entitiesNonEmpty = entities.isNotEmpty(),
                    config = cfg,
                    isTabletMode = isTabletMode,
                    hasDoorbellCamera = cam != null,
                    isRestricted = restricted,
                )
                hydrated = res.hydrated
                lastChime = res.lastChime

                if (res.shouldFire && cam != null) {
                    // Skip posting a duplicate full-screen call when the app's own UI is already open on screen.
                    val km = getSystemService(android.app.KeyguardManager::class.java)
                    val locked = km?.isKeyguardLocked == true
                    val pm = getSystemService(android.os.PowerManager::class.java)
                    val screenOff = pm != null && !pm.isInteractive
                    if (!app.isUiForeground || locked || screenOff) {
                        val now = ZonedDateTime.now(app.ha.homeZone.value)
                        val quietHour = DoorbellCallPolicy.isQuietHour(now.hour)
                        val napActive = LifeEventModesEngine.activeModes(cfg, System.currentTimeMillis())
                            .any { it.kind == LifeEventModesEngine.KIND_NAP }
                        val playSound = cfg.entities.doorbellRingSound &&
                            !(cfg.entities.whisperNightMode && (quietHour || napActive))

                        DoorbellCallNotifier.showIncomingCall(
                            context = this@DoorbellListenerService,
                            cameraId = cam.id,
                            cameraName = cam.name,
                            isTest = false,
                            playSound = playSound,
                        )
                    }

                    val speakerId = EntityResolver.doorbellSpeaker(cfg, entities)?.id.orEmpty()
                    val porchId = EntityResolver.doorbellLight(cfg, entities)?.id.orEmpty()
                    val replies = cfg.entities.doorbellQuickReplies.ifEmpty {
                        listOf("Just a moment — coming to the door!", "Please leave it at the door, thanks!")
                    }
                    app.wearSync.pushDoorbellAlert(
                        cameraName = cam.name,
                        quickReplies = replies,
                        speakerEntityId = speakerId,
                        porchLightId = porchId,
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        watchJob?.cancel()
        watchJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "com.houseconsole.app.doorbell.STOP_LISTENER"

        fun start(context: Context) {
            val intent = Intent(context, DoorbellListenerService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DoorbellListenerService::class.java)) }
        }

        fun sync(context: Context) {
            val app = context.applicationContext.house
            val shouldRun = DoorbellCallPrefs.isEnabled(context) &&
                app.auth.signedIn.value &&
                app.config.current.setupComplete &&
                app.config.current.hasHaUrl
            if (shouldRun) start(context) else stop(context)
        }
    }
}

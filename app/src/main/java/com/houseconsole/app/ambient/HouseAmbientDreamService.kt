package com.houseconsole.app.ambient

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.dreams.DreamService
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.houseconsole.app.MainActivity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.house
import com.houseconsole.app.ui.AmbientDisplayOverlay
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import kotlinx.coroutines.launch

/**
 * Native Android Screen Saver (`DreamService`) powered by House Console's live Ambient views
 * (Clock, Weather Mood, Night Sky, Photo Frame, Auto Now Playing, upcoming calendar events,
 * and shared household timers). Works system-wide on tablets & docked phones across all apps,
 * and wakes cleanly on touch.
 */
class HouseAmbientDreamService :
    DreamService(),
    LifecycleOwner,
    SavedStateRegistryOwner,
    ViewModelStoreOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val viewModelStore: ViewModelStore = ViewModelStore()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true
        isFullscreen = true
        isScreenBright = true

        window?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            WindowInsetsControllerCompat(win, win.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            win.decorView.setViewTreeLifecycleOwner(this)
            win.decorView.setViewTreeSavedStateRegistryOwner(this)
            win.decorView.setViewTreeViewModelStoreOwner(this)
        }

        val app = house
        val composeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val rawEntities by app.ha.entities.collectAsState()
                val hiddenIds by app.ha.hiddenIds.collectAsState()
                val link by app.ha.link.collectAsState()
                val policyReady by app.ha.policyReady.collectAsState()
                val appConfig by app.config.config.collectAsState()
                val homeZone by app.ha.homeZone.collectAsState()
                val haUnitSystem by app.ha.unitSystem.collectAsState()
                val unitPrefs = remember(appConfig.unitSystemPref, appConfig.clockFormatPref, appConfig.englishVariant, haUnitSystem) {
                    com.houseconsole.app.core.ResolvedUnitPrefs.resolve(appConfig, haUnitSystem)
                }
                val motionLevel = com.houseconsole.app.ui.MotionLevel.resolve(appConfig.motionLevel, com.houseconsole.app.ui.rememberReducedMotion())
                val reducedMotion = motionLevel != com.houseconsole.app.ui.MotionLevel.FULL
                val ambientCfg by app.kioskPrefs.ambient.collectAsState()
                val screenHealth by app.kioskPrefs.screenHealth.collectAsState()
                val restricted = remember(rawEntities, policyReady) { app.ha.isRestrictedOrChildSession() }

                val entities = remember(rawEntities, hiddenIds, policyReady) {
                    val accessible = app.ha.accessibleEntities()
                    if (hiddenIds.isEmpty()) accessible
                    else accessible.filter { (id, e) -> id !in hiddenIds || e.domain !in HaSocket.HIDDEN_DISPLAY_DOMAINS }
                }
                val lightsOn = remember(entities) {
                    entities.values.count { it.domain == "light" && it.on }
                }
                val online = link == HaSocket.Link.Online

                LaunchedEffect(Unit) {
                    if (app.auth.signedIn.value && app.config.current.setupComplete && app.config.current.hasHaUrl) {
                        app.ha.start()
                    }
                }

                androidx.compose.runtime.CompositionLocalProvider(
                    com.houseconsole.app.ui.LocalMotionLevel provides motionLevel,
                    com.houseconsole.app.ui.LocalReducedMotion provides reducedMotion,
                ) {
                    WcTheme(WcTokens.Dark, homeZone = homeZone, unitPrefs = unitPrefs) {
                        AmbientDisplayOverlay(
                        entities = entities,
                        lightsOn = lightsOn,
                        rest = if (restricted) ({ kotlinx.serialization.json.JsonArray(emptyList()) }) else ({ p -> app.ha.rest(p) }),
                        online = online,
                        onWake = { exitDream() },
                        settings = if (restricted) ambientCfg.copy(autoNowPlaying = false) else ambientCfg,
                        timers = if (restricted) emptyList() else appConfig.entities.sharedTimers,
                        proxyArt = { p -> app.ha.proxyImage(p) },
                        onMediaAction = if (restricted) ({ _, _ -> }) else ({ id, svc ->
                            app.scope.launch { runCatching { app.ha.callService("media_player", svc, id) } }
                        }),
                        onChangeMode = { nextMode ->
                            if (!restricted) app.kioskPrefs.setAmbient(ambientCfg.copy(mode = nextMode))
                        },
                        onOpenTimers = {
                            if (!restricted) {
                                runCatching {
                                    startActivity(
                                        Intent(this@HouseAmbientDreamService, MainActivity::class.java).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        },
                                    )
                                }
                            }
                            exitDream()
                        },
                        screenHealthCare = screenHealth,
                        isPreview = false,
                        isNightDarkMode = com.houseconsole.app.kiosk.WallPanelRuntime.isPanelNightNow,
                    )
                    }
                }
            }
        }
        setContentView(composeView)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onDreamingStopped() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onDreamingStopped()
    }

    override fun onDestroy() {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun exitDream() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                wakeUp()
            } else {
                finish()
            }
        }.onFailure {
            runCatching { finish() }
        }
    }

    companion object {
        const val EXTRA_OPEN_SETTINGS = "com.houseconsole.app.OPEN_SETTINGS"

        /** Opens Android's native Screen Saver picker so the user can choose House Ambient. */
        fun openSystemScreenSaverSettings(context: Context) {
            val intent = Intent(Settings.ACTION_DREAM_SETTINGS).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }.onFailure {
                val fallback = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply {
                    if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(fallback) }
            }
        }
    }
}

/**
 * Lightweight settings trampoline referenced by `res/xml/house_dream.xml` so tapping the gear icon
 * next to "House Ambient" in Android's Screen Saver settings jumps straight into House Console Settings.
 */
class HouseDreamSettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    putExtra(HouseAmbientDreamService.EXTRA_OPEN_SETTINGS, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
            )
        }
        finish()
    }
}

package com.houseconsole.tv

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.houseconsole.tv.surfaces.HouseTvDreamService
import com.houseconsole.tv.ui.HouseTvRoot
import com.houseconsole.tv.ui.TvTheme

/**
 * Primary 10-foot Google TV / Android TV Activity.
 * Handles edge-to-edge living room presentation, keep-screen-on while active,
 * remote activity tracking for optional Auto-Ambient mode, and system screensaver settings trampoline.
 */
class TvMainActivity : ComponentActivity() {
    private val lastInteractionMs = mutableLongStateOf(System.currentTimeMillis())
    private val openSettingsTrigger = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        handleIntent(intent)

        setContent {
            val prefs by tvApp.store.ambientPrefs.collectAsState()
            TvTheme(motionPref = prefs.motionLevel) {
                HouseTvRoot(
                    app = tvApp,
                    lastInteractionMs = lastInteractionMs.longValue,
                    openSettingsRequested = openSettingsTrigger.value,
                    onConsumeOpenSettings = { openSettingsTrigger.value = false },
                    onAnyInteraction = { lastInteractionMs.longValue = System.currentTimeMillis() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (tvApp.store.signedIn.value) {
            tvApp.ha.start()
        }
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInteractionMs.longValue = System.currentTimeMillis()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(HouseTvDreamService.EXTRA_OPEN_SETTINGS, false) == true) {
            openSettingsTrigger.value = true
            intent.removeExtra(HouseTvDreamService.EXTRA_OPEN_SETTINGS)
        }
    }
}

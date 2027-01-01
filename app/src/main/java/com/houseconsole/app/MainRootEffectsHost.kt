package com.houseconsole.app

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityAutoDetector
import com.houseconsole.app.core.ThemeSchedulePolicy
import com.houseconsole.app.core.WeatherEnsembleClient
import com.houseconsole.app.ha.HaSocket

/**
 * Side-effect host extracted from [MainActivity.Root]:
 *  - Syncs single-household shared config from Home Assistant (and seeds once for admins)
 *  - Runs one-time zero-config [EntityAutoDetector] on first online admin launch
 */
@Composable
internal fun MainRootSyncEffects(
    app: HouseApp,
    prefs: SharedPreferences,
    haLink: HaSocket.Link,
    isHaAdmin: Boolean,
    remoteShared: com.houseconsole.app.core.SharedHomeConfig?,
    remoteChecked: Boolean,
) {
    LaunchedEffect(remoteShared, remoteChecked, isHaAdmin, haLink) {
        if (remoteShared != null) {
            app.config.applySharedConfig(
                remoteShared,
                force = !isHaAdmin && remoteShared.updatedAt != app.config.current.lastSyncedConfigAt,
            )
        } else if (
            remoteChecked &&
            haLink == HaSocket.Link.Online &&
            isHaAdmin &&
            app.config.current.activeHomeId == "primary" &&
            app.config.current.lastSyncedConfigAt == 0L &&
            app.config.current.entities.hasAnyEntityMapping()
        ) {
            runCatching {
                val shared = app.config.current.toSharedHomeConfig()
                app.ha.saveSharedConfig(shared)
                app.config.markConfigSynced(shared.updatedAt)
            }
        }
    }

    LaunchedEffect(haLink, isHaAdmin, remoteChecked) {
        if (haLink != HaSocket.Link.Online || !isHaAdmin || !remoteChecked) return@LaunchedEffect
        if (prefs.getBoolean("auto_detect_entities_v1", false)) return@LaunchedEffect
        val curEntities = app.ha.entities.value
        if (curEntities.isEmpty()) return@LaunchedEffect
        prefs.edit { putBoolean("auto_detect_entities_v1", true) }
        val detected = EntityAutoDetector.detect(app.config.current.entities, curEntities)
        if (detected.filledCount > 0) {
            app.config.update { cur -> cur.copy(entities = detected.config) }
            runCatching {
                val shared = app.config.current.toSharedHomeConfig()
                app.ha.saveSharedConfig(shared)
                app.config.markConfigSynced(shared.updatedAt)
            }
        }
    }

    val liveCfg by app.config.config.collectAsStateWithLifecycle()
    val liveEntities by app.ha.entities.collectAsStateWithLifecycle()
    val homeZoneEnt = liveEntities["zone.home"] ?: liveEntities.values.firstOrNull { it.domain == "zone" && it.double("latitude") != null }
    val homeLat = homeZoneEnt?.double("latitude")
    val homeLon = homeZoneEnt?.double("longitude")
    LaunchedEffect(liveCfg.weatherEnsembleEnabled, haLink, homeLat, homeLon) {
        if (!liveCfg.weatherEnsembleEnabled) {
            WeatherEnsembleClient.clearCache()
        } else if (haLink == HaSocket.Link.Online) {
            WeatherEnsembleClient.fetchIfEnabled(app.http, true, homeLat, homeLon)
        }
    }
}

/**
 * Resolves and persists the console dark-theme flag using manual override, schedule policy,
 * or `sun.sun` elevation hysteresis (`< -2°` dark, `> 2°` light).
 */
@Composable
internal fun rememberRootDarkTheme(
    app: HouseApp,
    prefs: SharedPreferences,
    themeSetting: String,
    hour: Int,
    appConfig: AppConfig,
): Boolean {
    val elev by produceState<Double?>(initialValue = null, key1 = app.ha) {
        app.ha.entities.collect { map ->
            val next = map["sun.sun"]?.double("elevation")
            if (value != next) value = next
        }
    }
    var dark by rememberSaveable { mutableStateOf(prefs.getBoolean("dark", false)) }
    LaunchedEffect(dark) { prefs.edit { putBoolean("dark", dark) } }

    val scheduledDark = ThemeSchedulePolicy.scheduledDark(hour, appConfig)
    LaunchedEffect(elev, scheduledDark, themeSetting) {
        when (themeSetting) {
            "light" -> dark = false
            "dark" -> dark = true
            else -> {
                scheduledDark?.let { dark = it } ?: run {
                    val e = elev
                    if (e != null) {
                        if (e < -2.0) dark = true else if (e > 2.0) dark = false
                    }
                }
            }
        }
    }
    return dark
}

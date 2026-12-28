package com.houseconsole.app.kiosk

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.PresenceSettings
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.ui.CameraStreamPool
import com.houseconsole.core.ha.CoreWallPanelPolicy
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId

/** Live room-darkness, panel mode, HA restart settle, and HA switch sync runtime for wall tablets. */
data class WallPanelLiveState(
    val mode: String = CoreWallPanelPolicy.MODE_DAY,
    val isDark: Boolean = false,
    val activeLux: Float? = null,
    val luxSource: String = "",
) {
    val isNight: Boolean get() = mode == CoreWallPanelPolicy.MODE_NIGHT
}

@Composable
internal fun rememberWallPanelLiveState(
    ambientCfg: AmbientSettings,
    presenceCfg: PresenceSettings,
    entities: Map<String, Entity>,
    tabletSensors: TabletSensorPublisher,
    ha: HaSocket,
    haBrainState: HouseControlProtocol.StateSnapshot?,
    kioskPrefs: KioskPreferences,
    homeZone: ZoneId,
    getUntouchedMs: () -> Long,
): WallPanelLiveState {
    var wallPanelState by remember { mutableStateOf(WallPanelLiveState()) }
    var darkEvalState by remember { mutableStateOf(CoreWallPanelPolicy.DarknessEvalState()) }
    val latestEntities by rememberUpdatedState(entities)
    val latestAmbient by rememberUpdatedState(ambientCfg)
    val latestUntouched by rememberUpdatedState(getUntouchedMs)

    LaunchedEffect(
        ambientCfg.luxNightEnabled,
        ambientCfg.luxEntityId,
        ambientCfg.enterDarkBelowLux,
        ambientCfg.exitDarkAboveLux,
        ambientCfg.exitHoldSec,
        ambientCfg.nightNotBeforeHour,
        ambientCfg.nightEndsByHour,
        ambientCfg.houseNightEntityId,
        ambientCfg.idleTimeoutSec,
        homeZone,
    ) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            val (nextState, nextDark) = WallPanelRuntime.stepPanelState(
                ambient = latestAmbient,
                entities = latestEntities,
                deviceLux = tabletSensors.currentLux(),
                darkState = darkEvalState,
                prevMode = wallPanelState.mode,
                untouchedMs = latestUntouched(),
                homeZone = homeZone,
                nowMs = nowMs,
            )
            wallPanelState = nextState
            darkEvalState = nextDark
            tabletSensors.updatePanelRuntime(nextState.mode, nextState.isDark)
            delay(5_000L)
        }
    }
    LaunchedEffect(ambientCfg.reloadAfterHaRestart) {
        WallPanelRuntime.watchHaRestartSettle(
            ha = ha,
            getEnabled = { kioskPrefs.ambient.value.reloadAfterHaRestart },
            getUntouchedMs = latestUntouched,
        )
    }
    LaunchedEffect(haBrainState, presenceCfg.deviceSlug) {
        WallPanelRuntime.applyRemotePanelOptionDelta(kioskPrefs, haBrainState, presenceCfg, Build.MODEL)
    }
    return wallPanelState
}

internal object WallPanelRuntime {
    @Volatile
    var isPanelNightNow: Boolean = false

    fun resolveLuxReading(
        ambient: AmbientSettings,
        entities: Map<String, Entity>,
        deviceLux: Float?,
    ): Pair<Float?, String> {
        val extId = ambient.luxEntityId.trim()
        if (extId.isNotBlank()) {
            val e = entities[extId]
            val parsed = if (e != null && e.available) e.state.toFloatOrNull()?.takeIf { it.isFinite() && it >= 0f } else null
            return parsed to (e?.name ?: extId)
        }
        return deviceLux?.takeIf { it.isFinite() && it >= 0f } to "Tablet light sensor"
    }

    fun stepPanelState(
        ambient: AmbientSettings,
        entities: Map<String, Entity>,
        deviceLux: Float?,
        darkState: CoreWallPanelPolicy.DarknessEvalState,
        prevMode: String,
        untouchedMs: Long,
        homeZone: ZoneId,
        nowMs: Long,
    ): Pair<WallPanelLiveState, CoreWallPanelPolicy.DarknessEvalState> {
        val zNow = Instant.ofEpochMilli(nowMs).atZone(homeZone)
        val band = CoreWallPanelPolicy.resolveTimeBand(zNow.hour)
        val (lux, luxSrc) = resolveLuxReading(ambient, entities, deviceLux)
        val nextDark = if (ambient.luxNightEnabled) {
            CoreWallPanelPolicy.evaluateDarkness(
                prev = darkState,
                lux = lux,
                enterBelowLux = ambient.enterDarkBelowLux,
                exitAboveLux = ambient.exitDarkAboveLux,
                exitHoldSec = ambient.exitHoldSec,
                nowMs = nowMs,
            )
        } else {
            CoreWallPanelPolicy.DarknessEvalState(isDark = false, brightSinceMs = 0L)
        }
        val houseNight = ambient.houseNightEntityId.trim().takeIf { it.isNotBlank() }?.let { eid ->
            CoreWallPanelPolicy.isHouseNightStateActive(entities[eid]?.state)
        } ?: false
        val nightAllowed = CoreWallPanelPolicy.isNightWindowAllowed(
            hour = zNow.hour,
            notBeforeHour = ambient.nightNotBeforeHour,
            endsByHour = ambient.nightEndsByHour,
        )
        val nightTriggerEnabled = ambient.luxNightEnabled || ambient.houseNightEntityId.isNotBlank()
        val mode = if (nightTriggerEnabled) {
            CoreWallPanelPolicy.evaluatePanelMode(
                band = band,
                nightEnabled = true,
                nightWindowAllowed = nightAllowed,
                wasNight = prevMode == CoreWallPanelPolicy.MODE_NIGHT,
                isDark = nextDark.isDark,
                untouchedMs = untouchedMs,
                untouchedWaitMs = (ambient.idleTimeoutSec.coerceAtLeast(30)) * 1_000L,
                houseNightActive = houseNight,
            )
        } else {
            val sunDown = (entities["sun.sun"]?.double("elevation") ?: 10.0) < -2.0
            if (zNow.hour >= 21 || zNow.hour < 6 || sunDown) CoreWallPanelPolicy.MODE_NIGHT else band
        }
        isPanelNightNow = mode == CoreWallPanelPolicy.MODE_NIGHT
        return WallPanelLiveState(mode = mode, isDark = nextDark.isDark, activeLux = lux, luxSource = luxSrc) to nextDark
    }

    fun applyRemotePanelOptionDelta(
        prefs: KioskPreferences,
        snapshot: HouseControlProtocol.StateSnapshot?,
        presence: PresenceSettings,
        deviceModel: String,
    ) {
        if (snapshot == null || snapshot.wallPanels.isEmpty()) return
        val slug = TabletSensorPublisher.sanitizeDeviceSlug(presence.deviceSlug.ifBlank { deviceModel })
        val remote = snapshot.wallPanels[slug] ?: return
        val cur = prefs.ambient.value
        val next = cur.copy(
            photosAtNight = remote.photosAtNight ?: cur.photosAtNight,
            knockAtNight = remote.knockAtNight ?: cur.knockAtNight,
            reloadAfterHaRestart = remote.reloadAfterRestart ?: cur.reloadAfterHaRestart,
        )
        if (next != cur) {
            prefs.setAmbient(next)
        }
    }

    suspend fun watchHaRestartSettle(
        ha: HaSocket,
        getEnabled: () -> Boolean,
        getUntouchedMs: () -> Long,
        onRefreshed: (() -> Unit)? = null,
    ) {
        var refreshedStartAt = 0L
        while (true) {
            delay(5_000L)
            val nowMs = System.currentTimeMillis()
            val state = CoreWallPanelPolicy.HaRestartSettleState(
                haStartedAtMs = ha.lastHaStartedAtMs.value,
                connectedAtMs = ha.connectedAtMs.value,
                refreshedForStartAtMs = refreshedStartAt,
            )
            if (CoreWallPanelPolicy.shouldSettleRefreshAfterHaRestart(
                    enabled = getEnabled(),
                    state = state,
                    nowMs = nowMs,
                    untouchedMs = getUntouchedMs(),
                )
            ) {
                refreshedStartAt = state.haStartedAtMs
                runCatching { CameraStreamPool.releaseAll() }
                com.houseconsole.core.ha.suspendRunCatching { ha.refreshAfterHaRestart() }
                onRefreshed?.invoke()
            }
        }
    }
}

package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreWallPanelPolicyTest {
    @Test
    fun darknessHysteresisAndExitHoldPreventFalseWakes() {
        var dark = CoreWallPanelPolicy.DarknessEvalState()
        // Drops immediately when <= enterBelow (5 lx)
        dark = CoreWallPanelPolicy.evaluateDarkness(dark, 4.5f, 5f, 10f, 15, nowMs = 1_000L)
        assertTrue(dark.isDark)

        // Null / invalid reading preserves existing dark state
        dark = CoreWallPanelPolicy.evaluateDarkness(dark, null, 5f, 10f, 15, nowMs = 2_000L)
        assertTrue(dark.isDark)

        // Brief flash of bright light (>= 10 lx) starts hold timer without exiting dark
        dark = CoreWallPanelPolicy.evaluateDarkness(dark, 25f, 5f, 10f, 15, nowMs = 10_000L)
        assertTrue(dark.isDark)
        assertEquals(10_000L, dark.brightSinceMs)

        // Still inside 15s hold at 24s
        dark = CoreWallPanelPolicy.evaluateDarkness(dark, 18f, 5f, 10f, 15, nowMs = 24_000L)
        assertTrue(dark.isDark)

        // Exits dark once sustained >= 15s (at 25s)
        dark = CoreWallPanelPolicy.evaluateDarkness(dark, 18f, 5f, 10f, 15, nowMs = 25_000L)
        assertFalse(dark.isDark)
    }

    @Test
    fun nightWindowModeIdleGuardsKnockAndRestartSettle() {
        assertEquals(CoreWallPanelPolicy.MODE_DAY, CoreWallPanelPolicy.resolveTimeBand(12))
        assertEquals(CoreWallPanelPolicy.MODE_EVENING, CoreWallPanelPolicy.resolveTimeBand(22))

        // Unset window allows night at noon (cinema / blackout room)
        assertTrue(CoreWallPanelPolicy.isNightWindowAllowed(hour = 13, notBeforeHour = -1, endsByHour = -1))
        assertFalse(CoreWallPanelPolicy.isNightWindowAllowed(hour = 13, notBeforeHour = 20, endsByHour = 7))
        assertTrue(CoreWallPanelPolicy.isNightWindowAllowed(hour = 22, notBeforeHour = 20, endsByHour = 7))

        assertTrue(CoreWallPanelPolicy.isHouseNightStateActive("armed_night"))
        assertFalse(CoreWallPanelPolicy.isHouseNightStateActive("armed_away"))

        // Enters night only after untouched dwell unless house_night override is on
        assertEquals(
            CoreWallPanelPolicy.MODE_EVENING,
            CoreWallPanelPolicy.evaluatePanelMode("evening", nightEnabled = true, nightWindowAllowed = true, wasNight = false, isDark = true, untouchedMs = 5_000L, untouchedWaitMs = 30_000L, houseNightActive = false),
        )
        assertEquals(
            CoreWallPanelPolicy.MODE_NIGHT,
            CoreWallPanelPolicy.evaluatePanelMode("evening", nightEnabled = true, nightWindowAllowed = true, wasNight = false, isDark = true, untouchedMs = 30_000L, untouchedWaitMs = 30_000L, houseNightActive = false),
        )
        assertEquals(
            CoreWallPanelPolicy.MODE_NIGHT,
            CoreWallPanelPolicy.evaluatePanelMode("day", nightEnabled = true, nightWindowAllowed = true, wasNight = false, isDark = false, untouchedMs = 0L, untouchedWaitMs = 30_000L, houseNightActive = true),
        )

        // Leave-alone views never close on idle timeout; view dwell blocks premature return
        assertEquals(
            CoreWallPanelPolicy.IdleAction.NONE,
            CoreWallPanelPolicy.evaluateIdleAction("night", false, false, true, false, onLeaveAloneScreen = true, untouchedMs = 999_000L, viewAgeMs = 999_000L, ambientTimeoutMs = 30_000L, returnHomeTimeoutMs = 60_000L),
        )
        assertEquals(
            CoreWallPanelPolicy.IdleAction.NONE,
            CoreWallPanelPolicy.evaluateIdleAction("day", false, false, false, false, onLeaveAloneScreen = false, untouchedMs = 120_000L, viewAgeMs = 10_000L, ambientTimeoutMs = 0L, returnHomeTimeoutMs = 60_000L),
        )
        assertEquals(
            CoreWallPanelPolicy.IdleAction.RETURN_HOME_IDLE,
            CoreWallPanelPolicy.evaluateIdleAction("day", false, false, false, false, onLeaveAloneScreen = false, untouchedMs = 120_000L, viewAgeMs = 120_000L, ambientTimeoutMs = 0L, returnHomeTimeoutMs = 60_000L),
        )
        assertEquals(
            CoreWallPanelPolicy.IdleAction.RETURN_HOME_EXIT_NIGHT,
            CoreWallPanelPolicy.evaluateIdleAction("day", wasNightMode = true, inAutoAmbient = true, ambientAllowedNow = true, isHomeTab = true, onLeaveAloneScreen = false, untouchedMs = 0L, viewAgeMs = 0L, ambientTimeoutMs = 30_000L, returnHomeTimeoutMs = 0L),
        )

        // Doorbell knock in Night mode requires knockAtNight=true
        assertFalse(CoreWallPanelPolicy.shouldPlayDoorbellKnock(globalRingSound = true, quietHourOrNap = false, whisperNightMode = false, panelInNightMode = true, knockAtNight = false))
        assertTrue(CoreWallPanelPolicy.shouldPlayDoorbellKnock(globalRingSound = true, quietHourOrNap = false, whisperNightMode = false, panelInNightMode = true, knockAtNight = true))

        // HA restart settle waits >=60s after start, >=10s after connect, >=5s untouched, fires once
        val st = CoreWallPanelPolicy.HaRestartSettleState(haStartedAtMs = 1_000L, connectedAtMs = 55_000L)
        assertFalse(CoreWallPanelPolicy.shouldSettleRefreshAfterHaRestart(true, st, nowMs = 62_000L, untouchedMs = 10_000L))
        assertTrue(CoreWallPanelPolicy.shouldSettleRefreshAfterHaRestart(true, st, nowMs = 66_000L, untouchedMs = 10_000L))
        assertFalse(CoreWallPanelPolicy.shouldSettleRefreshAfterHaRestart(true, st.copy(refreshedForStartAtMs = 1_000L), nowMs = 90_000L, untouchedMs = 10_000L))

        val delta = HouseControlProtocol.parseDeltaEvent(
            Json.parseToJsonElement(
                """
                {
                  "version": 5,
                  "updated_at_ms": 5000,
                  "changed": ["wall_panels"],
                  "wall_panels": {
                    "hallway": {
                      "slug": "hallway",
                      "name": "Hallway",
                      "mode": "night",
                      "dark": true,
                      "photos_at_night": false,
                      "knock_at_night": true,
                      "reload_after_restart": true,
                      "updated_at_ms": 5000
                    }
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(true, delta.wallPanels?.get("hallway")?.knockAtNight)
        val snap = HouseControlProtocol.applyDelta(HouseControlProtocol.StateSnapshot(), delta)
        assertEquals("night", snap.wallPanels["hallway"]?.mode)
    }

    @Test
    fun autoAmbientAllowedAndStayAwakeMusicRespectsAutoNowPlaying() {
        assertTrue(
            CoreWallPanelPolicy.shouldAllowAutoAmbient(
                isAmbientCapableDisplay = true,
                ambientEnabled = true,
                hasAnyAmbientMode = true,
            ),
        )
        assertFalse(
            CoreWallPanelPolicy.shouldAllowAutoAmbient(
                isAmbientCapableDisplay = false,
                ambientEnabled = true,
                hasAnyAmbientMode = true,
            ),
        )
        assertFalse(
            CoreWallPanelPolicy.shouldAllowAutoAmbient(
                isAmbientCapableDisplay = true,
                ambientEnabled = false,
                hasAnyAmbientMode = true,
            ),
        )
        assertFalse(
            CoreWallPanelPolicy.shouldAllowAutoAmbient(
                isAmbientCapableDisplay = true,
                ambientEnabled = true,
                hasAnyAmbientMode = false,
            ),
        )

        // Legacy contradictory defaults (stayAwakeOnMusic=true AND autoNowPlaying=true) must not block Ambient
        assertFalse(
            CoreWallPanelPolicy.shouldStayAwakeForMusic(
                stayAwakeOnMusic = true,
                autoNowPlaying = true,
                anyMusicPlaying = true,
            ),
        )
        assertTrue(
            CoreWallPanelPolicy.shouldStayAwakeForMusic(
                stayAwakeOnMusic = true,
                autoNowPlaying = false,
                anyMusicPlaying = true,
            ),
        )
        assertFalse(
            CoreWallPanelPolicy.shouldStayAwakeForMusic(
                stayAwakeOnMusic = true,
                autoNowPlaying = false,
                anyMusicPlaying = false,
            ),
        )
        assertFalse(
            CoreWallPanelPolicy.shouldStayAwakeForMusic(
                stayAwakeOnMusic = false,
                autoNowPlaying = false,
                anyMusicPlaying = true,
            ),
        )
    }
}

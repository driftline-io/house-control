package com.houseconsole.app

import com.houseconsole.app.audio.SpeakerAnnouncementCoordinator
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.ConsoleNavController
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.HaUnitSystem
import com.houseconsole.app.core.HousePromise
import com.houseconsole.app.core.HouseholdAutomationCoordinator
import com.houseconsole.app.core.PersonRole
import com.houseconsole.app.core.ResolvedUnitPrefs
import com.houseconsole.app.core.RoomHold
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.core.UserAccessPolicy
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.kiosk.BackgroundLoopPolicy
import com.houseconsole.app.kiosk.BoundedKeySet
import com.houseconsole.app.kiosk.BoundedTimestampMap
import com.houseconsole.app.ui.Tab
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class Wave3FixesTest {
    @Test
    fun boundedKeySetAndTimestampMapEvictOldEntries() {
        val keys = BoundedKeySet(maxSize = 3)
        assertTrue(keys.add("k1"))
        assertTrue(keys.add("k2"))
        assertTrue(keys.add("k3"))
        assertFalse(keys.add("k2"))
        assertTrue(keys.add("k4"))
        assertEquals(3, keys.size())
        assertFalse("k1" in keys)
        assertTrue("k4" in keys)

        val map = BoundedTimestampMap(maxSize = 2, maxAgeMs = 1_000L)
        assertEquals(0L, map.recordOrElapsedMs("a", active = true, fallbackStartMs = 100L, nowMs = 100L))
        assertEquals(500L, map.recordOrElapsedMs("a", active = true, fallbackStartMs = 100L, nowMs = 600L))
        map.recordOrElapsedMs("b", active = true, fallbackStartMs = 500L, nowMs = 700L)
        // Fresh FIFO eviction when maxSize reached within maxAgeMs -> oldest ("a") evicted, keeping ("b", "c")
        map.recordOrElapsedMs("c", active = true, fallbackStartMs = 750L, nowMs = 800L)
        assertEquals(2, map.size())
        // Relative to nowMs = 2000L, both "b" (500) and "c" (750) exceed maxAgeMs = 1000L -> pruned before adding "d"
        map.recordOrElapsedMs("d", active = true, fallbackStartMs = 1900L, nowMs = 2_000L)
        assertEquals(1, map.size())
        assertEquals(0L, map.recordOrElapsedMs("d", active = false, fallbackStartMs = 1900L, nowMs = 2_100L))
        assertEquals(0, map.size())
    }

    @Test
    fun backgroundLoopPolicyGatesIdlePhoneLoops() {
        assertFalse(BackgroundLoopPolicy.shouldRunTabletSensors(presenceEnabled = false, publishHaSensors = true, isWallMode = false))
        assertTrue(BackgroundLoopPolicy.shouldRunTabletSensors(presenceEnabled = true, publishHaSensors = false, isWallMode = true))
        assertTrue(BackgroundLoopPolicy.shouldRunTabletSensors(presenceEnabled = true, publishHaSensors = true, isWallMode = false))

        assertFalse(BackgroundLoopPolicy.shouldRunNxtpaperBridge(isSupportedDevice = false, isWallMode = true, isUiForeground = true))
        assertFalse(BackgroundLoopPolicy.shouldRunNxtpaperBridge(isSupportedDevice = true, isWallMode = false, isUiForeground = false))
        assertTrue(BackgroundLoopPolicy.shouldRunNxtpaperBridge(isSupportedDevice = true, isWallMode = false, isUiForeground = true))

        assertFalse(BackgroundLoopPolicy.shouldEvaluateFamilyAlerts(isOnline = true, hasAlertRules = false, hasLocatorTracking = false))
        assertTrue(BackgroundLoopPolicy.shouldEvaluateFamilyAlerts(isOnline = true, hasAlertRules = true, hasLocatorTracking = false))

        assertFalse(BackgroundLoopPolicy.shouldRunAssistantTick(isWallMode = false, brainEnabled = false, isUiForeground = false))
        assertTrue(BackgroundLoopPolicy.shouldRunAssistantTick(isWallMode = false, brainEnabled = false, isUiForeground = true))
        assertTrue(BackgroundLoopPolicy.shouldRunAssistantTick(isWallMode = true, brainEnabled = false, isUiForeground = false))
    }

    @Test
    fun consoleNavControllerRespectsPolicyAndBackStack() {
        val nav = ConsoleNavController(maxHistorySize = 5)
        var tab = Tab.Overview
        var settingsOpen = false
        var settingsCat = "hub"
        val allowed = setOf(Tab.Overview, Tab.Areas, Tab.Family)

        nav.navigateTo(
            currentTab = tab,
            currentSettingsOpen = settingsOpen,
            newTab = Tab.Areas,
            newArea = "kitchen",
            allowedTabSet = allowed,
            fallbackTab = Tab.Overview,
            policy = null,
        ) { nextTab, nextSettings, _ ->
            tab = nextTab
            settingsOpen = nextSettings
        }
        assertEquals(Tab.Areas, tab)
        assertEquals("kitchen", nav.openArea)
        assertEquals(1, nav.stack.size)

        // Blocked tab should be ignored
        nav.navigateTo(
            currentTab = tab,
            currentSettingsOpen = settingsOpen,
            newTab = Tab.Security,
            allowedTabSet = allowed,
            fallbackTab = Tab.Overview,
            policy = UserAccessPolicy(userId = "u1", allowedTabs = listOf("Overview", "Areas", "Lights")),
        ) { nextTab, nextSettings, _ ->
            tab = nextTab
            settingsOpen = nextSettings
        }
        assertEquals(Tab.Areas, tab)

        nav.navigateBack(
            currentSettingsOpen = settingsOpen,
            currentSettingsCategory = settingsCat,
            allowedTabSet = allowed,
            fallbackTab = Tab.Overview,
            policy = null,
            onCloseSettingsSubpage = { settingsCat = "hub" },
        ) { nextTab, nextSettings ->
            tab = nextTab
            settingsOpen = nextSettings
        }
        assertEquals(Tab.Overview, tab)
        assertNull(nav.openArea)
    }

    @Test
    fun speakerCoordinatorPreservesOriginalVolumeAcrossOverlap() = runBlocking {
        val coord = SpeakerAnnouncementCoordinator()
        val restored = mutableListOf<Pair<Long, Map<String, SpeakerAnnouncementCoordinator.SpeakerSnapshot>>>()

        // First announcement captures pre-duck volume 0.35 while playing
        val (gen1, snap1) = coord.begin(listOf("media_player.living_room")) {
            SpeakerAnnouncementCoordinator.SpeakerSnapshot(wasPlaying = true, prevVol = 0.35f)
        }
        assertEquals(0.35f, snap1["media_player.living_room"]?.prevVol)
        val job1 = coord.scheduleRestore(this, gen1, listOf("media_player.living_room"), delayMs = 60L) {
            restored += gen1 to it
        }

        // Overlapping second announcement while speaker is ducked to 0.80 must still preserve 0.35!
        val (gen2, snap2) = coord.begin(listOf("media_player.living_room")) {
            SpeakerAnnouncementCoordinator.SpeakerSnapshot(wasPlaying = false, prevVol = 0.80f)
        }
        assertTrue(job1?.isCancelled == true)
        assertEquals(0.35f, snap2["media_player.living_room"]?.prevVol)
        assertTrue(snap2["media_player.living_room"]?.wasPlaying == true)
        val job2 = coord.scheduleRestore(this, gen2, listOf("media_player.living_room"), delayMs = 20L) {
            restored += gen2 to it
        }

        job2?.join()
        assertEquals(1, restored.size)
        assertEquals(gen2, restored.first().first)
        assertEquals(0.35f, restored.first().second["media_player.living_room"]?.prevVol)
    }

    @Test
    fun householdAutomationCoordinatorRunsHoldAndSkipsPromiseWhenHaBrainOwnsIt() = runBlocking {
        val executedCalls = mutableListOf<String>()
        val syncedConfigs = mutableListOf<EntityConfig>()
        val promise = HousePromise(
            id = "p1",
            label = "Porch off",
            entityId = "light.porch",
            domain = "light",
            service = "turn_off",
            triggerKind = "at_time",
            triggerAtMs = 500L,
        )
        val expiredHold = RoomHold(
            areaId = "kitchen",
            areaName = "Kitchen",
            automationIds = listOf("automation.kitchen_motion"),
            untilMs = 900L,
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                promises = listOf(promise),
                roomHolds = listOf(expiredHold),
            ),
        )
        val ents = mapOf(
            "light.porch" to Entity("light.porch", "on", JsonObject(emptyMap()), 0.0),
            "automation.kitchen_motion" to Entity("automation.kitchen_motion", "off", JsonObject(emptyMap()), 0.0),
        )
        val callbacks = HouseholdAutomationCoordinator.CycleCallbacks(
            saveAndSyncEntityConfig = { syncedConfigs += it },
            executeServiceCalls = { calls -> calls.forEach { executedCalls += "${it.domain}.${it.service}:${it.entityId}" } },
            callService = { d, s, ids -> ids.forEach { executedCalls += "$d.$s:$it" } },
            callServiceRaw = { d, s, eid, _ -> executedCalls += "$d.$s:$eid" },
            recordAction = { _, _, _, _, _, _, _, _ -> },
            evaluateExpiredClimateOverrides = { _ -> },
            postAlertNotification = { _, _ -> },
            updatePhoneLiveProgress = { _, _, _, _ -> },
        )

        HouseholdAutomationCoordinator.runForegroundCycle(
            config = cfg,
            entities = ents,
            areas = listOf(Area("kitchen", "Kitchen", floor = null)),
            areaOf = mapOf("automation.kitchen_motion" to "kitchen"),
            homeZone = ZoneOffset.UTC,
            unitSystemIsFahrenheit = false,
            unitPrefs = ResolvedUnitPrefs.resolve(cfg, HaUnitSystem.METRIC),
            useHaBrain = true,
            isTabletMode = false,
            localBrainActive = false,
            homeName = "Oakridge House",
            firedLivingGuardKeys = BoundedKeySet(64),
            autoAppliedTariffWindows = BoundedKeySet(32),
            movieChoreoTracker = ChoreographyEngine.MovieChoreographyTracker(),
            callbacks = callbacks,
            nowMs = 1_000L,
        )

        // Room Hold MUST still resume even when HA Brain owns Promises!
        assertTrue("automation.turn_on:automation.kitchen_motion" in executedCalls)
        assertFalse("light.turn_off:light.porch" in executedCalls)
        assertTrue(syncedConfigs.last().roomHolds.isEmpty())
    }
}

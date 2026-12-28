package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EnergyNow
import com.houseconsole.app.core.EntityAutoDetector
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.FamilyLocatorConfig
import com.houseconsole.app.core.FloorplanLayoutEngine
import com.houseconsole.app.core.HouseIntelligence
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.HouseholdMagic
import com.houseconsole.app.core.HouseholdBaton
import com.houseconsole.app.core.ApplianceClaim
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.PersonRole
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.core.VirtualThermostatConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.AreaSummary
import com.houseconsole.app.ui.DEFAULT_HIDDEN_OVERVIEW_CARDS
import com.houseconsole.app.ui.DEFAULT_OVERVIEW_CARDS
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyAndTruthFixesTest {

    private fun ent(
        id: String,
        state: String,
        attrs: Map<String, String> = emptyMap(),
        lastChanged: Double = 1_750_000_000.0,
    ): Entity = Entity(
        id = id,
        state = state,
        attrs = JsonObject(attrs.mapValues { JsonPrimitive(it.value) }),
        lastChanged = lastChanged,
    )

    @Test
    fun `1_fire_smoke_takes_priority_over_water_leak`() {
        val leak = ent("binary_sensor.aa_kitchen_leak", "on", mapOf("device_class" to "moisture", "friendly_name" to "Kitchen Leak"))
        val smoke = ent("binary_sensor.zz_hall_smoke", "on", mapOf("device_class" to "smoke", "friendly_name" to "Hall Smoke"))
        val em = HouseholdMagic.detectEmergency(
            entities = mapOf(leak.id to leak, smoke.id to smoke),
            config = AppConfig(),
            areas = emptyList(),
            areaOf = emptyMap(),
        )
        assertNotNull(em)
        assertEquals("fire", em!!.kind)
        assertTrue(em.detail.contains("Kitchen Leak"))
    }

    @Test
    fun `1_emergency_push_data_sets_critical_priority`() {
        val data = SafetyAndTruthHelpers.emergencyPushData("emergency:smoke:1", isEmergency = true)
        assertEquals("high", (data["priority"] as JsonPrimitive).content)
        assertEquals("alarm_stream", (data["channel"] as JsonPrimitive).content)
    }

    @Test
    fun `3_house_sweep_locks_all_non_ev_locks`() {
        val front = ent("lock.front_door", "unlocked", mapOf("friendly_name" to "Front Door"))
        val back = ent("lock.back_door", "unlocked", mapOf("friendly_name" to "Back Door"))
        val cfg = AppConfig()
        val (_, calls) = HouseIntelligence.buildHouseSweepCalls(
            entities = mapOf(front.id to front, back.id to back),
            config = cfg,
            lightIds = emptyList(),
        )
        assertEquals(setOf("lock.front_door", "lock.back_door"), calls.map { it.entityId }.toSet())
    }

    @Test
    fun `6_virtual_thermostat_turns_heater_off_when_sensor_unavailable_or_max_run`() {
        val vt = VirtualThermostatConfig(
            id = "vt1",
            name = "Nursery Heater",
            switchEntityId = "switch.nursery_heater",
            tempSensorEntityId = "sensor.nursery_temp",
            targetTempC = 21.0,
            enabled = true,
        )
        val swOn = ent("switch.nursery_heater", "on", lastChanged = 1_700_000_000.0)
        val deadSensor = ent("sensor.nursery_temp", "unavailable")
        val resDead = HousingModesEngine.evaluateVirtualThermostats(
            listOf(vt),
            mapOf(swOn.id to swOn, deadSensor.id to deadSensor),
            nowMs = 1_700_000_100_000L,
        ).single()
        assertEquals(false, resDead.desiredSwitchOn)
        assertEquals("turn_off", resDead.pendingCall?.service)

        val liveSensor = ent("sensor.nursery_temp", "18.0")
        val resMaxRun = HousingModesEngine.evaluateVirtualThermostats(
            listOf(vt),
            mapOf(swOn.id to swOn, liveSensor.id to liveSensor),
            nowMs = (1_700_000_000.0 * 1000.0).toLong() + 4L * 3_600_000L,
        ).single()
        assertEquals(false, resMaxRun.desiredSwitchOn)
        assertEquals("turn_off", resMaxRun.pendingCall?.service)
    }

    @Test
    fun `7_external_map_lookups_off_by_default_and_untagged_adult_can_pause_location`() {
        assertFalse(FamilyLocatorConfig().externalMapLookupsEnabled)
        assertTrue(UserAccessControl.canPauseLocation(isAdmin = false, personRole = PersonRole.UNSPECIFIED))
        assertFalse(UserAccessControl.canPauseLocation(isAdmin = false, personRole = PersonRole.CHILD))
    }

    @Test
    fun `9_energy_now_does_not_report_100_percent_when_readings_missing`() {
        val emptyEnergy = EnergyNow(e = emptyMap(), config = AppConfig())
        assertNull(emptyEnergy.liveSelfPowered)
    }

    @Test
    fun `10_floorplan_replay_never_invents_cosine_or_hash_activity`() {
        val area = Area(id = "kid_room", name = "Kid Room", floor = "Upstairs", floorLevel = 1)
        val summary = AreaSummary(
            area = area,
            lights = 1,
            lightsOn = 0,
            temp = 20.0,
            covers = 0,
            coversOpen = 0,
            lightIds = listOf("light.kid_room"),
        )
        val floorsLive = FloorplanLayoutEngine.buildFloorplans(
            summaries = listOf(summary),
            config = AppConfig(),
            entities = emptyMap<String, Entity>(),
            areas = listOf(area),
            areaOf = mapOf("light.kid_room" to "kid_room"),
            hoursAgo = 0,
        )
        val floorsPast = FloorplanLayoutEngine.buildFloorplans(
            summaries = listOf(summary),
            config = AppConfig(),
            entities = emptyMap<String, Entity>(),
            areas = listOf(area),
            areaOf = mapOf("light.kid_room" to "kid_room"),
            hoursAgo = 6,
        )
        val r0 = floorsLive.single().blocks.single()
        val r6 = floorsPast.single().blocks.single()
        assertEquals(r0.occupied, r6.occupied)
        assertEquals(r0.badgeText, r6.badgeText)
    }

    @Test
    fun `11_stale_doorbell_press_ignored_and_ev_detector_ignores_seven`() {
        val nowMs = 1_750_000_000_000L
        val oldBell = ent("event.front_doorbell", "2026-12-27T01:00:00Z", lastChanged = (nowMs / 1000.0) - 600.0)
        assertNull(EntityResolver.doorbellChimeState(AppConfig(), mapOf(oldBell.id to oldBell), nowMs = nowMs))

        val freshBell = ent("event.front_doorbell", "2026-12-27T05:00:00Z", lastChanged = (nowMs / 1000.0) - 5.0)
        assertNotNull(EntityResolver.doorbellChimeState(AppConfig(), mapOf(freshBell.id to freshBell), nowMs = nowMs))

        val levelSensor = ent("sensor.front_door_seven_battery", "85", mapOf("device_class" to "battery"))
        val detected = EntityAutoDetector.detect(AppConfig().entities, mapOf(levelSensor.id to levelSensor))
        assertTrue(detected.config.resolvedEvs().isEmpty())
    }

    @Test
    fun `19_family_front_page_cards_visible_and_prioritized_on_new_install`() {
        assertFalse("agenda" in DEFAULT_HIDDEN_OVERVIEW_CARDS)
        assertFalse("kid_routines" in DEFAULT_HIDDEN_OVERVIEW_CARDS)
        assertFalse("fridge_board" in DEFAULT_HIDDEN_OVERVIEW_CARDS)
        assertFalse("notes" in DEFAULT_HIDDEN_OVERVIEW_CARDS)
        val topKeys = DEFAULT_OVERVIEW_CARDS.take(4).map { it.key }
        assertEquals(listOf("agenda", "kid_routines", "fridge_board", "notes"), topKeys)
    }

    @Test
    fun `22_to_30_part_d_features_work_cleanly`() {
        // #22 Someone is coming
        val reply = HouseholdDFeatures.buildComingReply("Alex")
        assertEquals("I'm coming — Alex", reply)

        // #23 Why did this happen?
        val lock = ent("lock.front_door", "unlocked", mapOf("friendly_name" to "Front Door"))
        val flow = HouseFlow("f1", "Evening Rule", enabled = true, triggerKind = "sunset", actionKind = "unlock", actionEntityId = "lock.front_door")
        val exp = HouseholdDFeatures.explainEntityState("lock.front_door", mapOf(lock.id to lock), emptyList(), listOf(flow))
        assertTrue(exp.summary.contains("Front Door"))

        // #24 Double-dose warning within 4h
        val nowMs = 1_750_000_000_000L
        val baton = HouseholdBaton(id = "meds", title = "Daily Meds", doneBy = "Sam", doneAtMs = nowMs - 30 * 60_000L)
        val warn = HouseholdDFeatures.evaluateDoubleDose(baton, nowMs)
        assertNotNull(warn)
        assertEquals("Sam", warn!!.lastActor)
        assertEquals(30, warn.minutesAgo)

        // #25 Washing claim suppression
        val claims = listOf(ApplianceClaim(entityId = "sensor.washer_power", applianceName = "Washer", claimedBy = "Luke", claimedAtMs = nowMs - 10 * 60_000L))
        assertTrue(HouseholdDFeatures.shouldSuppressApplianceAlert("sensor.washer_power", claims, nowMs))
        assertFalse(HouseholdDFeatures.shouldSuppressApplianceAlert("sensor.dryer_power", claims, nowMs))

        // #26 True rewind from real HA history
        val hist = mapOf(
            "light.kitchen" to listOf(HouseholdDFeatures.HistoryPoint(nowMs - 7_200_000L, "on")),
            "sensor.kitchen_temp" to listOf(HouseholdDFeatures.HistoryPoint(nowMs - 7_200_000L, "22.5")),
        )
        val snap = HouseholdDFeatures.sampleAreaFromHistory("kitchen", nowMs - 3_600_000L, hist, mapOf("light.kitchen" to "kitchen", "sensor.kitchen_temp" to "kitchen"))
        assertEquals(1, snap.lightsOn)
        assertEquals(22.5, snap.tempC!!, 0.01)

        // #27 Who can see me
        val p1 = ent("person.alex", "home", mapOf("friendly_name" to "Alex", "source" to "device_tracker.alex"))
        val p2 = ent("person.sam", "home", mapOf("friendly_name" to "Sam", "source" to "device_tracker.sam"))
        val priv = HouseholdDFeatures.buildPrivacySummary(AppConfig(), mapOf(p1.id to p1, p2.id to p2), selfPersonId = "person.alex", nowMs = nowMs)
        assertEquals(listOf("Sam"), priv.locationSharedWith)
        assertFalse(priv.externalMapLookupsOn)

        // #30 Small wall moments (welcome home)
        val arrived = ent("person.alex", "home", mapOf("friendly_name" to "Alex", "source" to "device_tracker.alex"), lastChanged = (nowMs / 1000.0) - 60.0)
        val moments = HouseholdDFeatures.evaluateWallMoments(mapOf(arrived.id to arrived), AppConfig(), nowMs = nowMs, hourOfDay = 14)
        assertTrue(moments.any { it.title.contains("Welcome home, Alex") })

        // #31 Dual-mode HA Brain handoff
        assertTrue(SafetyAndTruthHelpers.shouldUseHaBrain(haBrainPresent = true, preferHaBrain = true))
        assertFalse(SafetyAndTruthHelpers.shouldUseHaBrain(haBrainPresent = false, preferHaBrain = true))
        assertFalse(SafetyAndTruthHelpers.shouldUseHaBrain(haBrainPresent = true, preferHaBrain = false))
        val ack = SafetyAndTruthHelpers.haBrainAckBatonPayload("meds", "Daily Meds", true, "Sam")
        assertEquals("meds", (ack["baton_id"] as JsonPrimitive).content)
    }

    @Test
    fun `wave1_ha_brain_sync_security_cgnat_guest_offline_lock_and_senior_decouple`() {
        // Track 1: HA Brain payloads for promises, thermostats & appliance claim
        val promisePayload = SafetyAndTruthHelpers.haBrainSyncPromisesPayload(
            listOf(
                com.houseconsole.app.core.HousePromise(
                    id = "p1",
                    label = "Off porch",
                    entityId = "light.porch",
                    domain = "light",
                    service = "turn_off",
                    triggerKind = "at_time",
                    triggerAtMs = 1_750_000_999_000L,
                ),
            ),
        )
        assertTrue(promisePayload.toString().contains("\"entityId\":\"light.porch\""))
        val vtPayload = SafetyAndTruthHelpers.haBrainSyncThermostatsPayload(
            listOf(VirtualThermostatConfig(id = "vt1", name = "Heater", switchEntityId = "switch.heater", tempSensorEntityId = "sensor.temp")),
        )
        assertTrue(vtPayload.toString().contains("\"switchEntityId\":\"switch.heater\""))

        // Track 2: GuestPassEngine blank userId matches user name lookup + offline lock flagged
        val pass = com.houseconsole.app.core.GuestPassEngine.createScopedGuestPolicy(
            userId = "",
            displayName = "Weekend Guest",
            allowedAreaIds = listOf("guest_room"),
            entities = emptyMap(),
            areaOf = emptyMap(),
        )
        assertEquals("", pass.userId)
        val offlineLock = ent("lock.back_door", "unavailable", mapOf("friendly_name" to "Back Door"))
        val pf = HouseholdLivingEngine.evaluatePreFlightCheck(AppConfig(), mapOf(offlineLock.id to offlineLock))
        assertTrue(pf.items.any { it.id == "pf_locks_offline" && it.title.contains("unreachable") })

        // Track 3: uiMode="senior" without access rules is NOT an access restriction & retry merges cleanly
        val seniorOnly = com.houseconsole.app.core.UserAccessPolicy(
            userId = "u_grandma",
            displayName = "Grandma",
            enabled = true,
            uiMode = AppConfig.UI_MODE_SENIOR,
        )
        assertTrue(UserAccessControl.hasAnyRestriction(seniorOnly))
        assertFalse(UserAccessControl.hasAccessRestrictions(seniorOnly))
        assertEquals("000", SafetyAndTruthHelpers.emergencyDialNumber("AU"))
        assertEquals("911", SafetyAndTruthHelpers.emergencyDialNumber("US"))
        val merged = SafetyAndTruthHelpers.mergeSweepRetry(
            SafetyAndTruthHelpers.SweepReceipt("Goodnight", "22:00", listOf("Porch turned off 22:00"), emptyList()),
            SafetyAndTruthHelpers.SweepReceipt("Goodnight Retry", "22:01", listOf("Front Door locked 22:01"), emptyList()),
        )
        assertEquals("Goodnight", merged.title)
        assertEquals(2, merged.succeeded.size)

        // Track 5: CGNAT excluded from isLocalAddress, restricted REST/image guards, canPauseLocation
        assertFalse(com.houseconsole.app.core.Endpoints.isLocalAddress("http://100.64.10.2:8123"))
        assertTrue(com.houseconsole.app.core.Endpoints.isLocalAddress("http://192.168.1.10:8123"))
        assertFalse(UserAccessControl.canPauseLocation(isAdmin = false, personRole = PersonRole.UNSPECIFIED, hasActiveRestriction = true))
        assertFalse(UserAccessControl.canPauseLocation(isAdmin = false, personRole = PersonRole.UNSPECIFIED, isGuest = true))
        SafetyAndTruthHelpers.validateRestrictedHaRestPath("calendars/calendar.family")
        var blockedRest = false
        try {
            SafetyAndTruthHelpers.validateRestrictedHaRestPath("states")
        } catch (_: SecurityException) {
            blockedRest = true
        }
        assertTrue(blockedRest)
        var blockedLocalImg = false
        try {
            SafetyAndTruthHelpers.checkRestrictedHaImagePath("/local/secret.png", sameOrigin = true) {}
        } catch (_: SecurityException) {
            blockedLocalImg = true
        }
        assertTrue(blockedLocalImg)
    }

    @Test
    fun `expired_guest_pass_denies_tabs_subviews_and_entities`() {
        val expiredPolicy = UserAccessControl.resolveActivePolicy(
            userId = "u_guest",
            userName = "Guest",
            isAdmin = false,
            policies = listOf(
                com.houseconsole.app.core.UserAccessPolicy(
                    userId = "u_guest",
                    displayName = "Guest",
                    enabled = true,
                    allowedTabs = listOf("Overview", "Lights"),
                    allowedAreaIds = listOf("living"),
                    expiresAtMs = 1_000L,
                ),
            ),
            nowMs = 2_000L,
        )
        assertNotNull(expiredPolicy)
        assertTrue(UserAccessControl.isExpiredPolicy(expiredPolicy))
        assertTrue(UserAccessControl.allowedTabs(expiredPolicy).isEmpty())
        assertTrue(UserAccessControl.allowedSubViews(expiredPolicy).isEmpty())
        assertEquals(com.houseconsole.app.ui.Tab.Overview, UserAccessControl.fallbackTab(expiredPolicy))
        val sampleLight = ent("light.living", "on")
        assertFalse(UserAccessControl.isEntityAllowed(sampleLight, mapOf("light.living" to "living"), expiredPolicy))
    }
}

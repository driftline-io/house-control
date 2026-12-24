package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class HouseholdLivingAndModesTest {

    private fun ent(
        id: String,
        state: String,
        name: String = id.substringAfter('.').replace('_', ' '),
        attrs: Map<String, JsonPrimitive> = emptyMap(),
        lastChangedSec: Double = 1_700_000_000.0,
    ): Entity {
        val map = buildMap<String, kotlinx.serialization.json.JsonElement> {
            put("friendly_name", JsonPrimitive(name))
            putAll(attrs)
        }
        return Entity(id = id, state = state, attrs = JsonObject(map), lastChanged = lastChangedSec)
    }

    @Test
    fun legacyJsonBackwardsCompatibilityDecodesCleanly() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val legacyCfg = json.decodeFromString<AppConfig>("""{"homeName":"Old Home","haLocalUrl":"http://192.168.1.5:8123"}""")
        assertEquals(AppConfig.UI_MODE_STANDARD, legacyCfg.uiMode)
        assertTrue(legacyCfg.savedHomes.isEmpty())
        assertTrue(legacyCfg.entities.batons.batons.isEmpty())
        assertFalse(legacyCfg.entities.petGuardian.enabled)
        assertFalse(legacyCfg.entities.guestStay.enabled)

        val legacyPol = json.decodeFromString<UserAccessPolicy>("""{"userId":"u1","displayName":"Kid"}""")
        assertEquals("", legacyPol.uiMode)
        assertFalse(legacyPol.hideExactGps)
    }

    @Test
    fun passTheBatonResetToggleOverdueAndSnooze() {
        val zone = ZoneOffset.UTC
        val nowMs = ZonedDateTime.of(2026, 6, 15, 19, 30, 0, 0, zone).toInstant().toEpochMilli()
        val feedPets = HouseholdBaton(
            id = "feed_pets",
            title = "Feed Pets",
            resetSchedule = "twice_daily",
            resetHour = 5,
            secondResetHour = 17,
            nudgeAfterHour = 19,
        )
        val cfg = AppConfig(entities = EntityConfig(batons = BatonConfig(batons = listOf(feedPets))))

        // Before completion at 19:30 -> overdue (past nudgeAfterHour=19)
        val initial = HouseholdLivingEngine.evaluateBatons(cfg, emptyMap(), nowMs, zone)
        assertEquals(1, initial.size)
        assertFalse(initial[0].isDone)
        assertTrue(initial[0].isOverdue)

        // Toggle done -> marked done by actor, no longer overdue
        val toggled = HouseholdLivingEngine.toggleBaton(feedPets, currentlyDone = false, actorName = "Alex", nowMs = nowMs)
        val afterCfg = AppConfig(entities = EntityConfig(batons = BatonConfig(batons = listOf(toggled))))
        val after = HouseholdLivingEngine.evaluateBatons(afterCfg, emptyMap(), nowMs + 60_000L, zone)
        assertTrue(after[0].isDone)
        assertFalse(after[0].isOverdue)

        // Snooze suppresses overdue nudges
        val snoozedCfg = AppConfig(
            entities = EntityConfig(
                batons = BatonConfig(batons = listOf(feedPets), nudgesSnoozedUntilMs = nowMs + 3_600_000L),
            ),
        )
        val snoozed = HouseholdLivingEngine.evaluateBatons(snoozedCfg, emptyMap(), nowMs, zone)
        assertFalse(snoozed[0].isOverdue)
    }

    @Test
    fun preFlightDetectsExceptionsAndRespectsPetAndGuestGuardrails() {
        val nowMs = 1_700_000_000_000L
        val entities = mapOf(
            "lock.front_door" to ent("lock.front_door", "unlocked", "Front Door"),
            "cover.garage_door" to ent("cover.garage_door", "open", "Garage Door", mapOf("device_class" to JsonPrimitive("garage"))),
            "light.kitchen" to ent("light.kitchen", "on", "Kitchen"),
            "climate.living" to ent("climate.living", "cool", "Living AC"),
            "person.alex" to ent("person.alex", "not_home", "Alex"),
        )

        val baseReport = HouseholdLivingEngine.evaluatePreFlightCheck(
            config = AppConfig(),
            entities = entities,
            rainSoon = true,
            nowMs = nowMs,
        )
        assertFalse(baseReport.allClear)
        assertTrue(baseReport.items.any { it.id == "pf_locks" })
        assertTrue(baseReport.items.any { it.id == "pf_climate" })
        assertTrue(baseReport.items.any { it.id == "pf_rain" })

        // Pet Guardian armed -> skips turning off climate
        val petCfg = AppConfig(entities = EntityConfig(petGuardian = PetGuardianConfig(enabled = true, manualArmed = true)))
        val petReport = HouseholdLivingEngine.evaluatePreFlightCheck(petCfg, entities, rainSoon = false, nowMs = nowMs)
        assertFalse(petReport.items.any { it.id == "pf_climate" })

        // Guest Stay active -> skips turning off climate
        val guestCfg = AppConfig(
            entities = EntityConfig(
                guestStay = GuestStayConfig(enabled = true, suppressAwayAutomations = true, checkoutAtMs = nowMs + 86_400_000L),
            ),
        )
        val guestReport = HouseholdLivingEngine.evaluatePreFlightCheck(guestCfg, entities, rainSoon = false, nowMs = nowMs)
        assertFalse(guestReport.items.any { it.id == "pf_climate" })
    }

    @Test
    fun splitArrivalMidnightWrapAndChoreography() {
        assertTrue(HouseholdLivingEngine.isHourInWrapWindow(23, 22, 6))
        assertTrue(HouseholdLivingEngine.isHourInWrapWindow(2, 22, 6))
        assertFalse(HouseholdLivingEngine.isHourInWrapWindow(14, 22, 6))

        val entities = mapOf(
            "light.hallway" to ent("light.hallway", "off", "Hallway"),
            "light.living" to ent("light.living", "off", "Living"),
        )
        val cfg = AppConfig(
            entities = EntityConfig(
                departureArrival = DepartureArrivalConfig(
                    pathwayLightIds = listOf("light.hallway"),
                    welcomeLightIds = listOf("light.living"),
                ),
            ),
        )
        val late = HouseholdLivingEngine.buildArrivalChoreography(cfg, entities, isFirstHome = false, hourOfDay = 23)
        assertTrue(late.isQuietLateArrival)
        assertEquals(1, late.calls.size)
        assertEquals("light.hallway", late.calls[0].entityId)

        val firstHome = HouseholdLivingEngine.buildArrivalChoreography(cfg, entities, isFirstHome = true, hourOfDay = 18)
        assertFalse(firstHome.isQuietLateArrival)
        assertEquals("light.living", firstHome.calls[0].entityId)
    }

    @Test
    fun petGuardianMonitorsThermalBandAndSunsetLamp() {
        val areas = listOf(Area("living", "Living Room", null))
        val areaOf = mapOf("sensor.living_temp" to "living", "climate.living" to "living", "light.living_lamp" to "living")
        val cfg = AppConfig(
            entities = EntityConfig(
                petGuardian = PetGuardianConfig(
                    enabled = true,
                    petNames = "Biscuit",
                    minSafeTempC = 15.0,
                    maxSafeTempC = 27.0,
                    sunsetLightEntityId = "light.living_lamp",
                ),
            ),
        )
        val hotEntities = mapOf(
            "person.alex" to ent("person.alex", "not_home", "Alex", mapOf("source" to JsonPrimitive("device_tracker.alex_phone"))),
            "sensor.living_temp" to ent("sensor.living_temp", "29.5", "Living Temp", mapOf("device_class" to JsonPrimitive("temperature"))),
            "climate.living" to Entity(
                id = "climate.living",
                state = "off",
                attrs = JsonObject(
                    mapOf(
                        "friendly_name" to JsonPrimitive("Living AC"),
                        "hvac_modes" to JsonArray(listOf(JsonPrimitive("off"), JsonPrimitive("cool"), JsonPrimitive("heat"))),
                    ),
                ),
                lastChanged = 1_700_000_000.0,
            ),
            "sun.sun" to ent("sun.sun", "below_horizon", "Sun"),
            "light.living_lamp" to ent("light.living_lamp", "off", "Living Lamp"),
        )
        val status = HouseholdLivingEngine.evaluatePetGuardian(cfg, hotEntities, areas, areaOf)
        assertNotNull(status)
        assertTrue(status!!.armed)
        assertEquals(HouseholdLivingEngine.PetAlertState.TOO_HOT, status.alertState)
        assertTrue(status.recoveryCalls.isNotEmpty())
        assertNotNull(status.sunsetLightCall)
        assertEquals("light.living_lamp", status.sunsetLightCall!!.entityId)
    }

    @Test
    fun adaptiveUiModeAndShareHouseGpsPrivacyPolicies() {
        val seniorPolicy = UserAccessPolicy(userId = "u_nan", enabled = true, uiMode = AppConfig.UI_MODE_SENIOR)
        assertEquals(AppConfig.UI_MODE_SENIOR, UserAccessControl.effectiveUiMode(AppConfig.UI_MODE_STANDARD, seniorPolicy))
        assertEquals(AppConfig.UI_MODE_SIMPLE, UserAccessControl.effectiveUiMode(AppConfig.UI_MODE_SIMPLE, null))

        val roommatePolicy = UserAccessPolicy(userId = "u_flatmate", enabled = true, hideExactGps = true)
        assertTrue(UserAccessControl.shouldHideExactGps(roommatePolicy))
        assertTrue(UserAccessControl.hasAnyRestriction(roommatePolicy))
        assertFalse(UserAccessControl.shouldHideExactGps(null))
    }

    @Test
    fun careHomePassiveSnapshotDetectsNormalAndQuietMorning() {
        val zone = ZoneOffset.UTC
        val nowMs = ZonedDateTime.of(2026, 6, 15, 11, 0, 0, 0, zone).toInstant().toEpochMilli()
        val profile = HomeProfile(id = "mum", name = "Mum's House", role = "care", careExpectedByHour = 10)

        val recentMotion = ent("binary_sensor.kitchen_motion", "off", "Kitchen Motion", mapOf("device_class" to JsonPrimitive("motion")), lastChangedSec = (nowMs - 20 * 60_000L) / 1000.0)
        val temp = ent("sensor.living_temp", "21.2", "Living Temp", mapOf("device_class" to JsonPrimitive("temperature")))
        val ok = HousingModesEngine.evaluateCareHomeSnapshot(profile, listOf(recentMotion, temp), nowMs, zone)
        assertEquals(HousingModesEngine.CareHomeLevel.NORMAL, ok.level)
        assertEquals(21.2, ok.indoorTempC ?: 0.0, 0.01)

        val staleMotion = ent("binary_sensor.kitchen_motion", "off", "Kitchen Motion", mapOf("device_class" to JsonPrimitive("motion")), lastChangedSec = (nowMs - 14 * 3_600_000L) / 1000.0)
        val quiet = HousingModesEngine.evaluateCareHomeSnapshot(profile, listOf(staleMotion, temp), nowMs, zone)
        assertEquals(HousingModesEngine.CareHomeLevel.QUIET_CHECK, quiet.level)
    }

    @Test
    fun kidRoutineAutoTicksEntityStepAndIncrementsStreak() {
        val zone = ZoneOffset.UTC
        val nowMs = ZonedDateTime.of(2026, 6, 15, 7, 30, 0, 0, zone).toInstant().toEpochMilli()
        val routine = KidRoutine(
            id = "morning",
            name = "Morning Launchpad",
            windowStartHhMm = "06:30",
            targetTimeHhMm = "08:15",
            weekdays = listOf(1, 2, 3, 4, 5, 6, 7),
            steps = listOf(
                KidRoutineStep("teeth", "Brush teeth"),
                KidRoutineStep("light", "Bedroom light off", autoEntityId = "light.kids_room", autoTargetState = "off"),
            ),
        )
        val entities = mapOf("light.kids_room" to ent("light.kids_room", "off", "Kids Light"))
        val eval = HouseholdLivingEngine.evaluateKidRoutines(listOf(routine), entities, rainSoon = true, outsideTempC = 11.0, nowMs = nowMs, zone = zone)
        assertEquals(1, eval.size)
        assertTrue(eval[0].isActiveWindow)
        assertEquals(1, eval[0].doneCount) // auto-completed light step
        assertNotNull(eval[0].weatherHint)

        val completed = HouseholdLivingEngine.toggleKidStep(routine, "teeth", "2026-06-15")
        val completedAll = HouseholdLivingEngine.toggleKidStep(completed, "light", "2026-06-15")
        assertEquals(1, completedAll.streakDays)
    }

    @Test
    fun renterSafetyPlugsRunningCostsAndVirtualThermostatHysteresis() {
        val nowMs = 1_700_000_000_000L
        val ironSwitch = ent("switch.iron_plug", "on", "Iron Plug", lastChangedSec = (nowMs - 90 * 60_000L) / 1000.0)
        val ironWatts = ent("sensor.iron_plug_power", "1800", "Iron Plug Power", mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")))
        val roomTemp = ent("sensor.study_temp", "18.5", "Study Temp", mapOf("device_class" to JsonPrimitive("temperature")))
        val heaterPlug = ent("switch.study_heater", "off", "Study Heater")

        val cfg = AppConfig(
            entities = EntityConfig(
                renter = RenterConfig(
                    safetyPlugs = listOf(SafetyPlugRule(entityId = "switch.iron_plug", label = "Iron", maxMinutesOn = 45, autoShutoff = true)),
                    virtualThermostats = listOf(
                        VirtualThermostatConfig(
                            id = "vt_study",
                            name = "Study Heater",
                            switchEntityId = "switch.study_heater",
                            tempSensorEntityId = "sensor.study_temp",
                            mode = "heat",
                            targetTempC = 20.0,
                            hysteresisC = 0.5,
                            enabled = true,
                        ),
                    ),
                ),
            ),
        )
        val ents = mapOf(
            ironSwitch.id to ironSwitch,
            ironWatts.id to ironWatts,
            roomTemp.id to roomTemp,
            heaterPlug.id to heaterPlug,
        )

        val alerts = HousingModesEngine.evaluateSafetyPlugs(cfg, ents, nowMs)
        assertEquals(1, alerts.size)
        assertTrue(alerts[0].shouldAutoShutoff)

        val costs = HousingModesEngine.computeRunningPlugCosts(cfg, ents, hourOfDay = 18)
        assertTrue(costs.any { it.watts >= 1800.0 && it.costPerHour > 0.0 })

        val vts = HousingModesEngine.evaluateVirtualThermostats(cfg.entities.renter.virtualThermostats, ents)
        assertEquals(1, vts.size)
        assertNotNull(vts[0].pendingCall)
        assertEquals("turn_on", vts[0].pendingCall!!.service)
    }

    @Test
    fun guestWifiQrEncodingAndClimateGuardrails() {
        val payload = HousingModesEngine.buildWifiQrString("Guest;Home", "p:a\\ss")
        assertEquals("WIFI:T:WPA;S:Guest\\;Home;P:p\\:a\\\\ss;;", payload)

        val matrix = QrEncoder.encode(payload)
        assertTrue(matrix.size >= 21)
        assertTrue(matrix.get(0, 0)) // top-left finder corner

        val nowMs = 1_700_000_000_000L
        val gs = GuestStayConfig(enabled = true, climateMinC = 19.0, climateMaxC = 25.0, checkoutAtMs = nowMs + 3_600_000L)
        val freezingAc = ent("climate.guest", "cool", "Guest AC", mapOf("temperature" to JsonPrimitive(16.0)))
        val guard = HousingModesEngine.evaluateGuestStayGuardrails(gs, listOf(freezingAc), nowMs)
        assertFalse(guard.isExpired)
        assertEquals(1, guard.clampCalls.size)
        assertEquals("set_temperature", guard.clampCalls[0].service)
    }

    @Test
    fun shareHouseApplianceQueueAndSubMeterSplits() {
        val nowMs = 1_700_000_000_000L
        val washer = ent("sensor.washing_machine_status", "finished", "Washing Machine", lastChangedSec = (nowMs - 45 * 60_000L) / 1000.0)
        val grannyWatts = ent("sensor.granny_flat_power", "1200", "Granny Flat Power", mapOf("unit_of_measurement" to JsonPrimitive("W")))
        val grannyKwh = ent("sensor.granny_flat_energy_today", "6.5", "Granny Flat Today", mapOf("unit_of_measurement" to JsonPrimitive("kWh")))

        val cfg = AppConfig(
            entities = EntityConfig(
                sharedLiving = SharedLivingConfig(
                    enabled = true,
                    applianceClaims = listOf(ApplianceClaim(entityId = washer.id, claimedBy = "Sam", claimedAtMs = nowMs - 90 * 60_000L)),
                    subMeters = listOf(SubMeterGroup(id = "gf", name = "Granny Flat", entityIds = listOf(grannyWatts.id, grannyKwh.id))),
                ),
            ),
        )
        val ents = mapOf(washer.id to washer, grannyWatts.id to grannyWatts, grannyKwh.id to grannyKwh)

        val slots = HousingModesEngine.evaluateSharedAppliances(cfg, ents, nowMs)
        assertEquals(1, slots.size)
        assertTrue(slots[0].isFinishedWaiting)
        assertTrue(slots[0].canPoliteNudge)

        val splits = HousingModesEngine.computeSubMeterSplits(cfg, ents, hourOfDay = 12)
        assertEquals(1, splits.size)
        assertEquals(1200.0, splits[0].liveWatts, 0.1)
        assertEquals(6.5, splits[0].dailyKwh, 0.01)
        assertTrue(splits[0].dailyCost > 0.0)
    }
}

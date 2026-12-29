package com.houseconsole.app.core

import com.houseconsole.app.assistant.HabitEvent
import com.houseconsole.app.assistant.HabitState
import com.houseconsole.app.family.HomeGeofenceEvaluator
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.positioning.ApStats
import com.houseconsole.app.positioning.CalibrationProfile
import com.houseconsole.app.positioning.RoomProfile
import com.houseconsole.app.ui.AreaSummary
import com.houseconsole.app.ui.Tab
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class Phase4MagicalEnginesTest {

    private val utc = ZoneId.of("UTC")

    private fun ent(
        id: String,
        state: String,
        name: String = id.substringAfter('.').replace('_', ' '),
        attrs: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
        lastChanged: Double = 0.0,
    ): Entity = Entity(
        id = id,
        state = state,
        attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(name)) + attrs),
        lastChanged = lastChanged,
    )

    @Test
    fun homeGeofenceEvaluator_usesHysteresisAndPreventsJitter() {
        val homeLat = -31.9505
        val homeLon = 115.8605
        // Initially seeded inside
        val init = HomeGeofenceEvaluator.evaluate(homeLat, homeLon, homeLat, homeLon, 100.0, null)
        assertEquals(HomeGeofenceEvaluator.Transition.NONE, init.transition)
        assertTrue(init.insideHome)

        // Slight drift to 120m (within 100m + 45m hysteresis buffer) does NOT exit
        val drift = HomeGeofenceEvaluator.evaluate(homeLat + 0.00108, homeLon, homeLat, homeLon, 100.0, true)
        assertEquals(HomeGeofenceEvaluator.Transition.NONE, drift.transition)
        assertTrue(drift.insideHome)

        // Far outside ~300m triggers EXITED
        val outside = HomeGeofenceEvaluator.evaluate(homeLat + 0.0027, homeLon, homeLat, homeLon, 100.0, true)
        assertEquals(HomeGeofenceEvaluator.Transition.EXITED, outside.transition)
        assertFalse(outside.insideHome)

        // Returning right inside 50m triggers ENTERED
        val backIn = HomeGeofenceEvaluator.evaluate(homeLat + 0.0002, homeLon, homeLat, homeLon, 100.0, false)
        assertEquals(HomeGeofenceEvaluator.Transition.ENTERED, backIn.transition)
        assertTrue(backIn.insideHome)
    }

    @Test
    fun guestPass_expiredPolicyFailsClosedDenyingAllAreasAndEntities() {
        val entities = mapOf(
            "light.guest_lamp" to ent("light.guest_lamp", "on"),
            "lock.front_door" to ent("lock.front_door", "locked"),
            "camera.porch" to ent("camera.porch", "idle"),
        )
        val areaOf = mapOf(
            "light.guest_lamp" to "guest_room",
            "lock.front_door" to "entry",
            "camera.porch" to "entry",
        )
        val nowMs = 1_700_000_000_000L
        val policy = GuestPassEngine.createScopedGuestPolicy(
            userId = "u_guest",
            displayName = "Weekend Guest",
            allowedAreaIds = listOf("guest_room", "entry"),
            entities = entities,
            areaOf = areaOf,
            allowLights = true,
            allowClimate = false,
            allowCovers = false,
            durationHours = 24,
            nowMs = nowMs,
        )
        // Sensitive domains stripped even when area was included
        assertFalse("lock.front_door" in policy.allowedEntitiesByArea["entry"].orEmpty())
        assertFalse("camera.porch" in policy.allowedEntitiesByArea["entry"].orEmpty())
        assertTrue("light.guest_lamp" in policy.allowedEntitiesByArea["guest_room"].orEmpty())

        // Before expiry: guest controls light in guest room, cannot open Security/Settings
        val activeCheckMs = nowMs + 3_600_000L
        val active = UserAccessControl.resolveActivePolicy("u_guest", "Weekend Guest", false, listOf(policy), activeCheckMs)
        assertNotNull(active)
        assertFalse(UserAccessControl.isExpiredPolicy(active, activeCheckMs))
        assertTrue(UserAccessControl.isTabAllowed(Tab.Areas, active, activeCheckMs))
        assertTrue(UserAccessControl.isSubViewAllowed("lights", active, activeCheckMs))
        assertFalse(UserAccessControl.isSubViewAllowed("climate", active, activeCheckMs))
        assertFalse(UserAccessControl.isSubViewAllowed("covers", active, activeCheckMs))
        assertFalse(UserAccessControl.isTabAllowed(Tab.Security, active, activeCheckMs))

        // After expiry: FAIL-CLOSED — non-admin guest must NEVER elevate to unrestricted
        val afterExpMs = policy.expiresAtMs + 60_000L
        val expired = UserAccessControl.resolveActivePolicy("u_guest", "Weekend Guest", false, listOf(policy), afterExpMs)
        assertNotNull(expired)
        assertTrue(UserAccessControl.isExpiredPolicy(expired, afterExpMs))
        assertTrue(UserAccessControl.filterAreas(listOf(Area("guest_room", "Guest Room", null)), expired, afterExpMs).isEmpty())
        assertTrue(UserAccessControl.filterEntities(entities, areaOf, expired, afterExpMs).isEmpty())
    }

    @Test
    fun ghostAutomations_clustersRecurringHabitIntoTrialOrPermanentFlow() {
        val t1 = ZonedDateTime.of(2026, 12, 10, 21, 15, 0, 0, utc).toInstant().toEpochMilli()
        val t2 = ZonedDateTime.of(2026, 12, 11, 21, 20, 0, 0, utc).toInstant().toEpochMilli()
        val t3 = ZonedDateTime.of(2026, 12, 12, 21, 10, 0, 0, utc).toInstant().toEpochMilli()
        val habitState = HabitState(
            events = listOf(
                HabitEvent("light.turn_off|light.kitchen", "light", "turn_off", "light.kitchen", "{}", t1, 21 * 60 + 15, false, "kitchen", true),
                HabitEvent("light.turn_off|light.kitchen", "light", "turn_off", "light.kitchen", "{}", t2, 21 * 60 + 20, false, "kitchen", true),
                HabitEvent("light.turn_off|light.kitchen", "light", "turn_off", "light.kitchen", "{}", t3, 21 * 60 + 10, true, "kitchen", true),
            ),
        )
        val entities = mapOf("light.kitchen" to ent("light.kitchen", "on", "Kitchen"))
        val areas = listOf(Area("kitchen", "Kitchen", null))
        val areaOf = mapOf("light.kitchen" to "kitchen")

        val ghosts = GhostAutomationEngine.suggestGhosts(habitState, entities, emptyList(), areas = areas, areaOf = areaOf, nowMs = t3, zoneId = utc)
        assertEquals(1, ghosts.size)
        val trial = GhostAutomationEngine.buildTrialFlow(ghosts.first(), nowMs = t3, trialDays = 3)
        assertTrue(trial.expiresAtMs > t3)
        assertEquals("turn_off", trial.actionKind)
        assertEquals("light.kitchen", trial.actionEntityId)

        val perm = GhostAutomationEngine.buildPermanentFlow(ghosts.first())
        assertEquals(0L, perm.expiresAtMs)
        // Once permanent flow is saved, duplicate ghost disappears
        val ghostsAfter = GhostAutomationEngine.suggestGhosts(habitState, entities, listOf(perm), areas = areas, areaOf = areaOf, nowMs = t3, zoneId = utc)
        assertTrue(ghostsAfter.isEmpty())
    }

    @Test
    fun energyAutopilot_and_applianceAnomalies_produceValidPlans() {
        val now = ZonedDateTime.of(2026, 12, 15, 18, 0, 0, 0, utc)
        val nowMs = now.toInstant().toEpochMilli()
        val oldSec = (nowMs / 1000.0) - (5 * 3600.0)
        val config = AppConfig(
            entities = EntityConfig(
                batterySoc = "sensor.bat_soc",
                batteryCapacity = "sensor.bat_cap",
                loadPower = "sensor.house_load",
                tariff = TariffConfig(
                    currencySymbol = "A$",
                    useTou = true,
                    peakStartHour = 15,
                    peakEndHour = 21,
                    peakRate = 0.52,
                    offPeakStartHour = 0,
                    offPeakEndHour = 7,
                    offPeakRate = 0.14,
                ),
            ),
        )
        val entities = mapOf(
            "sensor.bat_soc" to ent("sensor.bat_soc", "78", "Battery"),
            "sensor.bat_cap" to ent("sensor.bat_cap", "13.5", "Capacity"),
            "sensor.house_load" to ent("sensor.house_load", "1.4", "House Load"),
            "climate.living" to ent(
                "climate.living",
                "cool",
                "Living AC",
                attrs = mapOf(
                    "hvac_action" to JsonPrimitive("cooling"),
                    "current_temperature" to JsonPrimitive(26.5),
                    "temperature" to JsonPrimitive(22.0),
                ),
                lastChanged = oldSec,
            ),
            "sensor.garage_heater_power" to ent(
                "sensor.garage_heater_power",
                "1650",
                "Garage Space Heater",
                attrs = mapOf(
                    "device_class" to JsonPrimitive("power"),
                    "unit_of_measurement" to JsonPrimitive("W"),
                ),
                lastChanged = oldSec,
            ),
        )

        val configWithSolar = config.copy(
            entities = config.entities.copy(
                pvPower = "sensor.solar_power",
                gridExportPower = "sensor.grid_export_power",
                batteryPower = "sensor.home_battery_power",
            ),
        )
        val entitiesWithInfra = entities + mapOf(
            "sensor.solar_power" to ent(
                "sensor.solar_power",
                "6.84",
                "Solar Generation",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("kW")),
                lastChanged = oldSec,
            ),
            "sensor.grid_export_power" to ent(
                "sensor.grid_export_power",
                "1490",
                "Grid Export",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
            "sensor.ev_charger_power" to ent(
                "sensor.ev_charger_power",
                "7200",
                "Wall Connector",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
            "sensor.living_room_power" to ent(
                "sensor.living_room_power",
                "640",
                "Living Room Power",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
        )

        val plan = EnergyAutopilotEngine.buildNightPlan(configWithSolar, entitiesWithInfra, now)
        assertEquals("A$", plan.currencySymbol)
        assertTrue(plan.projectedSessionSavings > 0.0)
        assertTrue(plan.slots.any { it.actionBadge == "CLIMATE" })
        assertTrue(plan.applyCalls.any { it.entityId == "climate.living" && it.service == "set_temperature" })
        assertTrue(plan.restoreAfterMinutes in 30..240)
        val livingOverride = plan.climateOverrides.firstOrNull { it.entityId == "climate.living" }
        assertNotNull(livingOverride)
        assertEquals("peak_shift", livingOverride!!.kind)
        assertEquals(22.0, livingOverride.restoreTemp!!, 0.001)
        assertTrue(livingOverride.untilMs > livingOverride.startedAtMs)

        // Verify Fahrenheit climate shifts by 3°F instead of 1.5°C.
        val fEntities = entitiesWithInfra + mapOf(
            "climate.living" to ent(
                "climate.living",
                "cool",
                "Living AC",
                attrs = mapOf("temperature" to JsonPrimitive(72.0), "temperature_unit" to JsonPrimitive("°F")),
            ),
        )
        val fPlan = EnergyAutopilotEngine.buildNightPlan(configWithSolar, fEntities, now)
        val fOverride = fPlan.climateOverrides.first { it.entityId == "climate.living" }
        assertEquals(75.0, fOverride.targetTemp!!, 0.001)
        assertEquals(72.0, fOverride.restoreTemp!!, 0.001)

        val anomalies = ApplianceAnomalyEngine.detect(configWithSolar, entitiesWithInfra, nowMs, utc)
        assertTrue(anomalies.any { it.category == "hvac" && it.entityId == "climate.living" })
        assertTrue(anomalies.any { it.category == "appliance" && it.entityId == "sensor.garage_heater_power" })
        assertFalse(anomalies.any { it.entityId in setOf("sensor.solar_power", "sensor.grid_export_power", "sensor.ev_charger_power", "sensor.living_room_power") })

        val inverterAndPassiveEntities = entitiesWithInfra + mapOf(
            "sensor.inverter_plant_ess_rated_charging_power" to ent(
                "sensor.inverter_plant_ess_rated_charging_power",
                "16800",
                "Inverter Plant ESS rated charging power",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
            "sensor.inverter_plant_ess_rated_discharging_power" to ent(
                "sensor.inverter_plant_ess_rated_discharging_power",
                "19200",
                "Inverter Plant ESS rated discharging power",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
            "sensor.inverter_plant_maximum_active_power" to ent(
                "sensor.inverter_plant_maximum_active_power",
                "15000",
                "Inverter Plant Maximum active power",
                attrs = mapOf("device_class" to JsonPrimitive("power"), "unit_of_measurement" to JsonPrimitive("W")),
                lastChanged = oldSec,
            ),
        )
        val filteredAnoms = ApplianceAnomalyEngine.detect(configWithSolar, inverterAndPassiveEntities, nowMs, utc)
        assertFalse(
            filteredAnoms.any {
                it.entityId.startsWith("sensor.inverter_plant_")
            },
        )

        // When EV is away/unplugged and only pool/underfloor climates exist, Autopilot yields zero apply calls and zero projected savings.
        val noActionCfg = configWithSolar.copy(
            entities = configWithSolar.entities.copy(
                evs = listOf(EvConfig(name = "Model Y", batteryLevel = "sensor.model_y_soc", charging = "sensor.model_y_chg", cable = "binary_sensor.model_y_plug", location = "device_tracker.model_y")),
            ),
        )
        val noActionEntities = mapOf(
            "sensor.bat_soc" to ent("sensor.bat_soc", "42", "Battery"),
            "sensor.bat_cap" to ent("sensor.bat_cap", "24.0", "Capacity"),
            "climate.pool_heater" to ent("climate.pool_heater", "heat", "Pool Heater", attrs = mapOf("temperature" to JsonPrimitive(25.0))),
            "climate.bath_floor" to ent("climate.bath_floor", "heat", "Bathroom Underfloor", attrs = mapOf("temperature" to JsonPrimitive(19.0))),
            "sensor.model_y_soc" to ent("sensor.model_y_soc", "39", "Model Y SOC"),
            "sensor.model_y_chg" to ent("sensor.model_y_chg", "disconnected", "Model Y Chg"),
            "binary_sensor.model_y_plug" to ent("binary_sensor.model_y_plug", "off", "Model Y Plug"),
            "device_tracker.model_y" to ent("device_tracker.model_y", "home", "Model Y"),
        )
        val noActionPlan = EnergyAutopilotEngine.buildNightPlan(noActionCfg, noActionEntities, now)
        assertTrue(noActionPlan.applyCalls.isEmpty())
        assertEquals(0.0, noActionPlan.projectedSessionSavings, 0.001)
        assertTrue(noActionPlan.slots.none { it.actionBadge == "EV READY" })
        assertTrue(noActionPlan.slots.none { it.actionBadge == "CLIMATE" })
    }

    @Test
    fun morningWhisper_and_circadianTuckIn_and_floorplan_and_mcpCompare() {
        val morning = ZonedDateTime.of(2026, 12, 15, 7, 15, 0, 0, utc)
        val areas = listOf(
            Area("living", "Living Room", "Ground", floorLevel = 0),
            Area("master", "Master Bedroom", "Upstairs", floorLevel = 1),
        )
        val entities = mapOf(
            "light.living_main" to ent("light.living_main", "on", "Living Main"),
            "light.master_lamp" to ent("light.master_lamp", "on", "Master Lamp"),
            "cover.living_blinds" to ent("cover.living_blinds", "open", "Living Blinds"),
            "lock.front" to ent("lock.front", "unlocked", "Front Door"),
            "sensor.bat_soc" to ent("sensor.bat_soc", "64", "Battery"),
            "weather.home" to ent("weather.home", "sunny", "Home", mapOf("temperature" to JsonPrimitive(23))),
        )
        val areaOf = mapOf(
            "light.living_main" to "living",
            "light.master_lamp" to "master",
            "cover.living_blinds" to "living",
        )
        val cfg = AppConfig(entities = EntityConfig(batterySoc = "sensor.bat_soc"))

        val brief = MorningWhisperEngine.evaluate(cfg, entities, areas, areaOf, listOf("School dropoff 08:30"), morning)
        assertNotNull(brief)
        assertTrue(brief!!.bullets.any { "64%" in it })

        // Daytime outside morning window returns null unless previewed
        val afternoon = ZonedDateTime.of(2026, 12, 15, 14, 0, 0, 0, utc)
        assertNull(MorningWhisperEngine.evaluate(cfg, entities, areas, areaOf, emptyList(), afternoon))

        val tuck = CircadianTuckInEngine.buildTuckInPlan(cfg, entities, areas, areaOf)
        assertTrue(tuck.calls.any { it.entityId == "cover.living_blinds" && it.service == "close_cover" })
        assertTrue(tuck.calls.any { it.entityId == "light.living_main" && it.service == "turn_off" })
        assertTrue(tuck.calls.any { it.entityId == "light.master_lamp" && it.service == "turn_on" })
        assertTrue(tuck.calls.any { it.entityId == "lock.front" && it.service == "lock" })

        val summaries = listOf(
            AreaSummary(areas[0], 1, 1, listOf("light.living_main"), 1, 1, 22.5),
            AreaSummary(areas[1], 1, 1, listOf("light.master_lamp"), 0, 0, 21.0),
        )
        val cal = CalibrationProfile(
            rooms = listOf(RoomProfile("Living Room", "living", mapOf("aa:bb" to ApStats(-52.0)))),
        )
        val floorplans = FloorplanLayoutEngine.buildFloorplans(
            summaries = summaries,
            config = cfg,
            entities = entities,
            areas = areas,
            areaOf = areaOf,
            overlay = FloorplanLayoutEngine.FloorplanOverlay.WIFI_RSSI,
            calibration = cal,
            hoursAgo = 4,
            nowMs = afternoon.toInstant().toEpochMilli(),
        )
        assertEquals(2, floorplans.size)
        val livingBlock = floorplans.first().blocks.first()
        assertEquals("-52 dBm", livingBlock.badgeText)

        assertTrue(LocalMcpGateway.constantTimeEquals("secret-token-123", "secret-token-123"))
        assertFalse(LocalMcpGateway.constantTimeEquals("secret-token-123", "secret-token-124"))
    }
}

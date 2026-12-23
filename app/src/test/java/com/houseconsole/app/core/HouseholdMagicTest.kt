package com.houseconsole.app.core

import androidx.compose.ui.graphics.Color
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Cal
import com.houseconsole.app.ui.Event
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class HouseholdMagicTest {

    private fun ent(id: String, state: String, attrs: JsonObject = JsonObject(emptyMap()), lastChangedSec: Double = 1000.0) =
        Entity(id = id, state = state, attrs = attrs, lastChanged = lastChangedSec)

    @Test
    fun arrivalChoreographyDetectsApproachingPersonAndRespectsQuietMode() {
        val tracker = HouseholdMagic.ArrivalTracker()
        val evening = ZonedDateTime.of(2026, 12, 5, 20, 0, 0, 0, ZoneId.of("UTC"))
        val base = mapOf(
            "zone.home" to ent("zone.home", "0", buildJsonObject { put("latitude", -33.8688); put("longitude", 151.2093) }),
            "sun.sun" to ent("sun.sun", "below_horizon", buildJsonObject { put("elevation", -8.0) }),
            "light.front_porch" to ent("light.front_porch", "off", buildJsonObject { put("friendly_name", "Front Porch") }),
            "lock.front_door" to ent("lock.front_door", "locked", buildJsonObject { put("friendly_name", "Front Door") }),
        )
        // First fix ~1.4 km away
        val farEntities = base + ("person.alex" to ent("person.alex", "not_home", buildJsonObject {
            put("friendly_name", "Alex"); put("source", "device_tracker.alex"); put("latitude", -33.8562); put("longitude", 151.2093)
        }))
        assertNull(tracker.evaluate(farEntities, AppConfig(), emptyMap(), evening))

        // Second fix ~800 m away (approaching!)
        val nearEntities = base + ("person.alex" to ent("person.alex", "not_home", buildJsonObject {
            put("friendly_name", "Alex"); put("source", "device_tracker.alex"); put("latitude", -33.8616); put("longitude", 151.2093)
        }))
        val plan = tracker.evaluate(nearEntities, AppConfig(), emptyMap(), evening)
        assertNotNull(plan)
        assertEquals("Alex", plan!!.personName)
        assertFalse(plan.quietMode)
        assertTrue(plan.prepareCalls.any { it.entityId == "light.front_porch" })
        assertNotNull(plan.unlockCall)
    }

    @Test
    fun zoneFollowMeCoolingFlagsEmptyRoomWithActiveAc() {
        val nowMs = 10_000_000L
        val areas = listOf(Area("living", "Living Room", null), Area("office", "Office", null))
        val areaOf = mapOf(
            "climate.living_ac" to "living",
            "binary_sensor.living_motion" to "living",
            "climate.office_ac" to "office",
            "binary_sensor.office_motion" to "office",
        )
        val entities = mapOf(
            "climate.living_ac" to ent("climate.living_ac", "cool", buildJsonObject { put("friendly_name", "Living AC"); put("temperature", 22.0) }),
            "binary_sensor.living_motion" to ent("binary_sensor.living_motion", "off", buildJsonObject { put("device_class", "motion") }, lastChangedSec = 1000.0), // > 2h idle
            "climate.office_ac" to ent("climate.office_ac", "cool", buildJsonObject { put("friendly_name", "Office AC"); put("temperature", 22.0) }),
            "binary_sensor.office_motion" to ent("binary_sensor.office_motion", "on", buildJsonObject { put("device_class", "motion") }, lastChangedSec = 9990.0),
        )
        val alerts = HouseholdMagic.detectUnusedClimateZones(entities, AppConfig(), areas, areaOf, detectedRoomAreaId = "office", nowMs = nowMs)
        assertEquals(1, alerts.size)
        assertTrue(alerts.first().title.contains("Living Room"))
        assertFalse(alerts.first().title.contains("Office"))
    }

    @Test
    fun emergencyChoreographyBuildsFullSafetyActionsForSmokeAndLeak() {
        val areas = listOf(Area("kitchen", "Kitchen", null), Area("laundry", "Laundry", null))
        val areaOf = mapOf("binary_sensor.kitchen_smoke" to "kitchen", "binary_sensor.laundry_leak" to "laundry", "light.hall" to "kitchen")
        val smokeEntities = mapOf(
            "binary_sensor.kitchen_smoke" to ent("binary_sensor.kitchen_smoke", "on", buildJsonObject { put("device_class", "smoke"); put("friendly_name", "Kitchen Smoke") }),
            "light.hall" to ent("light.hall", "off", buildJsonObject { put("friendly_name", "Hall") }),
            "lock.front_door" to ent("lock.front_door", "locked", buildJsonObject { put("friendly_name", "Front Door") }),
            "climate.living_ac" to ent("climate.living_ac", "cool", buildJsonObject { put("friendly_name", "Living AC") }),
        )
        val fire = HouseholdMagic.detectEmergency(smokeEntities, AppConfig(), areas, areaOf)
        assertNotNull(fire)
        assertEquals("fire", fire!!.kind)
        assertEquals("Kitchen", fire.areaName)
        assertTrue(fire.emergencyCalls.any { it.domain == "light" && it.service == "turn_on" })
        assertTrue(fire.emergencyCalls.any { it.domain == "lock" && it.service == "unlock" })
        assertTrue(fire.emergencyCalls.any { it.domain == "climate" && it.service == "set_hvac_mode" })

        val leakEntities = mapOf(
            "binary_sensor.laundry_leak" to ent("binary_sensor.laundry_leak", "on", buildJsonObject { put("device_class", "moisture"); put("friendly_name", "Laundry Leak") }),
            "valve.main_water" to ent("valve.main_water", "open", buildJsonObject { put("friendly_name", "Main Water") }),
            "light.laundry_ceiling" to ent("light.laundry_ceiling", "off", buildJsonObject { put("friendly_name", "Laundry Ceiling") }),
            "light.hall" to ent("light.hall", "off", buildJsonObject { put("friendly_name", "Hall") }),
        )
        val leakAreaOf = areaOf + ("light.laundry_ceiling" to "laundry")
        val leak = HouseholdMagic.detectEmergency(leakEntities, AppConfig(), areas, leakAreaOf)
        assertNotNull(leak)
        assertEquals("leak", leak!!.kind)
        assertEquals("Laundry", leak.areaName)
        assertEquals("Shut Off Water & Light Laundry 100%", leak.actionLabel)
        assertTrue(leak.emergencyCalls.any { it.domain == "valve" && it.service == "close_valve" })
        // Only Laundry light turns on — Kitchen/Hall light is untouched
        val litIds = leak.emergencyCalls.filter { it.domain == "light" }.map { it.entityId }
        assertEquals(listOf("light.laundry_ceiling"), litIds)
    }

    @Test
    fun leakDetectionIgnoresWeatherRainSensorsAndNeverLightsWholeHouseWhenRoomUnknown() {
        val areas = listOf(Area("laundry", "Laundry", null), Area("kitchen", "Kitchen", null))
        val areaOf = mapOf("light.kitchen_main" to "kitchen", "light.laundry_main" to "laundry")

        // Outdoor BOM rain & garden soil sensors must NOT trigger a water leak emergency
        val rainEntities = mapOf(
            "binary_sensor.bom_weather_raining" to ent("binary_sensor.bom_weather_raining", "on", buildJsonObject {
                put("device_class", "moisture"); put("friendly_name", "BOM Weather Raining")
            }),
            "binary_sensor.garden_soil_moisture" to ent("binary_sensor.garden_soil_moisture", "on", buildJsonObject {
                put("device_class", "moisture"); put("friendly_name", "Garden Soil Moisture")
            }),
            "light.kitchen_main" to ent("light.kitchen_main", "off", buildJsonObject { put("friendly_name", "Kitchen") }),
        )
        assertNull(HouseholdMagic.detectEmergency(rainEntities, AppConfig(), areas, areaOf))

        // Real drain leak sensor (contains "drain" — must NOT be mistaken for "rain") infers room from name when unassigned
        val inferredLeak = mapOf(
            "binary_sensor.laundry_drain_leak" to ent("binary_sensor.laundry_drain_leak", "on", buildJsonObject {
                put("device_class", "moisture"); put("friendly_name", "Laundry Drain Leak")
            }),
            "light.kitchen_main" to ent("light.kitchen_main", "off", buildJsonObject { put("friendly_name", "Kitchen") }),
            "light.laundry_main" to ent("light.laundry_main", "off", buildJsonObject { put("friendly_name", "Laundry") }),
        )
        val inferred = HouseholdMagic.detectEmergency(inferredLeak, AppConfig(), areas, areaOf)
        assertNotNull(inferred)
        assertEquals("Laundry", inferred!!.areaName)
        assertEquals("Light Laundry 100%", inferred.actionLabel)
        assertEquals(listOf("light.laundry_main"), inferred.emergencyCalls.map { it.entityId })

        // Unassigned leak sensor with no matching area must NOT turn on lights in other rooms and must not repeat name
        val unassignedLeak = mapOf(
            "binary_sensor.mystery_leak" to ent("binary_sensor.mystery_leak", "on", buildJsonObject {
                put("device_class", "moisture"); put("friendly_name", "Under Floor Sensor")
            }),
            "light.kitchen_main" to ent("light.kitchen_main", "off", buildJsonObject { put("friendly_name", "Kitchen") }),
        )
        val unknownRoom = HouseholdMagic.detectEmergency(unassignedLeak, AppConfig(), areas, areaOf)
        assertNotNull(unknownRoom)
        assertNull(unknownRoom!!.areaName)
        assertTrue(unknownRoom.emergencyCalls.isEmpty())
        assertFalse(unknownRoom.detail.contains("at Under Floor Sensor"))
        assertTrue(unknownRoom.detail.contains("no room assigned"))
    }

    @Test
    fun anomalySentinelDetectsFridgeSpikeAndLateGarageDoor() {
        val lateNight = ZonedDateTime.of(2026, 12, 5, 23, 30, 0, 0, ZoneId.of("UTC"))
        val nowMs = lateNight.toInstant().toEpochMilli()
        val oldSec = (nowMs - 45 * 60_000L) / 1000.0
        val entities = mapOf(
            "sensor.kitchen_fridge_power" to ent("sensor.kitchen_fridge_power", "340", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Kitchen Fridge Power")
            }, lastChangedSec = oldSec),
            "cover.garage_door" to ent("cover.garage_door", "open", buildJsonObject {
                put("device_class", "garage"); put("friendly_name", "Garage Door")
            }, lastChangedSec = oldSec),
        )
        val alerts = HouseholdMagic.detectAnomalies(entities, AppConfig(), emptyMap(), lateNight, nowMs)
        assertTrue(alerts.any { it.id.startsWith("anomaly_fridge") })
        assertTrue(alerts.any { it.id.startsWith("anomaly_garage") })
    }

    @Test
    fun anomalySentinelParsesMilliwattAndMegawattUnitsDistinctly() {
        val afternoon = ZonedDateTime.of(2026, 12, 5, 14, 0, 0, 0, ZoneId.of("UTC"))
        val nowMs = afternoon.toInstant().toEpochMilli()
        val oldSec = (nowMs - 30 * 60_000L) / 1000.0
        val entities = mapOf(
            "sensor.tiny_fridge_power" to ent("sensor.tiny_fridge_power", "2000", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "mW"); put("friendly_name", "Fridge Mini Power")
            }, lastChangedSec = oldSec),
            "sensor.mega_freezer_power" to ent("sensor.mega_freezer_power", "0.001", buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "MW"); put("friendly_name", "Freezer Power")
            }, lastChangedSec = oldSec),
        )
        // 2000 mW = 2W (must NOT look like 2,000 MW!), whereas 0.001 MW = 1,000W (> 280W threshold!)
        val alerts = HouseholdMagic.detectAnomalies(entities, AppConfig(), emptyMap(), afternoon, nowMs)
        assertFalse("2000 mW must equal 2W and not trigger spike", alerts.any { it.id.contains("tiny_fridge") })
        assertTrue("0.001 MW must equal 1000W and trigger spike", alerts.any { it.id.contains("mega_freezer") })
    }

    @Test
    fun smartPlugCycleTrackerDetectsKettleStartAndFinish() {
        val tracker = HouseholdMagic.SmartPlugCycleTracker()
        val cfg = AppConfig()
        fun plug(w: Int) = mapOf(
            "sensor.kettle_power" to ent("sensor.kettle_power", w.toString(), buildJsonObject {
                put("device_class", "power"); put("unit_of_measurement", "W"); put("friendly_name", "Kettle Power")
            }),
        )
        // Ramp up & run kettle for 30s
        tracker.update(plug(1800), cfg, nowMs = 0L)
        val running = tracker.update(plug(1800), cfg, nowMs = 6_000L)
        assertEquals(1, running.size)
        assertTrue(running.first().running)

        // Still running at 30s
        tracker.update(plug(1800), cfg, nowMs = 30_000L)
        // Drops to 0W and holds for 12s -> finished!
        tracker.update(plug(0), cfg, nowMs = 35_000L)
        val finished = tracker.update(plug(0), cfg, nowMs = 47_000L)
        assertEquals(1, finished.size)
        assertTrue(finished.first().finished)
        assertEquals("Kettle", finished.first().name)
    }

    @Test
    fun solarSoilingDetectorFlagsSustainedClearDayDrop() {
        val cleanSamples = listOf(
            HouseholdMagic.ClearDaySolarSample("2026-12-01", 28.0, 30.0, 0.93),
            HouseholdMagic.ClearDaySolarSample("2026-12-02", 29.0, 30.0, 0.97),
            HouseholdMagic.ClearDaySolarSample("2026-12-03", 28.5, 30.0, 0.95),
            HouseholdMagic.ClearDaySolarSample("2026-12-04", 29.0, 30.0, 0.97),
        )
        assertNull(HouseholdMagic.SolarSoilingAnalyzer.evaluate(cleanSamples))

        val dustySamples = listOf(
            HouseholdMagic.ClearDaySolarSample("2026-12-01", 25.0, 30.0, 0.83),
            HouseholdMagic.ClearDaySolarSample("2026-12-02", 24.5, 30.0, 0.82),
            HouseholdMagic.ClearDaySolarSample("2026-12-03", 24.0, 30.0, 0.80),
            HouseholdMagic.ClearDaySolarSample("2026-12-04", 24.0, 30.0, 0.80),
        )
        val report = HouseholdMagic.SolarSoilingAnalyzer.evaluate(dustySamples)
        assertNotNull(report)
        assertTrue(report!!.dropPercent >= 12)
    }

    @Test
    fun targetedCallingResolvesOccupiedSpeakersAndLights() {
        val areas = listOf(Area("living", "Living Room", null), Area("office", "Office", null))
        val areaOf = mapOf(
            "media_player.living_speaker" to "living",
            "light.living_main" to "living",
            "media_player.office_speaker" to "office",
            "light.office_lamp" to "office",
            "binary_sensor.office_motion" to "office",
        )
        val entities = mapOf(
            "media_player.living_speaker" to ent("media_player.living_speaker", "idle", buildJsonObject { put("friendly_name", "Living Speaker") }),
            "light.living_main" to ent("light.living_main", "on", buildJsonObject { put("friendly_name", "Living Main") }),
            "media_player.office_speaker" to ent("media_player.office_speaker", "idle", buildJsonObject { put("friendly_name", "Office Speaker") }),
            "light.office_lamp" to ent("light.office_lamp", "on", buildJsonObject { put("friendly_name", "Office Lamp") }),
            "binary_sensor.office_motion" to ent("binary_sensor.office_motion", "on", buildJsonObject { put("device_class", "motion") }),
        )
        val targets = HouseholdMagic.resolveOccupiedTargets(entities, AppConfig(), areas, areaOf)
        assertEquals(listOf("media_player.office_speaker"), targets.speakerIds)
        assertEquals(listOf("light.office_lamp"), targets.lightIds)
        assertEquals(listOf("Office"), targets.areaNames)
    }

    @Test
    fun dailyBriefEveningWrapAndBedroomWindDownBuildExpectedPlans() {
        val morning = ZonedDateTime.of(2026, 12, 5, 7, 30, 0, 0, ZoneId.of("UTC"))
        val events = listOf(
            Event(Cal("cal.home", "Home", Color.Blue), "Recycling Bin Pickup", true, morning.plusDays(1), morning.plusDays(1).plusHours(1), ""),
            Event(Cal("cal.home", "Home", Color.Blue), "Dentist", false, morning.plusHours(2), morning.plusHours(3), ""),
        )
        val brief = HouseholdMagic.buildDailyBrief(events, emptyMap(), AppConfig(), null, emptyList(), morning)
        assertNotNull(brief)
        assertFalse(brief!!.isEvening)
        assertTrue(brief.binOrDeliveryNote!!.contains("Recycling Bin"))

        val evening = ZonedDateTime.of(2026, 12, 5, 21, 0, 0, 0, ZoneId.of("UTC"))
        val wrap = HouseholdMagic.buildDailyBrief(events, emptyMap(), AppConfig(), null, emptyList(), evening)
        assertNotNull(wrap)
        assertTrue(wrap!!.isEvening)
        assertTrue(wrap.binOrDeliveryNote!!.contains("put bins out"))

        val windDown = HouseholdMagic.buildBedroomWindDown(
            areaName = "Kids Bedroom",
            lights = listOf(ent("light.kids_ceiling", "on", buildJsonObject { put("supported_color_modes", JsonArray(listOf(JsonPrimitive("color_temp")))) })),
            blinds = listOf(ent("cover.kids_blind", "open", buildJsonObject { put("current_position", 80) })),
            climates = listOf(ent("climate.kids_ac", "cool", buildJsonObject { put("current_temperature", 25.0) })),
            players = listOf(ent("media_player.kids_speaker", "playing")),
        )
        assertNotNull(windDown)
        assertEquals(4, windDown!!.calls.size)
    }

    @Test
    fun severeWeatherAutopilotAndSleepCoachWorkCorrectly() {
        val now = ZonedDateTime.of(2026, 12, 5, 8, 0, 0, 0, ZoneId.of("UTC"))
        val smokeEntities = mapOf(
            "sensor.aqi" to ent("sensor.aqi", "145", buildJsonObject { put("device_class", "aqi") }),
            "cover.skylight_1" to ent("cover.skylight_1", "open"),
            "fan.living_purifier" to ent("fan.living_purifier", "off", buildJsonObject { put("friendly_name", "Living Air Purifier") }),
        )
        val smokeCfg = AppConfig(entities = EntityConfig(rainCovers = listOf("cover.skylight_1")))
        val alert = HouseholdMagic.detectSevereWeather(smokeEntities, smokeCfg, null, now)
        assertNotNull(alert)
        assertEquals("smoke", alert!!.kind)
        assertEquals(2, alert.actions.first().calls.size)

        val metrics = listOf(
            HouseholdMagic.OvernightRoomMetrics(
                areaId = "master",
                areaName = "Master Bedroom",
                nightDateIso = now.toLocalDate().toString(),
                maxCo2Ppm = 1420.0,
                maxTempC = 23.0,
                minTempC = 21.0,
            ),
        )
        val sleepReport = HouseholdMagic.BedroomSleepCoach.evaluateMorningReport(metrics, now)
        assertNotNull(sleepReport)
        assertTrue(sleepReport!!.headline.contains("1420"))
    }

    @Test
    fun intercomSpeakersDeduplicatesAndPrefersNativeCastOverMusicAssistant() {
        val entities = mapOf(
            "media_player.kids_room_speaker" to ent("media_player.kids_room_speaker", "off", buildJsonObject { put("friendly_name", "Kids Google Mini") }),
            "media_player.kids_google_mini" to ent("media_player.kids_google_mini", "idle", buildJsonObject { put("friendly_name", "Kids Google Mini"); put("mass_player_type", "player") }),
            "media_player.kids_google_mini_2" to ent("media_player.kids_google_mini_2", "idle", buildJsonObject { put("friendly_name", "Kids Google Mini") }),
            "media_player.all_speakers" to ent("media_player.all_speakers", "off", buildJsonObject { put("friendly_name", "All speakers") }),
            "media_player.living_room_tv_remote" to ent("media_player.living_room_tv_remote", "on", buildJsonObject { put("friendly_name", "Living Room TV") }),
            "media_player.work_macbook_pro" to ent("media_player.work_macbook_pro", "idle", buildJsonObject { put("friendly_name", "Work MacBook Pro") }),
            "media_player.office_speaker" to ent("media_player.office_speaker", "off", buildJsonObject { put("friendly_name", "Office speaker") }),
            "media_player.office_speaker_4" to ent("media_player.office_speaker_4", "idle", buildJsonObject { put("friendly_name", "Office speaker") }),
        )
        val platforms = mapOf(
            "media_player.kids_room_speaker" to "cast",
            "media_player.kids_google_mini" to "music_assistant",
            "media_player.kids_google_mini_2" to "music_assistant",
            "media_player.all_speakers" to "cast",
            "media_player.living_room_tv_remote" to "androidtv_remote",
            "media_player.work_macbook_pro" to "music_assistant",
            "media_player.office_speaker" to "cast",
            "media_player.office_speaker_4" to "music_assistant",
        )
        val devices = mapOf(
            "media_player.kids_room_speaker" to com.houseconsole.app.ha.HaSocket.Device("Kids Google Mini", "Google Nest Mini", "Google Inc."),
            "media_player.kids_google_mini" to com.houseconsole.app.ha.HaSocket.Device("Kids Google Mini", "Google Nest Mini", "Google Inc."),
            "media_player.office_speaker" to com.houseconsole.app.ha.HaSocket.Device("Office speaker", "Google Home Max", "Google Inc."),
            "media_player.office_speaker_4" to com.houseconsole.app.ha.HaSocket.Device("Office speaker", "Dashboard display", "Music Assistant"),
        )
        val speakers = EntityResolver.intercomSpeakers(AppConfig(), entities, platforms, devices, mapOf("media_player.kids_room_speaker" to "kids_room"))
        assertEquals(listOf("media_player.kids_room_speaker", "media_player.office_speaker"), speakers.map { it.id })
    }

    @Test
    fun primaryTtsEntityAcceptsUnknownStateAndPrioritizesModernEngines() {
        val entities = mapOf(
            "tts.google_en_com" to ent("tts.google_en_com", "unknown"),
            "tts.google_ai_tts" to ent("tts.google_ai_tts", "unknown"),
            "tts.demo" to ent("tts.demo", "2026-12-08T10:00:00+00:00"),
            "tts.offline_tts" to ent("tts.offline_tts", "unavailable"),
        )
        assertEquals("tts.google_ai_tts", EntityResolver.primaryTtsEntity(entities)?.id)
    }
}

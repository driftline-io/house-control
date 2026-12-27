package com.houseconsole.wear

import com.houseconsole.wear.core.WearAccessControl
import com.houseconsole.wear.core.WearArea
import com.houseconsole.wear.core.WearConnectionConfig
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.core.WearDoorbellAlert
import com.houseconsole.wear.core.WearEntity
import com.houseconsole.wear.core.WearGlanceSnapshot
import com.houseconsole.wear.core.WearLiveState
import com.houseconsole.wear.core.WearPersonRole
import com.houseconsole.wear.core.WearSharedEntityConfig
import com.houseconsole.wear.core.WearSharedEvConfig
import com.houseconsole.wear.core.WearSharedFamilyLocatorConfig
import com.houseconsole.wear.core.WearSharedHomeConfig
import com.houseconsole.wear.core.WearSharedTimer
import com.houseconsole.wear.core.WearUrlPolicy
import com.houseconsole.wear.core.WearUserAccessPolicy
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class WearSyncAndDomainEdgeTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun syncModelsAndLegacyEvResolutionRoundTrip() {
        val alert = WearDoorbellAlert(
            timestampMs = 1_765_000_000_000L,
            cameraName = "Porch",
            quickReplies = listOf("Be right there", "Leave at door"),
            speakerEntityId = "media_player.porch",
            porchLightId = "light.porch",
        )
        assertEquals(alert, json.decodeFromString<WearDoorbellAlert>(json.encodeToString(alert)))

        val snap = WearGlanceSnapshot(
            homeName = "Oakridge",
            isOnline = true,
            lightsOn = 4,
            lightsTotal = 12,
            indoorTempC = 22.4,
            solarKw = 5.2,
            freePower = true,
            peopleHomeCount = 2,
        )
        assertEquals(snap, json.decodeFromString<WearGlanceSnapshot>(json.encodeToString(snap)))

        val emptyConn = WearConnectionConfig()
        assertFalse(emptyConn.hasHaUrl)
        assertEquals("", emptyConn.haAuthBase)
        val lanOnly = WearConnectionConfig(haLocalUrl = "http://192.168.1.5:8123")
        assertTrue(lanOnly.hasHaUrl)
        assertEquals("http://192.168.1.5:8123", lanOnly.haAuthBase)
        val both = lanOnly.copy(haRemoteUrl = "https://ha.example.com")
        assertEquals("https://ha.example.com", both.haAuthBase)

        val legacy = WearSharedEntityConfig(evName = "Ioniq 5", evPrefix = "ioniq5", evBatteryLevel = "sensor.ioniq5_soc")
        assertEquals(1, legacy.resolvedEvs().size)
        assertEquals("Ioniq 5", legacy.resolvedEvs()[0].name)

        val emptyShared = WearSharedHomeConfig(homeName = "Oakridge")
        assertTrue(emptyShared.entities.resolvedEvs().isEmpty())

        assertEquals("http://ha.internal:8123", WearUrlPolicy.normalizeUrl("ha.internal:8123", defaultHttps = true))
        assertEquals("http://172.16.10.2:8123", WearUrlPolicy.normalizeUrl("172.16.10.2:8123", defaultHttps = true))
        assertEquals("", WearUrlPolicy.normalizeUrl("   ", defaultHttps = true))
        assertFalse(WearUrlPolicy.isLocalAddress("not a url"))
    }

    @Test
    fun energyHelpersFormatUnitsAndStatesAcrossDischargingAndGridImport() {
        val cfg = WearSharedEntityConfig(
            pvPower = "sensor.pv",
            loadPower = "sensor.load",
            batteryPower = "sensor.bat_kw",
            batterySoc = "sensor.bat_soc",
            gridImportPower = "sensor.imp",
            gridExportPower = "sensor.exp",
        )
        val discharging = mapOf(
            "sensor.pv" to WearEntity("sensor.pv", "0.0", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.load" to WearEntity("sensor.load", "1.8", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.bat_kw" to WearEntity("sensor.bat_kw", "-1.4", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.bat_soc" to WearEntity("sensor.bat_soc", "50"),
            "sensor.imp" to WearEntity("sensor.imp", "0.4", buildJsonObject { put("unit_of_measurement", "kW") }),
            "sensor.exp" to WearEntity("sensor.exp", "0.0", buildJsonObject { put("unit_of_measurement", "kW") }),
        )
        val sum = WearDomainResolver.energy(discharging, cfg)
        assertTrue(sum.hasAnyData)
        assertFalse(sum.freePower)
        assertEquals("Discharging", sum.batteryStateLabel)
        assertEquals(0.4, sum.netGridKw!!, 0.01)

        val steady = discharging + ("sensor.bat_kw" to WearEntity("sensor.bat_kw", "0.02"))
        assertEquals("Steady", WearDomainResolver.energy(steady, cfg).batteryStateLabel)

        val exportOnly = mapOf("sensor.exp" to WearEntity("sensor.exp", "2.5"))
        assertEquals(-2.5, WearDomainResolver.energy(exportOnly, cfg).netGridKw!!, 0.01)
        assertFalse(WearDomainResolver.energy(emptyMap(), cfg).hasAnyData)
        assertEquals("Idle", WearDomainResolver.energy(emptyMap(), cfg).batteryStateLabel)
        assertNull(WearDomainResolver.energy(emptyMap(), cfg).netGridKw)

        assertEquals("—", WearDomainResolver.formatKw(null))
        assertEquals("650 W", WearDomainResolver.formatKw(0.65))
        assertEquals("3.4 kW", WearDomainResolver.formatKw(3.42))
    }

    @Test
    fun roomsClimatesVehiclesSecurityScenesTimersTempAndAutoOffWork() {
        val nowMs = 1_765_000_000_000L
        val cfg = WearSharedEntityConfig(
            poolHeater = "climate.pool",
            weatherEntity = "weather.custom",
            evs = listOf(WearSharedEvConfig(name = "Model 3", prefix = "m3", batteryLevel = "sensor.m3_soc", range = "sensor.m3_range", lock = "lock.m3_lock")),
            sharedTimers = listOf(
                WearSharedTimer("t_done", "Done", endEpochMs = nowMs - 1_000L),
                WearSharedTimer("t_long", "", endEpochMs = nowMs + 3_900_000L),
            ),
            familyLocator = WearSharedFamilyLocatorConfig(
                hiddenPersonIds = listOf("person.hidden"),
                pausedMembers = mapOf("person.expired_pause" to nowMs - 5_000L),
            ),
        )
        val entities = mapOf(
            "light.kitchen" to WearEntity("light.kitchen", "on"),
            "light.group" to WearEntity("light.group", "on", buildJsonObject { put("entity_id", JsonArray(listOf(JsonPrimitive("light.kitchen")))) }),
            "cover.kitchen_blind" to WearEntity("cover.kitchen_blind", "open"),
            "climate.kitchen" to WearEntity("climate.kitchen", "cool", buildJsonObject { put("current_temperature", 23.0) }),
            "climate.pool" to WearEntity("climate.pool", "heat", buildJsonObject { put("current_temperature", 29.0) }),
            "climate.m3_hvac" to WearEntity("climate.m3_hvac", "heat", buildJsonObject { put("current_temperature", 20.0) }),
            "switch.fan" to WearEntity("switch.fan", "off"),
            "sensor.m3_soc" to WearEntity("sensor.m3_soc", "62"),
            "sensor.m3_range" to WearEntity("sensor.m3_range", "280", buildJsonObject { put("unit_of_measurement", "mi") }),
            "sensor.m3_speed" to WearEntity("sensor.m3_speed", "30", buildJsonObject { put("unit_of_measurement", "mph") }),
            "lock.m3_lock" to WearEntity("lock.m3_lock", "unlocked"),
            "binary_sensor.smoke" to WearEntity("binary_sensor.smoke", "on", buildJsonObject { put("device_class", "smoke") }, lastChangedSec = 10.0),
            "scene.movie" to WearEntity("scene.movie", "scening"),
            "timer.egg" to WearEntity("timer.egg", "active", buildJsonObject { put("remaining", "0:02:00") }),
            "timer.kitchen_ac_auto_off" to WearEntity(
                "timer.kitchen_ac_auto_off",
                "active",
                buildJsonObject { put("finishes_at", Instant.ofEpochMilli(nowMs + 45_000L).toString()) },
            ),
            "weather.custom" to WearEntity("weather.custom", "sunny", buildJsonObject { put("temperature", 24.5) }),
            "person.hidden" to WearEntity("person.hidden", "home", buildJsonObject { put("source", "device_tracker.h") }),
            "person.expired_pause" to WearEntity("person.expired_pause", "home", buildJsonObject { put("source", "device_tracker.ep") }),
            "sensor.expired_phone_battery" to WearEntity("sensor.expired_phone_battery", "47", buildJsonObject { put("device_class", "battery") }),
        )
        val areas = listOf(WearArea("kitchen", "Kitchen"), WearArea("empty", "Empty"))
        val areaOf = mapOf(
            "light.kitchen" to "kitchen",
            "light.group" to "kitchen",
            "cover.kitchen_blind" to "kitchen",
            "climate.kitchen" to "kitchen",
            "climate.pool" to "kitchen",
            "climate.m3_hvac" to "kitchen",
            "switch.fan" to "kitchen",
        )
        val rooms = WearDomainResolver.rooms(areas, entities, areaOf, cfg)
        assertEquals(1, rooms.size)
        assertEquals(1, rooms[0].lights.size) // light group excluded
        assertEquals(1, rooms[0].climates.size) // pool + EV climate excluded
        assertEquals(1, rooms[0].openCovers)
        assertEquals(1, rooms[0].activeClimates)

        val evs = WearDomainResolver.vehicles(entities, cfg)
        assertEquals(1, evs.size)
        assertEquals("Driving", evs[0].stateLabel)
        assertEquals("mi", evs[0].rangeUnit)
        assertEquals(false, evs[0].locked)
        assertEquals(48.28, evs[0].speedKmh!!, 0.1)

        val sec = WearDomainResolver.security(entities, cfg)
        assertTrue(sec.locks.isEmpty()) // EV lock excluded
        assertEquals(1, sec.recentAlerts.size)

        val fam = WearDomainResolver.family(entities, cfg, nowMs = nowMs)
        assertEquals(1, fam.size)
        assertFalse(fam[0].isPaused)
        assertEquals(47, fam[0].batteryPct)

        assertEquals(1, WearDomainResolver.scenes(entities).size)
        val timers = WearDomainResolver.timers(entities, cfg, nowMs = nowMs)
        assertEquals(3, timers.size) // t_long + timer.egg + timer.kitchen_ac_auto_off (t_done excluded)
        assertEquals("Timer", timers[0].label)
        assertEquals("1h 5m", timers[0].remainingText)
        assertEquals("42s", WearDomainResolver.formatDuration(42))
        assertEquals(23.0, WearDomainResolver.indoorTemp(entities, cfg)!!, 0.01)
        assertEquals(24.5, WearDomainResolver.weatherTemp(entities, cfg)!!, 0.01)
        assertEquals("Off in <1m", WearDomainResolver.climateAutoOffText("climate.kitchen", entities, nowMs))
        assertNull(WearDomainResolver.climateAutoOffText("climate.none", entities, nowMs))

        val homeNameFallback = WearLiveState(entities = mapOf("zone.home" to WearEntity("zone.home", "zoning", buildJsonObject { put("friendly_name", "Maple Ridge") })))
        assertEquals("Maple Ridge", homeNameFallback.homeName)
        assertEquals("House Control", WearLiveState().homeName)
        assertTrue(WearAccessControl.hasAnyRestriction(WearUserAccessPolicy(hideExactGps = true)))
        assertEquals(WearPersonRole.UNSPECIFIED, WearAccessControl.resolvePersonRole(null, emptyMap(), emptyMap()))
    }
}

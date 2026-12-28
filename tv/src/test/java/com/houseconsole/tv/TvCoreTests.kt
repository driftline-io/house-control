package com.houseconsole.tv

import com.houseconsole.core.ha.NightSkyEngine
import com.houseconsole.tv.core.TvAccessControl
import com.houseconsole.tv.core.TvArea
import com.houseconsole.tv.core.TvDomainResolver
import com.houseconsole.tv.core.TvEntity
import com.houseconsole.tv.core.TvEntityConfig
import com.houseconsole.tv.core.TvPairingServer
import com.houseconsole.tv.core.TvPairingSession
import com.houseconsole.tv.core.TvPersonRole
import com.houseconsole.tv.core.TvQrEncoder
import com.houseconsole.tv.core.TvSensitiveActionPolicy
import com.houseconsole.tv.core.TvSharedHomeConfig
import com.houseconsole.tv.core.TvTariffConfig
import com.houseconsole.tv.core.TvTariffWindow
import com.houseconsole.tv.core.TvUrlPolicy
import com.houseconsole.tv.core.TvUserAccessPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class TvCoreTests {

    private val testJson = Json { ignoreUnknownKeys = true }

    @Test
    fun urlPolicyEnforcesHttpsForRemoteAndAllowsLanHttp() {
        assertEquals("http://192.168.1.50:8123", TvUrlPolicy.normalizeUrl("192.168.1.50:8123", defaultHttps = false))
        assertEquals("http://homeassistant.local:8123", TvUrlPolicy.normalizeUrl("http://homeassistant.local:8123/", defaultHttps = false))
        assertEquals("https://ha.example.com", TvUrlPolicy.normalizeUrl("http://ha.example.com", defaultHttps = true))
        assertEquals("https://ha.example.com", TvUrlPolicy.normalizeUrl("ha.example.com", defaultHttps = true))
        assertTrue(TvUrlPolicy.isLocalAddress("http://10.0.0.5:8123"))
        assertTrue(TvUrlPolicy.isLocalAddress("http://127.0.0.1:8129"))
        assertTrue(TvUrlPolicy.isLocalAddress("http://[fd12:3456::1]:8123"))
        assertTrue(TvUrlPolicy.isLocalAddress("http://[fe80::1]:8123"))
        assertFalse(TvUrlPolicy.isLocalAddress("https://ha.example.com"))
        assertFalse(TvUrlPolicy.isLocalAddress("http://fd-home.example.com:8123"))
        assertFalse(TvUrlPolicy.isLocalAddress("http://fc-cdn.example.net:8123"))
        assertTrue(TvUrlPolicy.sameOrigin("https://ha.example.com/api/a", "https://ha.example.com:443/api/b"))
        assertFalse(TvUrlPolicy.sameOrigin("https://ha.example.com/api", "https://evil.example.com/api"))
        assertEquals("wss://ha.example.com/api/websocket", TvUrlPolicy.toWebSocketUrl("https://ha.example.com/"))
        assertEquals("ws://192.168.1.10:8123/api/websocket", TvUrlPolicy.toWebSocketUrl("http://192.168.1.10:8123"))
    }

    @Test
    fun qrEncoderProducesValidMatrixWithFinderPatterns() {
        val url = "http://192.168.1.142:49201/?pair=0123456789abcdef01234567"
        val qr = TvQrEncoder.encode(url)
        // 55 bytes -> Version 3 (29x29) or Version 4 (33x33)
        assertTrue("Expected valid QR size >= 29, got ${qr.size}", qr.size >= 29)
        // Top-left 7x7 finder outer border must be dark, inner 5x5 border light, 3x3 center dark
        for (i in 0..6) {
            assertTrue(qr.get(i, 0))
            assertTrue(qr.get(i, 6))
            assertTrue(qr.get(0, i))
            assertTrue(qr.get(6, i))
        }
        assertFalse(qr.get(1, 1))
        assertTrue(qr.get(3, 3))
        // Dark module at (8, size - 8)
        assertTrue(qr.get(8, qr.size - 8))
    }

    @Test
    fun pairingServerHelpersEscapeHtmlAndParseQueriesSafely() {
        assertEquals("&lt;script&gt;alert(&quot;x&quot;)&lt;/script&gt;", TvPairingServer.escapeHtml("<script>alert(\"x\")</script>"))
        val parsed = TvPairingServer.parseQuery("pin=123456&local_url=http%3A%2F%2F192.168.1.10%3A8123&token=abc%20123")
        assertEquals("123456", parsed["pin"])
        assertEquals("http://192.168.1.10:8123", parsed["local_url"])
        assertEquals("abc 123", parsed["token"])
        assertTrue(TvPairingServer.constantTimeEquals("123456", "123456"))
        assertFalse(TvPairingServer.constantTimeEquals("123456", "654321"))
        assertFalse(TvPairingServer.constantTimeEquals("", ""))
    }

    @Test
    fun energyFlowDecompositionBalancesSolarBatteryGridAndEv() {
        val flows = TvDomainResolver.computeEnergyFlows(
            solarKw = 6.84,
            loadKw = 2.95,
            batteryKw = 2.40,
            importKw = 0.0,
            exportKw = 1.49,
            carKw = 7.20,
        )
        assertEquals(2.95, flows.solarToHome, 0.01)
        assertEquals(2.40, flows.solarToBattery, 0.01)
        assertEquals(1.49, flows.solarToGrid, 0.01)
        assertEquals(0.0, flows.batteryToHome, 0.01)
        assertEquals(0.0, flows.gridToHome, 0.01)
        assertEquals(7.20, flows.homeToEv, 0.01)
    }

    @Test
    fun tariffWindowAndEnergySummaryDetectFreePower() {
        val tariff = TvTariffConfig(
            enabled = true,
            importWindows = listOf(
                TvTariffWindow("Free Power", 11, 14, 0.0),
                TvTariffWindow("Peak", 16, 21, 0.55),
            ),
        )
        val entities = mapOf(
            "sensor.solar_power" to TvEntity("sensor.solar_power", "5.5", JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("kW")))),
            "sensor.home_battery_power" to TvEntity("sensor.home_battery_power", "2.0", JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("kW")))),
            "sensor.home_battery_soc" to TvEntity("sensor.home_battery_soc", "82"),
            "sensor.grid_import_power" to TvEntity("sensor.grid_import_power", "0.0", JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("kW")))),
            "sensor.grid_export_power" to TvEntity("sensor.grid_export_power", "1.0", JsonObject(mapOf("unit_of_measurement" to JsonPrimitive("kW")))),
        )
        val summary = TvDomainResolver.resolveEnergy(entities, TvEntityConfig(tariff = tariff), emptyList(), nowHour = 12)
        assertTrue(summary.hasData)
        assertTrue(summary.isFreePower)
        assertEquals("Free Power", summary.tariffLabel)
        assertEquals(2.5, summary.homeLoadKw, 0.01)
    }

    @Test
    fun sensitiveActionAndAccessControlPoliciesEnforced() {
        assertTrue(TvSensitiveActionPolicy.requiresHoldToConfirm("lock", "unlock", "lock.front_door"))
        assertFalse(TvSensitiveActionPolicy.requiresHoldToConfirm("lock", "lock", "lock.front_door"))
        assertTrue(TvSensitiveActionPolicy.requiresHoldToConfirm("alarm_control_panel", "alarm_disarm"))
        assertTrue(TvSensitiveActionPolicy.requiresHoldToConfirm("cover", "open_cover", "cover.garage_door", deviceClass = "garage"))
        assertFalse(TvSensitiveActionPolicy.requiresHoldToConfirm("cover", "open_cover", "cover.living_blinds", deviceClass = "blind"))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("lock", "unlock", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("scene", "turn_on", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("button", "press", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("remote", "send_command", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("cover", "set_cover_position", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("cover", "toggle", isRestricted = true))
        assertTrue(TvSensitiveActionPolicy.isBlockedForRestrictedSession("switch", "turn_on", isRestricted = true, explicitlyAllowed = false))
        assertFalse(TvSensitiveActionPolicy.isBlockedForRestrictedSession("switch", "turn_on", isRestricted = true, explicitlyAllowed = true))
        assertFalse(TvSensitiveActionPolicy.isBlockedForRestrictedSession("light", "toggle", isRestricted = true))

        val expired = TvUserAccessPolicy(
            userId = "guest-1",
            displayName = "Weekend Guest",
            enabled = true,
            allowedAreaIds = listOf("living_room"),
            expiresAtMs = 1_000L,
        )
        val locked = TvAccessControl.resolveActivePolicy("guest-1", "Weekend Guest", isAdmin = false, policies = listOf(expired), nowMs = 2_000L)
        assertNotNull(locked)
        assertTrue(TvAccessControl.isExpiredPolicy(locked, nowMs = 2_000L))
        assertTrue(TvAccessControl.filterAreas(listOf(TvArea("living_room", "Living Room")), locked).isEmpty())

        val childPolicy = TvUserAccessPolicy(
            userId = "kid-1",
            displayName = "Mia",
            enabled = true,
            allowedAreaIds = listOf("kids_room"),
        )
        assertNull(TvAccessControl.resolveActivePolicy("kid-1", "Mia", isAdmin = true, policies = listOf(childPolicy)))
        assertNotNull(TvAccessControl.resolveActivePolicy("kid-1", "Mia", isAdmin = false, policies = listOf(childPolicy)))

        val areas = listOf(TvArea("kids_room", "Kids Room"), TvArea("living_room", "Living Room"))
        assertEquals(listOf("kids_room"), TvAccessControl.filterAreas(areas, childPolicy).map { it.id })

        val role = TvAccessControl.resolvePersonRole(
            personId = "person.mia",
            labelsOf = mapOf("person.mia" to setOf("child")),
            entities = mapOf("person.mia" to TvEntity("person.mia", "home")),
        )
        assertEquals(TvPersonRole.CHILD, role)
    }

    @Test
    fun nightSkyEngineComputesVisibleStarsAndMoonPhase() {
        val dt = ZonedDateTime.of(2026, 12, 16, 11, 0, 0, 0, ZoneOffset.UTC)
        val jd = NightSkyEngine.julianDate(dt.toInstant().epochSecond.toDouble())
        val lst = NightSkyEngine.localSiderealDegrees(jd, 144.98)
        val visible = NightSkyEngine.BRIGHT_STARS.count { s ->
            NightSkyEngine.equatorialToHorizontal(s.raHours, s.decDeg, lst, -37.81).altDeg > 0.0
        }
        assertTrue("Expected bright stars above horizon, got $visible", visible >= 10)
        assertTrue(NightSkyEngine.moonPhaseName(dt).isNotBlank())
    }

    @Test
    fun tvEntityAndDomainResolverHandleEmptyJsonNullAndLongTextSafely() {
        val long120 = "Extremely Long Television Living Room Entertainment Center Area Name That Must Not Crash Or Break TV Layouts 1234567890"
        val nullEntity = TvEntity(
            id = "light.living_tv_strip",
            state = "on",
            attrs = JsonObject(
                mapOf(
                    "friendly_name" to kotlinx.serialization.json.JsonNull,
                    "unit_of_measurement" to kotlinx.serialization.json.JsonNull,
                    "temperature" to kotlinx.serialization.json.JsonNull,
                ),
            ),
        )
        assertFalse("TvEntity.name must not leak 'null'", nullEntity.name.equals("null", ignoreCase = true))
        assertNull(nullEntity.str("friendly_name"))
        assertNull(nullEntity.dbl("temperature"))

        val emptyEnergy = TvDomainResolver.resolveEnergy(emptyMap(), TvEntityConfig(), emptyList(), nowHour = 12)
        assertFalse(emptyEnergy.hasData)
        assertEquals(0.0, emptyEnergy.solarKw, 0.001)
        assertEquals(0.0, emptyEnergy.homeLoadKw, 0.001)

        val longEntities = mapOf(
            "light.long" to TvEntity("light.long", "on", JsonObject(mapOf("friendly_name" to JsonPrimitive(long120)))),
            "camera.long" to TvEntity("camera.long", "streaming", JsonObject(mapOf("friendly_name" to JsonPrimitive(long120)))),
        )
        assertEquals(long120, longEntities["light.long"]!!.name)
        assertEquals(1, TvDomainResolver.resolveCameras(longEntities, emptyList(), emptyMap()).size)
        assertTrue(TvDomainResolver.resolveEvs(emptyMap(), TvEntityConfig()).isEmpty())
        assertTrue(TvDomainResolver.resolveFamily(emptyMap()).isEmpty())
        assertTrue(TvDomainResolver.resolveScenes(emptyMap()).isEmpty())
        assertNull(TvDomainResolver.resolveNowPlaying(emptyMap()))
        assertNull(TvDomainResolver.resolveWeather(emptyMap(), TvEntityConfig(), emptyList()))
    }

    @Test
    fun tvAccessPoliciesDecodeFromEntitiesSchemaAndBlockRestrictedTabsAndPeers() {
        val rawJson = """
            {
              "homeName": "Oakridge",
              "entities": {
                "excludedEntities": ["lock.secret_safe"],
                "userAccessPolicies": [
                  {
                    "userId": "u-maya",
                    "displayName": "Maya",
                    "allowedTabs": ["Family", "Climate"]
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = testJson.decodeFromString<TvSharedHomeConfig>(rawJson)
        assertEquals(listOf("lock.secret_safe"), parsed.entities.excludedEntities)
        val policy = TvAccessControl.resolveActivePolicy("u-maya", "Maya", isAdmin = false, policies = parsed.resolvedUserAccessPolicies())
        assertNotNull(policy)
        assertTrue(policy!!.enabled)

        // Tab-only policy must block cameras/locks even when area list is empty
        val tabs = TvAccessControl.allowedTabKeys(policy, TvPersonRole.CHILD, isAdmin = false)
        assertFalse("Cameras" in tabs)
        assertFalse("Energy" in tabs)
        assertTrue("Family" in tabs)
        assertTrue("Climate" in tabs)

        val entities = mapOf(
            "camera.porch" to TvEntity("camera.porch", "idle"),
            "lock.front_door" to TvEntity("lock.front_door", "locked"),
            "climate.maya" to TvEntity("climate.maya", "cool"),
            "person.maya" to TvEntity("person.maya", "home"),
        )
        val filtered = TvAccessControl.filterEntities(entities, mapOf("climate.maya" to "maya_room"), policy, isRestrictedChild = true)
        assertFalse("camera.porch" in filtered)
        assertFalse("lock.front_door" in filtered)
        assertTrue("person.maya" in filtered)

        // Pairing peer/origin checks reject public peers and cross-origin hosts
        assertTrue(TvPairingServer.isAllowedPeer(java.net.InetAddress.getByName("192.168.1.25")))
        assertFalse(TvPairingServer.isAllowedPeer(java.net.InetAddress.getByName("8.8.8.8")))
        val sess = TvPairingSession(running = true, lanIp = "192.168.1.10", port = 45678, pin = "123456", nonce = "0123456789abcdef0123456789abcdef")
        assertTrue(TvPairingServer.isAllowedRequestOrigin(mapOf("host" to "192.168.1.10:45678", "origin" to "http://192.168.1.10:45678"), sess))
        assertFalse(TvPairingServer.isAllowedRequestOrigin(mapOf("host" to "192.168.1.10:45678", "origin" to "http://evil.example.com"), sess))
    }

    @Test
    fun appSchemaEvsPrefixAndTariffDecodeCleanlyOnTv() {
        val raw = """
            {
              "homeName": "Oakridge Home",
              "entities": {
                "tariff": {
                  "enabled": true,
                  "currencySymbol": "£",
                  "useTou": true,
                  "peakRate": 0.48,
                  "peakStartHour": 16,
                  "peakEndHour": 20,
                  "offPeakRate": 0.14,
                  "offPeakStartHour": 22,
                  "offPeakEndHour": 6
                },
                "evs": [
                  {
                    "name": "Model Y",
                    "prefix": "model_y",
                    "batteryLevel": "sensor.model_y_battery_level",
                    "charging": "sensor.model_y_charging",
                    "location": "device_tracker.model_y_location"
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = testJson.decodeFromString<TvSharedHomeConfig>(raw)
        val entities = mapOf(
            "sensor.model_y_battery_level" to TvEntity("sensor.model_y_battery_level", "84"),
            "sensor.model_y_charging" to TvEntity("sensor.model_y_charging", "Charging"),
            "device_tracker.model_y_location" to TvEntity("device_tracker.model_y_location", "home"),
            "cover.model_y_frunk" to TvEntity("cover.model_y_frunk", "closed"),
            "lock.model_y_doors" to TvEntity("lock.model_y_doors", "locked"),
            "sensor.solar_power" to TvEntity("sensor.solar_power", "2400"),
        )
        val evs = TvDomainResolver.resolveEvs(entities, parsed.entities)
        assertEquals(1, evs.size)
        assertEquals("Model Y", evs[0].name)
        assertEquals(84, evs[0].socPct)
        assertTrue(evs[0].isCharging)
        assertTrue(evs[0].atHome)
        assertEquals("cover.model_y_frunk", evs[0].frunkEntityId)
        assertEquals("lock.model_y_doors", evs[0].lockEntityId)
        val energy = TvDomainResolver.resolveEnergy(entities, parsed.entities, evs, nowHour = 18)
        assertEquals("£", energy.currencySymbol)
        assertEquals("Peak", energy.tariffLabel)
        assertEquals(0.48, energy.tariffRate!!, 0.001)
    }

    @Test
    fun tvMotionLevelResolutionRespectsPrefsAndOsReducedMotion() {
        assertEquals(com.houseconsole.tv.ui.TvMotionLevel.FULL, com.houseconsole.tv.ui.TvMotionLevel.resolve("full", osReduced = false))
        assertEquals(com.houseconsole.tv.ui.TvMotionLevel.REDUCED, com.houseconsole.tv.ui.TvMotionLevel.resolve("full", osReduced = true))
        assertEquals(com.houseconsole.tv.ui.TvMotionLevel.REDUCED, com.houseconsole.tv.ui.TvMotionLevel.resolve("reduced", osReduced = false))
        assertEquals(com.houseconsole.tv.ui.TvMotionLevel.STILL, com.houseconsole.tv.ui.TvMotionLevel.resolve("still", osReduced = false))
        assertEquals(com.houseconsole.tv.ui.TvMotionLevel.STILL, com.houseconsole.tv.ui.TvMotionLevel.resolve("still", osReduced = true))
    }

    @Test
    fun tvSchemaV2AndOverviewPoliciesFailClosed() {
        val v2LightsOnly = TvUserAccessPolicy(
            userId = "u-v2",
            enabled = true,
            allowedTabs = emptyList(),
            allowedSubViews = listOf("lights"),
            schemaVersion = 2,
        )
        val v2Tabs = TvAccessControl.allowedTabKeys(v2LightsOnly, TvPersonRole.UNSPECIFIED, isAdmin = false)
        assertTrue("Rooms" in v2Tabs)
        assertFalse("Cameras" in v2Tabs)
        assertFalse("Energy" in v2Tabs)
        assertFalse("Climate" in v2Tabs)

        val ents = mapOf(
            "light.living" to TvEntity("light.living", "on"),
            "cover.garage" to TvEntity("cover.garage", "closed"),
            "lock.front" to TvEntity("lock.front", "locked"),
            "camera.porch" to TvEntity("camera.porch", "idle"),
        )
        val areaOf = mapOf("light.living" to "living", "cover.garage" to "garage", "lock.front" to "entry")
        val filteredV2 = TvAccessControl.filterEntities(ents, areaOf, v2LightsOnly)
        assertTrue("light.living" in filteredV2)
        assertFalse("cover.garage" in filteredV2)
        assertFalse("lock.front" in filteredV2)
        assertFalse("camera.porch" in filteredV2)

        val overviewOnly = TvUserAccessPolicy(userId = "u-home", enabled = true, allowedTabs = listOf("Overview"))
        val filteredHome = TvAccessControl.filterEntities(ents, areaOf, overviewOnly)
        assertFalse("light.living" in filteredHome)
        assertFalse("lock.front" in filteredHome)
        assertFalse("camera.porch" in filteredHome)
    }
}

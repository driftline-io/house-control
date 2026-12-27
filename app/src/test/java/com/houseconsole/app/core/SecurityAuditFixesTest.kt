package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.GuestPinSecurity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Security regression tests covering origin validation, captive-portal LAN defenses,
 * model path-traversal validation, burglar-alarm lock safety, access-control deny-by-default,
 * remote URL HTTPS normalization, and Guest PIN salted hashing + lockout backoff.
 */
class SecurityAuditFixesTest {

    private fun ent(
        id: String,
        state: String,
        attrs: JsonObject = JsonObject(emptyMap()),
    ) = Entity(id = id, state = state, attrs = attrs, lastChanged = 0.0)

    @Test
    fun endpointsSameOriginRejectsSpoofingAndDowngrades() {
        val base = "https://ha.example.com"
        assertTrue(Endpoints.isSameOrigin("https://ha.example.com/api/camera_proxy/cam1", base))
        assertTrue(Endpoints.isSameOrigin("https://ha.example.com:443/api/states", base))
        // Reject authority spoofing, subdomain tricks, HTTP downgrade, port change, and third parties
        assertFalse(Endpoints.isSameOrigin("https://ha.example.com@evil.com/api/states", base))
        assertFalse(Endpoints.isSameOrigin("https://ha.example.com.evil.com/api/states", base))
        assertFalse(Endpoints.isSameOrigin("http://ha.example.com/api/states", base))
        assertFalse(Endpoints.isSameOrigin("https://ha.example.com:8443/api/states", base))
        assertFalse(Endpoints.isSameOrigin("https://cdn.example.net/img.jpg", base))
    }

    @Test
    fun endpointsLocalAddressDetectsPrivateNetworksOnly() {
        assertTrue(Endpoints.isLocalAddress("http://192.168.1.50:8123"))
        assertTrue(Endpoints.isLocalAddress("http://10.0.0.5:8123"))
        assertTrue(Endpoints.isLocalAddress("http://172.16.0.10:8123"))
        assertFalse(Endpoints.isLocalAddress("http://100.100.10.2:8123")) // CGNAT requires HTTPS, never cleartext HTTP
        assertTrue(Endpoints.isLocalAddress("http://homeassistant.local:8123"))
        assertTrue(Endpoints.isLocalAddress("http://127.0.0.1:8123"))
        assertTrue(Endpoints.isLocalAddress("http://[fd12:3456:789a::1]:8123"))
        assertTrue(Endpoints.isLocalAddress("http://[fc00::1]:8123"))
        assertTrue(Endpoints.isLocalAddress("http://[fe80::1]:8123"))
        assertFalse(Endpoints.isLocalAddress("http://ha.example.com"))
        assertFalse(Endpoints.isLocalAddress("http://8.8.8.8:8123"))
        assertFalse(Endpoints.isLocalAddress("http://172.32.0.1:8123"))
        assertFalse(Endpoints.isLocalAddress("http://fd-ha.example.com:8123"))
        assertFalse(Endpoints.isLocalAddress("http://fc-cdn.example.net"))
    }

    @Test
    fun endpointsHaManifestRejectsCaptivePortals() {
        val realHa = """{"name":"Home Assistant","short_name":"Assistant","start_url":"/?homescreen=1"}"""
        val captiveHtml = """<!doctype html><html><body>Welcome to Airport Wi-Fi</body></html>"""
        val fakeJson = """{"name":"Router Admin","start_url":"/"}"""

        assertTrue(Endpoints.isValidHaManifest("application/manifest+json", realHa))
        assertTrue(Endpoints.isValidHaManifest("application/json; charset=utf-8", realHa))
        assertFalse(Endpoints.isValidHaManifest("text/html", captiveHtml))
        assertFalse(Endpoints.isValidHaManifest("text/html", realHa))
        assertFalse(Endpoints.isValidHaManifest("application/json", fakeJson))
        assertFalse(Endpoints.isValidHaManifest("application/json", ""))
    }

    @Test
    fun burglarAlarmNeverUnlocksDoorsWhileSmokeDoes() {
        val cfg = AppConfig()
        val areas = listOf(Area(id = "entry", name = "Entry", floor = null))
        val areaOf = mapOf("light.entry" to "entry", "lock.front_door" to "entry")

        val baseEntities = mapOf(
            "light.entry" to ent("light.entry", "off", JsonObject(mapOf("friendly_name" to JsonPrimitive("Entry Light")))),
            "lock.front_door" to ent("lock.front_door", "locked", JsonObject(mapOf("friendly_name" to JsonPrimitive("Front Door")))),
        )

        val alarmTriggered = baseEntities + (
            "alarm_control_panel.home" to ent(
                "alarm_control_panel.home",
                "triggered",
                JsonObject(mapOf("friendly_name" to JsonPrimitive("Home Alarm"))),
            )
        )
        val alarmEm = HouseholdMagic.detectEmergency(alarmTriggered, cfg, areas, areaOf)
        assertNotNull(alarmEm)
        assertEquals("alarm", alarmEm!!.kind)
        assertFalse(
            "Burglar alarm must NEVER emit lock.unlock",
            alarmEm.emergencyCalls.any { it.domain == "lock" && it.service == "unlock" },
        )
        assertTrue(
            "Burglar alarm should still illuminate lights",
            alarmEm.emergencyCalls.any { it.domain == "light" && it.service == "turn_on" },
        )

        val smokeTriggered = baseEntities + (
            "binary_sensor.hall_smoke" to ent(
                "binary_sensor.hall_smoke",
                "on",
                JsonObject(mapOf("device_class" to JsonPrimitive("smoke"), "friendly_name" to JsonPrimitive("Hall Smoke"))),
            )
        )
        val fireEm = HouseholdMagic.detectEmergency(smokeTriggered, cfg, areas, areaOf)
        assertNotNull(fireEm)
        assertEquals("fire", fireEm!!.kind)
        assertTrue(
            "Smoke/fire emergency should include lock.unlock for escape",
            fireEm.emergencyCalls.any { it.domain == "lock" && it.service == "unlock" },
        )
    }

    @Test
    fun userAccessControlDeniesUnassignedControllableDomainsByDefault() {
        val policy = UserAccessPolicy(
            userId = "u_kid",
            displayName = "Kid",
            enabled = true,
            allowedTabs = listOf("Areas", "Family"),
            allowedAreaIds = listOf("kid_room"),
            allowedEntitiesByArea = mapOf("kid_room" to listOf("light.kid_lamp")),
        )
        val entities = mapOf(
            "light.kid_lamp" to ent("light.kid_lamp", "off"),
            "light.other_kid_light" to ent("light.other_kid_light", "off"),
            "automation.alarm_disarm" to ent("automation.alarm_disarm", "on"),
            "siren.house_siren" to ent("siren.house_siren", "off"),
            "valve.water_main" to ent("valve.water_main", "open"),
            "input_text.ha_secret" to ent("input_text.ha_secret", "abc"),
            "person.alex" to ent(
                "person.alex",
                "home",
                JsonObject(
                    mapOf(
                        "source" to JsonPrimitive("device_tracker.alex_phone"),
                        "device_trackers" to JsonArray(listOf(JsonPrimitive("device_tracker.alex_phone"))),
                    ),
                ),
            ),
            "device_tracker.alex_phone" to ent("device_tracker.alex_phone", "home"),
            "device_tracker.unifi_nas" to ent("device_tracker.unifi_nas", "home"),
            "sensor.house_console_alex_location" to ent("sensor.house_console_alex_location", "home"),
        )
        val areaOf = mapOf(
            "light.kid_lamp" to "kid_room",
            "light.other_kid_light" to "kid_room",
        )
        val filtered = UserAccessControl.filterEntities(entities, areaOf, policy)

        assertTrue("Allowed bedroom lamp should be visible", "light.kid_lamp" in filtered)
        assertFalse("Disallowed bedroom light should be hidden", "light.other_kid_light" in filtered)
        assertFalse("Unassigned automation must be denied", "automation.alarm_disarm" in filtered)
        assertFalse("Unassigned siren must be denied", "siren.house_siren" in filtered)
        assertFalse("Unassigned valve must be denied", "valve.water_main" in filtered)
        assertFalse("Unassigned input_text must be denied", "input_text.ha_secret" in filtered)
        assertTrue("Person-linked tracker should remain visible for Family tab", "device_tracker.alex_phone" in filtered)
        assertFalse("Non-person UniFi device_tracker must be hidden", "device_tracker.unifi_nas" in filtered)
        assertTrue("Location sensor should remain visible", "sensor.house_console_alex_location" in filtered)
    }

    @Test
    fun appConfigNormalizeUrlDefaultsRemoteToHttpsAndLocalToHttp() {
        assertEquals("https://ha.example.com", AppConfig.normalizeUrl("ha.example.com/", defaultHttps = true))
        assertEquals("http://192.168.1.50:8123", AppConfig.normalizeUrl("192.168.1.50:8123/", defaultHttps = true))
        assertEquals("http://homeassistant.local:8123", AppConfig.normalizeUrl("homeassistant.local:8123", defaultHttps = true))
        assertEquals("http://192.168.1.50:8123", AppConfig.normalizeUrl("192.168.1.50:8123", defaultHttps = false))
    }

    @Test
    fun guestPinSecuritySaltedHashAndExponentialLockout() {
        assertTrue(GuestPinSecurity.isValidNewPin("4829"))
        assertTrue(GuestPinSecurity.isValidNewPin("12345678"))
        assertFalse(GuestPinSecurity.isValidNewPin("123"))
        assertFalse(GuestPinSecurity.isValidNewPin("abcd"))

        val salt1 = GuestPinSecurity.generateSalt()
        val salt2 = GuestPinSecurity.generateSalt()
        val hash1 = GuestPinSecurity.hashPinBytes("4829", salt1)
        val hash2 = GuestPinSecurity.hashPinBytes("4829", salt2)
        assertFalse("Random salts must produce distinct hashes", hash1.contentEquals(hash2))
        assertTrue(GuestPinSecurity.verifyHashBytes("4829", salt1, hash1))
        assertFalse(GuestPinSecurity.verifyHashBytes("0000", salt1, hash1))

        assertEquals(0L, GuestPinSecurity.lockoutDurationMs(0))
        assertEquals(0L, GuestPinSecurity.lockoutDurationMs(4))
        assertEquals(30_000L, GuestPinSecurity.lockoutDurationMs(5))
        assertEquals(60_000L, GuestPinSecurity.lockoutDurationMs(6))
        assertEquals(120_000L, GuestPinSecurity.lockoutDurationMs(7))
        assertEquals(240_000L, GuestPinSecurity.lockoutDurationMs(8))
        assertEquals(300_000L, GuestPinSecurity.lockoutDurationMs(9)) // capped at 5 min
        assertEquals(300_000L, GuestPinSecurity.lockoutDurationMs(20))
    }

    @Test
    fun sanitizedForSharedSyncStripsGuestWifiPasswordAndFilePaths() {
        val cfg = EntityConfig(
            guestStay = GuestStayConfig(enabled = true, wifiSsid = "GuestNet", wifiPassword = "super-secret-password"),
            evImageUrl = "file:///data/user/0/car.png",
        )
        val clean = cfg.sanitizedForSharedSync()
        assertEquals("", clean.guestStay.wifiPassword)
        assertEquals("GuestNet", clean.guestStay.wifiSsid)
        assertEquals("", clean.evImageUrl)
    }

    @Test
    fun localMcpFramingReadsMultibyteUtf8ByBytesAndCapsHeaderLines() {
        val utf8Json = """{"method":"tools/call","note":"Living Room Café 22°C ☀️"}"""
        val rawBytes = utf8Json.toByteArray(Charsets.UTF_8)
        assertTrue("Expected UTF-8 byte length > char length", rawBytes.size > utf8Json.length)
        val decoded = LocalMcpGateway.readExactBodyUtf8(java.io.ByteArrayInputStream(rawBytes), rawBytes.size)
        assertEquals(utf8Json, decoded)

        val line = LocalMcpGateway.readAsciiLine(java.io.ByteArrayInputStream("Authorization: Bearer tok\r\nNext".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("Authorization: Bearer tok", line)

        val oversized = ByteArray(10_000) { 'A'.code.toByte() }
        val threw = runCatching { LocalMcpGateway.readAsciiLine(java.io.ByteArrayInputStream(oversized)) }.isFailure
        assertTrue("Oversized header line must be rejected", threw)
    }
}

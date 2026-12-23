package com.houseconsole.app.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SharedHomeConfigTest {

    @Test
    fun roundTripThroughHaEventPayload() {
        val local = AppConfig(
            homeName = "Sample Home",
            haLocalUrl = "http://192.168.1.50:8123",
            haRemoteUrl = "https://ha.example.com",
            authMode = AppConfig.AUTH_OAUTH,
            oauthClientId = "https://ha.example.com",
            enable3d = true,
            houseLocalUrl = "http://192.168.1.50:8080",
            houseRemoteUrl = "https://updates.example.com",
            setupComplete = true,
            entities = EntityConfig(
                pvPower = "sensor.solar_pv",
                evName = "Family EV",
                broadcastScript = "script.broadcast_message",
            ),
        )

        val shared = local.toSharedHomeConfig(updatedAt = 1_733_000_000_000L)
        val payload = AppConfig.buildHaConfigEventPayload(shared)
        val parsed = AppConfig.parseSharedFromHaEntity(
            state = "1733000000000",
            attrs = payload,
        )

        assertNotNull(parsed)
        assertEquals(shared, parsed)
    }

    @Test
    fun parseSharedFromStringAttributeAndStateTimestamp() {
        val attrs = buildJsonObject {
            put("config", """{"homeName":"Lake House","enable3d":false,"entities":{"evName":"Bolt"}}""")
        }
        val parsed = AppConfig.parseSharedFromHaEntity(state = "1733000005000", attrs = attrs)
        assertNotNull(parsed)
        assertEquals("Lake House", parsed!!.homeName)
        assertEquals("Bolt", parsed.entities.evName)
        assertEquals(1_733_000_005_000L, parsed.updatedAt)
    }

    @Test
    fun parseReturnsNullForMissingOrInvalidConfig() {
        assertNull(AppConfig.parseSharedFromHaEntity("unknown", JsonObject(emptyMap())))
        assertNull(
            AppConfig.parseSharedFromHaEntity(
                "unknown",
                buildJsonObject { put("config", JsonPrimitive("not-json")) },
            ),
        )
    }

    @Test
    fun withSharedHomeConfigPreservesDeviceLocalFields() {
        val wifePhone = AppConfig(
            homeName = "",
            haLocalUrl = "http://192.168.1.50:8123",
            haRemoteUrl = "https://ha.example.com",
            authMode = AppConfig.AUTH_TOKEN,
            oauthClientId = "",
            setupComplete = true,
        )
        val shared = SharedHomeConfig(
            updatedAt = 1_733_000_010_000L,
            homeName = "Sample Home",
            enable3d = true,
            houseLocalUrl = "http://192.168.1.50:8080",
            entities = EntityConfig(pvPower = "sensor.solar_pv", aqiEntity = "sensor.aqi"),
        )

        val merged = wifePhone.withSharedHomeConfig(shared)
        // Shared fields applied
        assertEquals("Sample Home", merged.homeName)
        assertEquals(true, merged.enable3d)
        assertEquals("http://192.168.1.50:8080", merged.houseLocalUrl)
        assertEquals("sensor.solar_pv", merged.entities.pvPower)
        assertEquals("sensor.aqi", merged.entities.aqiEntity)
        assertEquals(1_733_000_010_000L, merged.lastSyncedConfigAt)
        // Device-local fields preserved
        assertEquals("http://192.168.1.50:8123", merged.haLocalUrl)
        assertEquals("https://ha.example.com", merged.haRemoteUrl)
        assertEquals(AppConfig.AUTH_TOKEN, merged.authMode)
        assertEquals(true, merged.setupComplete)
    }

    @Test
    fun roundTripThroughLovelaceStorageDocumentAndMappingCheck() {
        val empty = EntityConfig(maintenanceSeeded = true)
        assertEquals(false, empty.hasAnyEntityMapping())

        val configured = EntityConfig(
            pvPower = "sensor.solar_pv",
            evs = listOf(EvConfig(name = "Main EV", batteryLevel = "sensor.ev_soc")),
            doorbellCamera = "camera.front_door",
        )
        assertEquals(true, configured.hasAnyEntityMapping())

        val shared = SharedHomeConfig(
            updatedAt = 1_733_000_099_000L,
            homeName = "Shared House",
            enable3d = true,
            houseLocalUrl = "http://192.168.1.10:7420",
            entities = configured,
        )
        val doc = AppConfig.buildLovelaceConfigDoc(shared)
        val parsed = AppConfig.parseSharedFromLovelaceDoc(doc)
        assertNotNull(parsed)
        assertEquals(shared, parsed)
    }

    @Test
    fun device3dOverrideStaysLocalAcrossSharedSyncAndPreservesOta() {
        val tablet = AppConfig(
            haLocalUrl = "http://192.168.1.50:8123",
            enable3d = true,
            device3dOverride = false,
            houseLocalUrl = "http://192.168.1.50:7420",
            houseRemoteUrl = "https://updates.example.com",
            setupComplete = true,
        )
        assertEquals(false, tablet.effectiveEnable3d)
        assertEquals(false, tablet.hasHouseServer)
        // Disabling the per-device flag on a tablet must NOT break in-app OTA updates
        assertEquals("https://updates.example.com", tablet.effectiveOtaUrl)

        val shared = SharedHomeConfig(
            updatedAt = 1_733_000_200_000L,
            homeName = "Shared House",
            enable3d = true,
            houseLocalUrl = "http://192.168.1.50:7420",
            houseRemoteUrl = "https://updates.example.com",
        )
        val merged = tablet.withSharedHomeConfig(shared)
        // Household config keeps enable3d=true, while this tablet stays 2D-only
        assertEquals(true, merged.enable3d)
        assertEquals(false, merged.device3dOverride)
        assertEquals(false, merged.hasHouseServer)
        assertEquals("https://updates.example.com", merged.effectiveOtaUrl)

        val reEnabled = merged.copy(device3dOverride = true)
        assertEquals(true, reEnabled.effectiveEnable3d)
        assertEquals(true, reEnabled.hasHouseServer)
    }
}

package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseControlProtocolTest {
    @Test
    fun urlPolicyNormalizesAndDetectsLocalAndOrigin() {
        assertEquals("http://192.168.1.50:8123", HaUrlPolicy.normalizeUrl("192.168.1.50:8123/", defaultHttps = false))
        assertEquals("https://ha.example.com", HaUrlPolicy.normalizeUrl("http://ha.example.com", defaultHttps = true))
        assertTrue(HaUrlPolicy.isLocalAddress("http://[fe80::1]:8123"))
        assertFalse(HaUrlPolicy.isLocalAddress("not a url"))
        assertFalse(HaUrlPolicy.isLocalAddress("https://100.64.0.10:8123"))
        assertFalse(HaUrlPolicy.isSameOrigin("https://user:pass@ha.example.com/a", "https://ha.example.com/b"))
        assertTrue(HaUrlPolicy.isSameOrigin("https://ha.example.com:443/a", "https://ha.example.com/b"))
        assertEquals("wss://ha.example.com/api/websocket", HaUrlPolicy.toWebSocketUrl("https://ha.example.com/"))
    }

    @Test
    fun parseDeltaAndApplyToStateSnapshot() {
        val initialRaw = Json.parseToJsonElement(
            """
            {
              "version": 3,
              "state": {
                "version": 3,
                "updated_at_ms": 1000,
                "batons": {
                  "meds": { "id": "meds", "title": "Daily Meds", "done_at_ms": 900, "done_by": "Sam" }
                },
                "appliance_claims": {},
                "promises": [{"id": "p1"}],
                "thermostats": [{"id": "vt1"}]
              }
            }
            """.trimIndent(),
        ).jsonObject
        val snap = HouseControlProtocol.parseStateSnapshot(initialRaw)
        assertEquals(3L, snap.version)
        assertEquals("Sam", snap.batons["meds"]?.doneBy)
        assertEquals(1, snap.promiseCount)
        assertEquals(1, snap.thermostatCount)

        val deltaRaw = Json.parseToJsonElement(
            """
            {
              "version": 4,
              "updated_at_ms": 2000,
              "changed": ["appliance_claims", "unknown_section"],
              "appliance_claims": {
                "sensor.washer_power": {
                  "entity_id": "sensor.washer_power",
                  "appliance_name": "Washer",
                  "claimed_by": "Alex",
                  "claimed_at_ms": 2000
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        val delta = HouseControlProtocol.parseDeltaEvent(deltaRaw)
        assertEquals(listOf("appliance_claims"), delta.changed)
        val merged = HouseControlProtocol.applyDelta(snap, delta)
        assertEquals(4L, merged.version)
        assertEquals("Alex", merged.applianceClaims["sensor.washer_power"]?.claimedBy)
        assertEquals("Sam", merged.batons["meds"]?.doneBy)
    }

    @Test
    fun sharedTimerEndEpochResolvesLegacyAndCanonicalFields() {
        val canonical = Json.parseToJsonElement("""{"id":"t1","endEpochMs":99000}""").jsonObject
        val legacy = Json.parseToJsonElement("""{"id":"t1","endsAtMs":77000}""").jsonObject
        assertEquals(99000L, HouseControlProtocol.resolveTimerEndEpochMs(canonical))
        assertEquals(77000L, HouseControlProtocol.resolveTimerEndEpochMs(legacy))
    }
}

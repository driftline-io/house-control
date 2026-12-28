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

    @Test
    fun mergeBatonAndClaimIgnoreUnrelatedGlobalTimestampBumps() {
        val snap = HouseControlProtocol.parseStateSnapshot(
            Json.parseToJsonElement(
                """
                {
                  "version": 8,
                  "updated_at_ms": 90000,
                  "batons_updated_at_ms": 1000,
                  "claims_updated_at_ms": 1000,
                  "batons": {
                    "meds": { "id": "meds", "title": "Meds", "done_at_ms": 0, "done_by": "" }
                  },
                  "appliance_claims": {
                    "sensor.washer": { "entity_id": "sensor.washer", "appliance_name": "Washer", "claimed_by": "", "claimed_at_ms": 0 }
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )
        // Optimistic local tap at 5000ms must NOT be wiped by global updated_at_ms=90000ms when section ts is 1000ms
        val (doneAt, doneBy) = HouseControlProtocol.mergeBatonState("meds", localDoneAtMs = 5000L, localDoneBy = "Sam", snapshot = snap)
        assertEquals(5000L, doneAt)
        assertEquals("Sam", doneBy)

        val (claimBy, claimAt) = HouseControlProtocol.mergeApplianceClaimState("sensor.washer", localClaimedBy = "Alex", localClaimedAtMs = 5000L, snapshot = snap)
        assertEquals("Alex", claimBy)
        assertEquals(5000L, claimAt)

        // Newer section-specific remote clear DOES clear local state
        val deltaClear = HouseControlProtocol.parseDeltaEvent(
            Json.parseToJsonElement(
                """
                {
                  "version": 9,
                  "updated_at_ms": 95000,
                  "batons_updated_at_ms": 8000,
                  "changed": ["batons"],
                  "batons": {
                    "meds": { "id": "meds", "title": "Meds", "done_at_ms": 0, "done_by": "" }
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )
        val merged = HouseControlProtocol.applyDelta(snap, deltaClear)
        val (clearedAt, clearedBy) = HouseControlProtocol.mergeBatonState("meds", localDoneAtMs = 5000L, localDoneBy = "Sam", snapshot = merged)
        assertEquals(0L, clearedAt)
        assertEquals("", clearedBy)
    }

    @Test
    fun newLightScheduleAndEnergyWatchCommandsAreRegisteredAndSerialized() {
        assertTrue("light_schedules" in HouseControlProtocol.EXPECTED_CAPABILITIES)
        assertTrue("energy_watch" in HouseControlProtocol.EXPECTED_CAPABILITIES)
        assertTrue("light_schedules" in HouseControlProtocol.TRACKED_SECTIONS)
        assertTrue("energy_watch" in HouseControlProtocol.TRACKED_SECTIONS)
        val skip = HouseControlProtocol.skipLightSchedulePayload("porch", "off_only")
        assertEquals("{\"schedule_id\":\"porch\",\"mode\":\"off_only\"}", skip.toString())
        val trig = HouseControlProtocol.triggerLightSchedulePayload("porch", phase = "on", dryRunOnly = true)
        assertEquals("{\"schedule_id\":\"porch\",\"phase\":\"on\",\"dry_run\":true}", trig.toString())
        assertTrue("emergency_safeties" in HouseControlProtocol.EXPECTED_CAPABILITIES)
        assertTrue("kept_quiet" in HouseControlProtocol.EXPECTED_CAPABILITIES)
        assertTrue("kept_quiet" in HouseControlProtocol.TRACKED_SECTIONS)
        assertTrue("automation_respect" in HouseControlProtocol.TRACKED_SECTIONS)
        val reh = HouseControlProtocol.rehearseEmergencyPayload(2, 1, listOf("valve.main"))
        assertEquals("{\"room_speaker_count\":2,\"phone_target_count\":1,\"valve_entity_ids\":[\"valve.main\"]}", reh.toString())
    }
}

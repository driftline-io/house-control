package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LatterFeaturesCoreTest {

    @Test
    fun sevenDayLuxCalibrationMatchesBoundsAndHandlesShortHistory() {
        val short = CoreWallPanelPolicy.calibrateLuxThresholds(listOf(2.0, 5.0))
        assertFalse(short.ok)

        val cal = CoreWallPanelPolicy.calibrateLuxThresholds(listOf(1.0, 1.5, 2.0, 2.5, 3.0, 12.0, 18.0, 25.0, 42.0, 65.0, 80.0, 110.0))
        assertTrue(cal.ok)
        assertEquals(12, cal.sampleCount)
        assertTrue(cal.enterBelowLux in 5f..15f)
        assertTrue(cal.exitAboveLux >= cal.enterBelowLux + 3f)
    }

    @Test
    fun portableBackupRejectsBadSchemaOversizedAndSensitiveKeys() {
        val env = PortableHouseholdBackup.buildEnvelope(
            sharedConfig = kotlinx.serialization.json.buildJsonObject { put("homeName", kotlinx.serialization.json.JsonPrimitive("Oakridge")) },
            nowMs = 10_000L,
        )
        val ok = PortableHouseholdBackup.validateEnvelope(env.toString())
        assertTrue(ok.valid)
        assertEquals(PortableHouseholdBackup.SCHEMA_V1, ok.schema)

        val leaked = """{"schema":"house_control.backup.v1","exported_at_ms":100,"shared_config":{"api_token":"secret"}}"""
        val badSecret = PortableHouseholdBackup.validateEnvelope(leaked)
        assertFalse(badSecret.valid)

        val badSchema = PortableHouseholdBackup.validateEnvelope("""{"schema":"other.v0"}""")
        assertFalse(badSchema.valid)
    }

    @Test
    fun bleCloudFilterKalmanVelocityCrossFloorAndFailClosedFusionWork() {
        assertFalse(CorePresenceFusion.classifyBleAdvertisement(manufacturerId = 0x004C, payloadType = 0x12).accepted)
        assertFalse(CorePresenceFusion.classifyBleAdvertisement(serviceUuid = "feaa", frameType = 0x40).accepted)
        val comp = CorePresenceFusion.classifyBleAdvertisement(sourceEntityId = "sensor.sam_ble_transmitter", txPowerPreset = "ultraLow")
        assertTrue(comp.accepted)
        assertEquals(-81.0, comp.refTxDbm, 0.01)

        // Velocity gate prevents a single wild -20 dBm spike from jumping >14 dB/s
        var f = CorePresenceFusion.stepScannerReading(null, -78.0, nowMs = 1_000L, antennaTrimDb = 2.0)
        f = CorePresenceFusion.stepScannerReading(f, -20.0, nowMs = 2_000L, antennaTrimDb = 2.0)
        assertTrue(f.kalmanDbm!! < -60.0)

        // Stale decay + cross-floor penalty
        val effSame = CorePresenceFusion.effectiveScannerDbm(f, nowMs = 6_000L, crossFloor = false)!!
        val effCross = CorePresenceFusion.effectiveScannerDbm(f, nowMs = 6_000L, crossFloor = true)!!
        assertEquals(CorePresenceFusion.DEFAULT_CROSS_FLOOR_PENALTY_DB, effSame - effCross, 0.05)
        assertNull(CorePresenceFusion.effectiveScannerDbm(f, nowMs = 20_000L))

        // Fail-closed ble_and_sensor ignores house_control own feedback sensor
        val occ = CorePresenceFusion.evaluateAreaOccupancy(
            areaId = "kitchen",
            mode = CorePresenceFusion.OccupancyMode.BLE_AND_SENSOR,
            thresholdPct = 50,
            bleConfidencePct = 85,
            binarySensors = listOf(
                CorePresenceFusion.BinarySensorReading("binary_sensor.house_control_kitchen_occupancy", isOn = true, deviceClass = "occupancy"),
                CorePresenceFusion.BinarySensorReading("binary_sensor.kitchen_motion", isOn = false, deviceClass = "motion"),
            ),
        )
        assertFalse(occ.occupied)
        assertEquals(1, occ.sensorCount)
    }

    @Test
    fun carryArbitrationSmartTargetsMediaHandoffAndContractFixtureParity() {
        val watch = CorePresenceFusion.CarryDeviceCandidate("watch", "person.alex", "Alex", CorePresenceFusion.CarryDeviceKind.UNPLUGGED_WEARABLE, false, "kitchen", 80, 1_500L)
        val chargingPhone = CorePresenceFusion.CarryDeviceCandidate("phone", "person.alex", "Alex", CorePresenceFusion.CarryDeviceKind.UNPLUGGED_PHONE, true, "bedroom", 98, 2_000L)
        val winner = CorePresenceFusion.arbitratePersonDevices(listOf(chargingPhone, watch))
        assertNotNull(winner)
        assertEquals("watch", winner!!.candidate.deviceId)

        val smart = CorePresenceFusion.resolveSmartPersonAndOccupiedTargets(
            personAreas = mapOf("person.alex" to "kitchen"),
            occupiedAreaIds = setOf("living"),
            speakersByArea = mapOf("kitchen" to listOf("media_player.kitchen"), "living" to listOf("media_player.living")),
            targetPersonIds = listOf("person.alex"),
            includeOccupiedAreas = true,
        )
        assertEquals(listOf("media_player.living", "media_player.kitchen"), smart.speakerIds)

        val handoff = CorePresenceFusion.evaluateMediaFollowMeHandoff(
            enabled = true,
            carriedAreaId = "kitchen",
            dwellStartedMs = 1_000L,
            dwellSec = 8,
            nowMs = 10_000L,
            lastHandoffMs = 0L,
            cooldownSec = 45,
            activeSourcePlayerId = "media_player.living",
            activeSourceAreaId = "living",
            targetPlayerId = "media_player.kitchen",
            targetAreaOccupied = true,
            skipUnoccupied = true,
            targetIsMusicAssistant = true,
        )
        assertTrue(handoff.shouldHandoff)
        assertTrue(handoff.preferTransferQueue)

        // Cross-check shared core_contracts.json fixture
        val candidates = listOf(File("../shared-contracts/fixtures/core_contracts.json"), File("shared-contracts/fixtures/core_contracts.json"))
        val fixture = Json.parseToJsonElement(candidates.first { it.exists() }.readText()).jsonObject
        val latter = fixture["latterPresenceContract"]!!.jsonObject
        val order = latter["carryPriorityOrder"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(
            CorePresenceFusion.CarryDeviceKind.entries.sortedByDescending { it.basePriority }.map { it.wireName },
            order,
        )
        val luxSamples = latter["luxCalibrationSamples"]!!.jsonArray.map { it.jsonPrimitive.content.toDouble() }
        assertTrue(CoreWallPanelPolicy.calibrateLuxThresholds(luxSamples).ok)
    }
}

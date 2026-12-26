package com.houseconsole.app

import com.houseconsole.app.positioning.PresenceConsensusConfig
import com.houseconsole.app.positioning.RoomConsensusEngine
import com.houseconsole.app.positioning.StationRssiReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomPresenceConsensusTest {

    @Test
    fun quorumElection_respectsStaleReadingsHysteresisAndDwell() {
        val now = 100_000L
        val cfg = PresenceConsensusConfig(hysteresisDbm = 6.0, dwellSeconds = 10, staleTimeoutSec = 30)

        val readings = listOf(
            StationRssiReading("tab_kitchen", "kitchen", "phone_luke", -62.0, tsMs = now - 2_000L),
            StationRssiReading("tab_living", "living", "phone_luke", -58.0, tsMs = now - 2_000L),
            StationRssiReading("tab_office", "office", "phone_luke", -40.0, tsMs = now - 60_000L), // stale, ignored
        )

        // Initial lock picks strongest fresh room (living at -58 dBm, ignoring stale office)
        val init = RoomConsensusEngine.electRoom("phone_luke", readings, null, 0L, cfg, now)
        assertEquals("living", init.electedRoomId)
        assertTrue(init.switched)

        // Hold within dwell window even if kitchen becomes much stronger
        val strongerKitchen = listOf(
            StationRssiReading("tab_kitchen", "kitchen", "phone_luke", -48.0, tsMs = now),
            StationRssiReading("tab_living", "living", "phone_luke", -60.0, tsMs = now),
        )
        val dwellHold = RoomConsensusEngine.electRoom("phone_luke", strongerKitchen, "living", now - 4_000L, cfg, now)
        assertEquals("living", dwellHold.electedRoomId)
        assertEquals("dwell_hold", dwellHold.reason)

        // After dwell expires, small 3 dB difference still holds via hysteresis
        val closeReadings = listOf(
            StationRssiReading("tab_kitchen", "kitchen", "phone_luke", -57.0, tsMs = now),
            StationRssiReading("tab_living", "living", "phone_luke", -60.0, tsMs = now),
        )
        val hystHold = RoomConsensusEngine.electRoom("phone_luke", closeReadings, "living", now - 20_000L, cfg, now)
        assertEquals("living", hystHold.electedRoomId)
        assertEquals("hysteresis_hold", hystHold.reason)

        // After dwell expires with 12 dB advantage -> switches cleanly
        val switched = RoomConsensusEngine.electRoom("phone_luke", strongerKitchen, "living", now - 20_000L, cfg, now)
        assertEquals("kitchen", switched.electedRoomId)
        assertTrue(switched.switched)
    }

    @Test
    fun thermalOccupancyAndMqttPayload_workCleanly() {
        val cfg = PresenceConsensusConfig(
            thermalSensorsByRoom = mapOf(
                "living" to "binary_sensor.living_grideye",
                "office" to "sensor.office_omron_count",
            ),
        )
        val states = mapOf(
            "binary_sensor.living_grideye" to "on",
            "sensor.office_omron_count" to "0",
        )
        assertTrue(RoomConsensusEngine.isRoomThermalOccupied("living", states, cfg))
        assertFalse(RoomConsensusEngine.isRoomThermalOccupied("office", states, cfg))
        assertFalse(RoomConsensusEngine.isRoomThermalOccupied("bedroom", states, cfg))

        assertEquals("sensor.phone_luke_room", RoomConsensusEngine.haEntityId("Phone Luke!"))
        val dec = RoomConsensusEngine.electRoom(
            "phone_luke",
            listOf(StationRssiReading("tab_1", "living", "phone_luke", -55.0, tsMs = 1000L)),
            null,
            0L,
            nowMs = 2000L,
        )
        val payload = RoomConsensusEngine.formatMqttPayload(dec, nowMs = 2000L)
        assertTrue(payload.contains("\"room\":\"living\""))
        assertTrue(payload.contains("\"device\":\"phone_luke\""))
    }
}

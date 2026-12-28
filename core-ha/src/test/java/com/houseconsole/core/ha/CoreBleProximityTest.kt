package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreBleProximityTest {

    @Test
    fun deduplicatesCachedRssiSmoothsAndDetectsStale() {
        var state = CoreBleProximity.ReadingState()
        state = CoreBleProximity.ingestRssi(state, rawRssi = -70, nowMs = 1_000L)
        assertEquals(1, state.sampleCount)
        assertEquals(CoreBleProximity.WarmthZone.WARM, state.zone)

        // Rapid identical cached callback within dedupe window should not inflate sample count
        val dup = CoreBleProximity.ingestRssi(state, rawRssi = -70, nowMs = 1_080L)
        assertEquals(1, dup.sampleCount)

        // Connected GATT poll with identical RSSI or elapsed interval is accepted
        val next = CoreBleProximity.ingestRssi(dup, rawRssi = -42, nowMs = 1_350L, fromConnectedGatt = true)
        assertEquals(2, next.sampleCount)
        assertTrue((next.smoothedRssi ?: -99.0) > -70.0)

        val stale = CoreBleProximity.evaluateFreshness(next, nowMs = 6_500L)
        assertEquals(CoreBleProximity.WarmthZone.STALE, stale.zone)
        assertNull(CoreBleProximity.beepIntervalMs(stale.zone, stale.smoothedRssi))
    }

    @Test
    fun mapsWarmthZonesAndCadences() {
        assertEquals(CoreBleProximity.WarmthZone.RIGHT_HERE, CoreBleProximity.zoneForRssi(-42.0))
        assertEquals(CoreBleProximity.WarmthZone.HOT, CoreBleProximity.zoneForRssi(-55.0))
        assertEquals(CoreBleProximity.WarmthZone.WARM, CoreBleProximity.zoneForRssi(-68.0))
        assertEquals(CoreBleProximity.WarmthZone.COOL, CoreBleProximity.zoneForRssi(-80.0))
        assertEquals(CoreBleProximity.WarmthZone.COLD, CoreBleProximity.zoneForRssi(-92.0))

        val rightHereBeep = CoreBleProximity.beepIntervalMs(CoreBleProximity.WarmthZone.RIGHT_HERE, -42.0)!!
        val coldBeep = CoreBleProximity.beepIntervalMs(CoreBleProximity.WarmthZone.COLD, -92.0)!!
        assertTrue(rightHereBeep < coldBeep)
    }

    @Test
    fun resolvesHaBtProxyRoomByMacOrName() {
        val snaps = listOf(
            CoreBleProximity.BtProxySnapshot(
                entityId = "sensor.bermuda_maya_phone_area",
                name = "Maya Phone BLE Area",
                state = "Kitchen",
                mac = "AA:BB:CC:DD:EE:11",
            ),
            CoreBleProximity.BtProxySnapshot(
                entityId = "sensor.ordinary_power",
                name = "Kitchen Power",
                state = "350",
            ),
        )
        assertEquals("Last seen in Kitchen", CoreBleProximity.resolveHaBtProxyRoom(snaps, "Maya", "aa-bb-cc-dd-ee-11"))
        assertNull(CoreBleProximity.resolveHaBtProxyRoom(snaps, "Garage Key", null))
    }
}

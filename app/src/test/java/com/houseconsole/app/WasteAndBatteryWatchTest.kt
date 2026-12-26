package com.houseconsole.app

import com.houseconsole.app.core.BatteryWatchStatus
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.WasteBin
import com.houseconsole.app.core.WasteCollectionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class WasteAndBatteryWatchTest {

    @Test
    fun wasteCollection_sortsByNextDateFormatsCountdownAndInfersColor() {
        val today = LocalDate.of(2026, 12, 27)
        val general = WasteBin("g", "General Landfill", WasteCollectionPolicy.colorForName("General landfill"), "2026-12-30")
        val recycling = WasteBin("r", "Yellow Recycling", WasteCollectionPolicy.colorForName("Recycling"), "2026-12-28")
        val green = WasteBin("o", "Green Organics", WasteCollectionPolicy.colorForName("Green organics"), "2026-12-27")

        assertEquals(0xFFEF4444L, general.colorHex)
        assertEquals(0xFFFACC15L, recycling.colorHex)
        assertEquals(0xFF22C55EL, green.colorHex)

        assertEquals("Today", WasteCollectionPolicy.countdownLabel(green, today))
        assertEquals("Tomorrow", WasteCollectionPolicy.countdownLabel(recycling, today))
        assertEquals("In 3 days", WasteCollectionPolicy.countdownLabel(general, today))

        val sorted = WasteCollectionPolicy.sortedByNext(listOf(general, recycling, green), today)
        assertEquals(listOf("o", "r", "g"), sorted.map { it.id })
    }

    @Test
    fun lowBatteryWatch_scansClassifiesAndSortsLowestFirst() {
        val entities = mapOf(
            "sensor.front_door_battery" to ("Front Door Lock Battery" to "8"),
            "sensor.hall_motion_battery" to ("Hall Motion Battery" to "20"),
            "sensor.kitchen_leak_battery" to ("Kitchen Leak Battery" to "85"),
            "sensor.living_temp" to ("Living Temp" to "22.5"),
        )
        val flagged = LowBatteryWatchPolicy.scan(entities, lowThresholdPct = 25, onlyFlagged = true)
        assertEquals(2, flagged.size)
        assertEquals("sensor.front_door_battery", flagged[0].entityId)
        assertEquals(BatteryWatchStatus.CRITICAL, flagged[0].status)
        assertEquals(BatteryWatchStatus.LOW, flagged[1].status)
    }
}

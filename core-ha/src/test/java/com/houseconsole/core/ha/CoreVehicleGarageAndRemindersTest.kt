package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CoreVehicleGarageAndRemindersTest {
    @Test
    fun evaluatesDateAndOdometerRemindersInUrgencyOrder() {
        val today = LocalDate.of(2026, 12, 31).toEpochDay()
        val meta = EvGarageMeta(
            powertrain = "ice",
            manualOnly = true,
            serviceDueDateIso = "2026-12-25", // overdue 6 days
            serviceDueOdometerKm = 50_400.0, // due soon (400 km remaining <= 1000)
            regoDueDateIso = "2027-01-15", // due soon (15 days)
            insuranceDueDateIso = "2027-06-01", // ok
        )
        val items = CoreVehicleGarageAndReminders.evaluateReminders(meta, currentOdometerKm = 50_000.0, todayEpochDay = today)
        assertEquals(4, items.size)
        assertEquals("service_date", items[0].kind)
        assertEquals(ReminderUrgency.OVERDUE, items[0].urgency)
        assertTrue(items[0].detail.contains("6 days"))
        assertEquals(ReminderUrgency.DUE_SOON, items[1].urgency)
        assertEquals(ReminderUrgency.DUE_SOON, items[2].urgency)
        assertEquals("insurance", items[3].kind)
        assertEquals(ReminderUrgency.OK, items[3].urgency)
    }

    @Test
    fun matchesCarBluetoothNameAndFormatsParkedAgeAndGeoUri() {
        assertTrue(CoreVehicleGarageAndReminders.matchesCarBluetoothName("Mazda CX-5", "MAZDA CX-5 Audio"))
        assertTrue(CoreVehicleGarageAndReminders.matchesCarBluetoothName("Family Car Audio", "Family Car"))
        assertFalse(CoreVehicleGarageAndReminders.matchesCarBluetoothName("ab", "ab"))
        assertFalse(CoreVehicleGarageAndReminders.matchesCarBluetoothName("Tesla", "AirPods Pro"))

        assertEquals("", CoreVehicleGarageAndReminders.formatParkedAge(0L, 1000L))
        assertEquals("Just now", CoreVehicleGarageAndReminders.formatParkedAge(10_000L, 30_000L))
        assertEquals("12m ago", CoreVehicleGarageAndReminders.formatParkedAge(1_000L, 1_000L + 12 * 60_000L))
        assertEquals("3h ago", CoreVehicleGarageAndReminders.formatParkedAge(1_000L, 1_000L + 3 * 3_600_000L))
        assertEquals("2d ago", CoreVehicleGarageAndReminders.formatParkedAge(1_000L, 1_000L + 2 * 86_400_000L))

        val uri = CoreVehicleGarageAndReminders.buildGeoUri(-33.8688, 151.2093, "Family SUV")
        assertEquals("geo:-33.8688,151.2093?q=-33.8688,151.2093(Family+SUV)", uri)
    }
}

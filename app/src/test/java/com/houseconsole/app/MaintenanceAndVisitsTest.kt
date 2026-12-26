package com.houseconsole.app

import com.houseconsole.app.core.FrontDoorVisit
import com.houseconsole.app.core.FrontDoorVisitsPolicy
import com.houseconsole.app.core.MaintenanceLogPolicy
import com.houseconsole.app.core.MaintenanceStatus
import com.houseconsole.app.core.UpkeepTask
import com.houseconsole.app.doorbell.VisitorSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceAndVisitsTest {

    @Test
    fun maintenanceLog_computesStatusUrgencySortAndMarkDone() {
        val now = 1_700_000_000_000L
        val day = MaintenanceLogPolicy.DAY_MS

        val ok = UpkeepTask("ok", "Washer", UpkeepTask.CAT_APPLIANCE, intervalDays = 30, lastDoneMs = now - 5 * day)
        val dueSoon = UpkeepTask("soon", "Filter", UpkeepTask.CAT_HVAC, intervalDays = 90, lastDoneMs = now - 86 * day)
        val overdue = UpkeepTask("late", "Smoke alarm", UpkeepTask.CAT_SAFETY, intervalDays = 180, lastDoneMs = now - 190 * day)
        val never = UpkeepTask("never", "Gutters", UpkeepTask.CAT_EXTERIOR, intervalDays = 180, lastDoneMs = 0L)

        assertEquals(MaintenanceStatus.OK, MaintenanceLogPolicy.statusAt(ok, now))
        assertEquals(MaintenanceStatus.DUE_SOON, MaintenanceLogPolicy.statusAt(dueSoon, now))
        assertEquals(MaintenanceStatus.OVERDUE, MaintenanceLogPolicy.statusAt(overdue, now))
        assertEquals(MaintenanceStatus.NEVER_DONE, MaintenanceLogPolicy.statusAt(never, now))
        assertEquals("Overdue by 10 days", MaintenanceLogPolicy.dueSummary(overdue, now))

        val sorted = MaintenanceLogPolicy.sortedByUrgency(listOf(ok, never, dueSoon, overdue), now)
        assertEquals(listOf("late", "soon", "never", "ok"), sorted.map { it.id })

        val done = MaintenanceLogPolicy.markDone(overdue, now)
        assertEquals(MaintenanceStatus.OK, MaintenanceLogPolicy.statusAt(done, now))
        assertTrue(MaintenanceLogPolicy.defaultStarterTasks().size >= 4)
    }

    @Test
    fun frontDoorVisits_classifiesFiltersMergesAndFormatsAge() {
        assertEquals(FrontDoorVisit.KIND_DELIVERY, FrontDoorVisitsPolicy.classifyFromText("Amazon package left"))
        assertEquals(FrontDoorVisit.KIND_VEHICLE, FrontDoorVisitsPolicy.classifyFromText("Car in driveway"))
        assertEquals(FrontDoorVisit.KIND_VISITOR, FrontDoorVisitsPolicy.classifyFromText("Doorbell ring"))

        val snap = VisitorSnapshot("s1", ts = 100_000L, cameraEntity = "camera.front", fileName = "s1.jpg", label = "Parcel delivery")
        val v1 = FrontDoorVisitsPolicy.fromSnapshot(snap, answered = false)
        assertEquals(FrontDoorVisit.KIND_DELIVERY, v1.classification)

        val v2 = v1.copy(answered = true, note = "Left by gate")
        val merged = FrontDoorVisitsPolicy.mergeVisits(listOf(v1), listOf(v2))
        assertEquals(1, merged.size)
        assertTrue(merged[0].answered)
        assertEquals("Left by gate", merged[0].note)

        val vCar = FrontDoorVisit("s2", ts = 200_000L, label = "SUV arrived", classification = FrontDoorVisit.KIND_VEHICLE)
        assertEquals(listOf("s2"), FrontDoorVisitsPolicy.filterByKind(listOf(v1, vCar), FrontDoorVisit.KIND_VEHICLE).map { it.id })

        assertEquals("Just now", FrontDoorVisitsPolicy.formatRelativeAge(100_000L, 120_000L))
        assertEquals("5m ago", FrontDoorVisitsPolicy.formatRelativeAge(0L, 5 * 60_000L))
        assertEquals("2h ago", FrontDoorVisitsPolicy.formatRelativeAge(0L, 2 * 3_600_000L))
    }
}

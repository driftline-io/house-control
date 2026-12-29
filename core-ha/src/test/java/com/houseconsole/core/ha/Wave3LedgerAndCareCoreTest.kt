package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3LedgerAndCareCoreTest {

    @Test
    fun replayAndDiffAreDeterministicAndDetectMutations() {
        val events = listOf(
            EventReplayEngine.ScrubbedEvent(1000L, "light.hall", "on", "light", "turn_on", confirmedWithin10s = true, latencyMs = 300L),
            EventReplayEngine.ScrubbedEvent(2000L, "lock.front", "failed", "lock", "lock", confirmedWithin10s = false, latencyMs = 12_000L),
        )
        val a = EventReplayEngine.replay(events)
        val b = EventReplayEngine.replay(events.reversed())
        assertTrue(EventReplayEngine.diffSnapshots(a, b).isEmpty())
        assertEquals(2, a.totalCommands)
        assertEquals(1, a.confirmed10s)
        assertEquals(1, a.failedCommands)

        val changed = a.copy(entityStates = a.entityStates + ("light.hall" to "off"))
        assertTrue(EventReplayEngine.diffSnapshots(a, changed).any { "light.hall" in it })
    }

    @Test
    fun reliabilityScorecardAndMeasuredBillImpactGuardLowData() {
        val few = ReliabilityScorecardEngine.evaluate(
            listOf(ReliabilityScorecardEngine.ReceiptSample(confirmed = true, failed = false, latencyMs = 200L)),
        )
        assertFalse(few.hasEnoughData)
        assertTrue("Collecting data" in few.badgeText)

        val enough = ReliabilityScorecardEngine.evaluate(
            List(4) { ReliabilityScorecardEngine.ReceiptSample(confirmed = true, failed = false, latencyMs = 400L) } +
                ReliabilityScorecardEngine.ReceiptSample(confirmed = false, failed = true, latencyMs = 12_000L),
        )
        assertTrue(enough.hasEnoughData)
        assertEquals(80.0, enough.verifiedPct, 0.01)
        assertEquals(400L, enough.medianLatencyMs)

        val shortBill = MeasuredBillImpactEngine.evaluate(
            listOf(MeasuredBillImpactEngine.DailyMeterSample("2026-12-01", 5.0, 4.0, 3.0, 0.45, 0.18, 0.08, 2.0)),
        )
        assertFalse(shortBill.hasEnoughData)
        assertTrue("Not enough data" in shortBill.headline)

        val week = (1..7).map { d ->
            MeasuredBillImpactEngine.DailyMeterSample("2026-12-0$d", 4.0, 6.0, 5.0, 0.50, 0.20, 0.10, 2.0)
        }
        val measured = MeasuredBillImpactEngine.evaluate(week, "$")
        assertTrue(measured.hasEnoughData)
        assertTrue(measured.savingsLow < measured.estimatedSavingsMid && measured.estimatedSavingsMid < measured.savingsHigh)
    }

    @Test
    fun utilitySplitHandlesDedicatedMetersAndEqualRemainder() {
        val shares = UtilitySplitEngine.computeMonthlySplit(
            totalEnergyCost = 100.0,
            residentNames = listOf("Alex", "Sam"),
            dedicatedMeterCostsByResident = mapOf("Alex" to 20.0),
        )
        assertEquals(2, shares.size)
        val alex = shares.first { it.name == "Alex" }
        val sam = shares.first { it.name == "Sam" }
        assertEquals(60.0, alex.totalOwed, 0.01)
        assertEquals(40.0, sam.totalOwed, 0.01)
    }

    @Test
    fun careOwnershipReceiptsBedtimeStreakAndHandoverHtmlEscaping() {
        val now = 100_000L
        val claim = AlertOwnershipPolicy.createClaim("window.living", "Alex", now)
        assertTrue(AlertOwnershipPolicy.isSilenced(claim, now + 1000L))
        assertFalse(AlertOwnershipPolicy.isSilenced(claim, claim.expiresAtMs + 1L))
        val snooze = AlertOwnershipPolicy.createSnooze("window.living", "Sam", now)
        assertEquals("snoozed", snooze.status)

        val ack = UrgentReceiptPolicy.formatSeenAck("Alex")
        val readers = UrgentReceiptPolicy.extractSeenReaders(listOf("ok", ack, ack))
        assertEquals(listOf("Alex"), readers)
        assertEquals("Seen by Alex", UrgentReceiptPolicy.formatSeenSummary(readers))
        assertTrue(UrgentReceiptPolicy.needsUnreadNudge(0L, emptyList(), 6 * 60_000L))
        assertFalse(UrgentReceiptPolicy.needsUnreadNudge(0L, readers, 6 * 60_000L))

        val plan = BedtimeQuietCheckEngine.evaluate(
            areas = listOf(
                BedtimeQuietCheckEngine.SimpleArea("kids", "Kids Bedroom"),
                BedtimeQuietCheckEngine.SimpleArea("living", "Living Room"),
            ),
            lights = listOf(BedtimeQuietCheckEngine.SimpleLight("light.kids", "Lamp", "kids", on = true, brightnessPct = 80)),
            tvRooms = listOf(
                BedtimeQuietCheckEngine.SimpleTvRoom("tv_liv", "Living TV", "living", isOn = true, streamerAwake = true),
                BedtimeQuietCheckEngine.SimpleTvRoom("tv_kid", "Kids TV", "kids", isOn = false, streamerAwake = true),
            ),
        )
        assertEquals(listOf("light.kids"), plan.dimLightIds)
        assertEquals(listOf("tv_liv"), plan.livingTvCaps)
        assertEquals(listOf("Kids TV"), plan.awakeSleepingStreamers)

        var streak = SettledStreakEngine.StreakState()
        assertNull(SettledStreakEngine.morningGreeting(streak))
        streak = SettledStreakEngine.recordNight(streak, "2026-12-28", allDoorsLocked = true, standbyClean = true)
        streak = SettledStreakEngine.recordNight(streak, "2026-12-29", allDoorsLocked = true, standbyClean = true)
        assertNotNull(SettledStreakEngine.morningGreeting(streak))
        assertTrue(SettledStreakEngine.morningGreeting(streak)!!.first.startsWith("2 settled nights"))
        streak = SettledStreakEngine.recordNight(streak, "2026-12-30", allDoorsLocked = false, standbyClean = true)
        assertEquals(0, streak.streakNights)

        val md = HandoverPacketEngine.buildMarkdown(
            HandoverPacketEngine.HandoverConfig(
                homeName = "Oakridge",
                guestWifiSsid = "OakGuest",
                waterShutoff = "Garage north wall",
                expiresAtIso = "2027-01-10",
            ),
        )
        assertTrue("OakGuest" in md && "Garage north wall" in md)
        val html = HandoverPacketEngine.buildPrintableHtml(
            HandoverPacketEngine.HandoverConfig(homeName = "<script>alert(1)</script>"),
        )
        assertFalse("<script>" in html)
        assertTrue("&lt;script&gt;" in html)
    }
}

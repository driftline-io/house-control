package com.houseconsole.app

import com.houseconsole.app.assistant.CapabilityLeaseArbiter
import com.houseconsole.app.assistant.LeaseBid
import com.houseconsole.app.assistant.SharedAudioBuffer
import com.houseconsole.app.audio.SilencedCaptureWatch
import com.houseconsole.app.core.AccountSwitchGuard
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.ClockDriftFilter
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.FrigateApiParser
import com.houseconsole.app.core.LowBatteryWatchPolicy
import com.houseconsole.app.core.NvrClipEvent
import com.houseconsole.app.core.NvrTimelineMath
import com.houseconsole.app.core.SignOutScopeManifest
import com.houseconsole.app.core.ThemeSchedulePolicy
import com.houseconsole.app.core.VoiceDuckController
import com.houseconsole.app.kiosk.FleetProfile
import com.houseconsole.app.kiosk.FleetProfilePolicy
import com.houseconsole.app.kiosk.NonceLedger
import com.houseconsole.app.kiosk.ReconnectBackoff
import com.houseconsole.app.kiosk.RemoteAdminAuditLog
import com.houseconsole.app.kiosk.RemoteAdminConfig
import com.houseconsole.app.kiosk.RemoteAdminRateLimiter
import com.houseconsole.app.kiosk.RemoteAdminRouter
import com.houseconsole.app.kiosk.WakeRedrawWatchdog
import com.houseconsole.app.ui.MotionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class DashieBoardFeaturesTest {

    @Test
    fun signOutManifestAndAccountSwitchGuard() {
        val wiped = SignOutScopeManifest.prefsToWipe()
        assertTrue(wiped.contains("secrets"))
        assertTrue(wiped.contains("guest_mode"))
        assertTrue(wiped.contains("assistant"))
        assertTrue(wiped.contains("gemma_ai_prefs"))
        assertTrue(wiped.contains("doorbell_unifiedpush"))
        assertFalse(wiped.contains("kiosk_prefs"))

        val fpA = AccountSwitchGuard.fingerprint("https://home.local:8123/", "alice")
        val fpA2 = AccountSwitchGuard.fingerprint("https://home.local:8123", "ALICE")
        assertEquals(fpA, fpA2)
        assertFalse(AccountSwitchGuard.didSwitch(null, "https://home.local:8123", "alice"))
        assertFalse(AccountSwitchGuard.didSwitch(fpA, "https://home.local:8123", "alice"))
        assertTrue(AccountSwitchGuard.didSwitch(fpA, "https://home.local:8123", "bob"))
    }

    @Test
    fun remoteAdminTokenStrippedAndHardened() {
        val ec = EntityConfig(
            remoteAdmin = RemoteAdminConfig(enabled = true, apiToken = "super-secret-token"),
        )
        assertEquals("", ec.sanitizedForSharedSync().remoteAdmin.apiToken)

        val cfg = RemoteAdminConfig(enabled = true, apiToken = "tok123", requireLanSubnet = true)
        val ledger = NonceLedger(ttlMs = 60_000L, maxEntries = 8)
        val limiter = RemoteAdminRateLimiter(maxRequestsPerWindow = 5, maxAuthFailures = 2, windowMs = 60_000L, lockoutMs = 60_000L)
        val audit = RemoteAdminAuditLog(capacity = 10)
        val fleet = FleetProfile()

        // Public IP rejected with 403
        val ext = RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer tok123", cfg, "Tab", 80, false, fleet, remoteIp = "8.8.8.8", auditLog = audit, nowMs = 1_000L)
        assertEquals(403, ext.statusCode)

        // Fresh nonce accepted, replay rejected with 409
        val ok = RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer tok123", cfg, "Tab", 80, false, fleet, remoteIp = "192.168.1.50", nonce = "n1", nonceLedger = ledger, rateLimiter = limiter, auditLog = audit, nowMs = 2_000L)
        assertEquals(200, ok.statusCode)
        val replay = RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer tok123", cfg, "Tab", 80, false, fleet, remoteIp = "192.168.1.50", nonce = "n1", nonceLedger = ledger, rateLimiter = limiter, auditLog = audit, nowMs = 2_100L)
        assertEquals(409, replay.statusCode)

        // Auth failure triggers lockout -> 429
        assertEquals(401, RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer bad", cfg, "Tab", 80, false, fleet, remoteIp = "192.168.1.60", rateLimiter = limiter, nowMs = 3_000L).statusCode)
        assertEquals(401, RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer bad", cfg, "Tab", 80, false, fleet, remoteIp = "192.168.1.60", rateLimiter = limiter, nowMs = 3_100L).statusCode)
        assertEquals(429, RemoteAdminRouter.handle("GET", "/api/status", "", "Bearer tok123", cfg, "Tab", 80, false, fleet, remoteIp = "192.168.1.60", rateLimiter = limiter, nowMs = 3_200L).statusCode)

        // Fleet allowlist sanitizes bad values
        val clean = FleetProfilePolicy.sanitize(FleetProfile(group = "bad group!!", theme = "neon", brightnessPct = 0, idleTimeoutSec = 5, quietStartHour = 99, quietEndHour = -2))
        assertEquals("badgroup", clean.group)
        assertEquals("auto", clean.theme)
        assertEquals(5, clean.brightnessPct)
        assertEquals(30, clean.idleTimeoutSec)
        assertEquals(23, clean.quietStartHour)
        assertEquals(0, clean.quietEndHour)
        assertTrue(audit.snapshot().none { it.toString().contains("tok123") })
    }

    @Test
    fun tabletReliabilityBackoffWatchdogAndSilencedMic() {
        val watch = SilencedCaptureWatch(consecutiveZeroFramesLimit = 3)
        val zeros = ShortArray(32)
        assertFalse(watch.observe(zeros))
        assertFalse(watch.observe(zeros))
        assertTrue(watch.observe(zeros))
        assertFalse(watch.observe(shortArrayOf(0, 12, 0)))

        val bo = ReconnectBackoff(longArrayOf(1_000L, 2_000L, 5_000L))
        assertEquals(1_000L, bo.recordFailure(100L))
        assertFalse(bo.shouldAttempt(500L))
        assertTrue(bo.shouldAttempt(1_100L))
        assertEquals(2_000L, bo.recordFailure(1_100L))
        bo.recordSuccess()
        assertTrue(bo.shouldAttempt(0L))

        val wd = WakeRedrawWatchdog()
        wd.markDataReloaded(ambientActive = false)
        assertFalse(wd.consumeNeedsRedrawOnWake())
        wd.markDataReloaded(ambientActive = true)
        assertTrue(wd.consumeNeedsRedrawOnWake())
        assertFalse(wd.consumeNeedsRedrawOnWake())
    }

    @Test
    fun themeScheduleMotionLevelAndBatteryFilter() {
        val cfg = AppConfig(dimScheduleEnabled = true, dimStartHour = 22, dimEndHour = 6, themeScheduleEnabled = true, darkStartHour = 20, lightStartHour = 7)
        assertTrue(ThemeSchedulePolicy.isDimHour(23, cfg))
        assertTrue(ThemeSchedulePolicy.isDimHour(3, cfg))
        assertFalse(ThemeSchedulePolicy.isDimHour(12, cfg))
        assertEquals(true, ThemeSchedulePolicy.scheduledDark(21, cfg))
        assertEquals(false, ThemeSchedulePolicy.scheduledDark(10, cfg))

        assertEquals(MotionLevel.STILL, MotionLevel.resolve("still", osReduced = false))
        assertEquals(MotionLevel.REDUCED, MotionLevel.resolve("full", osReduced = true))
        assertEquals(MotionLevel.FULL, MotionLevel.resolve("full", osReduced = false))

        val scanned = LowBatteryWatchPolicy.scan(
            mapOf(
                "sensor.home_battery_power" to ("Home Battery Power" to "2"),
                "sensor.battery_discharge_today" to ("Battery Discharge Today" to "7"),
                "sensor.battery_capacity" to ("Battery Capacity" to "24"),
                "sensor.front_door_lock_battery" to ("Front Door Lock Battery" to "14"),
            ),
        )
        assertEquals(1, scanned.size)
        assertEquals("sensor.front_door_lock_battery", scanned.first().entityId)
    }

    @Test
    fun voiceLeaseSharedBufferClockDriftAndDuck() {
        val winner = CapabilityLeaseArbiter.electWinner(
            listOf(
                LeaseBid("hallway", wakeConfidence = 0.72, onAcPower = true, timestampMs = 9_000L),
                LeaseBid("kitchen", wakeConfidence = 0.85, onAcPower = true, timestampMs = 9_050L),
                LeaseBid("stale", wakeConfidence = 0.99, onAcPower = true, timestampMs = 0L),
            ),
            nowMs = 10_000L,
            ttlMs = 8_000L,
        )
        assertNotNull(winner)
        assertEquals("kitchen", winner!!.holderDeviceId)

        val buf = SharedAudioBuffer(capacitySamples = 256)
        buf.write(ShortArray(250) { 1 })
        buf.write(shortArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 15, 16))
        val tail = buf.latestSamples(4)
        assertEquals(listOf(13, 14, 15, 16), tail.map { it.toInt() })

        val drift = ClockDriftFilter(windowSize = 5, maxRttMs = 100L)
        drift.recordExchange(100, 160, 162, 120) // offset ~ +51ms, rtt=18
        drift.recordExchange(200, 260, 262, 220) // offset ~ +51ms, rtt=18
        drift.recordExchange(300, 999, 1000, 900) // outlier rtt=599 ignored
        assertEquals(51L, drift.currentOffsetMs())

        val duck = VoiceDuckController(duckFactor = 0.25f)
        val v1 = duck.acquireDuck(0.8f)
        val v2 = duck.acquireDuck(v1)
        assertEquals(0.2f, v1, 0.001f)
        assertTrue(duck.isDucked())
        assertEquals(v2, duck.releaseDuck(v2), 0.001f)
        assertEquals(0.8f, duck.releaseDuck(v2), 0.001f)
        assertFalse(duck.isDucked())
    }

    @Test
    fun nvrTimelineMathAndFrigateParserSafety() {
        val raw = """
            [{"id":"ev1","camera":"front","label":"person","start_time":1700000000,"end_time":1700000045,"zones":["porch"],"top_score":0.91}]
        """.trimIndent()
        // Public plaintext HTTP rejected
        assertTrue(FrigateApiParser.parseEventsJson(raw, "http://evil.example.com").isEmpty())
        val parsed = FrigateApiParser.parseEventsJson(raw, "http://192.168.1.20:5000")
        assertEquals(1, parsed.size)
        assertEquals("person", parsed.first().label)
        assertEquals("45s", NvrTimelineMath.formatDuration(parsed.first().durationSec))

        val day = LocalDate.of(2026, 12, 27)
        val noonSec = day.atTime(12, 0).toEpochSecond(ZoneOffset.UTC).toDouble()
        val ev = NvrClipEvent("a", "front", "car", noonSec, noonSec + 60.0)
        val buckets = NvrTimelineMath.groupByDay(listOf(ev), ZoneOffset.UTC, today = day)
        assertEquals("Today", buckets.first().displayLabel)
        val segs = NvrTimelineMath.daySegments(day, listOf(ev), ZoneOffset.UTC)
        assertEquals(0.5f, segs.first().startFrac, 0.01f)
        assertEquals("a", NvrTimelineMath.eventAtFraction(day, listOf(ev), 0.501f, ZoneOffset.UTC)?.id)
        assertNull(NvrTimelineMath.eventAtFraction(day, emptyList(), 0.5f, ZoneOffset.UTC))
    }
}

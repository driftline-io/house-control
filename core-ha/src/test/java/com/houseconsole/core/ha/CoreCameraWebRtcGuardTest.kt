package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreCameraWebRtcGuardTest {

    @Test
    fun dedupesInFlightAndEnforcesPerEntitySpacing() {
        val g = CoreCameraWebRtcGuard()
        val d1 = g.tryAcquireOffer("camera.front", nowMs = 1_000L)
        assertTrue(d1.allowed)
        assertNull(d1.reason)

        // Same camera while handshake is in flight is blocked
        val dup = g.tryAcquireOffer("camera.front", nowMs = 1_200L)
        assertFalse(dup.allowed)
        assertEquals("offer_in_flight", dup.reason)

        // Even after finishing, per-camera 2.5s spacing holds
        g.recordOfferFinished("camera.front", succeeded = true, nowMs = 1_500L)
        val tooSoon = g.tryAcquireOffer("camera.front", nowMs = 2_000L)
        assertFalse(tooSoon.allowed)
        assertEquals("burst_guard", tooSoon.reason)

        val okAfterSpacing = g.tryAcquireOffer("camera.front", nowMs = 3_600L)
        assertTrue(okAfterSpacing.allowed)
    }

    @Test
    fun allowsFourCameraWallInBurstThenCapsBurstAndMinuteQuota() {
        val g = CoreCameraWebRtcGuard()
        for (i in 1..4) {
            val d = g.tryAcquireOffer("camera.c$i", nowMs = 1_000L + i * 500L)
            assertTrue("camera.c$i should be allowed", d.allowed)
            g.recordOfferFinished("camera.c$i", succeeded = true, nowMs = 1_100L + i * 500L)
        }
        // 5th offer inside 10s burst window is blocked
        val fifth = g.tryAcquireOffer("camera.c5", nowMs = 4_000L)
        assertFalse(fifth.allowed)
        assertEquals("burst_guard", fifth.reason)

        // Next 4 offers after burst window passes are allowed (total 8 in 60s)
        for (i in 5..8) {
            val d = g.tryAcquireOffer("camera.c$i", nowMs = 15_000L + i * 500L)
            assertTrue("camera.c$i should be allowed", d.allowed)
            g.recordOfferFinished("camera.c$i", succeeded = true, nowMs = 15_100L + i * 500L)
        }
        // 9th offer inside 60s rolling window is blocked
        val ninth = g.tryAcquireOffer("camera.c9", nowMs = 30_000L)
        assertFalse(ninth.allowed)
        assertEquals("burst_guard", ninth.reason)

        // Once oldest offers age out of 60s window, offers resume
        val resumed = g.tryAcquireOffer("camera.c9", nowMs = 62_000L)
        assertTrue(resumed.allowed)
    }

    @Test
    fun rateLimit429TriggersExponentialGlobalCooldownAndResetsOnSuccess() {
        val g = CoreCameraWebRtcGuard()
        assertTrue(CoreCameraWebRtcGuard.isRateLimitError("RESOURCE_EXHAUSTED (429): Rate limited"))
        assertTrue(CoreCameraWebRtcGuard.isRateLimitError("Too Many Requests"))
        assertTrue(CoreCameraWebRtcGuard.isRateLimitError("quota exceeded"))
        assertFalse(CoreCameraWebRtcGuard.isRateLimitError("ice:failed"))
        assertFalse(CoreCameraWebRtcGuard.isRateLimitError(null))

        assertTrue(g.tryAcquireOffer("camera.a", nowMs = 10_000L).allowed)
        g.recordOfferFinished("camera.a", succeeded = false, errorMessage = "429 RESOURCE_EXHAUSTED", nowMs = 10_500L)
        assertEquals(20_000L, g.rateLimitRemainingMs(nowMs = 10_500L))

        val blocked = g.tryAcquireOffer("camera.b", nowMs = 12_500L)
        assertFalse(blocked.allowed)
        assertTrue(blocked.isRateLimit)
        assertEquals("rate_limit_429:18s", blocked.reason)

        // Second 429 escalates to 45s
        assertTrue(g.tryAcquireOffer("camera.b", nowMs = 31_000L).allowed)
        g.recordOfferFinished("camera.b", succeeded = false, errorMessage = "HTTP 429", nowMs = 31_000L)
        assertEquals(45_000L, g.rateLimitRemainingMs(nowMs = 31_000L))

        // Third 429 escalates to 90s
        assertTrue(g.tryAcquireOffer("camera.c", nowMs = 76_500L).allowed)
        g.recordOfferFinished("camera.c", succeeded = false, errorMessage = "rate limited", nowMs = 76_500L)
        assertEquals(90_000L, g.rateLimitRemainingMs(nowMs = 76_500L))

        // Success clears cooldown counter
        assertTrue(g.tryAcquireOffer("camera.d", nowMs = 167_000L).allowed)
        g.recordOfferFinished("camera.d", succeeded = true, nowMs = 167_500L)
        assertEquals(0L, g.rateLimitRemainingMs(nowMs = 167_500L))
        assertTrue(g.tryAcquireOffer("camera.e", nowMs = 168_000L).allowed)
        g.recordOfferFinished("camera.e", succeeded = false, errorMessage = "429", nowMs = 168_000L)
        assertEquals(20_000L, g.rateLimitRemainingMs(nowMs = 168_000L))

        // releaseInFlight clears lock without resetting cooldown
        g.releaseInFlight("camera.e")
        g.reset()
        assertEquals(0L, g.rateLimitRemainingMs(nowMs = 168_000L))
    }
}

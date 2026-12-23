package com.houseconsole.app.ui

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmbientEnergyFlowAnimatorTest {

    private fun emptyFlows() = AmbientEnergyFlows(
        solarToHome = 0.0,
        solarToBattery = 0.0,
        solarToGrid = 0.0,
        batteryToHome = 0.0,
        batteryToGrid = 0.0,
        gridToHome = 0.0,
        gridToBattery = 0.0,
        homeToEv = 0.0,
    )

    @Test
    fun conduitAndParticlesGrowOutFromSourceToDestinationWhenFlowStarts() {
        val anim = EnergyConduitAnimator()
        val ch = anim.channel(EnergyConduitId.SOLAR_HOME)
        assertFalse(ch.hasVisibleState)

        val flowing = emptyFlows().copy(solarToHome = 2.0)

        // First step: launches segment at source (t = 0) and leading photon at source
        anim.step(0.05f, flowing)
        assertEquals(1, ch.segments.size)
        assertEquals(1, ch.particles.size)
        val seg = ch.segments.first()
        assertEquals(0f, seg.tailT, 0.0001f)
        assertTrue("Line head should start growing from source, got ${seg.headT}", seg.headT in 0.005f..0.06f)
        assertTrue("Leading dot should start near source, got ${ch.particles.first().t}", ch.particles.first().t in 0.005f..0.06f)
        assertEquals(1f, ch.sourcePinAlpha(), 0.01f)
        assertEquals(0f, ch.destPinAlpha(), 0.01f)

        // Advance partway (~0.8s): line and dots are mid-flight, still anchored at source, not yet at destination
        var prevHead = seg.headT
        repeat(16) {
            anim.step(0.05f, flowing)
            assertTrue("Line head must grow monotonically", ch.segments.first().headT >= prevHead)
            prevHead = ch.segments.first().headT
        }
        assertEquals(0f, ch.segments.first().tailT, 0.0001f)
        assertTrue("Line head should be partway across curve, got $prevHead", prevHead in 0.25f..0.55f)
        assertTrue("All dots must ride behind/at the growing line tip", ch.particles.all { it.t <= prevHead + 0.01f })
        assertEquals(0f, ch.destPinAlpha(), 0.01f)

        // Advance until fully established (~3.5s more)
        repeat(80) { anim.step(0.05f, flowing) }
        assertEquals(1, ch.segments.size)
        assertEquals(0f, ch.segments.first().tailT, 0.0001f)
        assertEquals(1f, ch.segments.first().headT, 0.0001f)
        assertEquals(1f, ch.sourcePinAlpha(), 0.01f)
        assertEquals(1f, ch.destPinAlpha(), 0.01f)
        assertTrue("Steady-state flow should have multiple dots in flight", ch.particles.size >= 2)
    }

    @Test
    fun stoppingFlowKeepsInFlightDotsMovingWithNoNewSpawnsAndResolvesLineToDestination() {
        val anim = EnergyConduitAnimator()
        val ch = anim.channel(EnergyConduitId.BATTERY_HOME)
        val flowing = emptyFlows().copy(batteryToHome = 2.6)
        val idle = emptyFlows()

        // Establish full steady-state flow with multiple in-flight photons
        repeat(90) { anim.step(0.05f, flowing) }
        assertEquals(1f, ch.segments.first().headT, 0.001f)
        assertEquals(0f, ch.segments.first().tailT, 0.001f)
        val countAtStop = ch.particles.size
        assertTrue("Expected >= 3 particles in flight at 2.6 kW, got $countAtStop", countAtStop >= 3)
        val minTAtStop = ch.particles.minOf { it.t }

        // Stop power flow and step forward
        var prevParticleCount = countAtStop
        var sawTailDetachedMidway = false
        repeat(120) {
            anim.step(0.05f, idle)
            // No new particles may ever spawn once flow stopped
            assertTrue("No new dots should spawn after stop", ch.particles.size <= prevParticleCount)
            prevParticleCount = ch.particles.size

            // Every remaining in-flight particle must stay strictly ahead of its initial stop position
            // and never be overtaken by the resolving line tail
            if (ch.segments.isNotEmpty()) {
                val seg = ch.segments.first()
                assertFalse(seg.active)
                assertEquals(1f, seg.headT, 0.001f)
                if (seg.tailT in 0.25f..0.75f) {
                    sawTailDetachedMidway = true
                    assertEquals("Source pin should fade off once tail detaches", 0f, ch.sourcePinAlpha(), 0.01f)
                    assertEquals("Dest pin should remain lit while line resolves into destination", 1f, ch.destPinAlpha(), 0.01f)
                }
                for (p in ch.particles) {
                    assertTrue("In-flight dot must progress past stop point", p.t >= minTAtStop)
                    assertTrue("Resolving tail must stay behind in-flight dots", seg.tailT <= p.t + 0.001f)
                }
            }
        }

        assertTrue("Expected to observe line tail smoothly resolving across the curve", sawTailDetachedMidway)
        assertFalse("Conduit must completely resolve and clear after all in-flight dots finish", ch.hasVisibleState)
        assertEquals(0, ch.segments.size)
        assertEquals(0, ch.particles.size)
    }

    @Test
    fun briefBurstBeforeReachingDestinationStillTravelsAndResolvesAtDestination() {
        val anim = EnergyConduitAnimator()
        val ch = anim.channel(EnergyConduitId.GRID_BATTERY)
        val flowing = emptyFlows().copy(gridToBattery = 3.0)
        val idle = emptyFlows()

        // Short 0.6s burst (line only reaches ~0.25)
        repeat(12) { anim.step(0.05f, flowing) }
        val midHead = ch.segments.first().headT
        assertTrue("Expected partial growth < 0.5, got $midHead", midHead in 0.15f..0.45f)

        // Stop immediately — the partial pulse & its leading dot must finish travelling to 1.0 and clear
        var reachedDest = false
        repeat(100) {
            anim.step(0.05f, idle)
            if (ch.segments.any { it.headT >= 0.99f }) reachedDest = true
        }
        assertTrue("Partial pulse head should reach destination before resolving", reachedDest)
        assertFalse("Partial pulse should finish and clear cleanly", ch.hasVisibleState)
    }

    @Test
    fun restartingWhileOldPulseDrainsGrowsFreshLineFromSourceAndMergesCleanly() {
        val anim = EnergyConduitAnimator()
        val ch = anim.channel(EnergyConduitId.SOLAR_GRID)
        val flowing = emptyFlows().copy(solarToGrid = 2.0)
        val idle = emptyFlows()

        // Establish full flow, then pause ~1.1s so old line is draining midway across the curve
        repeat(80) { anim.step(0.05f, flowing) }
        repeat(24) { anim.step(0.05f, idle) }
        assertEquals(1, ch.segments.size)
        val drainingTail = ch.segments.first().tailT
        assertTrue("Expected draining tail > 0.25, got $drainingTail", drainingTail > 0.25f)

        // Restart flow — a new active segment grows from t = 0 while the old segment keeps draining to 1.0
        anim.step(0.05f, flowing)
        assertEquals("Should have fresh growing segment + old draining segment", 2, ch.segments.size)
        assertEquals(0f, ch.segments.first().tailT, 0.001f)
        assertTrue(ch.segments.first().active)
        assertFalse(ch.segments.last().active)

        // Advance until steady state resumes cleanly as a single full [0..1] conduit
        repeat(90) { anim.step(0.05f, flowing) }
        assertEquals(1, ch.segments.size)
        assertEquals(0f, ch.segments.first().tailT, 0.001f)
        assertEquals(1f, ch.segments.first().headT, 0.001f)
        assertTrue(ch.segments.first().active)
    }

    @Test
    fun sliceCubicBezierMatchesOriginalCurveExactlyAtEndpointsAndMidpoint() {
        val p0 = Offset(100f, 120f)
        val c1 = Offset(240f, 120f)
        val c2 = Offset(320f, 300f)
        val p3 = Offset(460f, 300f)

        val t0 = 0.25f
        val t1 = 0.78f
        val sub = sliceCubicBezier(p0, c1, c2, p3, t0, t1)

        val expStart = evalCubicBezier(p0, c1, c2, p3, t0)
        val expEnd = evalCubicBezier(p0, c1, c2, p3, t1)
        val expMid = evalCubicBezier(p0, c1, c2, p3, (t0 + t1) * 0.5f)
        val gotMid = evalCubicBezier(sub.p0, sub.c1, sub.c2, sub.p3, 0.5f)

        assertEquals(expStart.x, sub.p0.x, 0.01f)
        assertEquals(expStart.y, sub.p0.y, 0.01f)
        assertEquals(expEnd.x, sub.p3.x, 0.01f)
        assertEquals(expEnd.y, sub.p3.y, 0.01f)
        assertEquals(expMid.x, gotMid.x, 0.01f)
        assertEquals(expMid.y, gotMid.y, 0.01f)
    }

    @Test
    fun flowKinematicsScalesSpeedAndDotCountMonotonicallyWithKw() {
        val trickle = EnergyConduitAnimator.flowKinematics(0.10)
        val light = EnergyConduitAnimator.flowKinematics(0.80)
        val medium = EnergyConduitAnimator.flowKinematics(2.50)
        val heavy = EnergyConduitAnimator.flowKinematics(5.50)
        val surge = EnergyConduitAnimator.flowKinematics(10.0)

        assertEquals(1, trickle.dotCount)
        assertTrue("Light flow should have more dots than trickle", light.dotCount > trickle.dotCount)
        assertTrue("Medium flow should have more dots than light", medium.dotCount > light.dotCount)
        assertTrue("Heavy flow should have more dots than medium", heavy.dotCount > medium.dotCount)
        assertEquals(8, surge.dotCount)

        assertTrue(trickle.speed < light.speed)
        assertTrue(light.speed < medium.speed)
        assertTrue(medium.speed < heavy.speed)
        assertTrue(heavy.speed < surge.speed)
        assertTrue("Peak speed should be > 4x trickle speed for clear contrast", surge.speed / trickle.speed > 4.0f)
    }

    @Test
    fun higherKwProducesMoreConcurrentDotsAndFasterPhotonsInSteadyState() {
        val anim = EnergyConduitAnimator()
        val flows = emptyFlows().copy(
            solarToHome = 0.12,     // tiny trickle: 1 slow dot
            solarToBattery = 2.0,   // moderate flow: 3-4 medium dots
            solarToGrid = 9.5,      // high surge: 7-8 fast dots
        )

        // Advance ~8 seconds so even the slow trickle completes > 1 full transit
        repeat(160) { anim.step(0.05f, flows) }

        val trickleCh = anim.channel(EnergyConduitId.SOLAR_HOME)
        val midCh = anim.channel(EnergyConduitId.SOLAR_BATTERY)
        val surgeCh = anim.channel(EnergyConduitId.SOLAR_GRID)

        assertEquals("0.12 kW trickle should show 1 dot on the line", 1, trickleCh.particles.size)
        assertTrue("2.0 kW flow should show 3-4 dots, got ${midCh.particles.size}", midCh.particles.size in 3..4)
        assertTrue("9.5 kW surge should show 7-8 dots, got ${surgeCh.particles.size}", surgeCh.particles.size in 7..8)

        val trickleSpeed = trickleCh.particles.first().speed
        val midSpeed = midCh.particles.first().speed
        val surgeSpeed = surgeCh.particles.first().speed
        assertTrue("2.0 kW dots ($midSpeed) must move faster than 0.12 kW ($trickleSpeed)", midSpeed > trickleSpeed * 1.8f)
        assertTrue("9.5 kW dots ($surgeSpeed) must move faster than 2.0 kW ($midSpeed)", surgeSpeed > midSpeed * 1.6f)
    }

    @Test
    fun powerSurgeAndDropSmoothlyAdjustInFlightSpeedAndDotDensity() {
        val anim = EnergyConduitAnimator()
        val ch = anim.channel(EnergyConduitId.HOME_EV)

        // Start with a 0.15 kW trickle -> 1 slow dot
        repeat(120) { anim.step(0.05f, emptyFlows().copy(homeToEv = 0.15)) }
        assertEquals(1, ch.particles.size)
        val trickleSpeed = ch.particles.first().speed

        // Ramp up to 7.4 kW EV charging -> smoothly accelerates and fills with 6-7 fast dots
        repeat(60) { anim.step(0.05f, emptyFlows().copy(homeToEv = 7.4)) }
        assertTrue("Expected 6-7 dots at 7.4 kW, got ${ch.particles.size}", ch.particles.size in 6..7)
        assertTrue("Dots should accelerate on EV surge", ch.particles.first().speed > trickleSpeed * 3.0f)

        // Drop back to 0.15 kW trickle -> existing dots finish smoothly and steady state returns to 1 slow dot
        repeat(140) { anim.step(0.05f, emptyFlows().copy(homeToEv = 0.15)) }
        assertEquals("Should settle back to 1 dot at 0.15 kW", 1, ch.particles.size)
        assertEquals(trickleSpeed, ch.particles.first().speed, 0.03f)
    }
}

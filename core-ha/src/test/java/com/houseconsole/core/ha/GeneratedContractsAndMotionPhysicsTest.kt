package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratedContractsAndMotionPhysicsTest {

    @Test
    fun generatedSharedContractsMatchProtocol() {
        val m = GeneratedSharedContracts.MANIFEST
        assertEquals(HouseControlProtocol.PROTOCOL_VERSION, m.protocolVersion)
        assertEquals(HouseControlProtocol.MIN_CLIENT_PROTOCOL, m.minClientProtocol)
        assertEquals(64, m.coreContractsSha256.length)
        assertEquals(listOf(0, 1, 3, 10, 45), m.fadePresetsSeconds)
        assertTrue(m.allowedPromiseDomains.contains("light"))
        assertTrue(m.blockedPromiseDomains.contains("shell_command"))
        assertTrue(m.capabilities.contains("alert_calls"))
        assertTrue(m.trackedSections.contains("alert_calls"))
        assertTrue(m.tvCapabilities.contains("tv_rooms"))
        assertEquals(GeneratedSharedContracts.PROTOCOL_VERSION, m.protocolVersion)
        assertEquals(GeneratedSharedContracts.TRACKED_SECTIONS, HouseControlProtocol.TRACKED_SECTIONS)
    }

    @Test
    fun rotaryDialFlingRubberBandAndPitchBounds() {
        val r = CoreTactileAndSpatialPhysics.RotaryDialPhysics
        assertEquals(20.0, r.computeFlingTarget(20.0, 50.0, 16.0, 30.0, 0.5), 1e-6)
        assertEquals(20.5, r.computeFlingTarget(20.0, 250.0, 16.0, 30.0, 0.5), 1e-6)
        assertEquals(21.0, r.computeFlingTarget(20.0, 500.0, 16.0, 30.0, 0.5), 1e-6)
        assertEquals(18.5, r.computeFlingTarget(20.0, -900.0, 16.0, 30.0, 0.5), 1e-6)
        assertEquals(30.0, r.computeFlingTarget(29.5, 900.0, 16.0, 30.0, 0.5), 1e-6)
        assertEquals(16.0, r.computeFlingTarget(Double.NaN, Double.NaN, 16.0, 30.0, 0.5), 1e-6)

        assertEquals(0f, r.rubberBandOvershootDeg(0f), 1e-6f)
        assertTrue(r.rubberBandOvershootDeg(500f) in 0f..8f)
        assertTrue(r.rubberBandOvershootDeg(-500f) in -8f..0f)
        assertEquals(0f, r.rubberBandOvershootDeg(Float.NaN), 1e-6f)

        val upPitch = r.pitchScaleForStep(0.5, 900.0)
        val downPitch = r.pitchScaleForStep(-0.5, -900.0)
        assertTrue(upPitch in 1.0f..1.12f)
        assertTrue(downPitch in 0.88f..1.0f)
        assertEquals(1.0f, r.pitchScaleForStep(0.0, Double.NaN), 1e-6f)
    }

    @Test
    fun blindSlatTiltAndDeadboltMagneticResistance() {
        val b = CoreTactileAndSpatialPhysics.DirectBlindPullPhysics
        assertEquals(0f, b.slatTiltAngleDeg(0f, 0.5f), 1e-6f)
        assertTrue(b.slatTiltAngleDeg(2000f, 0.0f) in 0f..28f)
        assertTrue(b.slatTiltAngleDeg(-2000f, 0.0f) in -28f..0f)
        assertEquals(0f, b.slatTiltAngleDeg(Float.NaN, 0.5f), 1e-6f)
        assertTrue(kotlin.math.abs(b.slatTiltAngleDeg(1000f, 1.0f)) < kotlin.math.abs(b.slatTiltAngleDeg(1000f, 0.0f)))

        val d = CoreTactileAndSpatialPhysics.DeadboltThrowPhysics
        assertEquals(0f, d.applyMagneticResistance(-0.2f), 1e-6f)
        assertEquals(0f, d.applyMagneticResistance(Float.NaN), 1e-6f)
        assertEquals(1f, d.applyMagneticResistance(1.5f), 1e-6f)
        assertTrue(d.applyMagneticResistance(0.50f) < 0.50f)
        assertEquals(0.82f, d.applyMagneticResistance(0.82f), 1e-4f)
        assertTrue(d.applyMagneticResistance(0.90f) > 0.90f)

        assertTrue(d.crossedMidDetent(0.45f, 0.52f))
        assertTrue(d.crossedMidDetent(0.55f, 0.49f))
        assertFalse(d.crossedMidDetent(0.10f, 0.40f))
        assertFalse(d.crossedMidDetent(Float.NaN, 0.60f))
    }
}

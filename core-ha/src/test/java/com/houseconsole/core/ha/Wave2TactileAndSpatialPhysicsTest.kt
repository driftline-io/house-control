package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2TactileAndSpatialPhysicsTest {

    @Test
    fun rotaryDialMapsAnglesClampsBottomGapAndDetectsDetents() {
        val lo = 16.0
        val hi = 28.0
        val step = 0.5
        // Deadzone near center
        assertNull(CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(3f, 4f, lo, hi, step))
        // Start angle 135° -> min (16.0)
        assertEquals(16.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(-70f, 70f, lo, hi, step)!!, 0.001)
        // Top center (270°) -> midpoint (22.0)
        assertEquals(22.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(0f, -100f, lo, hi, step)!!, 0.001)
        // End angle 45° -> max (28.0)
        assertEquals(28.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(70f, 70f, lo, hi, step)!!, 0.001)
        // Bottom dead gap left/right clamps cleanly without wrapping
        assertEquals(16.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(-10f, 100f, lo, hi, step)!!, 0.001)
        assertEquals(28.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.angleDegToValue(10f, 100f, lo, hi, step)!!, 0.001)

        assertTrue(CoreTactileAndSpatialPhysics.RotaryDialPhysics.crossedDetent(21.0, 21.5, 0.5))
        assertFalse(CoreTactileAndSpatialPhysics.RotaryDialPhysics.crossedDetent(21.0, 21.2, 0.5))
    }

    @Test
    fun ambientOpticsHandlesDisabledGoldenHourNightAndStill() {
        val off = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = 5.0, sunAzimuthDeg = 270.0, avgRoomKelvin = 2700,
            isDark = true, enabled = false, isStill = false,
        )
        assertEquals(0f, off.alpha, 0.0001f)

        val golden = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = 6.0, sunAzimuthDeg = 250.0, avgRoomKelvin = 2700,
            isDark = true, enabled = true, isStill = false,
        )
        val nightStill = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = -18.0, sunAzimuthDeg = -45.0, avgRoomKelvin = null,
            isDark = true, enabled = true, isStill = true,
        )
        assertEquals(0.11f, golden.alpha, 0.001f)
        assertEquals(0.08f, nightStill.alpha, 0.001f)
        assertEquals(315f, nightStill.lightAngleDeg, 0.01f)
        assertTrue(golden.tintRgbHex != nightStill.tintRgbHex)
    }

    @Test
    fun approachBloomEvaluatesTiersAndCapsPersonalControls() {
        val engine = CoreTactileAndSpatialPhysics.ApproachBloomEngine
        assertEquals(
            CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.FULL_CONSOLE,
            engine.evaluateTier(true, true, 0.9f, -50, 0L, ambientActive = false),
        )
        assertEquals(
            CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.NEAR_BLOOM,
            engine.evaluateTier(false, true, 0.55f, null, 2_000L, ambientActive = true),
        )
        assertEquals(
            CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.NEAR_BLOOM,
            engine.evaluateTier(false, false, 0.0f, -62, 5_000L, ambientActive = true),
        )
        assertEquals(
            CoreTactileAndSpatialPhysics.ApproachBloomEngine.ApproachTier.FAR_GALLERY,
            engine.evaluateTier(true, true, 0.9f, -50, 25_000L, ambientActive = true),
        )

        val actions = engine.selectPersonalControls(
            personName = "Sam",
            areaName = "Kitchen",
            lightsOnInRoom = 2,
            tempC = 21.5,
            playingMediaTitle = "Jazz",
            frontDoorLocked = true,
        )
        assertEquals(3, actions.size)
        assertEquals("lights", actions[0].id)
        assertEquals("media", actions[1].id)
        assertEquals("open_console", actions[2].id)
    }

    @Test
    fun dominoWaveBlindPullAndDeadboltThrowPhysics() {
        val nodes = listOf(
            CoreTactileAndSpatialPhysics.DominoLightWavePlanner.RoomNode("living", 0.1f, 0.5f, listOf("light.living")),
            CoreTactileAndSpatialPhysics.DominoLightWavePlanner.RoomNode("kitchen", 0.5f, 0.5f, listOf("light.kitchen")),
            CoreTactileAndSpatialPhysics.DominoLightWavePlanner.RoomNode("empty", 0.9f, 0.5f, emptyList()),
            CoreTactileAndSpatialPhysics.DominoLightWavePlanner.RoomNode("patio", 1.0f, 0.5f, listOf("light.patio")),
        )
        val wave = CoreTactileAndSpatialPhysics.DominoLightWavePlanner.planDominoWave(0.1f, 0.5f, nodes, floorSpanMeters = 10f, msPerMeter = 140L, maxDelayMs = 1_600L, isStill = false)
        assertEquals(listOf("living", "kitchen", "patio"), wave.map { it.areaId })
        assertEquals(0L, wave[0].delayMs)
        assertEquals(560L, wave[1].delayMs)
        assertEquals(1_260L, wave[2].delayMs)

        val stillWave = CoreTactileAndSpatialPhysics.DominoLightWavePlanner.planDominoWave(0.1f, 0.5f, nodes, isStill = true)
        assertTrue(stillWave.all { it.delayMs == 0L })

        assertEquals(100, CoreTactileAndSpatialPhysics.DirectBlindPullPhysics.verticalDragToPositionPct(50, -100f, 100f))
        assertEquals(0, CoreTactileAndSpatialPhysics.DirectBlindPullPhysics.verticalDragToPositionPct(50, 120f, 100f))

        assertEquals(1.0f, CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.throwProgress(180f, 150f, currentlyLocked = true), 0.001f)
        assertEquals(0.0f, CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.throwProgress(-180f, 150f, currentlyLocked = true), 0.001f)
        assertEquals(0.9f, CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.throwProgress(-135f, 150f, currentlyLocked = false), 0.001f)
        assertTrue(CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.didCompleteThrow(0.85f))
        assertFalse(CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.didCompleteThrow(0.75f))
        assertNotNull(wave.firstOrNull())
    }
}

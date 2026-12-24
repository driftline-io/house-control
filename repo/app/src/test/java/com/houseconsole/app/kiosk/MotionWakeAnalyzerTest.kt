package com.houseconsole.app.kiosk

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class MotionWakeAnalyzerTest {

    @Test
    fun darkRoomFrameIsIgnored() {
        val prev = ByteArray(100) { 60.toByte() }
        val dark = ByteArray(100) { 8.toByte() } // mean luma = 8 < 12.0 floor
        val res = MotionWakeService.evaluateLumaFrame(prev, dark)
        assertTrue(res.tooDark)
        assertFalse(res.motionDetected)
    }

    @Test
    fun firstFrameEstablishesBaselineWithoutWake() {
        val frame = ByteArray(100) { 80.toByte() }
        val res = MotionWakeService.evaluateLumaFrame(null, frame)
        assertFalse(res.tooDark)
        assertFalse(res.motionDetected)
        assertEquals(80.0, res.meanLuma, 0.01)
    }

    @Test
    fun smallNoiseDoesNotTriggerWake() {
        val prev = ByteArray(100) { 100.toByte() }
        val curr = ByteArray(100) { 105.toByte() } // delta = 5 <= 14.0
        val res = MotionWakeService.evaluateLumaFrame(prev, curr)
        assertFalse(res.tooDark)
        assertFalse(res.motionDetected)
        assertEquals(5.0, res.meanDelta, 0.01)
    }

    @Test
    fun motionAboveThresholdTriggersWake() {
        val prev = ByteArray(100) { 100.toByte() }
        val curr = ByteArray(100) { 125.toByte() } // delta = 25 > 14.0
        val res = MotionWakeService.evaluateLumaFrame(prev, curr)
        assertFalse(res.tooDark)
        assertTrue(res.motionDetected)
        assertEquals(25.0, res.meanDelta, 0.01)
    }

    @Test
    fun extractLumaBytesHonorsRowStride() {
        // 3x2 image with rowStride = 5 (2 bytes padding per row)
        val raw = byteArrayOf(
            10, 20, 30, 99, 99,
            40, 50, 60, 99, 99,
        )
        val extracted = MotionWakeService.extractLumaBytes(
            buffer = ByteBuffer.wrap(raw),
            width = 3,
            height = 2,
            rowStride = 5,
            pixelStride = 1,
        )
        assertArrayEquals(byteArrayOf(10, 20, 30, 40, 50, 60), extracted)
    }

    @Test
    fun releasesCameraWhileActivelyBrowsingWithoutHaSensors() {
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "motion_or_face",
                publishHaSensors = false,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = false,
                keyguardLocked = false,
                externalAppYieldActive = false,
            ),
        )
    }

    @Test
    fun releasesCameraWhenKeyguardLockedOverActiveUiSoFaceUnlockWorks() {
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "motion_or_face",
                publishHaSensors = true,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = false,
                keyguardLocked = true,
                externalAppYieldActive = false,
            ),
        )
    }

    @Test
    fun releasesCameraWhenBackgroundedOrYieldingToExternalApp() {
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "motion_or_face",
                publishHaSensors = true,
                screenInteractive = true,
                appInForeground = false,
                ambientActive = false,
                keyguardLocked = false,
                externalAppYieldActive = false,
            ),
        )
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "motion_or_face",
                publishHaSensors = true,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = true,
                keyguardLocked = false,
                externalAppYieldActive = true,
            ),
        )
    }

    @Test
    fun bindsCameraWhenScreenOffOrAmbientOrUnlockedHaSensors() {
        // Screen off with wake mode active
        assertTrue(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "motion",
                publishHaSensors = false,
                screenInteractive = false,
                appInForeground = false,
                ambientActive = false,
                keyguardLocked = true,
                externalAppYieldActive = false,
            ),
        )
        // Ambient overlay active in foreground
        assertTrue(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "face",
                publishHaSensors = false,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = true,
                keyguardLocked = true,
                externalAppYieldActive = false,
            ),
        )
        // Unlocked foreground with HA tablet presence sensors enabled
        assertTrue(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "off",
                publishHaSensors = true,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = false,
                keyguardLocked = false,
                externalAppYieldActive = false,
            ),
        )
    }

    @Test
    fun touchOnlyModeNeverBindsCameraOrWakesOnMotionOrFace() {
        assertFalse(MotionWakeService.isCameraWakeEnabled("touch"))
        assertFalse(MotionWakeService.isCameraWakeEnabled("off"))
        assertFalse(MotionWakeService.shouldWakeForPresence("touch", motionDetected = true, faceDetected = true))
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "touch",
                publishHaSensors = false,
                screenInteractive = false,
                appInForeground = false,
                ambientActive = false,
                keyguardLocked = true,
                externalAppYieldActive = false,
            ),
        )
        assertFalse(
            MotionWakeService.shouldBindFrontCamera(
                presenceEnabled = true,
                kioskEnabled = true,
                wakeMode = "touch",
                publishHaSensors = false,
                screenInteractive = true,
                appInForeground = true,
                ambientActive = true,
                keyguardLocked = false,
                externalAppYieldActive = false,
            ),
        )
    }
}

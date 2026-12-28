package com.houseconsole.app.kiosk

import java.nio.ByteBuffer
import kotlin.math.abs

internal data class MotionLumaEvaluation(
    val meanLuma: Double,
    val meanDelta: Double,
    val tooDark: Boolean,
    val motionDetected: Boolean,
)

internal object MotionWakePolicy {
    fun isCameraWakeEnabled(wakeMode: String): Boolean = wakeMode != "off" && wakeMode != "touch"

    fun shouldBindFrontCamera(
        presenceEnabled: Boolean,
        kioskEnabled: Boolean,
        wakeMode: String,
        publishHaSensors: Boolean,
        screenInteractive: Boolean,
        appInForeground: Boolean,
        ambientActive: Boolean,
        keyguardLocked: Boolean,
        externalAppYieldActive: Boolean,
    ): Boolean {
        if (!presenceEnabled || externalAppYieldActive) return false
        val wakeEnabled = kioskEnabled && isCameraWakeEnabled(wakeMode)
        if (!wakeEnabled && !publishHaSensors) return false
        if (!screenInteractive) return wakeEnabled || publishHaSensors
        if (!appInForeground) return false
        if (ambientActive) return wakeEnabled || publishHaSensors
        if (keyguardLocked) return false
        return publishHaSensors
    }

    fun shouldWakeForPresence(
        wakeMode: String,
        motionDetected: Boolean,
        faceDetected: Boolean,
    ): Boolean = when (wakeMode) {
        "off", "touch" -> false
        "face" -> faceDetected
        "motion_or_face" -> motionDetected || faceDetected
        else -> motionDetected
    }

    fun extractLumaBytes(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
    ): ByteArray {
        val dup = buffer.duplicate()
        dup.rewind()
        val out = ByteArray(width * height)
        if (pixelStride == 1 && rowStride == width) {
            dup.get(out, 0, out.size)
            return out
        }
        var dst = 0
        for (y in 0 until height) {
            val rowStart = y * rowStride
            if (pixelStride == 1) {
                dup.position(rowStart)
                dup.get(out, dst, width)
                dst += width
            } else {
                for (x in 0 until width) {
                    out[dst++] = dup.get(rowStart + x * pixelStride)
                }
            }
        }
        return out
    }

    fun evaluateLumaFrame(
        previous: ByteArray?,
        current: ByteArray,
        darkFloor: Double = MotionWakeService.DARK_LUMA_FLOOR,
        motionThreshold: Double = MotionWakeService.MOTION_DELTA_THRESHOLD,
    ): MotionLumaEvaluation {
        if (current.isEmpty()) {
            return MotionLumaEvaluation(0.0, 0.0, tooDark = true, motionDetected = false)
        }
        var lumaSum = 0L
        for (b in current) {
            lumaSum += (b.toInt() and 0xFF)
        }
        val meanLuma = lumaSum.toDouble() / current.size
        if (meanLuma < darkFloor) {
            return MotionLumaEvaluation(meanLuma, 0.0, tooDark = true, motionDetected = false)
        }
        if (previous == null || previous.size != current.size) {
            return MotionLumaEvaluation(meanLuma, 0.0, tooDark = false, motionDetected = false)
        }
        var deltaSum = 0L
        for (i in current.indices) {
            deltaSum += abs((current[i].toInt() and 0xFF) - (previous[i].toInt() and 0xFF))
        }
        val meanDelta = deltaSum.toDouble() / current.size
        return MotionLumaEvaluation(
            meanLuma = meanLuma,
            meanDelta = meanDelta,
            tooDark = false,
            motionDetected = meanDelta > motionThreshold,
        )
    }
}

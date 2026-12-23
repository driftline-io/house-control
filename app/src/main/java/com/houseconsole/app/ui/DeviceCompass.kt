package com.houseconsole.app.ui

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Pure, unit-testable compass & angular math for converting device orientation into
 * smooth, gimbal-lock-free, continuous screen-space arrow rotations.
 */
object CompassMath {

    /** Normalizes any angle in degrees into `[0.0, 360.0)`. */
    fun normalizeDegrees(deg: Double): Double {
        val m = deg % 360.0
        return if (m < 0.0) m + 360.0 else m
    }

    /** Signed shortest angular step from [fromDeg] to [toDeg] in `[-180.0, 180.0]`. */
    fun shortestAngleDelta(fromDeg: Double, toDeg: Double): Double {
        var d = (toDeg - fromDeg) % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return d
    }

    /**
     * Unwraps [targetDeg] relative to [currentContinuous] so animated rotations always
     * take the shortest path across the 359° <-> 0° seam without spinning backward.
     */
    fun unwrapAngle(currentContinuous: Float, targetDeg: Float): Float {
        val delta = shortestAngleDelta(currentContinuous.toDouble(), targetDeg.toDouble())
        return (currentContinuous + delta).toFloat()
    }

    /** Circular exponential low-pass filter on compass headings in degrees. */
    fun smoothHeading(previousDeg: Double?, rawDeg: Double, alpha: Double = 0.18): Double {
        val raw = normalizeDegrees(rawDeg)
        if (previousDeg == null) return raw
        val delta = shortestAngleDelta(previousDeg, raw)
        return normalizeDegrees(previousDeg + delta * alpha)
    }

    /**
     * Computes compass azimuth in degrees clockwise from North `[0, 360)` from a 3x3
     * row-major rotation matrix (`V_world = R * V_screen`, ENU world frame) that has
     * already been remapped for the current display rotation.
     *
     * Uses the screen's horizontal right-axis projection `(-R[3], R[0])`, which remains
     * completely continuous and unit-length across all pitch angles from flat (0°) through
     * vertical upright (90°) and tilted overhead (>90°) — avoiding `getOrientation`'s
     * 90° vertical gimbal-lock flip.
     */
    fun screenAzimuthFromRotationMatrix(remappedR: FloatArray): Double? {
        if (remappedR.size < 9) return null
        val eastX = remappedR[0].toDouble()
        val northX = remappedR[3].toDouble()
        val rightHorizMag = hypot(eastX, northX)
        val rad = if (rightHorizMag >= 0.25) {
            // Forward horizontal vector = WorldUp x ScreenRight = (-northX, eastX) in (E, N)
            atan2(-northX, eastX)
        } else {
            // Fallback for extreme pure-roll orientations where ScreenRight is near vertical
            val eastY = remappedR[1].toDouble()
            val northY = remappedR[4].toDouble()
            if (hypot(eastY, northY) < 1e-4) return null
            atan2(eastY, northY)
        }
        return normalizeDegrees(Math.toDegrees(rad))
    }

    /**
     * Screen rotation angle (clockwise from screen-top) for an arrow pointing toward
     * world bearing [targetBearingDeg] when the device faces [deviceAzimuthDeg].
     * When [deviceAzimuthDeg] is null (no compass sensor), falls back to North-up.
     */
    fun relativeArrowAngle(targetBearingDeg: Double, deviceAzimuthDeg: Double?): Float =
        normalizeDegrees(targetBearingDeg - (deviceAzimuthDeg ?: 0.0)).toFloat()

    /**
     * Screen rotation angle for a wind-flow arrow. Meteorological [windFromBearingDeg]
     * is where wind comes FROM (0° = N blowing South), so the arrow points toward
     * `windFromBearingDeg + 180°` relative to [deviceAzimuthDeg].
     */
    fun windFlowAngle(windFromBearingDeg: Double?, deviceAzimuthDeg: Double?): Float =
        relativeArrowAngle((windFromBearingDeg ?: 0.0) + 180.0, deviceAzimuthDeg)
}

@Suppress("DEPRECATION")
private fun currentDisplayRotation(context: Context): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val rot = runCatching { context.display?.rotation }.getOrNull()
        if (rot != null) return rot
    }
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    return runCatching { wm?.defaultDisplay?.rotation }.getOrNull() ?: Surface.ROTATION_0
}

/**
 * Observes the device's live compass heading in degrees clockwise from True North
 * (when [latitude]/[longitude] are supplied) or Magnetic North otherwise.
 *
 * - Prefers fused [Sensor.TYPE_ROTATION_VECTOR] for silky-smooth, low-drift tracking,
 *   with automatic fallbacks to [Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR] and
 *   accelerometer + magnetometer.
 * - Remaps automatically for portrait/landscape screen rotation and works smoothly both
 *   flat on a table and held upright in hand.
 * - Automatically pauses when the lifecycle pauses or leaves composition.
 * - Returns `null` cleanly on devices without a compass sensor.
 */
@Composable
fun rememberDeviceCompassAzimuth(
    latitude: Double? = null,
    longitude: Double? = null,
    enabled: Boolean = true,
): Float? {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var azimuth by remember { mutableStateOf<Float?>(null) }

    val declinationDeg = remember(latitude, longitude) {
        if (latitude != null && longitude != null) {
            runCatching {
                GeomagneticField(latitude.toFloat(), longitude.toFloat(), 0f, System.currentTimeMillis()).declination.toDouble()
            }.getOrDefault(0.0)
        } else {
            0.0
        }
    }

    DisposableEffect(context, lifecycleOwner, enabled, declinationDeg) {
        if (!enabled) {
            azimuth = null
            return@DisposableEffect onDispose {}
        }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return@DisposableEffect onDispose {}

        val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        val accelSensor = if (rotSensor == null) sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        val magSensor = if (rotSensor == null) sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) else null

        if (rotSensor == null && (accelSensor == null || magSensor == null)) {
            return@DisposableEffect onDispose {}
        }

        val rawR = FloatArray(9)
        val remappedR = FloatArray(9)
        var lastAccel: FloatArray? = null
        var lastMag: FloatArray? = null
        var smoothed: Double? = null
        var lastPublished: Float? = null
        var registered = false

        fun handleRotationMatrix() {
            val (axisX, axisY) = when (currentDisplayRotation(context)) {
                Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
            }
            val matrix = if (axisX == SensorManager.AXIS_X && axisY == SensorManager.AXIS_Y) {
                rawR
            } else if (SensorManager.remapCoordinateSystem(rawR, axisX, axisY, remappedR)) {
                remappedR
            } else {
                rawR
            }
            val magAz = CompassMath.screenAzimuthFromRotationMatrix(matrix) ?: return
            val trueAz = CompassMath.normalizeDegrees(magAz + declinationDeg)
            val next = CompassMath.smoothHeading(smoothed, trueAz, alpha = 0.18)
            smoothed = next
            val prev = lastPublished
            if (prev == null || abs(CompassMath.shortestAngleDelta(prev.toDouble(), next)) >= 0.35) {
                val pub = next.toFloat()
                lastPublished = pub
                azimuth = pub
            }
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR -> {
                        SensorManager.getRotationMatrixFromVector(rawR, event.values)
                        handleRotationMatrix()
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        lastAccel = event.values.clone()
                        val a = lastAccel; val m = lastMag
                        if (a != null && m != null && SensorManager.getRotationMatrix(rawR, null, a, m)) {
                            handleRotationMatrix()
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        lastMag = event.values.clone()
                        val a = lastAccel; val m = lastMag
                        if (a != null && m != null && SensorManager.getRotationMatrix(rawR, null, a, m)) {
                            handleRotationMatrix()
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }

        fun register() {
            if (registered) return
            registered = true
            runCatching {
                if (rotSensor != null) {
                    sm.registerListener(listener, rotSensor, SensorManager.SENSOR_DELAY_UI)
                } else {
                    if (accelSensor != null) sm.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_UI)
                    if (magSensor != null) sm.registerListener(listener, magSensor, SensorManager.SENSOR_DELAY_UI)
                }
            }
        }

        fun unregister() {
            if (!registered) return
            registered = false
            runCatching { sm.unregisterListener(listener) }
        }

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> register()
                Lifecycle.Event.ON_PAUSE -> unregister()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            register()
        }

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            unregister()
        }
    }

    return azimuth
}

/**
 * Animates a compass/bearing angle in degrees smoothly along the shortest angular path,
 * avoiding 359° -> 0° wraparound glitches.
 */
@Composable
fun rememberContinuousAngle(targetDeg: Float): Float {
    val holder = remember { FloatArray(1) { targetDeg } }
    val continuousTarget = remember(targetDeg) {
        val next = CompassMath.unwrapAngle(holder[0], targetDeg)
        holder[0] = next
        next
    }
    val animated by animateFloatAsState(
        targetValue = continuousTarget,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "continuous_compass_angle",
    )
    return animated
}

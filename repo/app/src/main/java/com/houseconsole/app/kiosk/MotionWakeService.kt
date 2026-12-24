package com.houseconsole.app.kiosk

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.FaceDetector
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import com.houseconsole.app.MainActivity
import com.houseconsole.app.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Front-camera motion wake foreground service for Kiosk Mode.
 *
 * - Immediately calls `stopSelf()` if `kiosk_mode_enabled` is `false` or CAMERA permission is absent.
 * - Uses CameraX `ImageAnalysis` on `DEFAULT_FRONT_CAMERA` at 320x240 (`STRATEGY_KEEP_ONLY_LATEST`),
 *   throttled to ~3 FPS (~333ms).
 * - Only compares Y-plane luminance deltas while the screen is OFF (`!PowerManager.isInteractive`).
 * - Ignores dark-room frames (`meanLuma < 12.0`) to prevent sensor noise false wakes.
 * - Pulses a temporary 1000ms wakeup lock when mean absolute pixel delta exceeds `14.0`, letting
 *   Android's normal display timeout turn the screen back off afterward.
 */
class MotionWakeService : LifecycleService() {

    private lateinit var powerManager: PowerManager
    private var keyguardManager: KeyguardManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var cameraProvider: ProcessCameraProvider? = null
    private var analyzerExecutor: ExecutorService? = null
    @Volatile
    private var cameraBound = false
    private var bindInFlight = false
    private var receiverRegistered = false

    @Volatile
    private var screenInteractive = true

    @Volatile
    private var screenOffAtMs = 0L

    private var lastAnalyzedAtMs = 0L
    private var lastWakeAtMs = 0L
    @Volatile
    private var lastUnbindAtMs = 0L
    private val resetPreviousLuma = AtomicBoolean(false)
    private var previousLuma: ByteArray? = null
    private var facePixelsBuf: IntArray? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    screenOffAtMs = SystemClock.elapsedRealtime()
                    externalAppYieldActive = false
                    resetPreviousLuma.set(true)
                    syncCameraBinding()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    resetPreviousLuma.set(true)
                    syncCameraBinding()
                }
                Intent.ACTION_USER_PRESENT -> {
                    resetPreviousLuma.set(true)
                    syncCameraBinding()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        powerManager = getSystemService(PowerManager::class.java)
        keyguardManager = getSystemService(KeyguardManager::class.java)
        screenInteractive = powerManager.isInteractive
        registerScreenReceiver()
        analyzerExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "MotionWakeAnalyzer").apply { isDaemon = true }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val pres = KioskPreferences.readPresence(this)
        val allow = pres.enabled && (
            (KioskPreferences.isEnabled(this) && isCameraWakeEnabled(pres.wakeMode)) || pres.publishHaSensors
        )
        if (!allow || !KioskLockManager.hasCameraPermission(this)) {
            Log.i(TAG, "Stopping MotionWakeService (kiosk/presence disabled or camera permission missing)")
            stopSelf()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        syncCameraBinding()
        return START_STICKY
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        unbindFrontCameraLocked()
        cameraProvider = null
        analyzerExecutor?.shutdownNow()
        analyzerExecutor = null
        previousLuma = null
        super.onDestroy()
    }

    private fun registerScreenReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
    }

    private fun wantsCameraNow(): Boolean {
        val pres = KioskPreferences.readPresence(this)
        val kioskOn = KioskPreferences.isEnabled(this)
        val interactive = screenInteractive && powerManager.isInteractive
        val locked = runCatching { keyguardManager?.isKeyguardLocked == true }.getOrDefault(false)
        return shouldBindFrontCamera(
            presenceEnabled = pres.enabled,
            kioskEnabled = kioskOn,
            wakeMode = pres.wakeMode,
            publishHaSensors = pres.publishHaSensors,
            screenInteractive = interactive,
            appInForeground = appInForeground,
            ambientActive = ambientOverlayActive,
            keyguardLocked = locked,
            externalAppYieldActive = externalAppYieldActive,
        )
    }

    internal fun syncCameraBinding() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { syncCameraBinding() }
            return
        }
        val pres = KioskPreferences.readPresence(this)
        val allow = pres.enabled && (
            (KioskPreferences.isEnabled(this) && isCameraWakeEnabled(pres.wakeMode)) || pres.publishHaSensors
        )
        if (!allow || !KioskLockManager.hasCameraPermission(this)) {
            unbindFrontCameraLocked()
            stopSelf()
            return
        }
        val shouldBind = wantsCameraNow()
        if (shouldBind) {
            if (!cameraBound && !bindInFlight) {
                bindFrontCamera()
            }
        } else {
            if (cameraBound || bindInFlight) {
                unbindFrontCameraLocked()
            }
        }
    }

    /** Immediately releases the front camera on the main thread; returns remaining HAL close delay in ms. */
    internal fun unbindCameraAndHandoffDelayMs(): Long {
        val wasBound = cameraBound || bindInFlight
        unbindFrontCameraLocked()
        if (wasBound) return CAMERA_RELEASE_HANDOFF_MS
        val since = SystemClock.elapsedRealtime() - lastUnbindAtMs
        return if (lastUnbindAtMs > 0L && since in 0 until CAMERA_RELEASE_HANDOFF_MS) {
            CAMERA_RELEASE_HANDOFF_MS - since
        } else {
            0L
        }
    }

    private fun unbindFrontCameraLocked() {
        val hadActive = cameraBound || bindInFlight
        bindInFlight = false
        if (cameraBound || cameraProvider != null) {
            runCatching { cameraProvider?.unbindAll() }
            if (cameraBound) {
                Log.i(TAG, "Front-camera motion wake released (yielding for lock screen / active UI / external app)")
            }
        }
        if (hadActive) {
            lastUnbindAtMs = SystemClock.elapsedRealtime()
        }
        cameraBound = false
        resetPreviousLuma.set(true)
    }

    private fun bindFrontCamera() {
        bindInFlight = true
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            if (!bindInFlight || !wantsCameraNow()) {
                bindInFlight = false
                return@addListener
            }
            val pres = KioskPreferences.readPresence(this)
            val allow = pres.enabled && (
                (KioskPreferences.isEnabled(this) && isCameraWakeEnabled(pres.wakeMode)) || pres.publishHaSensors
            )
            if (!allow) {
                bindInFlight = false
                stopSelf()
                return@addListener
            }
            runCatching {
                val provider = future.get()
                cameraProvider = provider
                if (!wantsCameraNow()) {
                    bindInFlight = false
                    provider.unbindAll()
                    cameraBound = false
                    return@addListener
                }
                val resolutionSelector = ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(TARGET_WIDTH, TARGET_HEIGHT),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()

                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(resolutionSelector)
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                val executor = analyzerExecutor ?: run {
                    bindInFlight = false
                    return@addListener
                }
                analysis.setAnalyzer(executor) { imageProxy ->
                    processFrame(imageProxy)
                }

                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, analysis)
                bindInFlight = false
                cameraBound = true
                Log.i(TAG, "Front-camera motion wake bound at ${TARGET_WIDTH}x${TARGET_HEIGHT}")
            }.onFailure { e ->
                bindInFlight = false
                cameraBound = false
                Log.w(TAG, "Failed to bind front camera for MotionWakeService", e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private var lastFaceCheckAtMs = 0L

    private fun processFrame(imageProxy: ImageProxy) {
        try {
            if (resetPreviousLuma.getAndSet(false)) previousLuma = null
            val pres = KioskPreferences.readPresence(this)
            val kioskOn = KioskPreferences.isEnabled(this)
            if (!pres.enabled || ((!kioskOn || !isCameraWakeEnabled(pres.wakeMode)) && !pres.publishHaSensors)) return

            val now = SystemClock.elapsedRealtime()
            val screenOff = !screenInteractive && !powerManager.isInteractive
            val needsWatch = screenOff || ambientOverlayActive || pres.publishHaSensors
            if (!needsWatch) {
                previousLuma = null
                return
            }
            val interval = if (screenOff || ambientOverlayActive) FRAME_INTERVAL_MS else ACTIVE_PRESENCE_INTERVAL_MS
            if (now - lastAnalyzedAtMs < interval) return
            lastAnalyzedAtMs = now

            // Brief settle period right after the screen turns off so display-light drop doesn't re-wake.
            if (screenOff && now - screenOffAtMs < SCREEN_OFF_SETTLE_MS) {
                previousLuma = null
                return
            }

            val plane = imageProxy.planes.firstOrNull() ?: return
            val width = imageProxy.width
            val height = imageProxy.height
            val current = extractLumaBytes(
                buffer = plane.buffer,
                width = width,
                height = height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride,
            )

            val result = evaluateLumaFrame(
                previous = previousLuma,
                current = current,
                darkFloor = DARK_LUMA_FLOOR,
                motionThreshold = MOTION_DELTA_THRESHOLD,
            )

            if (result.tooDark) {
                previousLuma = null
                return
            }

            previousLuma = current

            val wantsFace = pres.wakeMode == "face" || pres.wakeMode == "motion_or_face" || pres.publishHaSensors
            var faceDetected = false
            // Motion acts as a cheap pre-filter; also probe periodically when face-only wake is active on Ambient.
            val shouldRunFace = wantsFace && (result.motionDetected || (pres.wakeMode == "face" && now - lastFaceCheckAtMs >= FACE_POLL_MS))
            if (shouldRunFace) {
                lastFaceCheckAtMs = now
                faceDetected = detectFrontalFace(current, width, height, imageProxy.imageInfo.rotationDegrees)
            }

            if (result.motionDetected || faceDetected) {
                _presenceEvents.tryEmit(PresenceSignal(motion = result.motionDetected, face = faceDetected))
            }

            val shouldWake = shouldWakeForPresence(pres.wakeMode, result.motionDetected, faceDetected)
            if (shouldWake && (screenOff || ambientOverlayActive) && (now - lastWakeAtMs) >= WAKE_COOLDOWN_MS) {
                lastWakeAtMs = now
                previousLuma = null
                Log.i(TAG, "Presence wake (mode=${pres.wakeMode}, motion=${result.motionDetected}, face=$faceDetected)")
                if (screenOff) pulseWakeLock()
                _wakeEvents.tryEmit(WakeEvent(motion = result.motionDetected, face = faceDetected))
            }
        } finally {
            imageProxy.close()
        }
    }

    /** Lightweight on-device frontal face check using Android's built-in RGB_565 FaceDetector (zero extra APK bloat). */
    private fun detectFrontalFace(luma: ByteArray, width: Int, height: Int, rotationDeg: Int): Boolean = runCatching {
        // Ensure even width as required by android.media.FaceDetector
        val w = width and 0xFFFE
        val h = height
        if (w < 32 || h < 32) return false
        val needed = w * h
        val pixels = facePixelsBuf?.takeIf { it.size == needed } ?: IntArray(needed).also { facePixelsBuf = it }
        for (y in 0 until h) {
            val rowOff = y * width
            val dstOff = y * w
            for (x in 0 until w) {
                val v = luma[rowOff + x].toInt() and 0xFF
                pixels[dstOff + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
        val rawBmp = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
        rawBmp.setPixels(pixels, 0, w, 0, 0, w, h)
        val bmp = if (rotationDeg != 0) {
            val m = Matrix().apply { postRotate(rotationDeg.toFloat()) }
            val rotated = Bitmap.createBitmap(rawBmp, 0, 0, w, h, m, false)
            rawBmp.recycle()
            if (rotated.width and 1 != 0) {
                val even = Bitmap.createBitmap(rotated, 0, 0, rotated.width - 1, rotated.height)
                rotated.recycle()
                even
            } else rotated
        } else rawBmp
        val faces = arrayOfNulls<FaceDetector.Face>(1)
        val found = FaceDetector(bmp.width, bmp.height, 1).findFaces(bmp, faces)
        val confident = found > 0 && (faces[0]?.confidence() ?: 0f) >= FACE_CONFIDENCE_THRESHOLD
        bmp.recycle()
        confident
    }.getOrDefault(false)

    private fun pulseWakeLock() {
        runCatching {
            @Suppress("DEPRECATION")
            val wakeLock = powerManager.newWakeLock(
                PowerManager.FULL_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                WAKE_LOCK_TAG,
            )
            wakeLock.setReferenceCounted(false)
            wakeLock.acquire(WAKE_PULSE_MS)
        }.onFailure { e ->
            Log.w(TAG, "Failed to pulse motion wake lock", e)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Kiosk Motion Wake",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Wakes the tablet display when motion is detected by the front camera."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Kiosk Mode active")
            .setContentText("Front-camera motion wake enabled")
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    companion object {
        private const val TAG = "MotionWakeService"
        private const val CHANNEL_ID = "kiosk_motion_wake"
        private const val NOTIFICATION_ID = 4102
        private const val WAKE_LOCK_TAG = "com.houseconsole.app:MotionWake"

        const val TARGET_WIDTH = 320
        const val TARGET_HEIGHT = 240
        const val FRAME_INTERVAL_MS = 333L // ~3 FPS
        const val ACTIVE_PRESENCE_INTERVAL_MS = 1000L // ~1 FPS when active + publishing HA sensors
        const val FACE_POLL_MS = 1200L
        const val FACE_CONFIDENCE_THRESHOLD = 0.40f
        const val DARK_LUMA_FLOOR = 12.0
        const val MOTION_DELTA_THRESHOLD = 14.0
        const val WAKE_PULSE_MS = 1000L
        const val SCREEN_OFF_SETTLE_MS = 1500L
        const val WAKE_COOLDOWN_MS = 3000L
        const val CAMERA_RELEASE_HANDOFF_MS = 220L

        @Volatile private var activeInstance: MotionWakeService? = null
        @Volatile private var ambientOverlayActive: Boolean = false
        @Volatile private var appInForeground: Boolean = false
        @Volatile private var externalAppYieldActive: Boolean = false

        fun setAmbientOverlayActive(active: Boolean) {
            if (ambientOverlayActive == active) return
            ambientOverlayActive = active
            activeInstance?.syncCameraBinding()
        }

        fun setAppInForeground(inForeground: Boolean) {
            appInForeground = inForeground
            if (inForeground) externalAppYieldActive = false
            activeInstance?.syncCameraBinding()
        }

        /**
         * Immediately yields the front camera before launching an external app (e.g. YouTube Music,
         * Home Assistant, Settings) so Android's lock-screen Face Unlock or the target app never hits
         * `CAMERA_IN_USE`. Runs [onReady] immediately if the camera wasn't bound, or after a brief
         * 220 ms Camera2 HAL close handoff if it was.
         */
        fun yieldForExternalApp(onReady: () -> Unit) {
            externalAppYieldActive = true
            val main = Handler(Looper.getMainLooper())
            val run: () -> Unit = {
                val delayMs = activeInstance?.unbindCameraAndHandoffDelayMs() ?: 0L
                if (delayMs > 0L) {
                    main.postDelayed(onReady, delayMs)
                } else {
                    onReady()
                }
            }
            if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
        }

        fun requestSync() {
            activeInstance?.syncCameraBinding()
        }

        data class PresenceSignal(val motion: Boolean, val face: Boolean)
        data class WakeEvent(val motion: Boolean, val face: Boolean)

        private val _presenceEvents = MutableSharedFlow<PresenceSignal>(extraBufferCapacity = 8)
        val presenceEvents = _presenceEvents.asSharedFlow()

        private val _wakeEvents = MutableSharedFlow<WakeEvent>(extraBufferCapacity = 8)
        val wakeEvents = _wakeEvents.asSharedFlow()

        fun isCameraWakeEnabled(wakeMode: String): Boolean = wakeMode != "off" && wakeMode != "touch"

        /**
         * Pure camera-ownership policy: releases the front camera whenever Android's lock screen /
         * Face Unlock or an external app may need it, and only binds the camera when House Console
         * actively needs motion/face wake (screen off or Ambient) or unlocked foreground HA presence.
         */
        internal fun shouldBindFrontCamera(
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

        /** Pure wake decision policy across "touch"/"off", "motion", "face", and "motion_or_face" modes. */
        internal fun shouldWakeForPresence(
            wakeMode: String,
            motionDetected: Boolean,
            faceDetected: Boolean,
        ): Boolean = when (wakeMode) {
            "off", "touch" -> false
            "face" -> faceDetected
            "motion_or_face" -> motionDetected || faceDetected
            else -> motionDetected
        }

        data class LumaEvaluation(
            val meanLuma: Double,
            val meanDelta: Double,
            val tooDark: Boolean,
            val motionDetected: Boolean,
        )

        /** Extracts packed Y-plane bytes honoring rowStride and pixelStride. */
        internal fun extractLumaBytes(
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

        /** Computes mean luminance and mean absolute delta against the previous frame. */
        internal fun evaluateLumaFrame(
            previous: ByteArray?,
            current: ByteArray,
            darkFloor: Double = DARK_LUMA_FLOOR,
            motionThreshold: Double = MOTION_DELTA_THRESHOLD,
        ): LumaEvaluation {
            if (current.isEmpty()) {
                return LumaEvaluation(0.0, 0.0, tooDark = true, motionDetected = false)
            }
            var lumaSum = 0L
            for (b in current) {
                lumaSum += (b.toInt() and 0xFF)
            }
            val meanLuma = lumaSum.toDouble() / current.size
            if (meanLuma < darkFloor) {
                return LumaEvaluation(meanLuma, 0.0, tooDark = true, motionDetected = false)
            }
            if (previous == null || previous.size != current.size) {
                return LumaEvaluation(meanLuma, 0.0, tooDark = false, motionDetected = false)
            }
            var deltaSum = 0L
            for (i in current.indices) {
                deltaSum += abs((current[i].toInt() and 0xFF) - (previous[i].toInt() and 0xFF))
            }
            val meanDelta = deltaSum.toDouble() / current.size
            return LumaEvaluation(
                meanLuma = meanLuma,
                meanDelta = meanDelta,
                tooDark = false,
                motionDetected = meanDelta > motionThreshold,
            )
        }
    }
}

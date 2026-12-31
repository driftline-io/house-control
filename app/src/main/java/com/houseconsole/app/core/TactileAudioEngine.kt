package com.houseconsole.app.core

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Tactile micro-acoustic & haptic primitive synthesizer.
 * Pre-bakes 3 damped 2.0 ms PCM impulse buffers (`0.90x`, `1.00x`, `1.10x` pitch at 48 kHz mono).
 * Opt-in micro-acoustics are decoupled from `MotionLevel.STILL` and strictly muted in Quiet Hours.
 */
object TactileAudioEngine {
    private const val SAMPLE_RATE = 48_000
    private const val SAMPLE_COUNT = 96 // 2.0 ms at 48 kHz
    private val PITCH_TIERS = doubleArrayOf(0.90, 1.00, 1.10)

    private val cachedPcms = arrayOfNulls<ShortArray>(PITCH_TIERS.size)
    private val cachedTracks = arrayOfNulls<AudioTrack>(PITCH_TIERS.size)

    internal fun tierIndexForPitch(pitchScale: Float): Int = when {
        !pitchScale.isFinite() -> 1
        pitchScale < 0.95f -> 0
        pitchScale > 1.05f -> 2
        else -> 1
    }

    private fun impulsePcm(tierIdx: Int): ShortArray {
        cachedPcms[tierIdx]?.let { return it }
        return synchronized(this) {
            cachedPcms[tierIdx]?.let { return it }
            val freqHz = 2400.0 * PITCH_TIERS[tierIdx]
            ShortArray(SAMPLE_COUNT) { i ->
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val env = exp(-t / 0.00045)
                val wave = sin(2.0 * PI * freqHz * t) * env * 0.22
                (wave * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }.also { cachedPcms[tierIdx] = it }
        }
    }

    private fun getOrCreateTrack(tierIdx: Int): AudioTrack? {
        cachedTracks[tierIdx]?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
        return synchronized(this) {
            cachedTracks[tierIdx]?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
            runCatching {
                val pcm = impulsePcm(tierIdx)
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val fmt = AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.write(pcm, 0, pcm.size)
                    cachedTracks[tierIdx] = track
                    track
                } else {
                    track.release()
                    null
                }
            }.getOrNull()
        }
    }

    fun playMicroClick(enabled: Boolean, quietHoursActive: Boolean, pitchScale: Float = 1.0f) {
        if (!enabled || quietHoursActive) return
        val tierIdx = tierIndexForPitch(pitchScale)
        runCatching {
            val track = getOrCreateTrack(tierIdx) ?: return@runCatching
            synchronized(this) {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.reloadStaticData()
                track.play()
            }
        }
    }

    private fun vibratePrimitive(view: View?, primitiveId: Int, strength: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || view == null) return false
        return runCatching {
            val ctx = view.context
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib != null && vib.hasVibrator() && vib.areAllPrimitivesSupported(primitiveId)) {
                val fx = VibrationEffect.startComposition()
                    .addPrimitive(primitiveId, strength)
                    .compose()
                vib.vibrate(fx)
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun performDetentFeedback(
        view: View?,
        haptic: HapticFeedback,
        audioEnabled: Boolean,
        quietHoursActive: Boolean,
        @Suppress("UNUSED_PARAMETER") isStill: Boolean,
        pitchScale: Float = 1.0f,
    ) {
        val fired = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            vibratePrimitive(view, VibrationEffect.Composition.PRIMITIVE_TICK, 0.45f)
        } else {
            false
        }
        if (!fired) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
        playMicroClick(audioEnabled, quietHoursActive, pitchScale)
    }

    /** Soft midpoint resistance tick for the magnetic deadbolt throw (50% crossing). */
    fun performDeadboltMidTick(
        view: View?,
        haptic: HapticFeedback,
        audioEnabled: Boolean,
        quietHoursActive: Boolean,
    ) {
        val fired = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            vibratePrimitive(view, VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.42f)
        } else {
            false
        }
        if (!fired) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
        playMicroClick(audioEnabled, quietHoursActive, pitchScale = 0.90f)
    }

    /** Firm latch-seat thud when the magnetic deadbolt crosses the 82% snap-commit catch zone. */
    fun performDeadboltLatchThud(
        view: View?,
        haptic: HapticFeedback,
        audioEnabled: Boolean,
        quietHoursActive: Boolean,
    ) {
        val fired = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            vibratePrimitive(view, VibrationEffect.Composition.PRIMITIVE_THUD, 0.85f)
        } else {
            false
        }
        if (!fired) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
        }
        playMicroClick(audioEnabled, quietHoursActive, pitchScale = 1.10f)
    }
}

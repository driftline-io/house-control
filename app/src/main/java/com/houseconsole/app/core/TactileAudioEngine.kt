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
 * Tactile micro-acoustic & PRIMITIVE_TICK haptic feedback synthesizer.
 * Generates a subtle 2.0 ms damped impulse click (48 kHz, 16-bit mono, ~22% peak)
 * gated strictly behind opt-in user setting and `!quietHoursActive`.
 */
object TactileAudioEngine {
    private const val SAMPLE_RATE = 48_000
    private const val SAMPLE_COUNT = 96 // 2.0 ms at 48 kHz

    @Volatile private var cachedPcm: ShortArray? = null
    @Volatile private var cachedTrack: AudioTrack? = null

    private fun impulsePcm(): ShortArray {
        cachedPcm?.let { return it }
        return synchronized(this) {
            cachedPcm?.let { return it }
            ShortArray(SAMPLE_COUNT) { i ->
                val t = i.toDouble() / SAMPLE_RATE.toDouble()
                val env = exp(-t / 0.00045)
                val wave = sin(2.0 * PI * 2400.0 * t) * env * 0.22
                (wave * Short.MAX_VALUE).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }.also { cachedPcm = it }
        }
    }

    private fun getOrCreateTrack(): AudioTrack? {
        cachedTrack?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
        return synchronized(this) {
            cachedTrack?.let { if (it.state == AudioTrack.STATE_INITIALIZED) return it }
            runCatching {
                val pcm = impulsePcm()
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
                    cachedTrack = track
                    track
                } else {
                    track.release()
                    null
                }
            }.getOrNull()
        }
    }

    fun playMicroClick(enabled: Boolean, quietHoursActive: Boolean) {
        if (!enabled || quietHoursActive) return
        runCatching {
            val track = getOrCreateTrack() ?: return@runCatching
            synchronized(this) {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.stop()
                }
                track.reloadStaticData()
                track.play()
            }
        }
    }

    fun performDetentFeedback(
        view: View?,
        haptic: HapticFeedback,
        audioEnabled: Boolean,
        quietHoursActive: Boolean,
        isStill: Boolean,
    ) {
        val firedPrimitive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && view != null) {
            runCatching {
                val ctx = view.context
                val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ctx.getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (vib != null && vib.hasVibrator() && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
                    val fx = VibrationEffect.startComposition()
                        .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.45f)
                        .compose()
                    vib.vibrate(fx)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)
        } else {
            false
        }
        if (!firedPrimitive) {
            runCatching { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        }
        if (!isStill) {
            playMicroClick(audioEnabled, quietHoursActive)
        }
    }
}

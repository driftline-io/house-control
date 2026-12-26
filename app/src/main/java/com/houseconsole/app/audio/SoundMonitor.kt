package com.houseconsole.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * #1 On-Device Baby / Sound Monitor configuration.
 * All audio analysis stays strictly on-device in RAM — no audio is recorded to disk or uploaded.
 */
@Serializable
data class SoundMonitorConfig(
    val enabled: Boolean = false,
    /** "baby_cry" | "pet_bark" | "smoke_alarm" | "all" */
    val mode: String = MODE_BABY_CRY,
    /** 0 (least sensitive) .. 100 (most sensitive). */
    val sensitivity: Int = 65,
    val alertCooldownSec: Int = 30,
    /** Optional soothing sound played locally: "none" | "white_noise" | "rain" | "heartbeat". */
    val sleepSoundPreset: String = SLEEP_NONE,
    val sleepSoundVolume: Float = 0.25f,
) {
    companion object {
        const val MODE_BABY_CRY = "baby_cry"
        const val MODE_PET_BARK = "pet_bark"
        const val MODE_SMOKE_ALARM = "smoke_alarm"
        const val MODE_ALL = "all"

        const val SLEEP_NONE = "none"
        const val SLEEP_WHITE_NOISE = "white_noise"
        const val SLEEP_RAIN = "rain"
        const val SLEEP_HEARTBEAT = "heartbeat"
    }
}

enum class SoundEventKind(val label: String, val icon: String) {
    BABY_CRY("Baby crying", "baby-face-outline"),
    PET_BARK("Dog barking", "dog"),
    SMOKE_ALARM("Smoke alarm tone", "smoke-detector-alert"),
}

data class SoundAlertEvent(
    val kind: SoundEventKind,
    val dbfs: Double,
    val confidence: Double,
    val ts: Long = System.currentTimeMillis(),
)

/**
 * Pure JVM-testable lightweight DSP classifier for local microphone frames.
 * Analyzes RMS loudness, zero-crossing frequency estimate, and a Goertzel probe around 3.15 kHz
 * (standard T3 smoke alarm frequency) without requiring any cloud model or ML runtime.
 */
object SoundEventClassifier {
    const val DEFAULT_SAMPLE_RATE = 16_000

    fun rmsDbfs(samples: ShortArray): Double {
        if (samples.isEmpty()) return -96.0
        var sumSq = 0.0
        for (s in samples) {
            val n = s / 32768.0
            sumSq += n * n
        }
        val rms = sqrt(sumSq / samples.size)
        if (rms <= 1e-6) return -96.0
        return (20.0 * log10(rms)).coerceIn(-96.0, 0.0)
    }

    /** Estimates dominant frequency via zero-crossing rate. */
    fun estimateFreqHz(samples: ShortArray, sampleRate: Int = DEFAULT_SAMPLE_RATE): Double {
        if (samples.size < 2 || sampleRate <= 0) return 0.0
        var crossings = 0
        var prev = samples[0] >= 0
        for (i in 1 until samples.size) {
            val cur = samples[i] >= 0
            if (cur != prev) crossings++
            prev = cur
        }
        val durationSec = samples.size.toDouble() / sampleRate.toDouble()
        return crossings / (2.0 * durationSec)
    }

    /** Normalized Goertzel power ratio at [targetHz] relative to total frame energy. */
    fun toneEnergyRatio(samples: ShortArray, targetHz: Double, sampleRate: Int = DEFAULT_SAMPLE_RATE): Double {
        if (samples.isEmpty() || sampleRate <= 0) return 0.0
        val omega = (2.0 * PI * targetHz) / sampleRate
        val coeff = 2.0 * kotlin.math.cos(omega)
        var q1 = 0.0
        var q2 = 0.0
        var totalSq = 0.0
        for (s in samples) {
            val x = s / 32768.0
            totalSq += x * x
            val q0 = coeff * q1 - q2 + x
            q2 = q1
            q1 = q0
        }
        if (totalSq <= 1e-9) return 0.0
        val power = q1 * q1 + q2 * q2 - q1 * q2 * coeff
        val normalized = (2.0 * power) / (samples.size * totalSq)
        return normalized.coerceIn(0.0, 1.0)
    }

    fun thresholdDbfs(sensitivity: Int): Double {
        val s = sensitivity.coerceIn(0, 100)
        // sensitivity 0 -> -18 dBFS (loud only), 65 -> -34 dBFS, 100 -> -46 dBFS
        return -18.0 - (s * 0.28)
    }

    fun classify(
        samples: ShortArray,
        config: SoundMonitorConfig,
        sampleRate: Int = DEFAULT_SAMPLE_RATE,
        nowMs: Long = System.currentTimeMillis(),
    ): SoundAlertEvent? {
        if (samples.size < 256) return null
        val db = rmsDbfs(samples)
        val minDb = thresholdDbfs(config.sensitivity)
        if (db < minDb) return null

        val mode = config.mode
        val allowSmoke = mode == SoundMonitorConfig.MODE_ALL || mode == SoundMonitorConfig.MODE_SMOKE_ALARM
        val allowCry = mode == SoundMonitorConfig.MODE_ALL || mode == SoundMonitorConfig.MODE_BABY_CRY
        val allowBark = mode == SoundMonitorConfig.MODE_ALL || mode == SoundMonitorConfig.MODE_PET_BARK

        // Smoke alarm: strong narrow-band tone near 3.1 kHz
        if (allowSmoke) {
            val alarmRatio = toneEnergyRatio(samples, 3150.0, sampleRate)
            if (alarmRatio >= 0.45 && db >= -32.0) {
                return SoundAlertEvent(
                    kind = SoundEventKind.SMOKE_ALARM,
                    dbfs = db,
                    confidence = alarmRatio.coerceIn(0.5, 1.0),
                    ts = nowMs,
                )
            }
        }

        val freqHz = estimateFreqHz(samples, sampleRate)
        val loudnessScore = ((db - minDb) / 20.0).coerceIn(0.0, 1.0)

        // Baby cry: sustained mid-frequency vocal energy (roughly 280..720 Hz)
        if (allowCry && freqHz in 280.0..720.0) {
            val conf = (0.55 + 0.40 * loudnessScore).coerceIn(0.0, 0.99)
            return SoundAlertEvent(SoundEventKind.BABY_CRY, dbfs = db, confidence = conf, ts = nowMs)
        }

        // Dog bark: punchy higher-loudness mid-band bursts (roughly 400..1500 Hz)
        if (allowBark && freqHz in 400.0..1500.0 && db >= (minDb + 4.0)) {
            val conf = (0.50 + 0.45 * loudnessScore).coerceIn(0.0, 0.99)
            return SoundAlertEvent(SoundEventKind.PET_BARK, dbfs = db, confidence = conf, ts = nowMs)
        }

        return null
    }
}

/** Synthesizes gentle local sleep audio samples (no bundled media assets required). */
object SleepSoundSynthesizer {
    fun fillBuffer(preset: String, out: ShortArray, phase: Double, sampleRate: Int = 22_050): Double {
        var p = phase
        var lp = 0.0
        for (i in out.indices) {
            val raw = when (preset) {
                SoundMonitorConfig.SLEEP_WHITE_NOISE -> {
                    lp = lp * 0.72 + (Random.nextDouble(-1.0, 1.0)) * 0.28
                    lp * 0.55
                }
                SoundMonitorConfig.SLEEP_RAIN -> {
                    val noise = Random.nextDouble(-1.0, 1.0)
                    lp = lp * 0.88 + noise * 0.12
                    val drop = if (Random.nextInt(1800) == 0) 0.22 else 0.0
                    (lp * 0.55 + drop).coerceIn(-1.0, 1.0)
                }
                SoundMonitorConfig.SLEEP_HEARTBEAT -> {
                    val beatT = (p % 1.0)
                    val lub = if (beatT < 0.10) sin(beatT / 0.10 * PI) * sin(2.0 * PI * 58.0 * beatT) else 0.0
                    val dub = if (beatT in 0.18..0.27) {
                        val u = (beatT - 0.18) / 0.09
                        sin(u * PI) * sin(2.0 * PI * 52.0 * u) * 0.72
                    } else 0.0
                    p += 1.0 / sampleRate
                    (lub + dub) * 0.75
                }
                else -> 0.0
            }
            out[i] = (raw.coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort()
        }
        return p
    }
}

/**
 * Detects Android silently returning all-zero PCM buffers (e.g. background mic revocation or OS mute)
 * so the UI can warn the user instead of pretending the sound monitor is actively listening.
 */
class SilencedCaptureWatch(private val consecutiveZeroFramesLimit: Int = 15) {
    private var zeroFrames = 0
    @Volatile var silenced: Boolean = false
        private set

    fun observe(samples: ShortArray): Boolean {
        val allZero = samples.isNotEmpty() && samples.all { it.toInt() == 0 }
        if (allZero) {
            zeroFrames++
            if (zeroFrames >= consecutiveZeroFramesLimit) silenced = true
        } else {
            zeroFrames = 0
            silenced = false
        }
        return silenced
    }

    fun reset() {
        zeroFrames = 0
        silenced = false
    }
}

/**
 * Local foreground microphone monitor + optional sleep sound player.
 * Caller must ensure `RECORD_AUDIO` runtime permission has been granted before calling [start].
 */
class LocalSoundMonitor(private val scope: CoroutineScope) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _micSilenced = MutableStateFlow(false)
    val micSilenced: StateFlow<Boolean> = _micSilenced.asStateFlow()

    private val _permissionDenied = MutableStateFlow(false)
    val permissionDenied: StateFlow<Boolean> = _permissionDenied.asStateFlow()

    private val _currentDbfs = MutableStateFlow(-96.0)
    val currentDbfs: StateFlow<Double> = _currentDbfs.asStateFlow()

    private val _alerts = MutableSharedFlow<SoundAlertEvent>(extraBufferCapacity = 8)
    val alerts: SharedFlow<SoundAlertEvent> = _alerts.asSharedFlow()

    private val silenceWatch = SilencedCaptureWatch()
    private var listenJob: Job? = null
    private var sleepJob: Job? = null
    private var lastAlertByKind = mutableMapOf<SoundEventKind, Long>()

    /** Runtime-permission-checked entrypoint so background microphone capture never runs silently or crashes. */
    fun startWithPermissionCheck(context: Context, config: SoundMonitorConfig): Boolean {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        _permissionDenied.value = !granted
        if (!granted) {
            stop()
            return false
        }
        start(config)
        return _running.value
    }

    @SuppressLint("MissingPermission")
    fun start(config: SoundMonitorConfig) {
        stop()
        if (!config.enabled) return
        silenceWatch.reset()
        _micSilenced.value = false
        _running.value = true
        listenJob = scope.launch(Dispatchers.IO) {
            val sr = SoundEventClassifier.DEFAULT_SAMPLE_RATE
            val minBuf = AudioRecord.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(sr / 2)
            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf,
                )
            }.getOrNull() ?: run {
                _running.value = false
                return@launch
            }
            val frame = ShortArray(sr / 5) // 200 ms frame
            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(frame, 0, frame.size)
                    if (read > 256) {
                        val slice = if (read == frame.size) frame else frame.copyOf(read)
                        _micSilenced.value = silenceWatch.observe(slice)
                        _currentDbfs.value = SoundEventClassifier.rmsDbfs(slice)
                        val ev = SoundEventClassifier.classify(slice, config, sr)
                        if (ev != null) {
                            val last = lastAlertByKind[ev.kind] ?: 0L
                            val cooldownMs = config.alertCooldownSec.coerceAtLeast(5) * 1_000L
                            if (ev.ts - last >= cooldownMs) {
                                lastAlertByKind[ev.kind] = ev.ts
                                _alerts.tryEmit(ev)
                            }
                        }
                    }
                }
            } finally {
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                _running.value = false
            }
        }
        if (config.sleepSoundPreset != SoundMonitorConfig.SLEEP_NONE) {
            startSleepSound(config.sleepSoundPreset, config.sleepSoundVolume)
        }
    }

    private fun startSleepSound(preset: String, volume: Float) {
        sleepJob?.cancel()
        sleepJob = scope.launch(Dispatchers.IO) {
            val sr = 22_050
            val minBuf = AudioTrack.getMinBufferSize(
                sr,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(2048)
            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(minBuf)
                    .build()
            }.getOrNull() ?: return@launch
            val buf = ShortArray(1024)
            var phase = 0.0
            try {
                track.setVolume(volume.coerceIn(0f, 1f))
                track.play()
                while (isActive) {
                    phase = SleepSoundSynthesizer.fillBuffer(preset, buf, phase, sr)
                    track.write(buf, 0, buf.size)
                }
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    fun stop() {
        listenJob?.cancel()
        listenJob = null
        sleepJob?.cancel()
        sleepJob = null
        _running.value = false
        _currentDbfs.value = -96.0
    }
}

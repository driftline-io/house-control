package com.houseconsole.app.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Base64
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Stable per-install device ID & friendly sender label for device-to-device Intercom. */
object IntercomDeviceIdentity {
    private const val PREF_ID = "intercom_device_id"

    fun deviceId(context: Context): String {
        val prefs = context.getSharedPreferences("app", Context.MODE_PRIVATE)
        prefs.getString(PREF_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val fresh = UUID.randomUUID().toString().take(12)
        prefs.edit().putString(PREF_ID, fresh).apply()
        return fresh
    }

    fun senderName(context: Context, isTablet: Boolean): String {
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.isNotBlank() -> model
            isTablet -> "Wall Tablet"
            else -> "Phone"
        }
    }
}

/** Captured voice recording with exact duration and pre-sampled waveform bars for preview & chat bubbles. */
data class RecordedVoiceClip(
    val bytes: ByteArray,
    val mimeType: String = "audio/mp4",
    val fileExtension: String = "m4a",
    val durationMs: Long,
    val waveform: List<Int>,
) {
    val durationSec: Int get() = ((durationMs + 500L) / 1000L).toInt().coerceAtLeast(1)
}

/** Pure-Kotlin waveform resampling & duration formatting helpers for voice notes and broadcast cards. */
object VoiceWaveformHelper {
    fun resampleWaveform(rawSamples: List<Float>, targetBars: Int = 20): List<Int> {
        if (targetBars <= 0) return emptyList()
        if (rawSamples.isEmpty()) {
            return List(targetBars) { idx ->
                val phase = sin((idx + 1) * 0.65) * 0.5 + 0.5
                (18 + (phase * 44).roundToInt()).coerceIn(10, 95)
            }
        }
        val clean = rawSamples.map { it.coerceIn(0f, 1f) }
        val peak = (clean.maxOrNull() ?: 1f).coerceAtLeast(0.18f)
        return List(targetBars) { i ->
            val start = (i * clean.size) / targetBars
            val end = (((i + 1) * clean.size) / targetBars).coerceAtLeast(start + 1).coerceAtMost(clean.size)
            var sum = 0f
            var mx = 0f
            for (k in start until end) {
                val v = clean[k]
                sum += v
                if (v > mx) mx = v
            }
            val avg = sum / (end - start).coerceAtLeast(1)
            val blended = (avg * 0.45f + mx * 0.55f) / peak
            (10 + (blended * 90f).roundToInt()).coerceIn(10, 100)
        }
    }

    fun formatDurationSec(seconds: Int): String {
        val s = seconds.coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    fun formatDurationMs(durationMs: Long): String =
        formatDurationSec(((durationMs + 400L) / 1000L).toInt())
}

/**
 * Pure-Kotlin PA intercom chime synthesizer + RIFF WAV encoder.
 * Prepending the chime directly onto the uploaded speaker clip eliminates multi-call
 * Cast/Sonos timing gaps so every smart speaker plays `ding-dong → voice` as one clean stream.
 */
object VoiceChimeSynthesizer {
    /** Generates a warm 480ms two-tone PA announcement chime (`C5 → G5`) + brief silence gap. */
    fun generateChimePcm16(sampleRate: Int = 22050): ShortArray {
        val sr = sampleRate.coerceIn(8000, 48000)
        val totalSamples = (sr * 0.48).roundToInt()
        val out = ShortArray(totalSamples)
        val f1 = 523.25 // C5
        val f2 = 783.99 // G5
        val t2Start = 0.145
        val maxAmp = 0.44 * Short.MAX_VALUE

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sr
            var v = 0.0
            // First tone: C5 (0.000s .. 0.230s)
            if (t < 0.24) {
                val attack = min(1.0, t / 0.010)
                val decay = exp(-t * 12.5)
                val wave = 0.78 * sin(2.0 * PI * f1 * t) + 0.22 * sin(2.0 * PI * (f1 * 2.0) * t)
                v += wave * attack * decay
            }
            // Second tone: G5 (0.145s .. 0.400s)
            if (t >= t2Start && t < 0.41) {
                val lt = t - t2Start
                val attack = min(1.0, lt / 0.010)
                val decay = exp(-lt * 10.0)
                val wave = 0.78 * sin(2.0 * PI * f2 * lt) + 0.22 * sin(2.0 * PI * (f2 * 2.0) * lt)
                v += wave * attack * decay
            }
            out[i] = (v * maxAmp).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /** Encodes 16-bit signed little-endian PCM samples into a standard RIFF WAV byte array. */
    fun encodePcm16ToWav(pcm: ShortArray, sampleRate: Int = 22050, channels: Int = 1): ByteArray {
        val ch = channels.coerceIn(1, 2)
        val dataSize = pcm.size * 2
        val byteRate = sampleRate * ch * 2
        val blockAlign = ch * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('R'.code.toByte()).put('I'.code.toByte()).put('F'.code.toByte()).put('F'.code.toByte())
        buf.putInt(36 + dataSize)
        buf.put('W'.code.toByte()).put('A'.code.toByte()).put('V'.code.toByte()).put('E'.code.toByte())
        buf.put('f'.code.toByte()).put('m'.code.toByte()).put('t'.code.toByte()).put(' '.code.toByte())
        buf.putInt(16) // PCM chunk size
        buf.putShort(1) // PCM format
        buf.putShort(ch.toShort())
        buf.putInt(sampleRate)
        buf.putInt(byteRate)
        buf.putShort(blockAlign.toShort())
        buf.putShort(16) // bits per sample
        buf.put('d'.code.toByte()).put('a'.code.toByte()).put('t'.code.toByte()).put('a'.code.toByte())
        buf.putInt(dataSize)
        for (s in pcm) buf.putShort(s)
        return buf.array()
    }

    /**
     * Decodes an AAC `.m4a` voice clip to PCM, prepends the two-tone intercom chime, and wraps
     * the combined result as a universally playable `.wav` (`audio/wav`). Falls back seamlessly
     * to the original `.m4a` (`audio/mp4`) if decoding fails or the clip is very long.
     */
    fun prependChimeToM4aAsWav(context: Context, m4aBytes: ByteArray): Triple<ByteArray, String, String> {
        if (m4aBytes.size < 256 || m4aBytes.size > 160_000) {
            return Triple(m4aBytes, "audio/mp4", "m4a")
        }
        val tmp = File(context.cacheDir, "chime_dec_${System.currentTimeMillis()}.m4a")
        return try {
            tmp.writeBytes(m4aBytes)
            val decoded = decodeAudioFileToMonoPcm16(tmp) ?: return Triple(m4aBytes, "audio/mp4", "m4a")
            val (voicePcm, sampleRate) = decoded
            if (voicePcm.isEmpty()) return Triple(m4aBytes, "audio/mp4", "m4a")
            val chimePcm = generateChimePcm16(sampleRate)
            val combined = ShortArray(chimePcm.size + voicePcm.size)
            System.arraycopy(chimePcm, 0, combined, 0, chimePcm.size)
            System.arraycopy(voicePcm, 0, combined, chimePcm.size, voicePcm.size)
            Triple(encodePcm16ToWav(combined, sampleRate = sampleRate, channels = 1), "audio/wav", "wav")
        } catch (_: Throwable) {
            Triple(m4aBytes, "audio/mp4", "m4a")
        } finally {
            tmp.delete()
        }
    }

    private fun decodeAudioFileToMonoPcm16(file: File): Pair<ShortArray, Int>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(file.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            var sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 22050
            var channelCount = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 1

            extractor.selectTrack(trackIndex)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val pcmOut = ByteArrayOutputStream(65_536)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var safetyIters = 0
            while (!outputDone && safetyIters++ < 8_000) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000L)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            pcmOut.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                }
            }
            val rawBytes = pcmOut.toByteArray()
            if (rawBytes.size < 4) return null
            val sb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val allShorts = ShortArray(sb.remaining())
            sb.get(allShorts)
            val mono = if (channelCount <= 1) {
                allShorts
            } else {
                val frames = allShorts.size / channelCount
                ShortArray(frames) { f ->
                    var sum = 0
                    for (c in 0 until channelCount) sum += allShorts[f * channelCount + c]
                    (sum / channelCount).toShort()
                }
            }
            mono to sampleRate
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}

/** Persisted user preferences for Speaker Broadcast options (Chime, Volume, Duck & Resume). */
data class BroadcastAudioOptions(
    val playChime: Boolean = true,
    /** Explicit broadcast volume (`0.2f..1.0f`), or `null` to keep each speaker's current volume. */
    val volumeLevel: Float? = null,
    val duckAndResume: Boolean = true,
)

object IntercomBroadcastPrefs {
    private const val PREFS = "intercom_broadcast_prefs"
    private const val KEY_CHIME = "chime"
    private const val KEY_VOL = "volume"
    private const val KEY_DUCK = "duck_resume"

    fun load(context: Context): BroadcastAudioOptions {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val rawVol = sp.getFloat(KEY_VOL, -1f)
        return BroadcastAudioOptions(
            playChime = sp.getBoolean(KEY_CHIME, true),
            volumeLevel = if (rawVol in 0.15f..1.0f) rawVol else null,
            duckAndResume = sp.getBoolean(KEY_DUCK, true),
        )
    }

    fun save(context: Context, opts: BroadcastAudioOptions) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_CHIME, opts.playChime)
            .putFloat(KEY_VOL, opts.volumeLevel ?: -1f)
            .putBoolean(KEY_DUCK, opts.duckAndResume)
            .apply()
    }
}

/** One persisted recent voice or text broadcast entry for replay & re-broadcast history. */
@Serializable
data class BroadcastHistoryEntry(
    val id: String,
    val timestamp: Long,
    val sender: String,
    val targetLabel: String,
    val message: String,
    val mediaContentId: String? = null,
    val durationSec: Int = 0,
    val waveform: List<Int> = emptyList(),
    val succeededCount: Int = 0,
    val totalCount: Int = 0,
)

object IntercomHistoryStore {
    private const val PREFS = "intercom_history"
    private const val KEY_ENTRIES = "entries_json"
    private const val MAX_ITEMS = 15
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(context: Context): List<BroadcastHistoryEntry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENTRIES, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<BroadcastHistoryEntry>>(raw) }.getOrDefault(emptyList())
    }

    fun record(context: Context, entry: BroadcastHistoryEntry): List<BroadcastHistoryEntry> {
        val current = load(context).filterNot { it.id == entry.id }
        val updated = (listOf(entry) + current).sortedByDescending { it.timestamp }.take(MAX_ITEMS)
        runCatching {
            val encoded = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(BroadcastHistoryEntry.serializer()), updated)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ENTRIES, encoded).apply()
        }
        return updated
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ENTRIES).apply()
    }
}

/**
 * Lightweight AAC (.m4a) voice recorder for Speaker Broadcasts, Family Voice Messages & Doorbell Replies.
 * Produces compact ~4 KB/s mono speech clips (up to 60s) compatible with HA `media_source` and all smart speakers.
 */
class VoiceNoteRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L
    private val rawSamples = ArrayList<Float>(128)

    val isRecording: Boolean get() = recorder != null

    fun start(maxDurationMs: Int = MAX_DURATION_MS): Result<File> = runCatching {
        cancel()
        rawSamples.clear()
        val file = File(context.cacheDir, "intercom_${System.currentTimeMillis()}.m4a")
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioChannels(1)
        r.setAudioSamplingRate(22050)
        r.setAudioEncodingBitRate(32_000)
        r.setMaxDuration(maxDurationMs.coerceIn(5_000, MAX_DURATION_MS))
        r.setOutputFile(file.absolutePath)
        r.prepare()
        r.start()
        recorder = r
        outputFile = file
        startedAtMs = System.currentTimeMillis()
        file
    }.onFailure {
        cancel()
    }

    /** Normalized 0..1 live voice amplitude for waveform visualization; also recorded for playback bubbles. */
    fun amplitude(): Float = runCatching {
        val raw = recorder?.maxAmplitude ?: 0
        val norm = (raw / 14_000f).coerceIn(0.08f, 1f)
        if (rawSamples.size < 600) rawSamples.add(norm)
        norm
    }.getOrDefault(0.08f)

    /** Stops recording and returns the recorded clip + waveform metadata (or null if held too briefly). */
    fun stopClip(): RecordedVoiceClip? {
        val r = recorder ?: return null
        val f = outputFile
        val elapsed = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val samplesSnapshot = rawSamples.toList()
        recorder = null
        outputFile = null
        rawSamples.clear()
        return try {
            r.stop()
            r.release()
            if (elapsed < 350L || f == null || !f.exists() || f.length() < 256L) {
                f?.delete()
                null
            } else {
                val bytes = f.readBytes()
                f.delete()
                RecordedVoiceClip(
                    bytes = bytes,
                    mimeType = "audio/mp4",
                    fileExtension = "m4a",
                    durationMs = elapsed,
                    waveform = VoiceWaveformHelper.resampleWaveform(samplesSnapshot, targetBars = 20),
                )
            }
        } catch (_: Throwable) {
            runCatching { r.release() }
            f?.delete()
            null
        }
    }

    /** Convenience wrapper returning raw `.m4a` bytes (kept for doorbell quick-reply compatibility). */
    fun stop(): ByteArray? = stopClip()?.bytes

    fun cancel() {
        val r = recorder
        val f = outputFile
        recorder = null
        outputFile = null
        rawSamples.clear()
        if (r != null) {
            runCatching { r.stop() }
            runCatching { r.release() }
        }
        f?.delete()
    }

    companion object {
        const val MAX_DURATION_MS = 60_000
    }
}

/**
 * Plays incoming Intercom voice clips, Family Chat voice notes, local review previews (via Media3 ExoPlayer),
 * or text announcements (via Android TTS), with live progress callbacks and optional chime.
 */
class IntercomPlaybackEngine(private val context: Context) {
    private var exo: ExoPlayer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingTtsText: String? = null
    private var activeTempFile: File? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    var activeKey: String? = null
        private set

    private fun playChime() {
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 160)
            mainHandler.postDelayed({ runCatching { tg.release() } }, 320L)
        }
    }

    private fun startProgressPolling(player: ExoPlayer, onProgress: (Float) -> Unit) {
        stopProgressPolling()
        val runnable = object : Runnable {
            override fun run() {
                if (exo !== player) return
                val dur = player.duration
                if (dur > 0L) {
                    val frac = (player.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    onProgress(frac)
                }
                mainHandler.postDelayed(this, 75L)
            }
        }
        progressRunnable = runnable
        mainHandler.postDelayed(runnable, 75L)
    }

    private fun stopProgressPolling() {
        progressRunnable?.let { mainHandler.removeCallbacks(it) }
        progressRunnable = null
    }

    fun playAudioUrl(
        url: String,
        key: String = url,
        withChime: Boolean = true,
        onProgress: (Float) -> Unit = {},
        onDone: () -> Unit = {},
    ) {
        stopAudio()
        activeKey = key
        if (withChime) playChime()
        runCatching {
            val player = ExoPlayer.Builder(context).build().apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                        .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_SPEECH)
                        .build(),
                    true,
                )
                volume = 1f
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(state: Int) {
                        if (state == Player.STATE_ENDED) {
                            onProgress(1f)
                            stopAudio()
                            onDone()
                        }
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        stopAudio()
                        onDone()
                    }
                })
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
            exo = player
            startProgressPolling(player, onProgress)
        }.onFailure {
            stopAudio()
            onDone()
        }
    }

    /** Plays locally recorded or decoded voice bytes (for pre-broadcast review or inline non-admin clips). */
    fun playLocalBytes(
        key: String,
        bytes: ByteArray,
        fileExtension: String = "m4a",
        withChime: Boolean = false,
        onProgress: (Float) -> Unit = {},
        onDone: () -> Unit = {},
    ) {
        stopAudio()
        val ext = fileExtension.lowercase().filter { it.isLetterOrDigit() }.ifBlank { "m4a" }
        val tmp = File(context.cacheDir, "voice_play_${System.currentTimeMillis()}.$ext")
        runCatching {
            tmp.writeBytes(bytes)
            activeTempFile = tmp
            playAudioUrl(
                url = tmp.toURI().toString(),
                key = key,
                withChime = withChime,
                onProgress = onProgress,
                onDone = onDone,
            )
        }.onFailure {
            tmp.delete()
            stopAudio()
            onDone()
        }
    }

    fun playBase64Audio(
        key: String,
        base64: String,
        withChime: Boolean = false,
        onProgress: (Float) -> Unit = {},
        onDone: () -> Unit = {},
    ) {
        val bytes = runCatching { Base64.decode(base64, Base64.DEFAULT) }.getOrNull()
        if (bytes == null || bytes.size < 128) {
            onDone()
            return
        }
        playLocalBytes(key = key, bytes = bytes, fileExtension = "m4a", withChime = withChime, onProgress = onProgress, onDone = onDone)
    }

    fun speakText(text: String) {
        if (text.isBlank()) return
        playChime()
        if (tts == null) {
            pendingTtsText = text
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.language = Locale.getDefault()
                    tts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    pendingTtsText?.let { pending ->
                        pendingTtsText = null
                        tts?.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "intercom_${System.currentTimeMillis()}")
                    }
                }
            }
        } else if (ttsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "intercom_${System.currentTimeMillis()}")
        } else {
            pendingTtsText = text
        }
    }

    fun stopAudio() {
        stopProgressPolling()
        exo?.let { runCatching { it.stop(); it.release() } }
        exo = null
        activeKey = null
        activeTempFile?.let { runCatching { it.delete() } }
        activeTempFile = null
    }

    fun release() {
        stopAudio()
        tts?.let { runCatching { it.stop(); it.shutdown() } }
        tts = null
        ttsReady = false
        pendingTtsText = null
    }
}

package com.houseconsole.app.ui

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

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

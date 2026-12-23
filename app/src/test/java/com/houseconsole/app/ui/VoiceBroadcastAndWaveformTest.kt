package com.houseconsole.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class VoiceBroadcastAndWaveformTest {

    @Test
    fun chimeSynthesizerGeneratesValidNonSilentRiffWav() {
        val sampleRate = 22_050
        val pcm = VoiceChimeSynthesizer.generateChimePcm16(sampleRate)
        // ~480ms at 22050 Hz ≈ 10584 samples
        assertTrue("Expected ~10k samples, got ${pcm.size}", pcm.size in 9_500..11_500)
        val peak = pcm.maxOf { abs(it.toInt()) }
        assertTrue("Expected audible chime peak > 4000, got $peak", peak > 4_000)
        assertTrue("Chime must not clip (peak=$peak)", peak < 30_000)

        val wav = VoiceChimeSynthesizer.encodePcm16ToWav(pcm, sampleRate = sampleRate, channels = 1)
        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVE", String(wav, 8, 4))
        assertEquals("fmt ", String(wav, 12, 4))
        assertEquals("data", String(wav, 36, 4))

        val hdr = ByteBuffer.wrap(wav, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcm.size * 2, hdr.getInt(4))
        assertEquals(1.toShort(), hdr.getShort(20)) // PCM format
        assertEquals(1.toShort(), hdr.getShort(22)) // mono
        assertEquals(sampleRate, hdr.getInt(24))
        assertEquals(sampleRate * 2, hdr.getInt(28)) // byte rate
        assertEquals(16.toShort(), hdr.getShort(34)) // 16-bit
        assertEquals(pcm.size * 2, hdr.getInt(40)) // data chunk size
    }

    @Test
    fun waveformHelperResamplesAndFormatsDurationsCleanly() {
        val fallback = VoiceWaveformHelper.resampleWaveform(emptyList(), targetBars = 20)
        assertEquals(20, fallback.size)
        assertTrue(fallback.all { it in 10..100 })

        val ramp = List(60) { i -> (i + 1) / 60f }
        val bars = VoiceWaveformHelper.resampleWaveform(ramp, targetBars = 12)
        assertEquals(12, bars.size)
        assertTrue(bars.all { it in 10..100 })
        assertTrue("Ramp end should exceed ramp start", bars.last() > bars.first())

        assertEquals("0:00", VoiceWaveformHelper.formatDurationSec(0))
        assertEquals("0:07", VoiceWaveformHelper.formatDurationSec(7))
        assertEquals("1:05", VoiceWaveformHelper.formatDurationSec(65))
        assertEquals("0:04", VoiceWaveformHelper.formatDurationMs(3_700L))
    }
}

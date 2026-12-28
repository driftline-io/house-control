package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class TvRoomsAndLightingCoreTest {

    @Test
    fun `tv power truth detects awake streamer while physical TV is off`() {
        val room = CoreTvAndMediaControl.TvRoomSpec(
            roomId = "living",
            areaId = "area_living",
            name = "Living Room",
            streamerType = "apple_tv",
            tvEntity = "media_player.living_oled",
            streamerMedia = "media_player.living_apple_tv",
            powerMode = "hybrid",
            volumeLimitPct = 65,
        )
        val truth = CoreTvAndMediaControl.resolveTvPowerTruth(
            room = room,
            screenEntityState = "off",
            streamerEntityState = "idle",
        )
        assertEquals(false, truth.isOn)
        assertEquals("observed", truth.quality)
        assertTrue(truth.streamerAwakeWhileTvOff)
        assertEquals("TV off · Streamer awake", truth.statusLabel)
        assertEquals(65, CoreTvAndMediaControl.clampVolumePct(98.0, room.volumeLimitPct))
    }

    @Test
    fun `apple playback guard handles late pause recovery and presence voice resolution`() {
        val guard = CoreTvAndMediaControl.ApplePlaybackGuard(monitorSeconds = 8.0, resumeLimit = 2, resumeCooldown = 6.0)
        assertEquals("wait", guard.observe("playing", 1.0, appActive = true))
        assertEquals("wait", guard.observe("playing", 2.0, appActive = true))
        assertEquals("wait", guard.observe("paused", 3.0, appActive = true))
        assertEquals("resume", guard.observe("paused", 4.0, appActive = true))
        assertEquals("wait", guard.observe("paused", 5.0, appActive = true))
        assertEquals("resume", guard.observe("paused", 11.0, appActive = true))
        assertEquals("wait", guard.observe("playing", 18.0, appActive = true))
        assertEquals("success", guard.observe("playing", 20.0, appActive = true))

        val tvState = CoreTvAndMediaControl.TvRoomsState(
            householdFavorites = listOf(
                CoreTvAndMediaControl.TvFavoriteBookmark("bm_espn", "ESPN", "channel", "6024", "6024", listOf("206")),
                CoreTvAndMediaControl.TvFavoriteBookmark("bm_yt", "Jazz", "youtube", "dQw4w9WgXcQ"),
            ),
            rooms = listOf(
                CoreTvAndMediaControl.TvRoomSpec("r_living", "area_living", "Living Room", favoritesMode = "inherit"),
                CoreTvAndMediaControl.TvRoomSpec("r_bed", "area_bed", "Bedroom", favoritesMode = "inherit"),
            ),
        )
        val res = CoreTvAndMediaControl.resolveTvVoiceCommand(
            utterance = "watch 206",
            tvRooms = tvState,
            detectedAreaId = "area_living",
        )
        assertNotNull(res)
        assertTrue(res!!.ok)
        assertEquals("r_living", res.roomId)
        assertEquals("bookmark", res.action)
        assertEquals("bm_espn", res.param)

        // Ambiguous when no room detected and both TV areas occupied
        val amb = CoreTvAndMediaControl.resolveTvVoiceCommand(
            utterance = "pause the tv",
            tvRooms = tvState,
            detectedAreaId = null,
            presenceState = HouseControlLatterProtocol.PresenceStateSnapshot(
                areas = mapOf(
                    "area_living" to HouseControlLatterProtocol.PresenceAreaSnapshot("area_living", "Living Room", occupied = true),
                    "area_bed" to HouseControlLatterProtocol.PresenceAreaSnapshot("area_bed", "Bedroom", occupied = true),
                ),
            ),
        )
        assertNotNull(amb)
        assertFalse(amb!!.ok)
        assertTrue(amb.speech.contains("Multiple rooms"))
    }

    @Test
    fun `wled strict private ipv4 framing and audio dsp freeze on silence`() {
        assertTrue(CoreWledAndAudioDsp.isStrictPrivateIpv4("192.168.1.40"))
        assertTrue(CoreWledAndAudioDsp.isStrictPrivateIpv4("10.0.0.22"))
        assertTrue(CoreWledAndAudioDsp.isStrictPrivateIpv4("172.16.5.9"))
        assertFalse(CoreWledAndAudioDsp.isStrictPrivateIpv4("127.0.0.1"))
        assertFalse(CoreWledAndAudioDsp.isStrictPrivateIpv4("169.254.169.254"))
        assertFalse(CoreWledAndAudioDsp.isStrictPrivateIpv4("100.64.0.1"))
        assertFalse(CoreWledAndAudioDsp.isStrictPrivateIpv4("010.0.0.1"))

        // Also HaUrlPolicy rejects leading zeros and public ::ffff: mapped IP
        assertFalse(HaUrlPolicy.isLocalHost("010.0.0.1"))
        assertFalse(HaUrlPolicy.isLocalHost("::ffff:8.8.8.8"))
        assertTrue(HaUrlPolicy.isLocalHost("::ffff:192.168.1.20"))

        val pkt = CoreWledAndAudioDsp.buildDdpPacket(byteArrayOf(10, 20, 30))
        assertEquals(13, pkt.size)
        assertEquals(0x41.toByte(), pkt[0])
        assertEquals(3, CoreWledAndAudioDsp.computeNightMinStep(10, -10, minFloorPct = 3))

        val darkGlow = CoreWledAndAudioDsp.lowLumaConfidenceGlow(0, 0, 0)
        assertEquals(Triple(240, 198, 148), darkGlow)

        // Audio DSP adapts on music then freezes AGC reference during silence
        val dsp = CoreWledAndAudioDsp.MusicReactiveAudioDsp()
        val stereo = ShortArray(960) { i ->
            val t = (i / 2) / 48000.0
            val l = (sin(2.0 * Math.PI * 80.0 * t) * 14000).toInt().coerceIn(-32768, 32767).toShort()
            val r = (sin(2.0 * Math.PI * 160.0 * t + 1.2) * 11000).toInt().coerceIn(-32768, 32767).toShort()
            if (i % 2 == 0) l else r
        }
        repeat(15) { dsp.analyzeStereo(stereo) }
        val activeRef = dsp.reference
        assertTrue(activeRef > 0.01)

        val silence = ShortArray(960)
        repeat(5) { dsp.analyzeStereo(silence) }
        val frozenRef = dsp.reference
        var silentFrame = dsp.analyzeStereo(silence)
        repeat(20) { silentFrame = dsp.analyzeStereo(silence) }
        assertEquals(frozenRef, dsp.reference, 1e-9)
        assertEquals(0, silentFrame.rms)

        // Empty PCM returns a safe zeroed frame and non-ASCII digits are rejected for private IPv4
        val emptyFrame = dsp.analyzeStereo(ShortArray(0))
        assertEquals(0, emptyFrame.rms)
        assertFalse(CoreWledAndAudioDsp.isStrictPrivateIpv4("١٩٢.١٦٨.١.١"))
    }
}

package com.houseconsole.app

import com.houseconsole.app.core.AudioSyncPlanner
import com.houseconsole.app.core.ClockDriftFilter
import com.houseconsole.app.core.GestureSettings
import com.houseconsole.app.core.LanPeerCallProtocol
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.OfflineAlarmMath
import com.houseconsole.app.core.VoiceDuckController
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Compressed
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.OptimisticStateOverlay
import com.houseconsole.app.ha.ReceiptStatus
import com.houseconsole.app.kiosk.BackgroundLoopPolicy
import com.houseconsole.app.kiosk.BoundedKeySet
import com.houseconsole.app.kiosk.BoundedTimestampMap
import com.houseconsole.app.kiosk.ReconnectBackoff
import com.houseconsole.app.kiosk.WakeRedrawWatchdog
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CoreTransportModuleTest {
    @Test
    fun entityAndCompressedDeltaApplyCorrectly() {
        val e = Entity("light.kitchen", "on", buildJsonObject { put("brightness", 180) }, 10.0)
        assertEquals("light", e.domain)
        assertTrue(e.on)
        assertTrue(e.available)
        assertEquals(180, e.int("brightness"))
        val area = Area("kitchen", "Kitchen", "ground")
        assertEquals("kitchen", area.id)

        val event = buildJsonObject {
            put("a", buildJsonObject {
                put("light.hall", buildJsonObject {
                    put("s", "off")
                    put("a", JsonObject(emptyMap()))
                    put("lc", 20.0)
                })
            })
        }
        val next = Compressed.apply(mapOf(e.id to e), event)
        assertEquals("off", next["light.hall"]?.state)
    }

    @Test
    fun optimisticOverlayTracksReceiptsAndFailures() {
        val overlay = OptimisticStateOverlay()
        val ent = Entity("light.desk", "off", JsonObject(emptyMap()), 1.0)
        overlay.recordCommand("light", "turn_on", "light.desk", buildJsonObject { put("brightness_pct", 50) }, ent)
        assertEquals(1, overlay.recentReceipts.value.size)
        assertEquals(ReceiptStatus.WAITING, overlay.recentReceipts.value.first().status)
        val overlaid = overlay.overlayEntity(ent)
        assertEquals("on", overlaid.state)
        overlay.onEntityStateChanged("light.desk", "on")
        assertEquals(ReceiptStatus.CONFIRMED, overlay.recentReceipts.value.first().status)
        overlay.recordCommand("light", "turn_off", "light.desk", JsonObject(emptyMap()), overlaid)
        overlay.recordFailure("light", "turn_off", "light.desk", "timeout")
        assertEquals(ReceiptStatus.FAILED, overlay.recentReceipts.value.first().status)
        overlay.sweepTimeouts()
        overlay.forgetExpected("light.desk")
        overlay.clear()
        assertTrue(overlay.recentReceipts.value.isEmpty())
    }

    @Test
    fun reliabilityHelpersEnforceBoundsAndBackoff() {
        val backoff = ReconnectBackoff(longArrayOf(100L, 200L))
        assertTrue(backoff.shouldAttempt(0L))
        assertEquals(100L, backoff.recordFailure(0L))
        assertFalse(backoff.shouldAttempt(50L))
        assertTrue(backoff.shouldAttempt(100L))
        assertEquals(1, backoff.failureCount())
        backoff.recordSuccess()
        assertEquals(0, backoff.failureCount())

        val wd = WakeRedrawWatchdog()
        wd.markDataReloaded(ambientActive = true)
        assertTrue(wd.consumeNeedsRedrawOnWake())
        assertFalse(wd.consumeNeedsRedrawOnWake())
        wd.confirmRedrawn(500L)
        assertEquals(500L, wd.lastConfirmedAtMs())

        val keys = BoundedKeySet(maxSize = 2)
        assertTrue(keys.add("a"))
        assertFalse(keys.add("a"))
        keys += "b"
        keys += "c"
        assertFalse("a" in keys)
        assertTrue("c" in keys)
        assertEquals(2, keys.size())
        keys.clear()

        val tsMap = BoundedTimestampMap(maxSize = 2, maxAgeMs = 1000L)
        assertEquals(10L, tsMap.recordOrElapsedMs("x", active = true, fallbackStartMs = 90L, nowMs = 100L))
        assertEquals(0L, tsMap.recordOrElapsedMs("x", active = false, fallbackStartMs = 90L, nowMs = 100L))
        assertEquals(0, tsMap.size())

        assertTrue(BackgroundLoopPolicy.shouldRunTabletSensors(true, true))
        assertTrue(BackgroundLoopPolicy.shouldRunTabletSensors(true, true, false))
        assertFalse(BackgroundLoopPolicy.shouldRunNxtpaperBridge(false, true, true))
        assertTrue(BackgroundLoopPolicy.shouldEvaluateFamilyAlerts(true, true, false))
        assertTrue(BackgroundLoopPolicy.shouldRunAssistantTick(false, true, false))
    }

    @Test
    fun audioSyncClockDriftDuckAndLanProtocolWork() {
        assertEquals(300L, AudioSyncPlanner.computeStartDelayMs(1300L, 1000L))
        assertTrue(AudioSyncPlanner.isAllowedAudioStreamUrl("http://192.168.1.50:8095/stream"))
        assertFalse(AudioSyncPlanner.isAllowedAudioStreamUrl("http://example.com/stream"))
        assertFalse(AudioSyncPlanner.isAllowedAudioStreamUrl("file:///etc/passwd"))
        assertFalse(LanPeerCallProtocol.isAllowedLanAddress("100.64.0.1"))
        assertTrue(LanPeerCallProtocol.isAllowedLanAddress("127.0.0.1"))

        val drift = ClockDriftFilter()
        assertEquals(50L, drift.recordExchange(1000L, 1070L, 1080L, 1050L))
        assertEquals(50L, drift.currentOffsetMs())
        drift.reset()
        assertEquals(0L, drift.currentOffsetMs())

        val duck = VoiceDuckController(0.25f)
        assertEquals(0.2f, duck.acquireDuck(0.8f), 0.01f)
        assertTrue(duck.isDucked())
        assertEquals(0.8f, duck.releaseDuck(0.2f), 0.01f)
        assertFalse(duck.isDucked())

        val now = ZonedDateTime.of(2026, 12, 29, 7, 0, 0, 0, ZoneId.of("UTC"))
        val alarm = LocalAlarm(id = "a1", label = "Wake", hour = 7, minute = 30, enabled = true)
        val next = OfflineAlarmMath.nextScheduledAlarm(listOf(alarm), now)
        assertNotNull(next)
        assertNull(OfflineAlarmMath.nextTriggerMs(alarm.copy(enabled = false), now))

        val sig = LanPeerCallProtocol.CallSignal("c1", LanPeerCallProtocol.SignalType.INVITE, "d1", "Kitchen")
        val decoded = LanPeerCallProtocol.decodeSignal(LanPeerCallProtocol.encodeSignal(sig))
        assertEquals("c1", decoded?.callId)
        assertTrue(LanPeerCallProtocol.constantTimeEquals("abc", "abc"))
    }

    @Test
    fun gestureSettingsDefaultDoesNotTriggerAllLightsOff() {
        assertEquals("none", GestureSettings().threeFingerTap)
    }
}

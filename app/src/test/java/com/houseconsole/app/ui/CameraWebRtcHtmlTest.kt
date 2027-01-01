package com.houseconsole.app.ui

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CameraWebRtcHtmlTest {

    @Test
    fun webrtcPlayerHtmlAvoidsVideoSuspensionAndHandlesCandidatesAndSdp() {
        val html = WEBRTC_PLAYER_HTML
        assertFalse("video must not start with opacity:0", "opacity:0" in html)
        assertTrue("CSP must permit camera.local and stun/turn schemes", "connect-src https://camera.local https://localhost stun: turn: turns:;" in html)

        val onTrackIdx = html.indexOf("pc.ontrack =")
        val srcObjIdx = html.indexOf("if (v.srcObject !== remoteStream) v.srcObject = remoteStream;")
        assertTrue("ontrack handler missing", onTrackIdx >= 0)
        assertTrue("v.srcObject must be guarded and bound only inside ontrack", srcObjIdx > onTrackIdx)
        assertTrue("null sdpMid/sdpMLineIndex candidate fallback missing", "sdpMid: '0'" in html)
        assertTrue("fixSdpAnswer must be applied before setRemoteDescription", "fixSdpAnswer(lastOfferSdp, ev.answer)" in html)

        val dcIdx = html.indexOf("pc.createDataChannel(res.dataChannel)")
        val audioIdx = html.indexOf("pc.addTransceiver('audio'")
        val videoIdx = html.indexOf("pc.addTransceiver('video'")
        assertTrue("dataChannel must follow audio+video transceivers for Nest SDM", audioIdx in 0 until videoIdx && dcIdx > videoIdx)
        assertTrue("createOffer must request audio and video", "offerToReceiveAudio: true, offerToReceiveVideo: true" in html)
        assertTrue("pc.oniceconnectionstatechange" in html)
        assertTrue("connect_timeout" in html)
    }

    @Test
    fun formatCameraStreamErrorMapsKnownErrors() {
        assertEquals("Connection timed out", formatCameraStreamError("connect_timeout"))
        assertEquals("Camera rate limited", formatCameraStreamError("HTTP 429 quota exhausted"))
        assertEquals("Camera rate limited · retry in 18s", formatCameraStreamError("rate_limit_429:18s"))
        assertEquals("Camera busy · wait a moment", formatCameraStreamError("burst_guard"))
        assertEquals("Camera busy · wait a moment", formatCameraStreamError("offer_in_flight"))
        assertEquals("Video connection failed", formatCameraStreamError("ice:failed"))
        assertEquals("Video connection failed", formatCameraStreamError("conn:closed"))
        assertEquals("Stream negotiation failed", formatCameraStreamError("offer_failed"))
        assertEquals("Stream negotiation failed", formatCameraStreamError("config_failed"))
        assertEquals("Home Assistant offline", formatCameraStreamError("Not connected to Home Assistant"))
        assertEquals("Stream unavailable", formatCameraStreamError("something else"))
        assertEquals("Stream unavailable", formatCameraStreamError(null))
    }

    @Test
    fun isBlankCameraPlaceholderFiltersSolidBlackAndKeepsRealFrames() {
        val black = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
        }
        assertTrue(isBlankCameraPlaceholder(black))
        black.recycle()

        val real = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(40, 60, 80))
        }
        assertFalse(isBlankCameraPlaceholder(real))
        real.recycle()
    }
}

package com.houseconsole.app.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/**
 * Returns true for empty/corrupt bitmaps or solid-black placeholders (such as Nest WebRTC's
 * 640×480 all-zero placeholder PNG returned by HA's `/api/camera_proxy`).
 */
internal fun isBlankCameraPlaceholder(bmp: Bitmap): Boolean {
    val w = bmp.width
    val h = bmp.height
    if (w <= 0 || h <= 0) return true
    for (gy in 0..4) {
        val y = ((h - 1) * (0.1 + gy * 0.2)).toInt().coerceIn(0, h - 1)
        for (gx in 0..4) {
            val x = ((w - 1) * (0.1 + gx * 0.2)).toInt().coerceIn(0, w - 1)
            val px = bmp.getPixel(x, y)
            if (AndroidColor.red(px) > 3 || AndroidColor.green(px) > 3 || AndroidColor.blue(px) > 3) {
                return false
            }
        }
    }
    return true
}

/** Decodes camera snapshot bytes, filtering out Nest's all-black placeholder image. */
internal fun decodeCameraStillOrNull(bytes: ByteArray, maxDimPx: Int? = null): ImageBitmap? {
    if (bytes.isEmpty()) return null
    val bmp = runCatching {
        if (maxDimPx != null && maxDimPx > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            while (longest / sample > maxDimPx) sample *= 2
            BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            )
        } else {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull() ?: return null
    if (isBlankCameraPlaceholder(bmp)) {
        bmp.recycle()
        return null
    }
    return bmp.asImageBitmap()
}

/** Maps raw WebRTC / Home Assistant camera errors to concise user-facing status text. */
internal fun formatCameraStreamError(raw: String?): String {
    val msg = raw?.trim()?.lowercase().orEmpty()
    return when {
        "connect_timeout" in msg || "timeout" in msg -> "Connection timed out"
        msg.startsWith("rate_limit_429:") -> {
            val secs = msg.removePrefix("rate_limit_429:").removeSuffix("s").toIntOrNull()
            if (secs != null && secs > 0) "Camera rate limited · retry in ${secs}s" else "Camera rate limited"
        }
        msg == "burst_guard" || msg == "offer_in_flight" -> "Camera busy · wait a moment"
        com.houseconsole.core.ha.CoreCameraWebRtcGuard.isRateLimitError(msg) -> "Camera rate limited"
        "ice:" in msg || "conn:" in msg -> "Video connection failed"
        "config_failed" in msg || "offer_failed" in msg -> "Stream negotiation failed"
        "not connected" in msg -> "Home Assistant offline"
        else -> "Stream unavailable"
    }
}

/** Dark connecting / retry scrim shown above the WebView until live video frames arrive. */
@Composable
internal fun CameraLiveOverlayScrim(
    name: String,
    img: ImageBitmap?,
    streamFailed: Boolean,
    retrying: Boolean,
    streamError: String?,
    onRetry: () -> Unit,
) {
    Box(
        Modifier.fillMaxWidth().fillMaxHeight().background(Color(0xFF0B0F17)),
        contentAlignment = Alignment.Center,
    ) {
        img?.let {
            Image(it, name, Modifier.fillMaxWidth().fillMaxHeight(), contentScale = ContentScale.Crop, alpha = 0.5f)
        }
        val pillMod = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.72f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
            .then(if (streamFailed) Modifier.clickable(onClick = onRetry) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp)
        Row(pillMod, verticalAlignment = Alignment.CenterVertically) {
            if (!streamFailed) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(10.dp))
                Text(if (retrying) "Retrying live stream…" else "Connecting live stream…", style = WcType.bodySm, color = Color.White)
            } else {
                Text("${formatCameraStreamError(streamError)} · Tap to retry", style = WcType.bodySm, color = Color.White)
            }
        }
    }
}

internal val WEBRTC_PLAYER_HTML = """
<!doctype html>
<html>
<head>
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src mediastream: blob: data:; connect-src https://camera.local https://localhost stun: turn: turns:;">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
  html, body { margin:0; padding:0; width:100%; height:100%; background:#0B0F17; overflow:hidden; }
  video { width:100%; height:100%; object-fit:contain; background:#0B0F17; }
</style>
</head>
<body>
<video id="v" autoplay playsinline muted></video>
<script>
let pc = null, sessionId = null, remoteReady = false, localStream = null, wantedTwoWay = false, connectTimer = null, isReady = false, lastOfferSdp = '', started = false;
const localQueue = [], remoteQueue = [];
const remoteStream = new MediaStream();
const v = document.getElementById('v');
const clearConnectTimer = () => { if (connectTimer) { clearTimeout(connectTimer); connectTimer = null; } };
const markLive = () => { if (isReady) return; isReady = true; clearConnectTimer(); try { HaBridge.onLive(); } catch (e) {} };
const toIceCand = (c) => (c && (c.sdpMid || c.sdpMLineIndex != null)) ? new RTCIceCandidate(c) : new RTCIceCandidate({ candidate: c.candidate, sdpMid: '0' });
const sdpDir = (sdp, kind) => {
  let inSec = false;
  for (const line of (sdp || '').split(/\r?\n/)) {
    if (line.startsWith('m=')) inSec = line.startsWith('m=' + kind);
    else if (inSec && /^a=(sendrecv|sendonly|recvonly|inactive)/.test(line)) return line.slice(2).trim();
  }
  return null;
};
const fixSdpAnswer = (offerSdp, answerSdp) => {
  const fixVideo = sdpDir(offerSdp, 'video') === 'recvonly';
  const fixAudio = sdpDir(offerSdp, 'audio') === 'recvonly';
  let cur = '', idx = 1;
  return (answerSdp || '').split(/\r?\n/).map((line) => {
    if (line.startsWith('m=')) cur = line.startsWith('m=video') ? 'video' : (line.startsWith('m=audio') ? 'audio' : '');
    else if ((cur === 'video' && fixVideo) || (cur === 'audio' && fixAudio)) {
      if (line.startsWith('a=sendrecv')) return line.replace('a=sendrecv', 'a=sendonly');
    }
    if (line.startsWith('a=candidate: ')) return line.replace('a=candidate: ', 'a=candidate:' + (idx++) + ' ');
    return line;
  }).join('\r\n');
};
v.addEventListener('playing', () => { console.log('video playing', v.videoWidth, v.videoHeight); markLive(); });
v.addEventListener('loadeddata', () => { console.log('video loadeddata', v.videoWidth, v.videoHeight); markLive(); });
v.addEventListener('canplay', () => { console.log('video canplay', v.videoWidth, v.videoHeight); markLive(); });
v.addEventListener('loadedmetadata', () => { if (v.videoWidth > 0 && v.videoHeight > 0) markLive(); });
v.addEventListener('resize', () => { if (v.videoWidth > 0 && v.videoHeight > 0) markLive(); });

window.setMuted = (m) => {
  const muted = !!m;
  v.muted = muted;
  v.volume = muted ? 0.0 : 1.0;
  remoteStream.getAudioTracks().forEach((tr) => { tr.enabled = !muted; });
  if (!muted) { v.play().catch((e) => console.log('unmute play err', e)); }
};
window.setMicMuted = (m) => {
  const muted = !!m;
  if (localStream) localStream.getAudioTracks().forEach((tr) => { tr.enabled = !muted; });
};
window.resumePlay = () => {
  try { if (v && v.srcObject) v.play().catch(() => {}); } catch (e) {}
};
window.stopStream = () => {
  clearConnectTimer();
  isReady = false;
  try { if (localStream) { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } } catch (e) {}
  try { if (pc) { pc.close(); pc = null; } } catch (e) {}
  try { remoteStream.getTracks().forEach((tr) => remoteStream.removeTrack(tr)); v.srcObject = null; } catch (e) {}
};

window.initPeer = async (res, enableTwoWay) => {
  try {
    isReady = false;
    wantedTwoWay = !!enableTwoWay;
    const cfg = (res && res.configuration && Array.isArray(res.configuration.iceServers) && res.configuration.iceServers.length > 0)
      ? res.configuration
      : { iceServers: [{ urls: 'stun:stun.home-assistant.io:3478' }, { urls: 'stun:stun.l.google.com:19302' }] };
    pc = new RTCPeerConnection(cfg);
    pc.ontrack = (ev) => {
      console.log('ontrack', ev.track && ev.track.kind, 'streams=', ev.streams ? ev.streams.length : 0);
      if (ev.track && !remoteStream.getTracks().some((t) => t.id === ev.track.id)) {
        remoteStream.addTrack(ev.track);
      }
      if (ev.track && ev.track.kind === 'video') {
        ev.track.onunmute = () => { v.play().catch(() => {}); };
        if (typeof v.requestVideoFrameCallback === 'function') {
          v.requestVideoFrameCallback(() => markLive());
        }
      }
      if (v.srcObject !== remoteStream) v.srcObject = remoteStream;
      v.play().catch((e) => console.log('play err', e));
    };
    pc.onicecandidate = (ev) => {
      if (!ev.candidate) return;
      const c = JSON.stringify(ev.candidate.toJSON ? ev.candidate.toJSON() : ev.candidate);
      if (sessionId) HaBridge.sendCandidate(sessionId, c);
      else localQueue.push(c);
    };
    pc.oniceconnectionstatechange = () => {
      if (!pc) return;
      const st = pc.iceConnectionState;
      console.log('iceState', st);
      if (st === 'connected' || st === 'completed') {
        v.play().catch(() => {});
      } else if (st === 'failed' || st === 'closed') {
        try { HaBridge.onError('ice:' + st); } catch (e) {}
      }
    };
    pc.onicegatheringstatechange = () => {
      if (pc) console.log('iceGather', pc.iceGatheringState);
    };
    pc.onconnectionstatechange = () => {
      console.log('connState', pc && pc.connectionState);
      if (pc && (pc.connectionState === 'failed' || pc.connectionState === 'closed')) {
        try { HaBridge.onError('conn:' + pc.connectionState); } catch (e) {}
      }
    };
    pc.onsignalingstatechange = () => {
      if (pc) console.log('sigState', pc.signalingState);
    };
    clearConnectTimer();
    connectTimer = setTimeout(() => { if (!isReady) { try { HaBridge.onError('connect_timeout'); } catch (_) {} } }, 18000);
    let addedMic = false;
    if (wantedTwoWay && navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
      try {
        localStream = await navigator.mediaDevices.getUserMedia({
          audio: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
          video: false
        });
        const micTracks = localStream.getAudioTracks();
        if (micTracks.length > 0) {
          pc.addTransceiver(micTracks[0], { direction: 'sendrecv', streams: [localStream] });
          addedMic = true;
        }
      } catch (micErr) {
        console.log('getUserMedia err', micErr && micErr.message);
        try { HaBridge.onTwoWay(false); } catch (_) {}
      }
    }
    if (!addedMic) {
      pc.addTransceiver('audio', { direction: 'recvonly' });
      if (wantedTwoWay) { try { HaBridge.onTwoWay(false); } catch (_) {} }
    }
    pc.addTransceiver('video', { direction: 'recvonly' });
    if (res && res.dataChannel) { pc.createDataChannel(res.dataChannel); }
    const offer = await pc.createOffer({ offerToReceiveAudio: true, offerToReceiveVideo: true });
    await pc.setLocalDescription(offer);
    let extraCands = '';
    while (localQueue.length) {
      try {
        const parsed = JSON.parse(localQueue.shift());
        if (parsed && parsed.candidate) extraCands += 'a=' + parsed.candidate + '\r\n';
      } catch (_) {}
    }
    const finalSdp = (offer.sdp || '') + extraCands;
    lastOfferSdp = finalSdp;
    console.log('sendOffer len=', finalSdp.length);
    HaBridge.sendOffer(finalSdp);
  } catch (e) {
    console.log('initPeer err', e && e.message);
    try { HaBridge.onError(String(e && e.message || e)); } catch (_) {}
  }
};

window.onHaEvent = async (ev) => {
  try {
    if (!pc || !ev) return;
    console.log('haEvent', ev.type);
    if (ev.type === 'session' && ev.session_id) {
      sessionId = ev.session_id;
      while (localQueue.length) HaBridge.sendCandidate(sessionId, localQueue.shift());
    } else if (ev.type === 'answer' && ev.answer) {
      const fixedSdp = fixSdpAnswer(lastOfferSdp, ev.answer);
      try {
        await pc.setRemoteDescription({ type: 'answer', sdp: fixedSdp });
        console.log('setRemoteDescription ok');
      } catch (srdErr) {
        console.log('setRemoteDescription err', srdErr && srdErr.message);
        throw srdErr;
      }
      remoteReady = true;
      if (wantedTwoWay && localStream) {
        const audioSection = (fixedSdp.split('m=audio')[1] || '').split('m=')[0] || '';
        const acceptsUpload = /a=(sendrecv|recvonly)/.test(audioSection);
        if (!acceptsUpload) {
          try { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } catch (_) {}
        }
        try { HaBridge.onTwoWay(acceptsUpload); } catch (_) {}
      }
      while (remoteQueue.length) {
        try { await pc.addIceCandidate(toIceCand(remoteQueue.shift())); } catch (_) {}
      }
    } else if (ev.type === 'candidate' && ev.candidate) {
      if (remoteReady) {
        try { await pc.addIceCandidate(toIceCand(ev.candidate)); } catch (_) {}
      } else {
        remoteQueue.push(ev.candidate);
      }
    } else if (ev.type === 'error') {
      try { HaBridge.onError(String(ev.message || ev.code || 'ha_error')); } catch (_) {}
    }
  } catch (e) {
    try { HaBridge.onError(String(e && e.message || e)); } catch (_) {}
  }
};

if (!started) { started = true; HaBridge.start(); }
</script>
</body>
</html>
""".trimIndent()

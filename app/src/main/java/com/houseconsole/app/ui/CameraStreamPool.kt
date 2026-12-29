package com.houseconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.houseconsole.app.ha.HaSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.core.graphics.toColorInt

/**
 * Keeps active WebRTC camera WebViews warm for a short grace period after being closed or
 * reparented (e.g. closing and reopening the 4-camera wall, or expanding a tile to fullscreen).
 *
 * This avoids hammering Google Nest SDM's strict per-minute GenerateWebRtcStream rate limits
 * (~5–10 requests/min across all cameras) and makes reopening/toggling fullscreen instantaneous.
 */
object CameraStreamPool {
    private const val WARM_GRACE_MS = 25_000L
    private const val MAX_WARM_ENTRIES = 2
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val streams = LinkedHashMap<String, PooledStream>()

    class PooledStream(
        val poolKey: String,
        val entityId: String,
        val ha: HaSocket,
        val webView: WebView,
        val scope: CoroutineScope,
        val twoWayAudio: Boolean = false,
        val sessionEpoch: Long = ha.sessionEpoch,
    ) {
        val live = MutableStateFlow(false)
        val error = MutableStateFlow<String?>(null)
        val twoWayReady = MutableStateFlow<Boolean?>(null)
        var subId: Int? = null
        var attachedCount: Int = 0
        var releaseJob: Job? = null
        var disposed: Boolean = false
    }

    fun acquire(
        context: Context,
        entityId: String,
        ha: HaSocket,
        startDelayMs: Long = 0L,
        forceFresh: Boolean = false,
        twoWayAudio: Boolean = false,
    ): PooledStream {
        val key = if (twoWayAudio) "$entityId#2way" else entityId
        val existing = streams[key]
        if (!forceFresh && !twoWayAudio && existing != null && !existing.disposed && existing.error.value == null && existing.ha === ha && existing.sessionEpoch == ha.sessionEpoch) {
            existing.releaseJob?.cancel()
            existing.releaseJob = null
            existing.attachedCount += 1
            runCatching { existing.webView.onResume(); existing.webView.evaluateJavascript("window.resumePlay && window.resumePlay();", null) }
            if (com.houseconsole.app.BuildConfig.DEBUG) android.util.Log.d("CameraWebRTC", "pool HIT ($key, live=${existing.live.value}, attached=${existing.attachedCount})")
            return existing
        }
        if (existing != null) destroyEntry(key)

        val appCtx = context.applicationContext
        val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var entry: PooledStream
        val wv = WebView(appCtx).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            setBackgroundColor("#0B0F17".toColorInt())
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : android.webkit.WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    val allowed = uri.toString() == "about:blank" || (uri.scheme == "https" && uri.host == "localhost")
                    return !allowed
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): android.webkit.WebResourceResponse? {
                    val uri = request?.url ?: return android.webkit.WebResourceResponse("text/plain", "utf-8", null)
                    val s = uri.toString()
                    val allowed = s == "about:blank" || (uri.scheme == "https" && uri.host == "localhost")
                    return if (allowed) null else android.webkit.WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest?) {
                    if (request == null) return
                    val originOk = request.origin?.scheme == "https" && request.origin?.host == "localhost"
                    val wantAudio = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true
                    val hasMic = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (twoWayAudio && originOk && wantAudio && hasMic) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        request.deny()
                    }
                }

                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    if (com.houseconsole.app.BuildConfig.DEBUG) {
                        android.util.Log.d("CameraWebRTC", "[$key] ${cm.message()} (${cm.lineNumber()})")
                    }
                    return true
                }
            }
        }
        entry = PooledStream(poolKey = key, entityId = entityId, ha = ha, webView = wv, scope = streamScope, twoWayAudio = twoWayAudio).apply {
            attachedCount = 1
        }
        val bridge = CameraWebRtcBridge(
            onStart = {
                streamScope.launch {
                    if (startDelayMs > 0L) delay(startDelayMs)
                    if (entry.disposed) return@launch
                    val cfg = runCatching { ha.cameraWebRtcClientConfig(entityId) }.getOrElse { err ->
                        if (!entry.disposed) { entry.live.value = false; entry.error.value = err.message ?: "config_failed" }
                        return@launch
                    }
                    if (!entry.disposed) wv.evaluateJavascript("window.initPeer($cfg, ${if (twoWayAudio) "true" else "false"});", null)
                }
            },
            onOffer = { sdp ->
                streamScope.launch {
                    if (entry.disposed) return@launch
                    runCatching {
                        val id = ha.startWebRtcOffer(entityId, sdp) { ev ->
                            if (entry.disposed) return@startWebRtcOffer
                            val evJson = ev.toString()
                            wv.post { if (!entry.disposed) wv.evaluateJavascript("window.onHaEvent($evJson);", null) }
                        }
                        if (entry.disposed) ha.unsubscribeWebRtc(id) else entry.subId = id
                    }.onFailure { err ->
                        val msg = err.message ?: "offer_failed"
                        android.util.Log.w("CameraWebRTC", "offer failed ($key): $msg")
                        if (!entry.disposed) {
                            if (twoWayAudio) entry.twoWayReady.value = false
                            entry.live.value = false
                            entry.error.value = msg
                        }
                    }
                }
            },
            onCandidate = { sessionId, candJson ->
                if (!entry.disposed) {
                    streamScope.launch { ha.sendWebRtcCandidate(entityId, sessionId, candJson) }
                }
            },
            onStreamLive = {
                if (!entry.disposed) {
                    wv.post {
                        if (!entry.disposed) {
                            entry.error.value = null
                            entry.live.value = true
                        }
                    }
                }
            },
            onStreamError = { msg ->
                android.util.Log.w("CameraWebRTC", "JS error ($key): $msg")
                if (!entry.disposed) {
                    wv.post {
                        if (!entry.disposed) {
                            if (twoWayAudio) entry.twoWayReady.value = false
                            entry.live.value = false
                            entry.error.value = msg
                        }
                    }
                }
            },
            onTwoWayState = { active ->
                if (!entry.disposed) {
                    wv.post {
                        if (!entry.disposed) entry.twoWayReady.value = active
                    }
                }
            },
        )
        wv.addJavascriptInterface(bridge, "HaBridge")
        streams[key] = entry
        wv.loadDataWithBaseURL("https://localhost/", WEBRTC_PLAYER_HTML, "text/html", "utf-8", null)
        if (com.houseconsole.app.BuildConfig.DEBUG) android.util.Log.d("CameraWebRTC", "pool MISS ($key, startDelay=${startDelayMs}ms, 2way=$twoWayAudio)")
        return entry
    }

    fun release(stream: PooledStream) {
        stream.attachedCount = (stream.attachedCount - 1).coerceAtLeast(0)
        if (stream.attachedCount > 0 || stream.disposed) return
        // Mute speaker + mic immediately when detached
        runCatching {
            stream.webView.evaluateJavascript("window.setMuted && window.setMuted(true); window.setMicMuted && window.setMicMuted(true);", null)
            stream.webView.onPause()
        }
        // Never hold connecting, mic-bearing two-way sessions, or broken streams warm in the background
        if (!stream.live.value || stream.twoWayAudio || stream.error.value != null) {
            destroyEntry(stream.poolKey)
            return
        }
        // Cap detached warm Chromium WebViews so opening a multi-camera wall never retains hundreds of MB
        val warmKeys = streams.values.filter { it.attachedCount == 0 && !it.disposed }.map { it.poolKey }
        if (warmKeys.size > MAX_WARM_ENTRIES) {
            warmKeys.take(warmKeys.size - MAX_WARM_ENTRIES).forEach { k ->
                if (k != stream.poolKey) destroyEntry(k)
            }
        }
        stream.releaseJob?.cancel()
        stream.releaseJob = mainScope.launch {
            delay(WARM_GRACE_MS)
            if (stream.attachedCount == 0 && !stream.disposed) {
                destroyEntry(stream.poolKey)
            }
        }
    }

    fun invalidate(entityId: String) {
        destroyEntry(entityId)
        destroyEntry("$entityId#2way")
    }

    /** Tears down all detached warm streams (e.g. when the app goes to background). */
    fun releaseAllDetached() {
        mainScope.launch {
            val toDrop = streams.values.filter { it.attachedCount == 0 }.map { it.poolKey }
            toDrop.forEach { destroyEntry(it) }
        }
    }

    /** Tears down every active and warm stream immediately (e.g. on sign-out or Guest Mode lock). */
    fun releaseAll() {
        mainScope.launch {
            streams.keys.toList().forEach { destroyEntry(it) }
        }
    }

    private fun destroyEntry(entityId: String) {
        val entry = streams.remove(entityId) ?: return
        if (entry.disposed) return
        entry.disposed = true
        entry.releaseJob?.cancel()
        entry.releaseJob = null
        entry.scope.cancel()
        entry.subId?.let { entry.ha.unsubscribeWebRtc(it) }
        entry.subId = null
        val wv = entry.webView
        (wv.parent as? ViewGroup)?.removeView(wv)
        var destroyed = false
        fun finishDestroy() {
            if (destroyed) return
            destroyed = true
            runCatching {
                wv.removeJavascriptInterface("HaBridge")
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.onPause()
                wv.destroy()
            }
        }
        runCatching {
            wv.evaluateJavascript("window.stopStream && window.stopStream();") { finishDestroy() }
        }.onFailure { finishDestroy() }
        // Guaranteed fallback in case WebView renderer dropped the JS callback
        mainScope.launch {
            delay(300L)
            finishDestroy()
        }
        if (com.houseconsole.app.BuildConfig.DEBUG) android.util.Log.d("CameraWebRTC", "pool DESTROY ($entityId)")
    }
}

/** Reusable pooled WebRTC camera WebView surface for both CameraSheet and CameraWallDialog. */
@Composable
internal fun CameraWebRtcSurface(
    entityId: String,
    ha: HaSocket,
    muted: Boolean,
    onLive: (Boolean) -> Unit,
    onFailed: () -> Unit,
    modifier: Modifier = Modifier,
    startDelayMs: Long = 0L,
    forceFresh: Boolean = false,
    twoWayAudio: Boolean = false,
    micMuted: Boolean = true,
    onTwoWayStatus: ((Boolean) -> Unit)? = null,
    onErrorMessage: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val stream = remember(entityId, ha, forceFresh, twoWayAudio) {
        CameraStreamPool.acquire(ctx, entityId, ha, startDelayMs = startDelayMs, forceFresh = forceFresh, twoWayAudio = twoWayAudio)
    }
    val hostHolder = remember(entityId, twoWayAudio) { arrayOfNulls<FrameLayout>(1) }
    val latestMuted by androidx.compose.runtime.rememberUpdatedState(muted)
    val latestMicMuted by androidx.compose.runtime.rememberUpdatedState(micMuted)
    val latestOnLive by androidx.compose.runtime.rememberUpdatedState(onLive)
    val latestOnFailed by androidx.compose.runtime.rememberUpdatedState(onFailed)
    val latestOnTwoWay by androidx.compose.runtime.rememberUpdatedState(onTwoWayStatus)
    val latestOnError by androidx.compose.runtime.rememberUpdatedState(onErrorMessage)

    LaunchedEffect(stream, muted) {
        if (!stream.disposed) {
            stream.webView.evaluateJavascript("window.setMuted && window.setMuted(${if (muted) "true" else "false"});", null)
        }
    }

    LaunchedEffect(stream, micMuted, twoWayAudio) {
        if (!stream.disposed && twoWayAudio) {
            stream.webView.evaluateJavascript("window.setMicMuted && window.setMicMuted(${if (micMuted) "true" else "false"});", null)
        }
    }

    LaunchedEffect(stream) {
        stream.live.collect { isLive ->
            latestOnLive(isLive)
            if (isLive && !stream.disposed) {
                stream.webView.evaluateJavascript(
                    "window.setMuted && window.setMuted(${if (latestMuted) "true" else "false"}); window.setMicMuted && window.setMicMuted(${if (latestMicMuted) "true" else "false"});",
                    null,
                )
            }
        }
    }

    LaunchedEffect(stream) {
        stream.twoWayReady.collect { status ->
            if (status != null) latestOnTwoWay?.invoke(status)
        }
    }

    LaunchedEffect(stream) {
        stream.error.collect { err ->
            if (err != null) {
                latestOnError?.invoke(err)
                latestOnFailed()
            }
        }
    }

    DisposableEffect(stream) {
        onDispose {
            val host = hostHolder[0]
            if (host != null && stream.webView.parent === host) {
                host.removeView(stream.webView)
            }
            hostHolder[0] = null
            CameraStreamPool.release(stream)
        }
    }

    AndroidView(
        factory = { c ->
            FrameLayout(c).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor("#0B0F17".toColorInt())
                val wv = stream.webView
                (wv.parent as? ViewGroup)?.removeView(wv)
                addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                hostHolder[0] = this
            }
        },
        update = { host ->
            val wv = stream.webView
            if (wv.parent !== host) {
                (wv.parent as? ViewGroup)?.removeView(wv)
                host.addView(
                    wv,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            }
            hostHolder[0] = host
        },
        modifier = modifier,
    )
}

class CameraWebRtcBridge(
    private val onStart: () -> Unit,
    private val onOffer: (String) -> Unit,
    private val onCandidate: (String, String) -> Unit,
    private val onStreamLive: () -> Unit,
    private val onStreamError: (String) -> Unit,
    private val onTwoWayState: (Boolean) -> Unit = {},
) {
    @JavascriptInterface fun start() = onStart()
    @JavascriptInterface fun sendOffer(sdp: String) = onOffer(sdp)
    @JavascriptInterface fun sendCandidate(sessionId: String, candJson: String) = onCandidate(sessionId, candJson)
    @JavascriptInterface fun onLive() = onStreamLive()
    @JavascriptInterface fun onError(msg: String) = onStreamError(msg)
    @JavascriptInterface fun onTwoWay(supported: Boolean) = onTwoWayState(supported)
}

internal val WEBRTC_PLAYER_HTML = """
<!doctype html>
<html>
<head>
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src mediastream: blob:; connect-src https://localhost;">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>
  html, body { margin:0; padding:0; width:100%; height:100%; background:#0B0F17; overflow:hidden; }
  video { width:100%; height:100%; object-fit:contain; background:#0B0F17; opacity:0; transition:opacity 240ms ease; }
  video.ready { opacity:1; }
</style>
</head>
<body>
<video id="v" autoplay playsinline muted></video>
<script>
let pc = null, sessionId = null, remoteReady = false, localStream = null, wantedTwoWay = false, connectTimer = null;
const localQueue = [], remoteQueue = [];
const remoteStream = new MediaStream();
const v = document.getElementById('v');
v.srcObject = remoteStream;
const clearConnectTimer = () => { if (connectTimer) { clearTimeout(connectTimer); connectTimer = null; } };
const markLive = () => { clearConnectTimer(); v.classList.add('ready'); try { HaBridge.onLive(); } catch (e) {} };
v.addEventListener('playing', () => { console.log('video playing', v.videoWidth, v.videoHeight); markLive(); });
v.addEventListener('loadeddata', () => { console.log('video loadeddata', v.videoWidth, v.videoHeight); markLive(); });
v.addEventListener('canplay', () => { console.log('video canplay', v.videoWidth, v.videoHeight); markLive(); });

window.setMuted = (m) => {
  const muted = !!m;
  v.muted = muted;
  v.volume = muted ? 0.0 : 1.0;
  remoteStream.getAudioTracks().forEach((tr) => { tr.enabled = !muted; });
  if (!muted) { v.play().catch((e) => console.log('unmute play err', e)); }
};
window.setMicMuted = (m) => {
  const muted = !!m;
  if (localStream) {
    localStream.getAudioTracks().forEach((tr) => { tr.enabled = !muted; });
  }
};
window.resumePlay = () => {
  try { if (v && v.srcObject) v.play().catch(() => {}); } catch (e) {}
};
window.stopStream = () => {
  clearConnectTimer();
  try { if (localStream) { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } } catch (e) {}
  try { if (pc) { pc.close(); pc = null; } } catch (e) {}
  try { remoteStream.getTracks().forEach((tr) => remoteStream.removeTrack(tr)); v.srcObject = null; } catch (e) {}
};

window.initPeer = async (res, enableTwoWay) => {
  try {
    wantedTwoWay = !!enableTwoWay;
    const cfg = (res && res.configuration && Array.isArray(res.configuration.iceServers) && res.configuration.iceServers.length > 0)
      ? res.configuration
      : { iceServers: [{ urls: 'stun:stun.home-assistant.io:3478' }, { urls: 'stun:stun.l.google.com:19302' }] };
    pc = new RTCPeerConnection(cfg);
    clearConnectTimer();
    connectTimer = setTimeout(() => { if (!v.classList.contains('ready')) { try { HaBridge.onError('connect_timeout'); } catch (_) {} } }, 18000);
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
    pc.ontrack = (ev) => {
      console.log('ontrack', ev.track && ev.track.kind, 'streams=', ev.streams ? ev.streams.length : 0);
      if (ev.track && !remoteStream.getTracks().some((t) => t.id === ev.track.id)) {
        remoteStream.addTrack(ev.track);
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
      if (pc && (pc.iceConnectionState === 'failed' || pc.iceConnectionState === 'closed')) {
        try { HaBridge.onError('ice:' + pc.iceConnectionState); } catch (e) {}
      }
    };
    pc.onconnectionstatechange = () => {
      console.log('connState', pc && pc.connectionState);
      if (pc && (pc.connectionState === 'failed' || pc.connectionState === 'closed')) {
        try { HaBridge.onError('conn:' + pc.connectionState); } catch (e) {}
      }
    };
    const offer = await pc.createOffer();
    await pc.setLocalDescription(offer);
    // Wait briefly for initial ICE gathering (required by Google Nest SDM WebRTC)
    if (pc.iceGatheringState !== 'complete') {
      await new Promise((resolve) => {
        const done = () => { clearTimeout(tm); resolve(); };
        const tm = setTimeout(done, 1500);
        pc.addEventListener('icegatheringstatechange', () => {
          if (pc && pc.iceGatheringState === 'complete') done();
        });
      });
    }
    const finalSdp = (pc.localDescription && pc.localDescription.sdp) || offer.sdp;
    HaBridge.sendOffer(finalSdp);
  } catch (e) {
    console.log('initPeer err', e && e.message);
    try { HaBridge.onError(String(e && e.message || e)); } catch (_) {}
  }
};

window.onHaEvent = async (ev) => {
  try {
    if (!pc || !ev) return;
    if (ev.type === 'session' && ev.session_id) {
      sessionId = ev.session_id;
      while (localQueue.length) HaBridge.sendCandidate(sessionId, localQueue.shift());
    } else if (ev.type === 'answer' && ev.answer) {
      await pc.setRemoteDescription({ type: 'answer', sdp: ev.answer });
      remoteReady = true;
      if (wantedTwoWay && localStream) {
        const audioSection = (ev.answer.split('m=audio')[1] || '').split('m=')[0] || '';
        const acceptsUpload = /a=(sendrecv|recvonly)/.test(audioSection);
        if (!acceptsUpload) {
          try { localStream.getTracks().forEach((tr) => tr.stop()); localStream = null; } catch (_) {}
        }
        try { HaBridge.onTwoWay(acceptsUpload); } catch (_) {}
      }
      while (remoteQueue.length) {
        try { await pc.addIceCandidate(new RTCIceCandidate(remoteQueue.shift())); } catch (_) {}
      }
    } else if (ev.type === 'candidate' && ev.candidate) {
      if (remoteReady) {
        try { await pc.addIceCandidate(new RTCIceCandidate(ev.candidate)); } catch (_) {}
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

HaBridge.start();
</script>
</body>
</html>
""".trimIndent()

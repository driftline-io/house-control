package com.houseconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.MutableContextWrapper
import android.content.pm.PackageManager
import android.view.View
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
import java.io.ByteArrayInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps active WebRTC camera WebViews warm for a short grace period after being closed or
 * reparented (e.g. closing and reopening the 4-camera wall, or expanding a tile to fullscreen).
 *
 * This avoids hammering Google Nest SDM's strict per-minute GenerateWebRtcStream rate limits
 * (~5–10 requests/min across all cameras) and makes reopening/toggling fullscreen instantaneous.
 */
object CameraStreamPool {
    private const val PLAYER_URL = "https://camera.local/player.html"
    private const val WARM_GRACE_MS = 25_000L
    private const val MAX_WARM_ENTRIES = 2
    private const val DEBUG_LOG_MAX_BYTES = 32_768L
    private const val DEBUG_LOG_KEEP_BYTES = 16_384
    private val debugLogLock = Any()
    @Volatile private var webContentsDebugEnabled = false
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val streams = LinkedHashMap<String, PooledStream>()
    private val offerGuard = com.houseconsole.core.ha.CoreCameraWebRtcGuard()

    fun rateLimitRemainingMs(): Long = offerGuard.rateLimitRemainingMs()
    internal fun resetRateGuardForTest() = offerGuard.reset()

    private fun debugTrace(appCtx: Context, msg: String) {
        if (!com.houseconsole.app.BuildConfig.DEBUG) return
        android.util.Log.d("CameraWebRTC", msg)
        runCatching {
            synchronized(debugLogLock) {
                val f = File(appCtx.filesDir, "camera_webrtc_debug.log")
                if (f.exists() && f.length() > DEBUG_LOG_MAX_BYTES) {
                    val bytes = f.readBytes()
                    val tail = if (bytes.size > DEBUG_LOG_KEEP_BYTES) bytes.copyOfRange(bytes.size - DEBUG_LOG_KEEP_BYTES, bytes.size) else bytes
                    f.writeBytes(tail)
                }
                val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
                f.appendText("$ts $msg\n")
            }
        }
    }

    private fun summarizeCfg(cfgJson: String): String {
        val hasDc = cfgJson.contains("\"dataChannel\"")
        val iceCount = Regex("\"urls\"").findAll(cfgJson).count()
        return "len=${cfgJson.length} hasDc=$hasDc iceServers=$iceCount"
    }

    private fun summarizeSdp(sdp: String): String {
        val mLines = sdp.lineSequence().map { it.trim() }.filter { it.startsWith("m=") }.joinToString(",") { it.substringBefore(' ') }
        return "len=${sdp.length} m=[$mLines]"
    }

    class PooledStream(
        val poolKey: String,
        val entityId: String,
        val ha: HaSocket,
        val webView: WebView,
        val contextWrapper: MutableContextWrapper,
        val appContext: Context,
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
        var loadedHtml: Boolean = false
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
            runCatching {
                existing.contextWrapper.baseContext = context
                existing.webView.onResume()
                existing.webView.resumeTimers()
                if (existing.loadedHtml) existing.webView.evaluateJavascript("window.resumePlay && window.resumePlay();", null)
            }
            if (com.houseconsole.app.BuildConfig.DEBUG) debugTrace(existing.appContext, "pool HIT ($key, live=${existing.live.value}, attached=${existing.attachedCount})")
            return existing
        }
        if (existing != null) destroyEntry(key)

        val appCtx = context.applicationContext
        if (com.houseconsole.app.BuildConfig.DEBUG && !webContentsDebugEnabled) {
            webContentsDebugEnabled = true
            runCatching { WebView.setWebContentsDebuggingEnabled(true) }
        }
        val ctxWrapper = MutableContextWrapper(context)
        val streamScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        lateinit var entry: PooledStream
        val wv = WebView(ctxWrapper).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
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
                    val allowed = uri.toString() == "about:blank" ||
                        (uri.scheme == "https" && uri.host == "camera.local" && uri.path == "/player.html") ||
                        (uri.scheme == "https" && uri.host == "localhost")
                    return !allowed
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): android.webkit.WebResourceResponse? {
                    val uri = request?.url ?: return android.webkit.WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                    if (uri.scheme == "https" && uri.host == "camera.local" && uri.path == "/player.html") {
                        return android.webkit.WebResourceResponse("text/html", "utf-8", WEBRTC_PLAYER_HTML.byteInputStream())
                    }
                    val allowed = uri.toString() == "about:blank" || (uri.scheme == "https" && uri.host == "localhost")
                    return if (allowed) null else android.webkit.WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    debugTrace(appCtx, "[$key] pageFinished url=${url.orEmpty()}")
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest?) {
                    if (request == null) return
                    val originOk = request.origin?.scheme == "https" && (request.origin?.host == "camera.local" || request.origin?.host == "localhost")
                    val wantAudio = request.resources?.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE) == true
                    val hasMic = ContextCompat.checkSelfPermission(appCtx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (twoWayAudio && originOk && wantAudio && hasMic) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        request.deny()
                    }
                }

                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    if (cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        android.util.Log.w("CameraWebRTC", "[$key] ${cm.message()} (${cm.lineNumber()})")
                        debugTrace(appCtx, "[$key] CONSOLE_ERR ${cm.message()} (${cm.lineNumber()})")
                    } else if (com.houseconsole.app.BuildConfig.DEBUG) {
                        debugTrace(appCtx, "[$key] ${cm.message()} (${cm.lineNumber()})")
                    }
                    return true
                }
            }
        }
        entry = PooledStream(
            poolKey = key,
            entityId = entityId,
            ha = ha,
            webView = wv,
            contextWrapper = ctxWrapper,
            appContext = appCtx,
            scope = streamScope,
            twoWayAudio = twoWayAudio,
        ).apply {
            attachedCount = 1
        }
        val bridge = CameraWebRtcBridge(
            onStart = {
                streamScope.launch {
                    if (startDelayMs > 0L) delay(startDelayMs)
                    if (entry.disposed) return@launch
                    val cfg = runCatching { ha.cameraWebRtcClientConfig(entityId) }.getOrElse { err ->
                        val msg = err.message ?: "config_failed"
                        debugTrace(appCtx, "[$key] onStart cfg_err=$msg")
                        if (!entry.disposed) { entry.live.value = false; entry.error.value = msg }
                        return@launch
                    }
                    debugTrace(appCtx, "[$key] onStart cfg(${summarizeCfg(cfg)})")
                    if (!entry.disposed) wv.evaluateJavascript("window.initPeer($cfg, ${if (twoWayAudio) "true" else "false"});", null)
                }
            },
            onOffer = { sdp ->
                streamScope.launch {
                    if (entry.disposed) return@launch
                    val decision = offerGuard.tryAcquireOffer(entityId)
                    if (!decision.allowed) {
                        val reason = decision.reason ?: "burst_guard"
                        debugTrace(appCtx, "[$key] offer_blocked=$reason retryMs=${decision.retryAfterMs}")
                        if (!entry.disposed) {
                            if (twoWayAudio) entry.twoWayReady.value = false
                            entry.live.value = false
                            entry.error.value = reason
                        }
                        return@launch
                    }
                    debugTrace(appCtx, "[$key] onOffer(${summarizeSdp(sdp)})")
                    runCatching {
                        val id = ha.startWebRtcOffer(entityId, sdp) { ev ->
                            if (entry.disposed) return@startWebRtcOffer
                            val evType = ev["type"]?.toString()?.trim('"').orEmpty()
                            if (evType == "answer") {
                                offerGuard.recordOfferFinished(entityId, succeeded = true)
                            } else if (evType == "error") {
                                val evErr = (ev["message"] ?: ev["code"])?.toString()?.trim('"')
                                offerGuard.recordOfferFinished(entityId, succeeded = false, errorMessage = evErr)
                            }
                            val ansLen = if (evType == "answer") ev["answer"]?.toString()?.length ?: 0 else -1
                            debugTrace(appCtx, "[$key] onHaEvent type=$evType${if (ansLen >= 0) " ansLen=$ansLen" else ""}")
                            val evJson = ev.toString()
                            wv.post { if (!entry.disposed) wv.evaluateJavascript("window.onHaEvent($evJson);", null) }
                        }
                        if (entry.disposed) { offerGuard.releaseInFlight(entityId); ha.unsubscribeWebRtc(id) } else entry.subId = id
                    }.onFailure { err ->
                        val msg = err.message ?: "offer_failed"
                        offerGuard.recordOfferFinished(entityId, succeeded = false, errorMessage = msg)
                        android.util.Log.w("CameraWebRTC", "offer failed ($key): $msg")
                        debugTrace(appCtx, "[$key] offer_failed=$msg")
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
                offerGuard.recordOfferFinished(entityId, succeeded = true)
                debugTrace(appCtx, "[$key] onStreamLive")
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
                debugTrace(appCtx, "[$key] onStreamError=$msg")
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
        debugTrace(appCtx, "pool MISS ($key, startDelay=${startDelayMs}ms, 2way=$twoWayAudio)")
        return entry
    }

    /** Attaches the live host context, resumes timers, and loads the WebRTC player only once mounted. */
    fun ensureAttachedAndLoaded(stream: PooledStream, hostContext: Context) {
        if (stream.disposed) return
        runCatching { stream.contextWrapper.baseContext = hostContext }
        runCatching {
            stream.webView.onResume()
            stream.webView.resumeTimers()
        }
        if (!stream.loadedHtml) {
            stream.loadedHtml = true
            debugTrace(stream.appContext, "[${stream.poolKey}] ensureAttachedAndLoaded loadUrl")
            stream.webView.loadUrl(PLAYER_URL)
        } else {
            debugTrace(stream.appContext, "[${stream.poolKey}] ensureAttachedAndLoaded resumePlay")
            runCatching { stream.webView.evaluateJavascript("window.resumePlay && window.resumePlay();", null) }
        }
    }

    fun release(stream: PooledStream) {
        stream.attachedCount = (stream.attachedCount - 1).coerceAtLeast(0)
        if (stream.attachedCount > 0 || stream.disposed) return
        // Mute speaker + mic and drop Activity context immediately when detached
        runCatching { stream.contextWrapper.baseContext = stream.appContext }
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
        offerGuard.reset()
        mainScope.launch {
            streams.keys.toList().forEach { destroyEntry(it) }
        }
    }

    private fun destroyEntry(entityId: String) {
        val entry = streams.remove(entityId) ?: return
        if (entry.disposed) return
        entry.disposed = true
        offerGuard.releaseInFlight(entry.entityId)
        entry.releaseJob?.cancel()
        entry.releaseJob = null
        entry.scope.cancel()
        entry.subId?.let { entry.ha.unsubscribeWebRtc(it) }
        entry.subId = null
        runCatching { entry.contextWrapper.baseContext = entry.appContext }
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
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        CameraStreamPool.ensureAttachedAndLoaded(stream, v.context)
                    }
                    override fun onViewDetachedFromWindow(v: View) = Unit
                })
                if (isAttachedToWindow) CameraStreamPool.ensureAttachedAndLoaded(stream, context)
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
            if (!stream.loadedHtml && host.isAttachedToWindow) {
                CameraStreamPool.ensureAttachedAndLoaded(stream, host.context)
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

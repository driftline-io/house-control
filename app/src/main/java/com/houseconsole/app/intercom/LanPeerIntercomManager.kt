package com.houseconsole.app.intercom

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.LanPeerCallProtocol
import com.houseconsole.app.core.LanPeerCallProtocol.CallSignal
import com.houseconsole.app.core.LanPeerCallProtocol.LanPeer
import com.houseconsole.app.core.LanPeerCallProtocol.SignalType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ActiveLanCall(
    val callId: String,
    val peerName: String,
    val peerRoom: String,
    val peerHost: String,
    val peerPort: Int,
    val incoming: Boolean,
    val videoRequested: Boolean,
    val status: String, // "ringing" | "connecting" | "active"
)

/**
 * #4 LAN Auto-Discovery & Direct Peer-to-Peer Kiosk Calls:
 * Registers `_houseconsole._tcp.` via Android NSD, discovers sibling tablets on the same Wi-Fi LAN,
 * and handles direct RFC1918 signaling + optional low-latency JPEG video frames with zero cloud or HA dependency.
 */
class LanPeerIntercomManager(
    context: Context,
    private val scope: CoroutineScope,
    private val selfDeviceId: String,
    private val selfDisplayName: () -> String,
    private val selfRoomName: () -> String,
    private val videoCapable: Boolean = true,
    private val pskProvider: () -> String? = { null },
) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _peers = MutableStateFlow<List<LanPeer>>(emptyList())
    val peers: StateFlow<List<LanPeer>> = _peers.asStateFlow()

    private val _activeCall = MutableStateFlow<ActiveLanCall?>(null)
    val activeCall: StateFlow<ActiveLanCall?> = _activeCall.asStateFlow()

    private val _remoteFrame = MutableStateFlow<ByteArray?>(null)
    val remoteFrame: StateFlow<ByteArray?> = _remoteFrame.asStateFlow()

    /** #3 Tracks sibling peers currently being rung during a Ring-All broadcast call. */
    private val ringAllTargets = java.util.concurrent.CopyOnWriteArrayList<LanPeer>()

    /**
     * #3 Rings multiple LAN peers simultaneously. When the first peer accepts, the caller cancels
     * all remaining ringing stations so only one room picks up.
     */
    fun ringAll(targets: List<LanPeer>, videoRequested: Boolean = true): String {
        val callId = "ringall_${UUID.randomUUID().toString().take(8)}"
        val valid = targets.filter { it.deviceId != selfDeviceId && LanPeerCallProtocol.isAllowedLanAddress(it.host) }
        ringAllTargets.clear()
        ringAllTargets.addAll(valid)
        if (valid.isEmpty()) return callId
        _activeCall.value = ActiveLanCall(
            callId = callId,
            peerName = "All Stations (${valid.size})",
            peerRoom = "House",
            peerHost = "",
            peerPort = valid.first().port,
            incoming = false,
            videoRequested = videoRequested,
            status = "ringing",
        )
        valid.forEach { peer ->
            sendSignalAsync(peer.host, peer.port, SignalType.INVITE, callId, videoRequested)
        }
        return callId
    }

    /** #3 Cancels any remaining ringing peers once one station answers or caller hangs up. */
    fun cancelOtherRingAllPeers(callId: String, answeredHost: String?) {
        val snapshot = ringAllTargets.toList()
        ringAllTargets.clear()
        snapshot.forEach { peer ->
            if (answeredHost == null || peer.host != answeredHost) {
                sendSignalAsync(peer.host, peer.port, SignalType.HANGUP, callId, false)
            }
        }
    }

    @Volatile private var regListener: NsdManager.RegistrationListener? = null
    @Volatile private var discListener: NsdManager.DiscoveryListener? = null
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    @Volatile private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var frameJob: Job? = null
    private var listenPort: Int = LanPeerCallProtocol.DEFAULT_PEER_PORT
    private val inboundSlots = java.util.concurrent.Semaphore(8)
    private val replayGuard = com.houseconsole.core.ha.IntercomReplayGuard()
    private val frameChannel = Channel<Pair<ActiveLanCall, ByteArray>>(Channel.CONFLATED)
    private val lanHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .writeTimeout(1500, TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun start(port: Int = LanPeerCallProtocol.DEFAULT_PEER_PORT) {
        if (acceptJob?.isActive == true) return
        listenPort = port
        val bindIp = detectLanIpv4() ?: return
        ensureFrameSender()
        acceptJob = scope.launch(Dispatchers.IO) {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket(port, 8, InetAddress.getByName(bindIp))
                serverSocket = ss
                registerNsd(port)
                startDiscovery()
                supervisorScope {
                    while (isActive && !ss.isClosed) {
                        val sock = runCatching { ss.accept() }.getOrNull() ?: break
                        if (!inboundSlots.tryAcquire()) {
                            runCatching { sock.close() }
                            continue
                        }
                        launch(Dispatchers.IO) {
                            try {
                                handleInbound(sock)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            } finally {
                                inboundSlots.release()
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "LAN peer manager error: ${t.message}")
            } finally {
                runCatching { ss?.close() }
                if (serverSocket === ss) serverSocket = null
                stopNsd()
            }
        }
    }

    private fun ensureFrameSender() {
        if (frameJob?.isActive == true) return
        frameJob = scope.launch(Dispatchers.IO) {
            val octType = "application/octet-stream".toMediaType()
            for ((call, jpegBytes) in frameChannel) {
                com.houseconsole.core.ha.suspendRunCatching {
                    val psk = pskProvider()?.takeIf { it.isNotBlank() } ?: return@suspendRunCatching
                    val encrypted = com.houseconsole.core.ha.IntercomPskAuth.encryptFrame(psk, call.callId, jpegBytes)
                        ?: return@suspendRunCatching
                    val req = signedBuilder(
                        url = "http://${call.peerHost}:${call.peerPort}/peer/frame",
                        method = "POST",
                        path = "/peer/frame",
                        body = encrypted,
                    ).post(encrypted.toRequestBody(octType))
                        .header("X-Call-Id", call.callId)
                        .header(com.houseconsole.core.ha.IntercomPskAuth.HEADER_ENC, com.houseconsole.core.ha.IntercomPskAuth.ENC_GCM_V1)
                        .build()
                    lanHttpClient.newCall(req).execute().use { }
                }
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        frameJob?.cancel()
        frameJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        stopNsd()
        _activeCall.value = null
        _remoteFrame.value = null
        _peers.value = emptyList()
    }

    fun startCall(peer: LanPeer, video: Boolean) {
        val callId = UUID.randomUUID().toString()
        _activeCall.value = ActiveLanCall(
            callId = callId,
            peerName = peer.displayName,
            peerRoom = peer.roomName,
            peerHost = peer.host,
            peerPort = peer.port,
            incoming = false,
            videoRequested = video,
            status = "connecting",
        )
        sendSignalAsync(peer.host, peer.port, SignalType.INVITE, callId, video)
    }

    fun acceptIncoming() {
        var accepted: ActiveLanCall? = null
        _activeCall.update { cur ->
            if (cur == null) null else cur.copy(status = "active").also { accepted = it }
        }
        val call = accepted ?: return
        sendSignalAsync(call.peerHost, call.peerPort, SignalType.ACCEPT, call.callId, call.videoRequested)
    }

    fun declineOrHangup() {
        var ended: ActiveLanCall? = null
        _activeCall.update { cur ->
            ended = cur
            null
        }
        val call = ended ?: return
        val type = if (call.incoming && call.status == "ringing") SignalType.DECLINE else SignalType.HANGUP
        if (call.peerHost.isNotBlank()) {
            sendSignalAsync(call.peerHost, call.peerPort, type, call.callId, call.videoRequested)
        }
        if (ringAllTargets.isNotEmpty()) {
            cancelOtherRingAllPeers(call.callId, answeredHost = call.peerHost.takeIf { it.isNotBlank() && type == SignalType.DECLINE })
        }
        _remoteFrame.value = null
    }

    fun pushVideoFrame(jpegBytes: ByteArray) {
        val call = _activeCall.value ?: return
        if (call.status != "active" || jpegBytes.size > LanPeerCallProtocol.MAX_FRAME_BYTES) return
        if (!LanPeerCallProtocol.isAllowedLanAddress(call.peerHost)) return
        ensureFrameSender()
        frameChannel.trySend(call to jpegBytes)
    }

    private fun sendSignalAsync(host: String, port: Int, type: SignalType, callId: String, video: Boolean) {
        if (!LanPeerCallProtocol.isAllowedLanAddress(host)) return
        scope.launch(Dispatchers.IO) {
            val env = CallSignal(
                callId = callId,
                type = type,
                fromDeviceId = selfDeviceId,
                fromName = selfDisplayName(),
                fromRoom = selfRoomName(),
                videoRequested = video,
                timestampMs = System.currentTimeMillis(),
            )
            com.houseconsole.core.ha.suspendRunCatching {
                val jsonType = "application/json; charset=utf-8".toMediaType()
                val bodyBytes = LanPeerCallProtocol.encodeSignal(env).toByteArray(Charsets.UTF_8)
                val req = signedBuilder(
                    url = "http://$host:$port/peer/call",
                    method = "POST",
                    path = "/peer/call",
                    body = bodyBytes,
                ).post(bodyBytes.toRequestBody(jsonType))
                    .build()
                lanHttpClient.newCall(req).execute().use { }
            }
        }
    }

    private fun handleInbound(sock: Socket) {
        sock.use { s ->
            s.soTimeout = 4_000
            val peerIp = s.inetAddress?.hostAddress.orEmpty()
            if (!LanPeerCallProtocol.isAllowedLanAddress(peerIp)) return
            val ins = BufferedInputStream(s.getInputStream())
            val reqLine = readAsciiLine(ins) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')
            val headers = HashMap<String, String>()
            while (true) {
                val line = runCatching { readAsciiLine(ins) }.getOrElse {
                    writeHttp(s, 400, "Bad Request", """{"error":"header_too_large"}""")
                    return
                } ?: break
                if (line.isEmpty()) break
                if (headers.size >= MAX_HEADERS) {
                    writeHttp(s, 431, "Request Header Fields Too Large", """{"error":"too_many_headers"}""")
                    return
                }
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            if (!headers["origin"].isNullOrBlank()) {
                writeHttp(s, 403, "Forbidden", """{"error":"origin_forbidden"}""")
                return
            }
            val rawHost = headers["host"]?.substringBefore(':')?.trim().orEmpty()
            if (rawHost.isBlank() || (!LanPeerCallProtocol.isAllowedLanAddress(rawHost) && rawHost !in setOf("localhost", "127.0.0.1"))) {
                writeHttp(s, 403, "Forbidden", """{"error":"invalid_host"}""")
                return
            }
            val len = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, LanPeerCallProtocol.MAX_FRAME_BYTES)
            val body = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = ins.read(body, off, len - off)
                if (n <= 0) break
                off += n
            }

            val reqBytes = if (off == body.size) body else body.copyOf(off)
            val psk = pskProvider()
            if (path in setOf("/peer/info", "/peer/call", "/peer/frame")) {
                val tsH = headers[com.houseconsole.core.ha.IntercomPskAuth.HEADER_TS.lowercase()]
                val sigH = headers[com.houseconsole.core.ha.IntercomPskAuth.HEADER_SIG.lowercase()]
                val ok = com.houseconsole.core.ha.IntercomPskAuth.verify(psk = psk, method = method, path = path, body = reqBytes, tsHeader = tsH, sigHeader = sigH)
                if (!ok) { writeHttp(s, 401, "Unauthorized", """{"error":"unauthorized"}"""); return }
                if (!replayGuard.checkAndRecord("$tsH|$sigH")) { writeHttp(s, 401, "Unauthorized", """{"error":"replay_detected"}"""); return }
            }

            when {
                method == "GET" && path == "/peer/info" -> {
                    val reply = kotlinx.serialization.json.buildJsonObject {
                        put("deviceId", kotlinx.serialization.json.JsonPrimitive(selfDeviceId))
                        put("name", kotlinx.serialization.json.JsonPrimitive(selfDisplayName()))
                        put("room", kotlinx.serialization.json.JsonPrimitive(selfRoomName()))
                        put("video", kotlinx.serialization.json.JsonPrimitive(videoCapable))
                    }.toString()
                    writeHttp(s, 200, "OK", reply)
                }
                method == "POST" && path == "/peer/call" -> {
                    val sig = LanPeerCallProtocol.decodeSignal(String(body, 0, off, Charsets.UTF_8))
                    if (sig == null) {
                        writeHttp(s, 400, "Bad Request", """{"error":"invalid_signal"}""")
                        return
                    }
                    when (sig.type) {
                        SignalType.INVITE -> {
                            var rejectedBusy = false
                            _activeCall.update { cur ->
                                if (cur != null) {
                                    rejectedBusy = true
                                    cur
                                } else {
                                    ActiveLanCall(
                                        callId = sig.callId,
                                        peerName = sig.fromName,
                                        peerRoom = sig.fromRoom,
                                        peerHost = peerIp,
                                        peerPort = listenPort,
                                        incoming = true,
                                        videoRequested = sig.videoRequested,
                                        status = "ringing",
                                    )
                                }
                            }
                            if (rejectedBusy) {
                                sendSignalAsync(peerIp, listenPort, SignalType.BUSY, sig.callId, false)
                            }
                        }
                        SignalType.ACCEPT -> {
                            var matchedCall = false
                            val peerPort = ringAllTargets.firstOrNull { it.host == peerIp }?.port ?: _peers.value.firstOrNull { it.host == peerIp }?.port ?: listenPort
                            _activeCall.update { cur ->
                                val ringAllowed = cur != null && cur.peerHost.isBlank() && ringAllTargets.any { it.host == peerIp }
                                if (cur != null && cur.callId == sig.callId && (cur.peerHost == peerIp || ringAllowed)) {
                                    matchedCall = true
                                    cur.copy(
                                        peerName = sig.fromName.ifBlank { cur.peerName },
                                        peerRoom = sig.fromRoom.ifBlank { cur.peerRoom },
                                        peerHost = peerIp,
                                        peerPort = peerPort,
                                        status = "active",
                                    )
                                } else cur
                            }
                            if (matchedCall) {
                                cancelOtherRingAllPeers(sig.callId, answeredHost = peerIp)
                            }
                        }
                        SignalType.DECLINE, SignalType.BUSY, SignalType.HANGUP -> {
                            var cleared = false
                            if (sig.type != SignalType.HANGUP && _activeCall.value?.peerHost.isNullOrBlank() && ringAllTargets.isNotEmpty()) {
                                ringAllTargets.removeAll { it.host == peerIp }
                                if (ringAllTargets.isEmpty()) {
                                    _activeCall.update { cur -> if (cur?.callId == sig.callId) { cleared = true; null } else cur }
                                }
                            } else {
                                _activeCall.update { cur ->
                                    if (cur?.callId == sig.callId && (cur.peerHost.isBlank() || cur.peerHost == peerIp)) {
                                        cleared = true
                                        null
                                    } else cur
                                }
                            }
                            if (cleared) {
                                if (sig.type == SignalType.HANGUP) cancelOtherRingAllPeers(sig.callId, answeredHost = null)
                                _remoteFrame.value = null
                            }
                        }
                    }
                    writeHttp(s, 200, "OK", """{"ok":true}""")
                }
                method == "POST" && path == "/peer/frame" -> {
                    val callId = headers["x-call-id"].orEmpty()
                    val enc = headers[com.houseconsole.core.ha.IntercomPskAuth.HEADER_ENC.lowercase()].orEmpty()
                    if (enc != com.houseconsole.core.ha.IntercomPskAuth.ENC_GCM_V1) {
                        writeHttp(s, 400, "Bad Request", """{"error":"encryption_required"}""")
                        return
                    }
                    val psk = pskProvider()?.takeIf { it.isNotBlank() }
                    val rawFrame = if (off > 0) body.copyOf(off) else ByteArray(0)
                    val decrypted = if (psk != null && callId.isNotBlank()) {
                        com.houseconsole.core.ha.IntercomPskAuth.decryptFrame(psk, callId, rawFrame)
                    } else null
                    if (decrypted == null) {
                        writeHttp(s, 400, "Bad Request", """{"error":"decrypt_failed"}""")
                        return
                    }
                    val cur = _activeCall.value
                    if (cur != null && cur.callId == callId && cur.status == "active" && cur.peerHost == peerIp) {
                        _remoteFrame.value = decrypted
                    }
                    writeHttp(s, 200, "OK", """{"ok":true}""")
                }
                else -> writeHttp(s, 404, "Not Found", """{"error":"not_found"}""")
            }
        }
    }

    private fun signedBuilder(url: String, method: String, path: String, body: ByteArray): Request.Builder {
        val builder = Request.Builder().url(url)
        val psk = pskProvider()?.takeIf { it.isNotBlank() } ?: return builder
        val ts = System.currentTimeMillis()
        val sig = com.houseconsole.core.ha.IntercomPskAuth.sign(psk, method, path, body, ts)
        return builder
            .header(com.houseconsole.core.ha.IntercomPskAuth.HEADER_TS, ts.toString())
            .header(com.houseconsole.core.ha.IntercomPskAuth.HEADER_SIG, sig)
    }

    private fun readAsciiLine(ins: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = ins.read()
            if (ch == -1) return if (sb.isEmpty()) null else sb.toString()
            if (ch == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length >= 4096) throw IllegalArgumentException("Header line too long")
            sb.append(ch.toChar())
        }
    }

    private fun writeHttp(sock: Socket, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = sock.getOutputStream()
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }

    private fun registerNsd(port: Int) {
        val mgr = nsd ?: return
        if (!Endpoints.isOnLocalNetworkTransport(appContext) || !Endpoints.hasLocalNetworkPermission(appContext)) return
        val info = NsdServiceInfo().apply {
            serviceName = "HouseConsole-${selfDeviceId.take(6)}"
            serviceType = LanPeerCallProtocol.NSD_SERVICE_TYPE
            this.port = port
            setAttribute("id", selfDeviceId)
            setAttribute("name", selfDisplayName().take(32))
            setAttribute("room", selfRoomName().take(32))
            setAttribute("video", if (videoCapable) "1" else "0")
        }
        val rl = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        regListener = rl
        runCatching { mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, rl) }
    }

    private fun startDiscovery() {
        val mgr = nsd ?: return
        if (!Endpoints.isOnLocalNetworkTransport(appContext) || !Endpoints.hasLocalNetworkPermission(appContext)) return
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val nm = serviceInfo.serviceName ?: return
                _peers.update { prev -> prev.filterNot { nm.contains(it.deviceId.take(6)) } }
            }
            @Suppress("DEPRECATION")
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!serviceInfo.serviceType.contains("_houseconsole", ignoreCase = true)) return
                val next = synchronized(resolveLock) {
                    if (resolving) { if (resolveQueue.size < 32) resolveQueue.addLast(serviceInfo); return }
                    resolving = true; serviceInfo
                }
                resolvePeer(mgr, next)
            }
        }
        discListener = dl
        runCatching { mgr.discoverServices(LanPeerCallProtocol.NSD_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, dl) }
    }

    private fun finishPeerResolve(mgr: NsdManager) {
        val next = synchronized(resolveLock) {
            val item = resolveQueue.removeFirstOrNull()
            if (item == null) resolving = false
            item
        }
        if (next != null) resolvePeer(mgr, next)
    }

    @Suppress("DEPRECATION")
    private fun resolvePeer(mgr: NsdManager, infoIn: NsdServiceInfo) {
        val ok = runCatching {
            mgr.resolveService(
                infoIn,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { finishPeerResolve(mgr) }
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = info.host?.hostAddress
                        val id = info.attributes["id"]?.decodeToString() ?: info.serviceName
                        if (host != null && id != null && id != selfDeviceId && LanPeerCallProtocol.isAllowedLanAddress(host)) {
                            val peer = LanPeer(
                                deviceId = id,
                                displayName = info.attributes["name"]?.decodeToString().orEmpty().ifBlank { "Wall Tablet" },
                                roomName = info.attributes["room"]?.decodeToString().orEmpty(),
                                host = host,
                                port = info.port,
                                videoCapable = info.attributes["video"]?.decodeToString() == "1",
                                lastSeenMs = System.currentTimeMillis(),
                            )
                            _peers.update { prev -> prev.filterNot { it.deviceId == id } + peer }
                        }
                        finishPeerResolve(mgr)
                    }
                },
            )
        }.isSuccess
        if (!ok) finishPeerResolve(mgr)
    }

    private fun stopNsd() {
        val mgr = nsd ?: return
        regListener?.let { runCatching { mgr.unregisterService(it) } }
        discListener?.let { runCatching { mgr.stopServiceDiscovery(it) } }
        regListener = null
        discListener = null
    }

    private fun detectLanIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList()
            ?.filter { it.isUp && !it.isLoopback }
            ?.flatMap { it.inetAddresses.toList() }
            ?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { LanPeerCallProtocol.isAllowedLanAddress(it.hostAddress.orEmpty()) }
            ?.hostAddress
    }.getOrNull()

    companion object {
        private const val TAG = "LanPeerIntercom"
        private const val MAX_HEADERS = 64
    }
}

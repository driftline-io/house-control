package com.houseconsole.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.houseconsole.app.core.AudioSyncPlanner
import com.houseconsole.app.core.ClockDriftFilter
import com.houseconsole.app.core.LanPeerCallProtocol
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.VoiceDuckController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

@Serializable
data class AudioEndpointState(
    val running: Boolean = false,
    val status: String = "idle", // "idle" | "scheduled" | "playing" | "paused" | "error"
    val label: String = "",
    val volume: Float = 0.8f,
    val boundAddress: String = "",
    val port: Int = TabletAudioEndpoint.DEFAULT_PORT,
    val lastError: String? = null,
)

/**
 * #2 Synchronized Wall-Tablet Audio Receiver:
 * Opt-in LAN-only, bearer-token-protected HTTP receiver letting Home Assistant or sibling tablets
 * play synchronized HTTP/HTTPS audio streams right on the tablet speakers (`startAtEpochMs` delay).
 */
class TabletAudioEndpoint(
    private val context: Context,
    private val secrets: Secrets,
    private val scope: CoroutineScope,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val clockDrift = ClockDriftFilter()
    private val duckController = VoiceDuckController()
    private val _state = MutableStateFlow(AudioEndpointState())
    val state: StateFlow<AudioEndpointState> = _state.asStateFlow()

    fun currentClockOffsetMs(): Long = clockDrift.currentOffsetMs()

    fun recordClockSync(t0: Long, t1: Long, t2: Long, t3: Long): Long =
        clockDrift.recordExchange(t0, t1, t2, t3)

    fun applyVoiceDuck(duck: Boolean) {
        val cur = _state.value.volume
        val next = if (duck) duckController.acquireDuck(cur) else duckController.releaseDuck(cur)
        runCatching { player?.setVolume(next, next) }
        _state.value = _state.value.copy(volume = next)
    }

    @Volatile
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var scheduledPlayJob: Job? = null
    private val playerLock = Any()
    private var player: MediaPlayer? = null

    fun ensureBearerToken(): String {
        val existing = secrets.get(SECRET_TOKEN_KEY)?.takeIf { it.length >= 24 }
        if (existing != null) return existing
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).also {
            secrets.put(SECRET_TOKEN_KEY, it)
        }
    }

    fun rotateToken(): String {
        secrets.delete(SECRET_TOKEN_KEY)
        return ensureBearerToken()
    }

    fun start(port: Int = DEFAULT_PORT) {
        if (acceptJob?.isActive == true) return
        val bindIp = detectLanIpv4() ?: "127.0.0.1"
        val token = ensureBearerToken()
        acceptJob = scope.launch(Dispatchers.IO) {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket(port, 8, InetAddress.getByName(bindIp))
                serverSocket = ss
                _state.value = _state.value.copy(running = true, boundAddress = bindIp, port = port, lastError = null)
                supervisorScope {
                    while (isActive && !ss.isClosed) {
                        val sock = runCatching { ss.accept() }.getOrNull() ?: break
                        launch(Dispatchers.IO) {
                            try {
                                handleClient(sock, token)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(TAG, "Audio endpoint stopped: ${t.message}")
                _state.value = _state.value.copy(running = false, lastError = t.message)
            } finally {
                runCatching { ss?.close() }
                if (serverSocket === ss) serverSocket = null
                stopInternal()
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        scheduledPlayJob?.cancel()
        scheduledPlayJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        stopInternal()
        _state.value = AudioEndpointState(running = false, volume = _state.value.volume)
    }

    private fun handleClient(sock: Socket, token: String) {
        sock.use { s ->
            s.soTimeout = 4_000
            val peer = s.inetAddress?.hostAddress.orEmpty()
            if (!LanPeerCallProtocol.isAllowedLanAddress(peer)) {
                writeHttp(s, 403, "Forbidden", """{"error":"peer_not_allowed"}""")
                return
            }
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val reqLine = reader.readLine() ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')

            val headers = HashMap<String, String>()
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val auth = headers["authorization"].orEmpty()
            val bearer = if (auth.startsWith("Bearer ", ignoreCase = true)) auth.substring(7).trim() else ""
            if (!LanPeerCallProtocol.constantTimeEquals(bearer, ensureBearerToken())) {
                writeHttp(s, 401, "Unauthorized", """{"error":"invalid_token"}""")
                return
            }
            val contentLen = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 8192)
            val bodyBuf = CharArray(contentLen)
            var read = 0
            while (read < contentLen) {
                val n = reader.read(bodyBuf, read, contentLen - read)
                if (n <= 0) break
                read += n
            }
            val body = String(bodyBuf, 0, read)

            when {
                method == "GET" && path == "/audio/state" -> {
                    writeHttp(s, 200, "OK", json.encodeToString(_state.value))
                }
                method == "POST" && path == "/audio/play" -> {
                    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    val url = obj?.get("url")?.jsonPrimitive?.content.orEmpty()
                    if (!AudioSyncPlanner.isAllowedAudioStreamUrl(url)) {
                        writeHttp(s, 400, "Bad Request", """{"error":"disallowed_stream_url"}""")
                        return
                    }
                    val startAt = obj?.get("startAtEpochMs")?.jsonPrimitive?.longOrNull
                    val vol = obj?.get("volume")?.jsonPrimitive?.doubleOrNull?.toFloat()?.coerceIn(0f, 1f) ?: _state.value.volume
                    val label = obj?.get("label")?.jsonPrimitive?.content.orEmpty().take(60)
                    schedulePlay(url, startAt, vol, label)
                    writeHttp(s, 202, "Accepted", json.encodeToString(_state.value))
                }
                method == "POST" && path == "/audio/pause" -> {
                    synchronized(playerLock) { runCatching { player?.pause() } }
                    _state.value = _state.value.copy(status = "paused")
                    writeHttp(s, 200, "OK", json.encodeToString(_state.value))
                }
                method == "POST" && path == "/audio/stop" -> {
                    stopInternal()
                    writeHttp(s, 200, "OK", json.encodeToString(_state.value))
                }
                method == "POST" && path == "/audio/volume" -> {
                    val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    val vol = obj?.get("volume")?.jsonPrimitive?.doubleOrNull?.toFloat()?.coerceIn(0f, 1f)
                    if (vol != null) {
                        synchronized(playerLock) { runCatching { player?.setVolume(vol, vol) } }
                        _state.value = _state.value.copy(volume = vol)
                    }
                    writeHttp(s, 200, "OK", json.encodeToString(_state.value))
                }
                else -> writeHttp(s, 404, "Not Found", """{"error":"not_found"}""")
            }
        }
    }

    private fun schedulePlay(url: String, startAtEpochMs: Long?, volume: Float, label: String) {
        scheduledPlayJob?.cancel()
        val delayMs = AudioSyncPlanner.computeStartDelayMs(startAtEpochMs, System.currentTimeMillis())
        _state.value = _state.value.copy(
            status = if (delayMs > 0) "scheduled" else "playing",
            label = label.ifBlank { "Stream" },
            volume = volume,
            lastError = null,
        )
        scheduledPlayJob = scope.launch(Dispatchers.IO) {
            if (delayMs > 0) delay(delayMs)
            var created: MediaPlayer? = null
            try {
                val mp = MediaPlayer()
                created = mp
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                mp.setVolume(volume, volume)
                mp.setDataSource(url)
                mp.setOnCompletionListener {
                    _state.value = _state.value.copy(status = "idle")
                }
                mp.setOnErrorListener { _, what, extra ->
                    _state.value = _state.value.copy(status = "error", lastError = "Player error ($what/$extra)")
                    true
                }
                mp.prepare()
                synchronized(playerLock) {
                    runCatching { player?.release() }
                    player = mp
                    created = null
                }
                mp.start()
                _state.value = _state.value.copy(status = "playing", lastError = null)
            } catch (ce: CancellationException) {
                runCatching { created?.release() }
                throw ce
            } catch (err: Throwable) {
                runCatching { created?.release() }
                _state.value = _state.value.copy(status = "error", lastError = err.message)
            }
        }
    }

    private fun stopInternal() {
        synchronized(playerLock) {
            runCatching {
                player?.stop()
                player?.release()
            }
            player = null
        }
        _state.value = _state.value.copy(status = "idle")
    }

    private fun writeHttp(sock: Socket, code: Int, reason: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val out = sock.getOutputStream()
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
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
        const val DEFAULT_PORT = 7424
        private const val SECRET_TOKEN_KEY = "tablet_audio_endpoint_token"
        private const val TAG = "TabletAudioEndpoint"
    }
}

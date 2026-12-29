package com.houseconsole.tv.core

import com.houseconsole.core.ha.TvPairingEnvelopeCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyPair
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

data class TvPairingSubmission(
    val homeName: String,
    val localUrl: String,
    val remoteUrl: String,
    val token: String,
)

data class TvPairingSession(
    val running: Boolean = false,
    val lanIp: String = "",
    val port: Int = 0,
    val pin: String = "",
    val nonce: String = "",
    val statusMessage: String? = null,
) {
    val pairUrl: String
        get() = if (running && lanIp.isNotBlank() && port > 0) "http://$lanIp:$port/#pair=$nonce" else ""
    val shortUrl: String
        get() = if (running && lanIp.isNotBlank() && port > 0) "http://$lanIp:$port" else ""
}

/**
 * Ephemeral LAN-only HTTP pairing server so Google TV / Android TV users can scan a QR code
 * from their phone and paste their Home Assistant URL + Long-Lived Access Token without typing
 * a 180-character token on a TV remote.
 *
 * Security controls:
 * - Only runs while the TV Setup screen is open and shuts down immediately after pairing.
 * - Requires both a 128-bit URL nonce AND the 6-digit PIN displayed on the TV (constant-time comparison).
 * - Rotates PIN & nonce automatically after 5 failed attempts.
 * - Rejects non-RFC1918 / non-loopback peer addresses when possible.
 */
class TvPairingServer(
    private val scope: CoroutineScope,
    private val allowBrowserCleartextFallback: Boolean = false,
    private val onValidateAndSave: suspend (TvPairingSubmission) -> Result<String>,
) {
    private val rng = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }
    private val _session = MutableStateFlow(TvPairingSession())
    val session: StateFlow<TvPairingSession> = _session.asStateFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var sessionKeyPair: KeyPair? = null
    private var acceptJob: Job? = null
    private val failedAttempts = AtomicInteger(0)
    @Volatile private var lockedUntilMs = 0L
    @Volatile private var expiresAtMs = 0L
    private val connectionSemaphore = Semaphore(MAX_CONCURRENT_CONNECTIONS)

    fun start() {
        if (acceptJob?.isActive == true) return
        val ip = detectLanIpv4()
        val pin = generatePin()
        val nonce = generateNonce()
        sessionKeyPair = TvPairingEnvelopeCrypto.generateKeyPair()
        failedAttempts.set(0)
        lockedUntilMs = 0L
        expiresAtMs = System.currentTimeMillis() + SESSION_TTL_MS

        acceptJob = scope.launch(Dispatchers.IO) {
            val bindAddr = runCatching { InetAddress.getByName(ip) }.getOrNull() ?: return@launch
            val sock = runCatching { ServerSocket(0, 8, bindAddr) }.getOrNull() ?: return@launch
            serverSocket = sock
            _session.value = TvPairingSession(
                running = true,
                lanIp = ip,
                port = sock.localPort,
                pin = pin,
                nonce = nonce,
            )
            try {
                while (isActive && !sock.isClosed) {
                    val client = runCatching { sock.accept() }.getOrNull() ?: break
                    if (!isAllowedPeer(client.inetAddress) || !connectionSemaphore.tryAcquire()) {
                        runCatching { client.close() }
                        continue
                    }
                    launch(Dispatchers.IO) {
                        try {
                            handleClient(client)
                        } finally {
                            connectionSemaphore.release()
                        }
                    }
                }
            } finally {
                runCatching { sock.close() }
                serverSocket = null
                _session.value = TvPairingSession(running = false)
            }
        }
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        _session.value = TvPairingSession(running = false)
    }

    internal fun verifyCredentials(submittedPin: String, submittedNonce: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val cur = _session.value
        if (!cur.running || cur.pin.isBlank() || cur.nonce.isBlank()) return false
        if (expiresAtMs > 0L && nowMs > expiresAtMs) return false
        val pinMatch = constantTimeEquals(submittedPin.filter { it.isDigit() }, cur.pin)
        val nonceMatch = constantTimeEquals(submittedNonce.trim(), cur.nonce)
        return pinMatch && nonceMatch
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            if (!isAllowedPeer(s.inetAddress)) return
            val input = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()

            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val reqParts = lines.firstOrNull()?.split(' ') ?: return
            if (reqParts.size < 2) return
            val method = reqParts[0].uppercase()
            val fullPath = reqParts[1]
            val path = fullPath.substringBefore('?')
            val query = parseQuery(fullPath.substringAfter('?', ""))

            val headers = lines.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx > 0) line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim() else null
            }.toMap()

            val contentLength = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 16_384)
            val bodyBytes = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
            val cur = _session.value
            if (!isAllowedRequestOrigin(headers, cur)) {
                writeHttp(out, "403 Forbidden", "text/plain; charset=utf-8", "Forbidden".toByteArray())
                return
            }

            when {
                method == "GET" && (path == "/" || path == "/pair") -> {
                    val qNonce = query["pair"].orEmpty().trim()
                    val validQNonce = if (constantTimeEquals(qNonce, cur.nonce)) qNonce else ""
                    val err = if (qNonce.isNotEmpty() && validQNonce.isEmpty()) {
                        "Invalid or expired QR link. Rescan the QR code on your TV."
                    } else null
                    val html = renderPairingHtml(prefillNonce = validQNonce, error = err, success = null)
                    writeHttp(out, "200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                }

                method == "GET" && path == "/pair-pubkey" -> {
                    val kp = sessionKeyPair
                    if (!cur.running || kp == null || System.currentTimeMillis() > expiresAtMs) {
                        writeHttp(out, "403 Forbidden", "application/json; charset=utf-8", """{"error":"session_expired"}""".toByteArray())
                        return
                    }
                    val body = buildJsonObject {
                        put("v", 2)
                        put("pubkey", TvPairingEnvelopeCrypto.encodePublicKey(kp.public))
                        put("nonce", cur.nonce)
                    }.toString()
                    writeHttp(out, "200 OK", "application/json; charset=utf-8", body.toByteArray(Charsets.UTF_8))
                }

                method == "POST" && path == "/pair-v2" -> {
                    val nowMs = System.currentTimeMillis()
                    if (nowMs < lockedUntilMs) {
                        val secs = ((lockedUntilMs - nowMs) + 999L) / 1000L
                        writeHttp(out, "429 Too Many Requests", "application/json; charset=utf-8", """{"error":"locked","retry_after_sec":$secs}""".toByteArray())
                        return
                    }
                    val req = runCatching { json.parseToJsonElement(String(bodyBytes, Charsets.UTF_8)).jsonObject }.getOrNull()
                    val clientPub = (req?.get("client_pub") as? JsonPrimitive)?.content.orEmpty().trim()
                    val pin = (req?.get("pin") as? JsonPrimitive)?.content.orEmpty().trim()
                    val nonce = (req?.get("nonce") as? JsonPrimitive)?.content.orEmpty().trim()
                    val env = (req?.get("envelope") as? JsonPrimitive)?.content.orEmpty().trim()
                    val kp = sessionKeyPair
                    if (kp == null || clientPub.isBlank() || env.isBlank() || !verifyCredentials(pin, nonce, nowMs)) {
                        handlePairFailure(cur, nowMs)
                        writeHttp(out, "403 Forbidden", "application/json; charset=utf-8", """{"error":"invalid_credentials"}""".toByteArray())
                        return
                    }
                    val serverPub = TvPairingEnvelopeCrypto.encodePublicKey(kp.public)
                    val key = runCatching {
                        TvPairingEnvelopeCrypto.deriveKey(kp.private, clientPub, pin, nonce, serverPub, clientPub)
                    }.getOrNull()
                    val decrypted = key?.let { TvPairingEnvelopeCrypto.decrypt(env, it, "tv-pair-v2:$nonce") }
                    val payload = decrypted?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                    if (payload == null) {
                        handlePairFailure(cur, nowMs)
                        writeHttp(out, "403 Forbidden", "application/json; charset=utf-8", """{"error":"decrypt_failed"}""".toByteArray())
                        return
                    }
                    failedAttempts.set(0)
                    val result = onValidateAndSave(
                        TvPairingSubmission(
                            homeName = (payload["home_name"] as? JsonPrimitive)?.content.orEmpty().trim(),
                            localUrl = (payload["local_url"] as? JsonPrimitive)?.content.orEmpty().trim(),
                            remoteUrl = (payload["remote_url"] as? JsonPrimitive)?.content.orEmpty().trim(),
                            token = (payload["token"] as? JsonPrimitive)?.content.orEmpty().trim(),
                        ),
                    )
                    if (result.isSuccess) {
                        val connectedHome = result.getOrDefault("Home Assistant")
                        val reply = buildJsonObject { put("ok", true); put("home", connectedHome) }.toString()
                        writeHttp(out, "200 OK", "application/json; charset=utf-8", reply.toByteArray(Charsets.UTF_8))
                        stop()
                    } else {
                        val msg = result.exceptionOrNull()?.message ?: "Could not verify Home Assistant connection."
                        val reply = buildJsonObject { put("ok", false); put("error", msg) }.toString()
                        writeHttp(out, "400 Bad Request", "application/json; charset=utf-8", reply.toByteArray(Charsets.UTF_8))
                    }
                }

                method == "POST" && path == "/pair" -> {
                    if (!s.inetAddress.isLoopbackAddress && !allowBrowserCleartextFallback) {
                        val html = renderPairingHtml(
                            prefillNonce = "",
                            error = "Encrypted pairing (/pair-v2) is required over the LAN. Use the House Control mobile app to pair securely.",
                            success = null,
                        )
                        writeHttp(out, "426 Upgrade Required", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                        return
                    }
                    val nowMs = System.currentTimeMillis()
                    if (nowMs < lockedUntilMs) {
                        val secs = ((lockedUntilMs - nowMs) + 999L) / 1000L
                        val html = renderPairingHtml(
                            prefillNonce = "",
                            error = "Too many invalid attempts. Wait ${secs}s and rescan the QR code on your TV.",
                            success = null,
                        )
                        writeHttp(out, "429 Too Many Requests", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                        return
                    }

                    val form = parseQuery(String(bodyBytes, Charsets.UTF_8))
                    val pin = form["pin"].orEmpty().trim()
                    val nonce = form["nonce"].orEmpty().trim()
                    val homeName = form["home_name"].orEmpty().trim()
                    val localUrl = form["local_url"].orEmpty().trim()
                    val remoteUrl = form["remote_url"].orEmpty().trim()
                    val token = form["token"].orEmpty().trim()

                    if (!verifyCredentials(pin, nonce)) {
                        handlePairFailure(cur, nowMs)
                        val html = renderPairingHtml(
                            prefillNonce = "",
                            error = "Invalid pairing PIN or expired QR session. Rescan the QR code shown on your TV.",
                            success = null,
                        )
                        writeHttp(out, "403 Forbidden", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                        return
                    }

                    failedAttempts.set(0)
                    val result = onValidateAndSave(
                        TvPairingSubmission(
                            homeName = homeName,
                            localUrl = localUrl,
                            remoteUrl = remoteUrl,
                            token = token,
                        ),
                    )
                    if (result.isSuccess) {
                        val connectedHome = result.getOrDefault("Home Assistant")
                        val html = renderPairingHtml(
                            prefillNonce = "",
                            error = null,
                            success = "Connected to $connectedHome! You can close this page — your TV is launching House Control.",
                        )
                        writeHttp(out, "200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                        stop()
                    } else {
                        val msg = result.exceptionOrNull()?.message ?: "Could not verify Home Assistant connection."
                        val html = renderPairingHtml(
                            prefillNonce = nonce.takeIf { constantTimeEquals(it, cur.nonce) }.orEmpty(),
                            error = msg,
                            success = null,
                        )
                        writeHttp(out, "400 Bad Request", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                    }
                }

                else -> {
                    writeHttp(out, "404 Not Found", "text/plain; charset=utf-8", "Not found".toByteArray())
                }
            }
        }
    }

    private fun handlePairFailure(cur: TvPairingSession, nowMs: Long) {
        val fails = failedAttempts.incrementAndGet()
        if (fails >= MAX_ATTEMPTS) {
            failedAttempts.set(0)
            lockedUntilMs = nowMs + LOCKOUT_MS
            sessionKeyPair = TvPairingEnvelopeCrypto.generateKeyPair()
            _session.value = cur.copy(
                pin = generatePin(),
                nonce = generateNonce(),
                statusMessage = "PIN rotated & locked for ${LOCKOUT_MS / 1000}s after too many invalid attempts",
            )
        }
    }

    private fun generatePin(): String = "%06d".format(rng.nextInt(1_000_000))

    private fun generateNonce(): String {
        val b = ByteArray(16)
        rng.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun writeHttp(out: OutputStream, status: String, contentType: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val buf = ArrayList<Byte>(512)
        while (buf.size < 8192) {
            val b = input.read()
            if (b == -1) return null
            buf.add(b.toByte())
            val n = buf.size
            if (n >= 4 && buf[n - 4] == 13.toByte() && buf[n - 3] == 10.toByte() && buf[n - 2] == 13.toByte() && buf[n - 1] == 10.toByte()) {
                return buf.toByteArray()
            }
        }
        return null
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(out, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun renderPairingHtml(prefillNonce: String, error: String?, success: String?): String = buildString {
        append(
            """<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Pair House Control TV</title>
<style>
*{box-sizing:border-box}body{margin:0;padding:24px;font-family:-apple-system,BlinkMacSystemFont,Segoe UI,Roboto,sans-serif;background:#070a10;color:#f1f5f9;display:flex;justify-content:center;align-items:center;min-height:100vh}
.card{width:100%;max-width:440px;background:#111827;border:1px solid #1f2937;border-radius:20px;padding:26px;box-shadow:0 24px 60px rgba(0,0,0,.5)}
h1{margin:0 0 6px;font-size:22px;font-weight:700}p.sub{margin:0 0 20px;color:#9D9B95;font-size:14px;line-height:1.45}
label{display:block;font-size:12px;font-weight:600;color:#C5C8CE;margin:14px 0 6px;letter-spacing:.4px;text-transform:uppercase}
input{width:100%;padding:12px 14px;border-radius:12px;border:1px solid #383B42;background:#0b1220;color:#fff;font-size:15px}
input:focus{outline:none;border-color:#4DB6F2}
button{width:100%;margin-top:20px;padding:14px;border:none;border-radius:12px;background:#4DB6F2;color:#04101c;font-size:16px;font-weight:700;cursor:pointer}
.err{background:#3f1219;border:1px solid #F25F58;color:#fecaca;padding:12px 14px;border-radius:12px;font-size:14px;margin-bottom:16px}
.ok{background:#0b2e22;border:1px solid #2FD494;color:#bbf7d0;padding:16px;border-radius:12px;font-size:15px;line-height:1.5}
</style></head><body><div class="card"><h1>House Control TV</h1><p class="sub">Sign in your Google TV / Android TV over your local network. Credentials go straight to your TV.</p>""",
        )
        if (!success.isNullOrBlank()) {
            append("""<div class="ok">${escapeHtml(success)}</div>""")
        } else {
            if (!error.isNullOrBlank()) {
                append("""<div class="err">${escapeHtml(error)}</div>""")
            }
            val nonceField = if (prefillNonce.isNotBlank()) {
                """<input type="hidden" name="nonce" id="nonce" value="${escapeHtml(prefillNonce)}">"""
            } else {
                """<label>QR Pairing Token (scan TV QR code to auto-fill)</label><input name="nonce" id="nonce" placeholder="32-char hex token from QR URL" required>"""
            }
            append(
                """<form method="post" action="/pair">
$nonceField
<label>TV Pairing PIN (6 digits)</label><input name="pin" inputmode="numeric" maxlength="6" placeholder="123456" required>
<label>Local Home Assistant URL</label><input name="local_url" placeholder="http://homeassistant.local:8123" required>
<label>Remote URL (optional, HTTPS)</label><input name="remote_url" placeholder="https://ha.example.com">
<label>Long-Lived Access Token</label><input name="token" type="password" placeholder="Paste token from HA Profile → Security" required>
<label>Home Name (optional)</label><input name="home_name" placeholder="Oakridge House">
<button type="submit">Connect TV</button></form>
<script>(function(){var h=(location.hash||'').replace(/^#/,'');var m=/(?:^|&)pair=([0-9a-f]{16,64})/i.exec(h);if(m){var el=document.getElementById('nonce');if(el&&!el.value){el.value=m[1];}}})();</script>""",
            )
        }
        append("</div></body></html>")
    }

    companion object {
        private const val MAX_ATTEMPTS = 5
        private const val MAX_CONCURRENT_CONNECTIONS = 8
        private const val LOCKOUT_MS = 30_000L
        private const val SESSION_TTL_MS = 5 * 60_000L

        internal fun isAllowedPeer(addr: InetAddress?): Boolean {
            if (addr == null) return false
            if (addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
            if (addr is Inet6Address) {
                val b = addr.address
                if (b.isNotEmpty() && (b[0].toInt() and 0xFE) == 0xFC) return true // fc00::/7 ULA
            }
            return false
        }

        internal fun isAllowedRequestOrigin(headers: Map<String, String>, session: TvPairingSession): Boolean {
            if (!session.running || session.port <= 0) return true
            val host = headers["host"]?.trim()?.lowercase()
            val expectedHosts = buildSet {
                if (session.lanIp.isNotBlank()) add("${session.lanIp.lowercase()}:${session.port}")
                add("127.0.0.1:${session.port}")
                add("localhost:${session.port}")
            }
            if (host == null || host !in expectedHosts) return false
            val origin = headers["origin"]?.trim()?.lowercase()
            if (origin != null && expectedHosts.none { origin == "http://$it" }) return false
            return true
        }

        internal fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            return MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
        }

        internal fun escapeHtml(s: String): String = buildString(s.length) {
            for (c in s) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&#39;")
                    else -> append(c)
                }
            }
        }

        internal fun parseQuery(qs: String): Map<String, String> {
            if (qs.isBlank()) return emptyMap()
            return qs.split('&').mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrNull() ?: return@mapNotNull null
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrNull().orEmpty()
                k to v
            }.toMap()
        }

        fun detectLanIpv4(): String {
            val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }.getOrDefault(emptyList())
            var fallback = ""
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (addr.isSiteLocalAddress) return ip
                        if (fallback.isBlank()) fallback = ip
                    }
                }
            }
            return fallback.ifBlank { "127.0.0.1" }
        }
    }
}

package com.houseconsole.app.ha

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.Endpoints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Discovered Home Assistant instance announced via mDNS / Bonjour (`_home-assistant._tcp.`). */
data class DiscoveredHaServer(
    val serviceName: String,
    val host: String,
    val port: Int,
    val localUrl: String,
    val version: String = "",
)

/**
 * Discovers Home Assistant servers on the local Wi-Fi / LAN using Android's built-in `NsdManager`.
 */
class HaMdnsDiscovery(context: Context) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val _servers = MutableStateFlow<List<DiscoveredHaServer>>(emptyList())
    val servers: StateFlow<List<DiscoveredHaServer>> = _servers.asStateFlow()

    @Volatile private var listener: NsdManager.DiscoveryListener? = null
    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    @Synchronized
    fun start() {
        val mgr = nsd ?: return
        if (listener != null) return
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { stop() }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { listener = null }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val lostName = serviceInfo.serviceName ?: return
                _servers.value = _servers.value.filterNot { it.serviceName == lostName }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (_servers.value.size >= 64) return
                if (!serviceInfo.serviceType.contains("_home-assistant", ignoreCase = true)) return
                enqueueResolve(mgr, serviceInfo)
            }
        }
        listener = dl
        runCatching { mgr.discoverServices("_home-assistant._tcp.", NsdManager.PROTOCOL_DNS_SD, dl) }
            .onFailure { listener = null }
    }

    private fun enqueueResolve(mgr: NsdManager, info: NsdServiceInfo) {
        val next = synchronized(resolveLock) {
            if (resolving) { if (resolveQueue.size < 64) resolveQueue.addLast(info); return }
            resolving = true; info
        }
        resolveService(mgr, next)
    }

    private fun finishResolve(mgr: NsdManager) {
        val next = synchronized(resolveLock) {
            val item = resolveQueue.removeFirstOrNull()
            if (item == null) resolving = false
            item
        }
        if (next != null) resolveService(mgr, next)
    }

    @Suppress("DEPRECATION")
    private fun resolveService(mgr: NsdManager, info: NsdServiceInfo) {
        val ok = runCatching {
            mgr.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { finishResolve(mgr) }
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val hostAddr = if (Build.VERSION.SDK_INT >= 34) {
                            resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                                ?: resolved.hostAddresses.firstOrNull()?.hostAddress
                                ?: resolved.host?.hostAddress
                        } else {
                            resolved.host?.hostAddress
                        }?.trim()?.takeIf { it.isNotEmpty() }
                        if (hostAddr != null) {
                            val port = resolved.port.takeIf { it in 1..65535 } ?: 8123
                            val attrs = resolved.attributes
                            val internalRaw = attrs["internal_url"]?.decodeToString()?.trim().orEmpty()
                            val baseRaw = attrs["base_url"]?.decodeToString()?.trim().orEmpty()
                            val verRaw = attrs["version"]?.decodeToString()?.trim().orEmpty()
                            val fallbackUrl = if (":" in hostAddr) "http://[$hostAddr]:$port" else "http://$hostAddr:$port"
                            val candidateUrl = when {
                                internalRaw.isNotBlank() && Endpoints.isLocalAddress(internalRaw) -> AppConfig.normalizeUrl(internalRaw)
                                baseRaw.isNotBlank() && Endpoints.isLocalAddress(baseRaw) -> AppConfig.normalizeUrl(baseRaw)
                                Endpoints.isLocalAddress(fallbackUrl) -> fallbackUrl
                                else -> ""
                            }
                            if (candidateUrl.isNotBlank()) {
                                val entry = DiscoveredHaServer(resolved.serviceName?.trim()?.ifBlank { "Home Assistant" } ?: "Home Assistant", hostAddr, port, candidateUrl, verRaw)
                                _servers.value = (_servers.value.filterNot { it.localUrl == candidateUrl } + entry).take(64).sortedBy { it.serviceName.lowercase() }
                            }
                        }
                        finishResolve(mgr)
                    }
                },
            )
        }.isSuccess
        if (!ok) finishResolve(mgr)
    }

    @Synchronized
    fun stop() {
        val mgr = nsd ?: return
        val dl = listener ?: return
        listener = null
        synchronized(resolveLock) { resolveQueue.clear(); resolving = false }
        runCatching { mgr.stopServiceDiscovery(dl) }
    }
}

/**
 * Authenticated, single-use, time-bounded (90 s) LAN QR / PIN credential transfer so an admin can
 * set up a second phone or wall tablet in 3 seconds without typing URLs or tokens.
 *
 * Security invariants:
 * - Only accepts private LAN IPv4/IPv6 peer addresses (`Endpoints.isLocalAddress`).
 * - Secret 6-digit confirmation PIN is NEVER included in the QR/URI (`housepair://<ip>:<port>/<salt>`).
 * - Bundle is encrypted with AES-256-GCM using PBKDF2-HMAC-SHA256 (120,000 iterations) over `(pin, salt)`.
 * - Single-use flag (`consumed`) terminates the server socket immediately upon successful transfer.
 */
object LanPairingManager {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val PBKDF2_ITERS = 120_000
    private const val SESSION_TTL_MS = 90_000L
    private const val MAX_PAKE_ATTEMPTS = 5

    const val ROLE_ADULT = "adult"
    const val ROLE_KID = "kid"
    const val ROLE_SENIOR = "senior"
    const val ROLE_GUEST = "guest"
    const val ROLE_ADMIN_DEVICE = "admin_device"

    fun roleLabel(role: String): String = when (role) {
        ROLE_KID -> "Kid"
        ROLE_SENIOR -> "Senior"
        ROLE_GUEST -> "Guest"
        ROLE_ADMIN_DEVICE -> "My Device (Admin)"
        else -> "Adult"
    }

    @Serializable
    data class PairingBundle(
        val homeName: String = "",
        val haLocalUrl: String = "",
        val haRemoteUrl: String = "",
        val authMode: String = AppConfig.AUTH_TOKEN,
        val oauthClientId: String = "",
        val llatToken: String? = null,
        val refreshToken: String? = null,
        val enable3d: Boolean = false,
        val houseLocalUrl: String = "",
        val houseRemoteUrl: String = "",
        val homeWifiSsid: String = "",
        val inviteRole: String = ROLE_ADMIN_DEVICE,
        val suggestedUiMode: String = AppConfig.UI_MODE_STANDARD,
        val recommendedKidMode: Boolean = false,
    )

    fun buildInviteBundle(
        cfg: AppConfig,
        role: String,
        llatToken: String? = null,
        refreshToken: String? = null,
    ): PairingBundle {
        val transferToken = role == ROLE_ADMIN_DEVICE
        val uiMode = when (role) {
            ROLE_SENIOR -> AppConfig.UI_MODE_SENIOR
            ROLE_KID, ROLE_GUEST -> AppConfig.UI_MODE_SIMPLE
            else -> AppConfig.UI_MODE_STANDARD
        }
        return PairingBundle(
            homeName = cfg.homeName,
            haLocalUrl = cfg.haLocalUrl,
            haRemoteUrl = cfg.haRemoteUrl,
            authMode = if (transferToken) cfg.authMode else AppConfig.AUTH_OAUTH,
            oauthClientId = cfg.oauthClientId,
            llatToken = if (transferToken) llatToken else null,
            refreshToken = if (transferToken) refreshToken else null,
            enable3d = cfg.enable3d,
            houseLocalUrl = cfg.houseLocalUrl,
            houseRemoteUrl = cfg.houseRemoteUrl,
            homeWifiSsid = cfg.homeWifiSsid,
            inviteRole = role,
            suggestedUiMode = uiMode,
            recommendedKidMode = role == ROLE_KID,
        )
    }

    @Serializable
    data class EncryptedEnvelope(
        val v: Int = 1,
        val salt: String,
        val iv: String,
        val ciphertext: String,
        val serverPub: String = "",
    )

    @Serializable
    private data class PakeChallengeResponse(
        val v: Int = 2,
        val salt: String,
        val serverPub: String,
    )

    @Serializable
    private data class PakeExchangeRequest(
        val clientPub: String,
        val clientProof: String,
    )

    data class ActiveSession(
        val uri: String,
        val pin: String,
        val host: String,
        val port: Int,
        val salt: String,
        val expiresAtMs: Long,
        private val serverSocket: ServerSocket,
        private val job: Job,
    ) {
        fun close() {
            job.cancel()
            runCatching { serverSocket.close() }
        }
    }

    fun startSenderSession(
        scope: CoroutineScope,
        bundle: PairingBundle,
        onCompleted: () -> Unit,
    ): ActiveSession? {
        val lanIp = findLocalLanIpv4() ?: return null
        val rng = SecureRandom()
        val pin = "%06d".format(rng.nextInt(1_000_000))
        val saltBytes = ByteArray(12).also { rng.nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        val serverKp = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), rng)
        }.generateKeyPair()
        val serverPubB64 = Base64.getEncoder().encodeToString(serverKp.public.encoded)
        val challengeJson = json.encodeToString(PakeChallengeResponse(v = 2, salt = salt, serverPub = serverPubB64))

        val server = runCatching { ServerSocket(0) }.getOrNull() ?: return null
        server.soTimeout = 2_000
        val port = server.localPort
        val expiresAt = System.currentTimeMillis() + SESSION_TTL_MS
        val uri = "housepair://$lanIp:$port/$salt"

        val job = scope.launch(Dispatchers.IO) {
            var consumed = false
            var failedAttempts = 0
            try {
                while (isActive && !consumed && failedAttempts < MAX_PAKE_ATTEMPTS && System.currentTimeMillis() < expiresAt) {
                    val client = try {
                        server.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    client.use { sock ->
                        sock.soTimeout = 4_000
                        val peerHost = sock.inetAddress?.hostAddress.orEmpty()
                        val peerUrl = if (":" in peerHost) "http://[$peerHost]" else "http://$peerHost"
                        if (!Endpoints.isLocalAddress(peerUrl)) {
                            writeHttp(sock.getOutputStream(), 403, "Forbidden")
                            return@use
                        }
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val requestLine = reader.readLine().orEmpty().take(2048)
                        val parts = requestLine.split(' ')
                        val method = parts.getOrNull(0).orEmpty()
                        val path = parts.getOrNull(1).orEmpty().substringBefore('?')
                        var contentLen = 0
                        var hdrCount = 0
                        while (true) {
                            val hdr = reader.readLine() ?: break
                            if (hdr.isEmpty()) break
                            if (++hdrCount > 64 || hdr.length > 4096) {
                                writeHttp(sock.getOutputStream(), 400, "Bad request")
                                return@use
                            }
                            if (hdr.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = hdr.substringAfter(':').trim().toIntOrNull()?.coerceIn(0, 16_384) ?: 0
                            }
                        }
                        val challengePath = "/pair/$salt"
                        val exchangePath = "/pair/$salt/exchange"
                        when {
                            method == "GET" && MessageDigest.isEqual(path.toByteArray(), challengePath.toByteArray()) -> {
                                writeHttp(sock.getOutputStream(), 200, challengeJson, contentType = "application/json")
                            }
                            method == "POST" && MessageDigest.isEqual(path.toByteArray(), exchangePath.toByteArray()) -> {
                                if (failedAttempts >= MAX_PAKE_ATTEMPTS) {
                                    writeHttp(sock.getOutputStream(), 429, "Too many attempts")
                                    return@use
                                }
                                val bodyBuf = CharArray(contentLen)
                                var readTotal = 0
                                while (readTotal < contentLen) {
                                    val n = reader.read(bodyBuf, readTotal, contentLen - readTotal)
                                    if (n <= 0) break
                                    readTotal += n
                                }
                                val reqObj = runCatching {
                                    json.decodeFromString<PakeExchangeRequest>(String(bodyBuf, 0, readTotal))
                                }.getOrNull()
                                if (reqObj == null || reqObj.clientPub.isBlank() || reqObj.clientProof.isBlank()) {
                                    writeHttp(sock.getOutputStream(), 400, "Bad request")
                                    return@use
                                }
                                val derived = runCatching {
                                    val keyBytes = derivePakeKey(
                                        ownPrivate = serverKp.private,
                                        peerPublicB64 = reqObj.clientPub,
                                        pin = pin,
                                        salt = salt,
                                        serverPubB64 = serverPubB64,
                                        clientPubB64 = reqObj.clientPub,
                                    )
                                    val expectedProof = computeClientProof(keyBytes, salt)
                                    val providedProof = runCatching { Base64.getDecoder().decode(reqObj.clientProof) }.getOrNull()
                                    if (providedProof == null || !MessageDigest.isEqual(expectedProof, providedProof)) {
                                        null
                                    } else {
                                        keyBytes
                                    }
                                }.getOrNull()
                                if (derived == null) {
                                    failedAttempts++
                                    val status = if (failedAttempts >= MAX_PAKE_ATTEMPTS) 429 else 401
                                    writeHttp(sock.getOutputStream(), status, "Invalid PIN")
                                    return@use
                                }
                                consumed = true
                                val envJson = json.encodeToString(encryptWithSessionKey(bundle, salt, derived, serverPubB64))
                                writeHttp(sock.getOutputStream(), 200, envJson, contentType = "application/json")
                                withContext(Dispatchers.Main) { onCompleted() }
                            }
                            else -> writeHttp(sock.getOutputStream(), 404, "Not found")
                        }
                    }
                }
            } finally {
                runCatching { server.close() }
            }
        }
        return ActiveSession(uri = uri, pin = pin, host = lanIp, port = port, salt = salt, expiresAtMs = expiresAt, serverSocket = server, job = job)
    }

    fun parsePairingInput(rawInput: String): Triple<String, Int, String>? {
        val clean = rawInput.trim()
            .removePrefix("housepair://")
            .removePrefix("http://")
            .trimStart('/')
        val slash = clean.indexOf('/')
        if (slash <= 0 || slash >= clean.lastIndex) return null
        val hostPort = clean.substring(0, slash)
        val salt = clean.substring(slash + 1).trim()
        if (!salt.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } || salt.length < 16) return null
        val colon = hostPort.lastIndexOf(':')
        if (colon <= 0) return null
        val host = hostPort.substring(0, colon).trim()
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
        if (port !in 1..65535 || !Endpoints.isLocalAddress("http://$host")) return null
        return Triple(host, port, salt)
    }

    suspend fun receiveFromSession(
        rawPairingInput: String,
        pin: String,
        http: OkHttpClient,
    ): Result<PairingBundle> = withContext(Dispatchers.IO) {
        runCatching {
            val (host, port, salt) = parsePairingInput(rawPairingInput)
                ?: error("Enter a valid local pairing code (e.g. housepair://192.168.x.x:port/token)")
            val cleanPin = pin.trim().filter(Char::isDigit)
            require(cleanPin.length == 6) { "Enter the 6-digit PIN shown on the paired device." }

            val challengeReq = Request.Builder().url("http://$host:$port/pair/$salt").get().build()
            val challengeBody = http.newCall(challengeReq).execute().use { resp ->
                if (!resp.isSuccessful) error("Pairing refused (HTTP ${resp.code})")
                resp.body.string()
            }
            val challenge = runCatching { json.decodeFromString<PakeChallengeResponse>(challengeBody) }.getOrNull()
            if (challenge == null || challenge.v < 2 || challenge.serverPub.isBlank() || challenge.salt != salt) {
                error("Pairing server must support encrypted PAKE v2.")
            }
            val rng = SecureRandom()
            val clientKp = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"), rng)
            }.generateKeyPair()
            val clientPubB64 = Base64.getEncoder().encodeToString(clientKp.public.encoded)
            val keyBytes = derivePakeKey(
                ownPrivate = clientKp.private,
                peerPublicB64 = challenge.serverPub,
                pin = cleanPin,
                salt = challenge.salt,
                serverPubB64 = challenge.serverPub,
                clientPubB64 = clientPubB64,
            )
            val proofB64 = Base64.getEncoder().encodeToString(computeClientProof(keyBytes, challenge.salt))
            val exchangeJson = json.encodeToString(PakeExchangeRequest(clientPub = clientPubB64, clientProof = proofB64))
            val exchReq = Request.Builder()
                .url("http://$host:$port/pair/$salt/exchange")
                .post(exchangeJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val exchBody = http.newCall(exchReq).execute().use { resp ->
                if (resp.code == 401) error("Incorrect 6-digit PIN.")
                if (resp.code == 429) error("Pairing locked after too many wrong PIN attempts.")
                if (!resp.isSuccessful) error("Pairing refused (HTTP ${resp.code})")
                resp.body.string()
            }
            val env = json.decodeFromString<EncryptedEnvelope>(exchBody)
            if (env.salt != salt) error("Pairing response salt mismatch.")
            decryptWithSessionKey(env, keyBytes)
        }
    }

    internal fun encryptWithSessionKey(
        bundle: PairingBundle,
        salt: String,
        keyBytes: ByteArray,
        serverPub: String = "",
    ): EncryptedEnvelope {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("housepair-v2:$salt".toByteArray(Charsets.UTF_8))
        val plaintext = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val ct = cipher.doFinal(plaintext)
        val b64 = Base64.getEncoder()
        return EncryptedEnvelope(
            v = 2,
            salt = salt,
            iv = b64.encodeToString(iv),
            ciphertext = b64.encodeToString(ct),
            serverPub = serverPub,
        )
    }

    internal fun decryptWithSessionKey(env: EncryptedEnvelope, keyBytes: ByteArray): PairingBundle {
        val b64 = Base64.getDecoder()
        val iv = b64.decode(env.iv)
        val ct = b64.decode(env.ciphertext)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("housepair-v2:${env.salt}".toByteArray(Charsets.UTF_8))
        val plain = cipher.doFinal(ct).toString(Charsets.UTF_8)
        return json.decodeFromString<PairingBundle>(plain)
    }

    private fun derivePakeKey(
        ownPrivate: java.security.PrivateKey,
        peerPublicB64: String,
        pin: String,
        salt: String,
        serverPubB64: String,
        clientPubB64: String,
    ): ByteArray {
        val peerBytes = Base64.getDecoder().decode(peerPublicB64)
        val peerPub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerBytes))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(ownPrivate)
        ka.doPhase(peerPub, true)
        val sharedSecret = ka.generateSecret()
        val hkdfSalt = MessageDigest.getInstance("SHA-256")
            .digest("$salt|$serverPubB64|$clientPubB64".toByteArray(Charsets.UTF_8))
        val prkMac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(hkdfSalt, "HmacSHA256"))
        }
        val prk = prkMac.doFinal(sharedSecret)
        val info = "house-control-pake-v2:$pin".toByteArray(Charsets.UTF_8)
        val expandMac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(prk, "HmacSHA256"))
        }
        expandMac.update(info)
        expandMac.update(0x01.toByte())
        return expandMac.doFinal().copyOf(32)
    }

    private fun computeClientProof(keyBytes: ByteArray, salt: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyBytes, "HmacSHA256"))
        return mac.doFinal("client-proof:$salt".toByteArray(Charsets.UTF_8))
    }

    internal fun encryptBundle(bundle: PairingBundle, pin: String, salt: String): EncryptedEnvelope {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = deriveAesKey(pin, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plaintext = json.encodeToString(bundle).toByteArray(Charsets.UTF_8)
        val ct = cipher.doFinal(plaintext)
        val b64 = Base64.getEncoder()
        return EncryptedEnvelope(
            v = 1,
            salt = salt,
            iv = b64.encodeToString(iv),
            ciphertext = b64.encodeToString(ct),
        )
    }

    internal fun decryptEnvelope(env: EncryptedEnvelope, pin: String): PairingBundle {
        val b64 = Base64.getDecoder()
        val iv = b64.decode(env.iv)
        val ct = b64.decode(env.ciphertext)
        val key = deriveAesKey(pin, env.salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        val plain = cipher.doFinal(ct).toString(Charsets.UTF_8)
        return json.decodeFromString<PairingBundle>(plain)
    }

    private fun deriveAesKey(pin: String, salt: String): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(pin.toCharArray(), salt.toByteArray(Charsets.UTF_8), PBKDF2_ITERS, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun findLocalLanIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { addr -> addr.isSiteLocalAddress && !addr.isLoopbackAddress }
            ?.hostAddress
    }.getOrNull()

    private fun writeHttp(out: java.io.OutputStream, code: Int, body: String, contentType: String = "text/plain") {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val status = when (code) {
            200 -> "200 OK"
            400 -> "400 Bad Request"
            401 -> "401 Unauthorized"
            403 -> "403 Forbidden"
            429 -> "429 Too Many Requests"
            else -> "404 Not Found"
        }
        val hdr = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}

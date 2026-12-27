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
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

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

    private var listener: NsdManager.DiscoveryListener? = null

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
                if (!serviceInfo.serviceType.contains("_home-assistant", ignoreCase = true)) return
                resolveService(mgr, serviceInfo)
            }
        }
        listener = dl
        runCatching { mgr.discoverServices("_home-assistant._tcp.", NsdManager.PROTOCOL_DNS_SD, dl) }
            .onFailure { listener = null }
    }

    @Suppress("DEPRECATION")
    private fun resolveService(mgr: NsdManager, info: NsdServiceInfo) {
        runCatching {
            mgr.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val hostAddr = if (Build.VERSION.SDK_INT >= 34) {
                            resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
                                ?: resolved.hostAddresses.firstOrNull()?.hostAddress
                                ?: resolved.host?.hostAddress
                        } else {
                            resolved.host?.hostAddress
                        }?.trim()?.takeIf { it.isNotEmpty() } ?: return

                        val port = resolved.port.takeIf { it in 1..65535 } ?: 8123
                        val attrs = resolved.attributes
                        val internalRaw = attrs["internal_url"]?.decodeToString()?.trim().orEmpty()
                        val baseRaw = attrs["base_url"]?.decodeToString()?.trim().orEmpty()
                        val verRaw = attrs["version"]?.decodeToString()?.trim().orEmpty()
                        val candidateUrl = when {
                            internalRaw.isNotBlank() && Endpoints.isLocalAddress(internalRaw) -> AppConfig.normalizeUrl(internalRaw)
                            baseRaw.isNotBlank() && Endpoints.isLocalAddress(baseRaw) -> AppConfig.normalizeUrl(baseRaw)
                            ":" in hostAddr -> "http://[$hostAddr]:$port"
                            else -> "http://$hostAddr:$port"
                        }
                        if (candidateUrl.isBlank()) return
                        val entry = DiscoveredHaServer(
                            serviceName = resolved.serviceName?.trim()?.ifBlank { "Home Assistant" } ?: "Home Assistant",
                            host = hostAddr,
                            port = port,
                            localUrl = candidateUrl,
                            version = verRaw,
                        )
                        _servers.value = (_servers.value.filterNot { it.localUrl == entry.localUrl } + entry)
                            .sortedBy { it.serviceName.lowercase() }
                    }
                },
            )
        }
    }

    fun stop() {
        val mgr = nsd ?: return
        val dl = listener ?: return
        listener = null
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
        val envelopeJson = json.encodeToString(encryptBundle(bundle, pin, salt))

        val server = runCatching { ServerSocket(0) }.getOrNull() ?: return null
        server.soTimeout = 2_000
        val port = server.localPort
        val expiresAt = System.currentTimeMillis() + SESSION_TTL_MS
        val uri = "housepair://$lanIp:$port/$salt"

        val job = scope.launch(Dispatchers.IO) {
            var consumed = false
            try {
                while (isActive && !consumed && System.currentTimeMillis() < expiresAt) {
                    val client = try {
                        server.accept()
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: Exception) {
                        break
                    }
                    client.use { sock ->
                        val peerHost = sock.inetAddress?.hostAddress.orEmpty()
                        if (!Endpoints.isLocalAddress("http://$peerHost")) {
                            writeHttp(sock.getOutputStream(), 403, "Forbidden")
                            return@use
                        }
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        val requestLine = reader.readLine().orEmpty()
                        val parts = requestLine.split(' ')
                        val method = parts.getOrNull(0).orEmpty()
                        val path = parts.getOrNull(1).orEmpty().substringBefore('?')
                        if (method == "GET" && MessageDigest.isEqual(path.toByteArray(), "/pair/$salt".toByteArray())) {
                            consumed = true
                            writeHttp(sock.getOutputStream(), 200, envelopeJson, contentType = "application/json")
                            withContext(Dispatchers.Main) { onCompleted() }
                        } else {
                            writeHttp(sock.getOutputStream(), 404, "Not found")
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

            val req = Request.Builder().url("http://$host:$port/pair/$salt").get().build()
            val body = http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Pairing refused (HTTP ${resp.code})")
                resp.body.string()
            }
            val env = json.decodeFromString<EncryptedEnvelope>(body)
            decryptEnvelope(env, cleanPin)
        }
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
            403 -> "403 Forbidden"
            else -> "404 Not Found"
        }
        val hdr = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(bytes)
        out.flush()
    }
}

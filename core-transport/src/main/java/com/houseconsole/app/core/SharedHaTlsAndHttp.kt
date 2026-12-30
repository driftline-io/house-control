package com.houseconsole.app.core

import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsPinVerdict
import com.houseconsole.core.ha.CoreSecurityUtils
import com.houseconsole.core.ha.HaUrlPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.io.IOException
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/** Minimal encrypted key-value store contract implemented by `:app`, `:tv`, and `:wear`. */
interface SecretKeyValueStore {
    fun get(name: String): String?
    fun put(name: String, value: String?)
}

/**
 * Shared pin-first SPKI SHA-256 TLS certificate pin store backed by platform Keystore secrets.
 * Legacy leaf SHA-256 pins auto-upgrade to `spki:<hex>` on first verified match.
 */
open class SharedTlsPinStore(private val secrets: SecretKeyValueStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile private var cache: Map<String, TlsCertPin> = loadFromSecrets()
    private val _pins = MutableStateFlow(cache)
    val pins: StateFlow<Map<String, TlsCertPin>> = _pins.asStateFlow()

    private fun loadFromSecrets(): Map<String, TlsCertPin> {
        val raw = secrets.get(SECRET_PINS) ?: return emptyMap()
        return runCatching { json.decodeFromString<Map<String, TlsCertPin>>(raw) }.getOrDefault(emptyMap())
    }

    private fun persist(next: Map<String, TlsCertPin>) {
        cache = next
        _pins.value = next
        secrets.put(SECRET_PINS, if (next.isEmpty()) null else json.encodeToString(next))
    }

    fun allPins(): Map<String, TlsCertPin> = cache

    @Synchronized
    fun pin(cert: TlsCertPin) {
        val key = cert.hostPort.lowercase()
        persist(cache + (key to cert.copy(hostPort = key, pinnedAtMs = System.currentTimeMillis())))
    }

    @Synchronized
    fun unpin(hostPort: String) {
        persist(cache - hostPort.lowercase())
    }

    @Synchronized
    fun clearInMemory() {
        cache = emptyMap()
        _pins.value = emptyMap()
    }

    fun verify(hostPort: String, sha256Hex: String): TlsPinVerdict =
        CoreReliabilityAndRules.verifyTlsPin(hostPort, sha256Hex, cache)

    @Synchronized
    fun verifyAndMigrate(hostPort: String, cert: X509Certificate): TlsPinVerdict {
        val key = hostPort.lowercase()
        val existing = cache[key] ?: return TlsPinVerdict.UNPINNED
        val stored = existing.sha256Hex.lowercase()
        return if (stored.startsWith(SPKI_PREFIX)) {
            val presented = spkiSha256Hex(cert)
            if (CoreSecurityUtils.constantTimeEquals(stored, presented)) TlsPinVerdict.MATCHED else TlsPinVerdict.MISMATCH
        } else {
            val presentedLeaf = sha256Hex(cert)
            if (CoreSecurityUtils.constantTimeEquals(stored, presentedLeaf)) {
                persist(cache + (key to existing.copy(sha256Hex = spkiSha256Hex(cert))))
                TlsPinVerdict.MATCHED
            } else {
                TlsPinVerdict.MISMATCH
            }
        }
    }

    companion object {
        const val SPKI_PREFIX = "spki:"
        const val SECRET_PINS = "tls_cert_pins"

        fun sha256Hex(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

        fun spkiSha256Hex(cert: X509Certificate): String =
            SPKI_PREFIX + MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded).joinToString("") { "%02x".format(it) }

        fun inspectCert(hostPort: String, cert: X509Certificate): TlsCertPin {
            val subject = cert.subjectX500Principal?.name.orEmpty()
                .split(',').firstOrNull { it.trim().startsWith("CN=", ignoreCase = true) }?.substringAfter('=')?.trim().orEmpty()
            val issuer = cert.issuerX500Principal?.name.orEmpty()
                .split(',').firstOrNull { it.trim().startsWith("CN=", ignoreCase = true) }?.substringAfter('=')?.trim().orEmpty()
            val sans = runCatching {
                cert.subjectAlternativeNames?.mapNotNull { entry -> entry.getOrNull(1)?.toString() }.orEmpty()
            }.getOrDefault(emptyList())
            return TlsCertPin(
                hostPort = hostPort.lowercase(),
                sha256Hex = spkiSha256Hex(cert),
                subjectCn = subject,
                issuerCn = issuer,
                sans = sans.take(12),
                notBeforeMs = cert.notBefore?.time ?: 0L,
                notAfterMs = cert.notAfter?.time ?: 0L,
            )
        }
    }
}

/**
 * Shared pin-first TOFU TLS manager for `:app`, `:tv`, and `:wear`.
 * Explicit pins always override platform CA trust (zero CA fallback on mismatch).
 */
open class SharedTofuTlsManager(val sharedPinStore: SharedTlsPinStore) {
    private val _pendingReview = MutableStateFlow<TlsCertPin?>(null)
    val pendingReview: StateFlow<TlsCertPin?> = _pendingReview.asStateFlow()

    private val defaultTrustManager: X509TrustManager by lazy {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private fun verifyWithHostPort(
        chain: Array<out X509Certificate>?,
        hostPort: String,
        platformCheck: () -> Unit,
    ) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("Empty server certificate chain")
        val normKey = hostPort.trim().lowercase()
        if (normKey.isNotEmpty()) {
            when (sharedPinStore.verifyAndMigrate(normKey, leaf)) {
                TlsPinVerdict.MATCHED -> return
                TlsPinVerdict.MISMATCH -> {
                    _pendingReview.value = SharedTlsPinStore.inspectCert(normKey, leaf)
                    throw CertificateException("Pinned TLS certificate mismatch for $normKey")
                }
                TlsPinVerdict.UNPINNED -> Unit
            }
        }
        try {
            platformCheck()
        } catch (platformError: CertificateException) {
            _pendingReview.value = SharedTlsPinStore.inspectCert(normKey.ifEmpty { leaf.subjectX500Principal?.name ?: "unknown" }, leaf)
            throw platformError
        }
    }

    val trustManager: X509ExtendedTrustManager by lazy {
        object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                defaultTrustManager.checkClientTrusted(chain, authType)

            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
                val ext = defaultTrustManager as? X509ExtendedTrustManager
                if (ext != null) ext.checkClientTrusted(chain, authType, socket) else defaultTrustManager.checkClientTrusted(chain, authType)
            }

            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
                val ext = defaultTrustManager as? X509ExtendedTrustManager
                if (ext != null) ext.checkClientTrusted(chain, authType, engine) else defaultTrustManager.checkClientTrusted(chain, authType)
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
                defaultTrustManager.checkServerTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
                val hs = (socket as? SSLSocket)?.handshakeSession
                val host = hs?.peerHost?.takeIf { it.isNotBlank() } ?: socket?.inetAddress?.hostName.orEmpty()
                val port = (hs?.peerPort ?: socket?.port ?: -1).takeIf { it > 0 } ?: 443
                val hostPort = if (host.isNotBlank()) "${host.lowercase()}:$port" else ""
                val ext = defaultTrustManager as? X509ExtendedTrustManager
                verifyWithHostPort(chain, hostPort) {
                    if (ext != null) ext.checkServerTrusted(chain, authType, socket) else defaultTrustManager.checkServerTrusted(chain, authType)
                }
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) {
                val hs = engine?.handshakeSession
                val host = hs?.peerHost?.takeIf { it.isNotBlank() }.orEmpty()
                val port = (hs?.peerPort ?: -1).takeIf { it > 0 } ?: 443
                val hostPort = if (host.isNotBlank()) "${host.lowercase()}:$port" else ""
                val ext = defaultTrustManager as? X509ExtendedTrustManager
                verifyWithHostPort(chain, hostPort) {
                    if (ext != null) ext.checkServerTrusted(chain, authType, engine) else defaultTrustManager.checkServerTrusted(chain, authType)
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = defaultTrustManager.acceptedIssuers
        }
    }

    val hostnameVerifier: HostnameVerifier by lazy {
        HostnameVerifier { hostname, session ->
            val port = session.peerPort.takeIf { it > 0 } ?: 443
            val key = "${hostname.lowercase()}:$port"
            val leaf = runCatching { session.peerCertificates.firstOrNull() as? X509Certificate }.getOrNull()
                ?: return@HostnameVerifier false
            when (sharedPinStore.verifyAndMigrate(key, leaf)) {
                TlsPinVerdict.MATCHED -> return@HostnameVerifier true
                TlsPinVerdict.MISMATCH -> {
                    _pendingReview.value = SharedTlsPinStore.inspectCert(key, leaf)
                    return@HostnameVerifier false
                }
                TlsPinVerdict.UNPINNED -> Unit
            }
            if (OkHostnameVerifier.verify(hostname, session)) return@HostnameVerifier true
            _pendingReview.value = SharedTlsPinStore.inspectCert(key, leaf)
            false
        }
    }

    val sslSocketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trustManager), null) }.socketFactory
    }

    fun approvePendingPin(expected: TlsCertPin? = null) {
        val cert = _pendingReview.value ?: return
        if (expected != null && (cert.hostPort != expected.hostPort || !cert.sha256Hex.equals(expected.sha256Hex, ignoreCase = true))) {
            return
        }
        sharedPinStore.pin(cert)
        _pendingReview.value = null
    }

    fun dismissPendingReview() {
        _pendingReview.value = null
    }
}

/** Shared OkHttpClient builder enforcing local-only cleartext HTTP and pin-first TLS. */
object SharedHaHttpFactory {
    fun buildClient(
        tlsManager: SharedTofuTlsManager? = null,
        isLocalUrl: (String) -> Boolean = HaUrlPolicy::isLocalAddress,
        connectTimeoutSec: Long = 6L,
        readTimeoutSec: Long = 20L,
        pingIntervalSec: Long = 20L,
    ): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
        .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
        .pingInterval(pingIntervalSec, TimeUnit.SECONDS)
        .apply {
            if (tlsManager != null) {
                sslSocketFactory(tlsManager.sslSocketFactory, tlsManager.trustManager)
                hostnameVerifier(tlsManager.hostnameVerifier)
            }
        }
        .addInterceptor { chain ->
            val req = chain.request()
            if (req.url.scheme.equals("http", ignoreCase = true) && !isLocalUrl(req.url.toString())) {
                throw IOException("Blocked cleartext HTTP request to non-local host: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    fun buildNoRedirectClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

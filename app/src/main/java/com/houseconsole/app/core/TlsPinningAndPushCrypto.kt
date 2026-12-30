package com.houseconsole.app.core

import com.houseconsole.core.ha.CoreReliabilityAndRules
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsPinVerdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.internal.tls.OkHostnameVerifier
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * Trust-On-First-Use (TOFU) TLS Certificate Pin Store backed by encrypted [Secrets].
 * Default platform trust ALWAYS runs first; pinning only unlocks an explicitly reviewed
 * SHA-256 certificate for its exact `host:port` (re-prompting on any fingerprint change).
 */
class TlsPinStore(private val secrets: Secrets) {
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

    /** Verifies SPKI pin (`spki:<hex>`) or legacy leaf SHA-256 pin; transparently upgrades legacy matches to SPKI. */
    @Synchronized
    fun verifyAndMigrate(hostPort: String, cert: X509Certificate): TlsPinVerdict {
        val key = hostPort.lowercase()
        val existing = cache[key] ?: return TlsPinVerdict.UNPINNED
        val stored = existing.sha256Hex.lowercase()
        return if (stored.startsWith(SPKI_PREFIX)) {
            val presented = spkiSha256Hex(cert)
            if (com.houseconsole.core.ha.CoreSecurityUtils.constantTimeEquals(stored, presented)) {
                TlsPinVerdict.MATCHED
            } else {
                TlsPinVerdict.MISMATCH
            }
        } else {
            val presentedLeaf = sha256Hex(cert)
            if (com.houseconsole.core.ha.CoreSecurityUtils.constantTimeEquals(stored, presentedLeaf)) {
                val upgraded = existing.copy(sha256Hex = spkiSha256Hex(cert))
                persist(cache + (key to upgraded))
                TlsPinVerdict.MATCHED
            } else {
                TlsPinVerdict.MISMATCH
            }
        }
    }

    companion object {
        const val SPKI_PREFIX = "spki:"
        const val SECRET_PINS = "tls_cert_pins"
        const val SECRET_PUSH_E2E_KEY = "push_e2e_key"
        const val SECRET_PUSH_E2E_PREV_KEY = "push_e2e_prev_key"
        const val SECRET_PUSH_E2E_PREV_EXPIRES_MS = "push_e2e_prev_expires_ms"
        const val PUSH_KEY_GRACE_MS = 24L * 60L * 60L * 1000L

        fun sha256Hex(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded)
                .joinToString("") { "%02x".format(it) }

        fun spkiSha256Hex(cert: X509Certificate): String =
            SPKI_PREFIX + MessageDigest.getInstance("SHA-256").digest(cert.publicKey.encoded)
                .joinToString("") { "%02x".format(it) }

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
 * Manages platform-first TLS verification with optional user-approved TOFU cert pinning
 * and surfaces presented untrusted certificates for explicit UI review.
 */
class TofuTlsManager(val pinStore: TlsPinStore) {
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
        // Pin-first evaluation: an explicit pin ALWAYS takes precedence over platform CA trust.
        if (normKey.isNotEmpty()) {
            when (pinStore.verifyAndMigrate(normKey, leaf)) {
                TlsPinVerdict.MATCHED -> return
                TlsPinVerdict.MISMATCH -> {
                    _pendingReview.value = TlsPinStore.inspectCert(normKey, leaf)
                    throw CertificateException("Pinned TLS certificate mismatch for $normKey")
                }
                TlsPinVerdict.UNPINNED -> Unit
            }
        }
        try {
            platformCheck()
        } catch (platformError: CertificateException) {
            _pendingReview.value = TlsPinStore.inspectCert(normKey.ifEmpty { leaf.subjectX500Principal?.name ?: "unknown" }, leaf)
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
                // Fail closed when no peer host/port context is supplied (never bypass platform trust).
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
            // Pin-first: mismatch immediately rejects even if hostname matches a CA-signed cert.
            when (pinStore.verifyAndMigrate(key, leaf)) {
                TlsPinVerdict.MATCHED -> return@HostnameVerifier true
                TlsPinVerdict.MISMATCH -> {
                    _pendingReview.value = TlsPinStore.inspectCert(key, leaf)
                    return@HostnameVerifier false
                }
                TlsPinVerdict.UNPINNED -> Unit
            }
            if (OkHostnameVerifier.verify(hostname, session)) return@HostnameVerifier true
            _pendingReview.value = TlsPinStore.inspectCert(key, leaf)
            false
        }
    }

    val sslSocketFactory: SSLSocketFactory by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), null)
        }.socketFactory
    }

    fun approvePendingPin(expected: TlsCertPin? = null) {
        val cert = _pendingReview.value ?: return
        if (expected != null && (cert.hostPort != expected.hostPort || !cert.sha256Hex.equals(expected.sha256Hex, ignoreCase = true))) {
            return
        }
        pinStore.pin(cert)
        _pendingReview.value = null
    }

    fun dismissPendingPin() {
        _pendingReview.value = null
    }

    /** Optional E2E push encryption key helpers (stored exclusively in [Secrets], optionally scoped per homeId). */
    companion object {
        private fun pushKeyName(homeId: String = ""): String =
            homeId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { "${TlsPinStore.SECRET_PUSH_E2E_KEY}_$it" } ?: TlsPinStore.SECRET_PUSH_E2E_KEY

        private fun prevKeyName(homeId: String = ""): String =
            homeId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { "${TlsPinStore.SECRET_PUSH_E2E_PREV_KEY}_$it" } ?: TlsPinStore.SECRET_PUSH_E2E_PREV_KEY

        private fun prevExpName(homeId: String = ""): String =
            homeId.trim().lowercase().takeIf { it.isNotEmpty() }?.let { "${TlsPinStore.SECRET_PUSH_E2E_PREV_EXPIRES_MS}_$it" } ?: TlsPinStore.SECRET_PUSH_E2E_PREV_EXPIRES_MS

        fun getOrCreatePushKey(secrets: Secrets, homeId: String = ""): String {
            getPushKey(secrets, homeId)?.let { return it }
            return CoreReliabilityAndRules.PushCrypto.generateKeyBase64().also { secrets.put(pushKeyName(homeId), it) }
        }

        fun rotatePushKey(secrets: Secrets, nowMs: Long = System.currentTimeMillis(), homeId: String = ""): String {
            val prev = getPushKey(secrets, homeId)
            if (prev != null) {
                secrets.put(prevKeyName(homeId), prev)
                secrets.put(prevExpName(homeId), (nowMs + TlsPinStore.PUSH_KEY_GRACE_MS).toString())
            }
            return CoreReliabilityAndRules.PushCrypto.generateKeyBase64().also {
                secrets.put(pushKeyName(homeId), it)
            }
        }

        fun getPushKey(secrets: Secrets, homeId: String = ""): String? {
            val scoped = secrets.get(pushKeyName(homeId))?.takeIf { it.length >= 40 }
            if (scoped != null) return scoped
            return if (homeId.isNotBlank()) secrets.get(TlsPinStore.SECRET_PUSH_E2E_KEY)?.takeIf { it.length >= 40 } else null
        }

        fun getValidPushKeys(secrets: Secrets, nowMs: Long = System.currentTimeMillis(), homeId: String = ""): List<String> = buildList {
            getPushKey(secrets, homeId)?.let { add(it) }
            val pk = prevKeyName(homeId); val ek = prevExpName(homeId)
            val prev = secrets.get(pk)?.takeIf { it.length >= 40 }
            val expires = secrets.get(ek)?.toLongOrNull() ?: 0L
            if (prev != null) {
                if (nowMs < expires) {
                    if (prev !in this) add(prev)
                } else {
                    secrets.put(pk, null)
                    secrets.put(ek, null)
                }
            }
        }
    }
}

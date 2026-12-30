package com.houseconsole.app.core

import com.houseconsole.core.ha.CoreReliabilityAndRules

/**
 * Trust-On-First-Use (TOFU) TLS Certificate Pin Store backed by encrypted [Secrets].
 * Delegates pin-first SPKI verification & legacy leaf migration to `:core-transport`.
 */
class TlsPinStore(secrets: Secrets) : SharedTlsPinStore(secrets) {
    companion object {
        const val SPKI_PREFIX = SharedTlsPinStore.SPKI_PREFIX
        const val SECRET_PINS = SharedTlsPinStore.SECRET_PINS
        const val SECRET_PUSH_E2E_KEY = "push_e2e_key"
        const val SECRET_PUSH_E2E_PREV_KEY = "push_e2e_prev_key"
        const val SECRET_PUSH_E2E_PREV_EXPIRES_MS = "push_e2e_prev_expires_ms"
        const val PUSH_KEY_GRACE_MS = 24L * 60L * 60L * 1000L

        fun sha256Hex(cert: java.security.cert.X509Certificate): String = SharedTlsPinStore.sha256Hex(cert)
        fun spkiSha256Hex(cert: java.security.cert.X509Certificate): String = SharedTlsPinStore.spkiSha256Hex(cert)
        fun inspectCert(hostPort: String, cert: java.security.cert.X509Certificate) = SharedTlsPinStore.inspectCert(hostPort, cert)
    }
}

/**
 * Platform-first + pin-first TOFU TLS manager for `:app`, delegating TLS verification to
 * `:core-transport`'s [SharedTofuTlsManager] and hosting per-home E2E push key rotation helpers.
 */
class TofuTlsManager(val pinStore: TlsPinStore) : SharedTofuTlsManager(pinStore) {
    fun dismissPendingPin() = dismissPendingReview()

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

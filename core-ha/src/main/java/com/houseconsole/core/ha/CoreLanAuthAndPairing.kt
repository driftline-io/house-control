package com.houseconsole.core.ha

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Fail-closed HMAC-SHA256 request authentication for direct LAN peer intercom traffic
 * (`/peer/info`, `/peer/call`, `/peer/frame`) with replay-window skew protection.
 */
object IntercomPskAuth {
    const val HEADER_TS = "X-HC-Ts"
    const val HEADER_SIG = "X-HC-Sig"
    const val HEADER_ENC = "X-HC-Enc"
    const val ENC_GCM_V1 = "gcm-v1"
    const val MAX_SKEW_MS = 30_000L

    fun generatePsk(): String {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun deriveFrameKey(psk: String): SecretKeySpec {
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest("hc-intercom-frame-v1:$psk".toByteArray(Charsets.UTF_8))
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptFrame(psk: String, callId: String, plainBytes: ByteArray): ByteArray? {
        if (psk.isBlank() || callId.isBlank() || plainBytes.isEmpty()) return null
        return runCatching {
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, deriveFrameKey(psk), GCMParameterSpec(128, iv))
            cipher.updateAAD(callId.toByteArray(Charsets.UTF_8))
            iv + cipher.doFinal(plainBytes)
        }.getOrNull()
    }

    fun decryptFrame(psk: String, callId: String, encryptedBytes: ByteArray): ByteArray? {
        if (psk.isBlank() || callId.isBlank() || encryptedBytes.size <= 12 + 16) return null
        return runCatching {
            val iv = encryptedBytes.copyOfRange(0, 12)
            val ct = encryptedBytes.copyOfRange(12, encryptedBytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveFrameKey(psk), GCMParameterSpec(128, iv))
            cipher.updateAAD(callId.toByteArray(Charsets.UTF_8))
            cipher.doFinal(ct)
        }.getOrNull()
    }

    fun sign(
        psk: String,
        method: String,
        path: String,
        body: ByteArray,
        timestampMs: Long = System.currentTimeMillis(),
    ): String {
        val bodyHash = sha256Hex(body)
        val canonical = "$timestampMs\n${method.uppercase()}\n$path\n$bodyHash"
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(psk.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        }
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun verify(
        psk: String?,
        method: String,
        path: String,
        body: ByteArray,
        tsHeader: String?,
        sigHeader: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (psk.isNullOrBlank()) return false
        val ts = tsHeader?.trim()?.toLongOrNull() ?: return false
        if (abs(nowMs - ts) > MAX_SKEW_MS) return false
        val presented = sigHeader?.trim()?.lowercase().orEmpty()
        if (presented.length != 64) return false
        val expected = sign(psk, method, path, body, ts)
        return CoreSecurityUtils.constantTimeEquals(expected, presented)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
}

/**
 * Ephemeral P-256 ECDH + HKDF-SHA256 + AES-256-GCM envelope crypto bound to `(pin, nonce, pubkeys)`
 * for LAN pairing endpoints (`GET /pair-pubkey` + `POST /pair-v2`).
 */
object TvPairingEnvelopeCrypto {
    const val PREFIX_V2 = "v2:"

    fun generateKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()

    fun encodePublicKey(pub: PublicKey): String =
        Base64.getEncoder().encodeToString(pub.encoded)

    fun deriveKey(
        ownPrivate: PrivateKey,
        peerPublicB64: String,
        pin: String,
        nonce: String,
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
            .digest("$nonce|$serverPubB64|$clientPubB64".toByteArray(Charsets.UTF_8))
        val prk = Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(hkdfSalt, "HmacSHA256"))
            doFinal(sharedSecret)
        }
        val info = "house-control-tv-pair-v2:${pin.trim()}:$nonce".toByteArray(Charsets.UTF_8)
        return Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(prk, "HmacSHA256"))
            update(info)
            update(0x01.toByte())
            doFinal().copyOf(32)
        }
    }

    fun encrypt(plaintextUtf8: String, keyBytes: ByteArray, aad: String): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plaintextUtf8.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return "$PREFIX_V2${enc.encodeToString(iv)}:${enc.encodeToString(ct)}"
    }

    fun decrypt(envelope: String, keyBytes: ByteArray, aad: String): String? = runCatching {
        if (!envelope.startsWith(PREFIX_V2)) return null
        val rest = envelope.removePrefix(PREFIX_V2)
        val sep = rest.indexOf(':')
        if (sep <= 0) return null
        val dec = Base64.getDecoder()
        val iv = dec.decode(rest.substring(0, sep))
        val ct = dec.decode(rest.substring(sep + 1))
        if (iv.size != 12 || ct.size < 16) return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray(Charsets.UTF_8))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()
}

/** Bounded timestamped replay guard rejecting duplicate `(ts|sig)` requests within [windowMs]. */
class IntercomReplayGuard(
    private val maxEntries: Int = 512,
    private val windowMs: Long = 60_000L,
) {
    private val seen = LinkedHashMap<String, Long>(maxEntries / 2, 0.75f, false)

    @Synchronized
    fun checkAndRecord(key: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = key.trim()
        if (clean.isEmpty()) return false
        val iter = seen.entries.iterator()
        while (iter.hasNext()) {
            if (nowMs - iter.next().value > windowMs) iter.remove() else break
        }
        if (seen.containsKey(clean)) return false
        while (seen.size >= maxEntries) {
            val first = seen.entries.iterator()
            if (first.hasNext()) { first.next(); first.remove() } else break
        }
        seen[clean] = nowMs
        return true
    }
}

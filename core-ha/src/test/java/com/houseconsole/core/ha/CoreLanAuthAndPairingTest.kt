package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLanAuthAndPairingTest {

    @Test
    fun intercomPskAuthSignsVerifiesAndFailsClosed() {
        val psk = IntercomPskAuth.generatePsk()
        assertTrue(psk.length >= 32)
        val body = """{"type":"INVITE"}""".toByteArray(Charsets.UTF_8)
        val now = 1_700_000_000_000L
        val sig = IntercomPskAuth.sign(psk, "POST", "/peer/call", body, now)

        assertTrue(IntercomPskAuth.verify(psk, "POST", "/peer/call", body, now.toString(), sig, now + 5_000L))
        assertFalse(IntercomPskAuth.verify(null, "POST", "/peer/call", body, now.toString(), sig, now))
        assertFalse(IntercomPskAuth.verify("", "POST", "/peer/call", body, now.toString(), sig, now))
        assertFalse(IntercomPskAuth.verify(psk, "POST", "/peer/call", body, (now - 31_000L).toString(), sig, now))
        assertFalse(IntercomPskAuth.verify(psk, "POST", "/peer/frame", body, now.toString(), sig, now))
        assertFalse(IntercomPskAuth.verify(psk, "POST", "/peer/call", "tampered".toByteArray(), now.toString(), sig, now))
        assertFalse(IntercomPskAuth.verify(IntercomPskAuth.generatePsk(), "POST", "/peer/call", body, now.toString(), sig, now))
    }

    @Test
    fun intercomFrameEncryptionRoundTripsAndRejectsTampering() {
        val psk = IntercomPskAuth.generatePsk()
        val otherPsk = IntercomPskAuth.generatePsk()
        val plain = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 5, 0xFF.toByte(), 0xD9.toByte())
        val ct = IntercomPskAuth.encryptFrame(psk, "call-1", plain)
        assertNotNull(ct)
        assertTrue(ct!!.size > plain.size + 28 - 1)
        assertEquals(plain.toList(), IntercomPskAuth.decryptFrame(psk, "call-1", ct)!!.toList())

        assertNull(IntercomPskAuth.decryptFrame(otherPsk, "call-1", ct))
        assertNull(IntercomPskAuth.decryptFrame(psk, "call-2", ct))
        val tampered = ct.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertNull(IntercomPskAuth.decryptFrame(psk, "call-1", tampered))
        assertNull(IntercomPskAuth.decryptFrame(psk, "call-1", byteArrayOf(1, 2, 3)))
        assertNull(IntercomPskAuth.encryptFrame("", "call-1", plain))
        assertNull(IntercomPskAuth.encryptFrame(psk, "", plain))
        assertNull(IntercomPskAuth.encryptFrame(psk, "call-1", ByteArray(0)))
    }

    @Test
    fun tvPairingEnvelopeCryptoRoundTripsAndRejectsMismatch() {
        val serverKp = TvPairingEnvelopeCrypto.generateKeyPair()
        val clientKp = TvPairingEnvelopeCrypto.generateKeyPair()
        val serverPub = TvPairingEnvelopeCrypto.encodePublicKey(serverKp.public)
        val clientPub = TvPairingEnvelopeCrypto.encodePublicKey(clientKp.public)
        val pin = "482910"
        val nonce = "0123456789abcdef0123456789abcdef"
        val aad = "tv-pair-v2:$nonce"

        val clientKey = TvPairingEnvelopeCrypto.deriveKey(clientKp.private, serverPub, pin, nonce, serverPub, clientPub)
        val serverKey = TvPairingEnvelopeCrypto.deriveKey(serverKp.private, clientPub, pin, nonce, serverPub, clientPub)
        val payload = """{"local_url":"http://192.168.1.10:8123","token":"tok123"}"""
        val env = TvPairingEnvelopeCrypto.encrypt(payload, clientKey, aad)
        assertTrue(env.startsWith(TvPairingEnvelopeCrypto.PREFIX_V2))
        assertEquals(payload, TvPairingEnvelopeCrypto.decrypt(env, serverKey, aad))

        val wrongPinKey = TvPairingEnvelopeCrypto.deriveKey(serverKp.private, clientPub, "000000", nonce, serverPub, clientPub)
        assertNull(TvPairingEnvelopeCrypto.decrypt(env, wrongPinKey, aad))
        assertNull(TvPairingEnvelopeCrypto.decrypt(env, serverKey, "tv-pair-v2:other"))
        assertNull(TvPairingEnvelopeCrypto.decrypt("plain:$payload", serverKey, aad))
        assertNotNull(TvPairingEnvelopeCrypto.decrypt(env, serverKey, aad))
    }
}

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

package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableBackupCryptoTest {
    @Test
    fun encryptedBackupEnvelopeRoundTripsAndRejectsBadPassphraseOrTampering() {
        val plain = """{"schema":"house_control.backup.v1","exported_at_ms":1000,"promises":[]}"""
        assertFalse(PortableHouseholdBackup.isEncryptedEnvelope(plain))
        assertTrue(runCatching { PortableHouseholdBackup.encryptEnvelope(plain, "short") }.isFailure)

        val enc = PortableHouseholdBackup.encryptEnvelope(plain, "correct-horse-battery", nowMs = 1234L)
        assertTrue(PortableHouseholdBackup.isEncryptedEnvelope(enc))
        assertFalse(enc.contains("promises"))
        assertEquals(plain, PortableHouseholdBackup.decryptEnvelope(enc, "correct-horse-battery").getOrThrow())
        assertTrue(PortableHouseholdBackup.decryptEnvelope(enc, "wrong-passphrase").isFailure)
        assertTrue(PortableHouseholdBackup.decryptEnvelope(enc.replace("200000", "50000"), "correct-horse-battery").isFailure)
        assertTrue(PortableHouseholdBackup.decryptEnvelope(enc.replaceFirst(Regex("\"ciphertext\"\\s*:\\s*\""), "\"ciphertext\": \"AA"), "correct-horse-battery").isFailure)
    }
}

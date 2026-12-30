package com.houseconsole.app

import com.houseconsole.app.core.AccountSwitchGuard
import com.houseconsole.app.core.OverviewGridPacker
import com.houseconsole.app.core.QrDecoder
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.SignOutSweeper
import com.houseconsole.app.core.TlsPinStore
import com.houseconsole.app.core.TofuTlsManager
import com.houseconsole.app.ui.TroubleshootFlagLimiter
import com.houseconsole.core.ha.CoreEnergyMpcAndCare
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsPinVerdict
import com.houseconsole.core.ha.IntercomReplayGuard
import com.houseconsole.core.ha.SpaceVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Wave1Wave2FeatureTests {
    @Test
    fun qrDecoderParsesDevicePairingLink() {
        val code = "a1b2c3d4e5f6g7h8i9j0k1l2"
        val uri = "housecontrol://pair?url=https%3A%2F%2Fha.example.com&code=$code"
        val res = QrDecoder.parseSetupQrPayload(uri)
        assertTrue(res is QrDecoder.SetupQrResult.DevicePairingLink)
        val link = res as QrDecoder.SetupQrResult.DevicePairingLink
        assertEquals("https://ha.example.com", link.baseUrl)
        assertEquals(code, link.code)
    }

    @Test
    fun overviewGridPackerFillsOrphanSlotBeforeWideCard() {
        val wide = setOf("w1", "w2")
        val packed = OverviewGridPacker.packForColumns(listOf("a", "w1", "b", "c", "w2"), { it in wide }, columns = 2)
        assertEquals(listOf("a", "b", "w1", "c", "w2"), packed)
        assertEquals(listOf("a", "w1", "b"), OverviewGridPacker.packForColumns(listOf("a", "w1", "b"), { it in wide }, columns = 1))
    }

    @Test
    fun spaceVisibilityPolicyAutoTucksEmptySpacesOnlyWhenNotCustomized() {
        assertEquals(setOf("Cars", "Energy"), SpaceVisibilityPolicy.computeAutoHiddenSpaceNames(false, false, false))
        assertEquals(setOf("Energy"), SpaceVisibilityPolicy.computeAutoHiddenSpaceNames(true, false, false))
        assertEquals(emptySet<String>(), SpaceVisibilityPolicy.computeAutoHiddenSpaceNames(false, false, true))
    }

    @Test
    fun accountSwitchGuardStableAcrossLanAndWan() {
        val k1 = AccountSwitchGuard.stableHomeKey("Oakridge", "http://192.168.1.10:8123", "https://ha.example.com")
        val k2 = AccountSwitchGuard.stableHomeKey("oakridge", "http://10.0.0.2:8123", "https://ha.example.com")
        assertEquals(k1, k2)
        val u1 = AccountSwitchGuard.stableHomeKey("", "http://192.168.1.10:8123/", "https://ha.example.com")
        val u2 = AccountSwitchGuard.stableHomeKey("", "http://192.168.1.10:8123", "https://ha.example.com/")
        assertEquals(u1, u2)
        assertNotEquals(u1, AccountSwitchGuard.stableHomeKey("", "http://192.168.1.20:8123", "https://ha.example.com"))
    }

    @Test
    fun accountSwitchGuardMigratesLegacySingleUrlAndPreservesTokensOnHomeSwitch() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val guard = ctx.getSharedPreferences("account_guard", android.content.Context.MODE_PRIVATE)
        val assistant = ctx.getSharedPreferences("assistant", android.content.Context.MODE_PRIVATE)
        val secrets = ctx.getSharedPreferences("secrets", android.content.Context.MODE_PRIVATE)
        val localUrl = "http://192.168.1.10:8123"
        val remoteUrl = "https://ha.example.com"
        val userId = "user-1"

        // Simulate v0.28.2 single-URL fingerprint + active session data
        guard.edit().putString("active_fingerprint", AccountSwitchGuard.fingerprint(localUrl, userId)).commit()
        assistant.edit().putString("last_query", "lights").commit()
        secrets.edit().putString("ha-llat", "llat-1").putString("home-token-primary", "tok-primary").commit()

        // Upgrading to v0.29.0 URL-pair key migrates silently without wiping
        val homeKey = AccountSwitchGuard.stableHomeKey("", localUrl, remoteUrl)
        assertFalse(SignOutSweeper.checkAndSweepOnSwitch(ctx, homeKey, userId, listOf(localUrl, remoteUrl)))
        assertEquals("lights", assistant.getString("last_query", null))
        assertEquals("llat-1", secrets.getString("ha-llat", null))
        assertEquals(AccountSwitchGuard.fingerprint(homeKey, userId), guard.getString("active_fingerprint", null))

        // Renaming homeName does not change the stable URL key passed by MainActivity
        assertFalse(SignOutSweeper.checkAndSweepOnSwitch(ctx, AccountSwitchGuard.stableHomeKey("", localUrl, remoteUrl), userId, listOf(localUrl, remoteUrl)))
        assertEquals("lights", assistant.getString("last_query", null))

        // Switching to a genuinely different home/user sweeps household caches while preserving tokens
        val otherKey = AccountSwitchGuard.stableHomeKey("", "http://10.0.0.5:8123", "")
        assertTrue(SignOutSweeper.checkAndSweepOnSwitch(ctx, otherKey, "user-2", listOf("http://10.0.0.5:8123")))
        assertNull(assistant.getString("last_query", null))
        assertEquals("llat-1", secrets.getString("ha-llat", null))
        assertEquals("tok-primary", secrets.getString("home-token-primary", null))
    }

    @Test
    fun troubleshootLimiterEnforcesCooldownAndScrubsSecrets() {
        val t0 = 1_000_000L
        assertNull(TroubleshootFlagLimiter.tryAcquire("light.test_a", t0))
        assertTrue(TroubleshootFlagLimiter.tryAcquire("light.test_a", t0 + 1_000L) != null)
        val scrubbed = TroubleshootFlagLimiter.scrubNote("Failed at https://ha.example.com Bearer tok123 hc1.abc pin=9999")
        assertFalse(scrubbed.contains("tok123"))
        assertFalse(scrubbed.contains("hc1.abc"))
        assertFalse(scrubbed.contains("9999"))
        assertTrue(scrubbed.contains("[redacted]"))
    }

    @Test
    fun intercomReplayGuardRejectsDuplicateAndPrunesExpired() {
        val guard = IntercomReplayGuard(maxEntries = 3, windowMs = 1_000L)
        assertTrue(guard.checkAndRecord("1|sig1", nowMs = 100L))
        assertFalse(guard.checkAndRecord("1|sig1", nowMs = 500L))
        assertTrue(guard.checkAndRecord("1|sig1", nowMs = 1_200L))
    }

    @Test
    fun duressPinSupportsPbkdf2AndLegacySha256() {
        val salt = "abcdef123456"
        val normalHash = CoreEnergyMpcAndCare.PrivacyShieldEngine.hashPinHex("2468", salt)
        assertTrue(normalHash.startsWith("pbkdf2$120000$"))
        assertFalse(CoreEnergyMpcAndCare.PrivacyShieldEngine.needsHashUpgrade(normalHash))

        val legacyDuress = MessageDigest.getInstance("SHA-256")
            .digest("$salt:9999".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        assertTrue(CoreEnergyMpcAndCare.PrivacyShieldEngine.needsHashUpgrade(legacyDuress))

        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.NORMAL,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("2468", normalHash, legacyDuress, salt),
        )
        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.SILENT_DURESS,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("9999", normalHash, legacyDuress, salt),
        )
        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.MISMATCH,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("0000", normalHash, legacyDuress, salt),
        )
    }

    @Test
    fun tlsPinStoreMigratesLegacyLeafAndRejectsMismatchPinFirst() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val secrets = Secrets(ctx).also { s ->
            val testKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            Secrets::class.java.getDeclaredField("cachedKey").apply { isAccessible = true; set(s, testKey) }
        }
        val store = TlsPinStore(secrets)
        val certA = fakeCert(byteArrayOf(1, 2, 3, 4))
        val certB = fakeCert(byteArrayOf(5, 6, 7, 8))
        val leafHexA = TlsPinStore.sha256Hex(certA)
        store.pin(TlsCertPin(hostPort = "ha.local:8123", sha256Hex = leafHexA))
        assertEquals(TlsPinVerdict.MATCHED, store.verifyAndMigrate("ha.local:8123", certA))
        val migrated = store.allPins()["ha.local:8123"]?.sha256Hex.orEmpty()
        assertTrue("Expected SPKI migration, got $migrated", migrated.startsWith(TlsPinStore.SPKI_PREFIX))
        assertEquals(TlsPinVerdict.MISMATCH, store.verifyAndMigrate("ha.local:8123", certB))

        val manager = TofuTlsManager(store)
        val key = TofuTlsManager.getOrCreatePushKey(secrets, homeId = "home_a")
        assertEquals(key, TofuTlsManager.getPushKey(secrets, homeId = "home_a"))
        assertTrue(manager.pendingReview.value == null)
    }

    private fun fakeCert(seed: ByteArray): X509Certificate {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val encoded = ByteArray(16) { i -> if (i < seed.size) seed[i] else i.toByte() }
        return object : X509Certificate() {
            override fun getEncoded(): ByteArray = encoded
            override fun getPublicKey(): PublicKey = kp.public
            override fun getSubjectX500Principal(): X500Principal = X500Principal("CN=ha.local")
            override fun getIssuerX500Principal(): X500Principal = X500Principal("CN=ha.local")
            override fun getNotBefore(): Date = Date(0)
            override fun getNotAfter(): Date = Date(4_000_000_000_000L)
            override fun checkValidity() {}
            override fun checkValidity(date: Date?) {}
            override fun getVersion(): Int = 3
            override fun getSerialNumber(): BigInteger = BigInteger.ONE
            override fun getSubjectDN(): Principal = subjectX500Principal
            override fun getIssuerDN(): Principal = issuerX500Principal
            override fun getTBSCertificate(): ByteArray = encoded
            override fun getSignature(): ByteArray = encoded
            override fun getSigAlgName(): String = "SHA256withRSA"
            override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
            override fun getSigAlgParams(): ByteArray? = null
            override fun getIssuerUniqueID(): BooleanArray? = null
            override fun getSubjectUniqueID(): BooleanArray? = null
            override fun getKeyUsage(): BooleanArray? = null
            override fun getBasicConstraints(): Int = -1
            override fun verify(key: PublicKey?) {}
            override fun verify(key: PublicKey?, sigProvider: String?) {}
            override fun toString(): String = "FakeCert"
            override fun hasUnsupportedCriticalExtension(): Boolean = false
            override fun getCriticalExtensionOIDs(): Set<String> = emptySet()
            override fun getNonCriticalExtensionOIDs(): Set<String> = emptySet()
            override fun getExtensionValue(oid: String?): ByteArray? = null
        }
    }
}

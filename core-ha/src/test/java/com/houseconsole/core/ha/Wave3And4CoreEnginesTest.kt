package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3And4CoreEnginesTest {

    @Test
    fun magicPassUrlNdefWifiQrAndHouseMemoryEngines() {
        val url = CoreMagicPassAndMemory.MagicPassEngine.buildPassUrl("https://home.example.com/", "hc1.abc.def")
        assertEquals("https://home.example.com/api/house_control/pass/hc1.abc.def", url)
        val httpsNdef = CoreMagicPassAndMemory.MagicPassEngine.buildNfcNdefUriRecordBytes(url)
        assertEquals(0x04.toByte(), httpsNdef[0])
        val httpNdef = CoreMagicPassAndMemory.MagicPassEngine.buildNfcNdefUriRecordBytes("http://192.168.1.5:8123/p")
        assertEquals(0x03.toByte(), httpNdef[0])
        assertEquals("WIFI:T:WPA;S:Oak\\;Net;P:pa\\:ss\\,1;;", CoreMagicPassAndMemory.MagicPassEngine.buildWifiQrString("Oak;Net", "pa:ss,1"))

        val drift = CoreMagicPassAndMemory.HouseMemoryEngine.detectSlowEquipmentDrift(
            entityId = "climate.living",
            label = "Living AC",
            baselineSamples = listOf(1.4, 1.5, 1.3, 1.4),
            recentSamples = listOf(0.9, 0.85, 0.8),
            higherIsBetter = true,
        )
        assertNotNull(drift)
        assertTrue(drift!!.driftPct >= 22)
        assertNull(
            CoreMagicPassAndMemory.HouseMemoryEngine.detectSlowEquipmentDrift(
                "climate.living", "Living AC", listOf(1.0, 1.0), listOf(0.5, 0.5),
            ),
        )
    }

    @Test
    fun energyMpcBillParserCareCircleShamirAndPrivacyShield() {
        val parsed = CoreEnergyMpcAndCare.EnergyMpcEngine.parseBillTextToTariff(
            "Usage Peak: $0.42/kWh | Off-Peak: $0.18/kWh | Solar Feed-in $0.07 | Daily supply $1.12",
        )
        assertEquals(4, parsed.matchedFields)
        assertEquals(0.42, parsed.peakRate!!, 0.001)
        assertEquals(0.18, parsed.offPeakRate!!, 0.001)
        assertEquals(0.07, parsed.exportRate!!, 0.001)
        assertEquals(1.12, parsed.dailySupply!!, 0.001)

        val secret = "Oakridge-Heirloom-Recovery-Key-2026!"
        val shares = CoreEnergyMpcAndCare.ShamirHeirloom2Of3.split2Of3(secret)
        assertEquals(3, shares.size)
        assertEquals(secret, CoreEnergyMpcAndCare.ShamirHeirloom2Of3.reconstructFromAny2(shares[0], shares[1]))
        assertEquals(secret, CoreEnergyMpcAndCare.ShamirHeirloom2Of3.reconstructFromAny2(shares[0], shares[2]))
        assertEquals(secret, CoreEnergyMpcAndCare.ShamirHeirloom2Of3.reconstructFromAny2(shares[1], shares[2]))
        assertNull(CoreEnergyMpcAndCare.ShamirHeirloom2Of3.reconstructFromAny2(shares[0], shares[0]))

        assertTrue(CoreEnergyMpcAndCare.CareCircleEngine.evaluateBreakGlass(setOf("alice", "bob")))
        assertFalse(CoreEnergyMpcAndCare.CareCircleEngine.evaluateBreakGlass(setOf("alice", "ALICE")))

        val treaty = CoreEnergyMpcAndCare.PeacekeeperEngine.computeRoomTreaty(
            listOf(
                CoreEnergyMpcAndCare.PeacekeeperEngine.MemberComfortPref("Alex", 20.0),
                CoreEnergyMpcAndCare.PeacekeeperEngine.MemberComfortPref("Sam", 23.0),
            ),
        )!!
        assertEquals(21.5, treaty.targetC, 0.01)

        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.VERIFIED_ZERO_WATT,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.verifyCameraZeroWatt("off", 0.0),
        )
        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.UNVERIFIED,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.verifyCameraZeroWatt("off", null),
        )
        assertEquals(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.CameraCutoffState.POWERED_ON,
            CoreEnergyMpcAndCare.PrivacyShieldEngine.verifyCameraZeroWatt("on", 0.0),
        )

        val salt = "salty"
        val normalHash = CoreEnergyMpcAndCare.PrivacyShieldEngine.hashPinHex("1234", salt)
        val duressHash = CoreEnergyMpcAndCare.PrivacyShieldEngine.hashPinHex("9999", salt)
        assertEquals(CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.NORMAL, CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("1234", normalHash, duressHash, salt))
        assertEquals(CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.SILENT_DURESS, CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("9999", normalHash, duressHash, salt))
        assertEquals(CoreEnergyMpcAndCare.PrivacyShieldEngine.PinMatchKind.MISMATCH, CoreEnergyMpcAndCare.PrivacyShieldEngine.evaluateDuressAwarePin("1234", normalHash, normalHash, salt))

        val pp = CoreEnergyMpcAndCare.PrivacyShieldEngine.GlasshouseMerklePassport.buildPassport(
            listOf(
                CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("local_only", "true"),
                CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("locks", "armed"),
            ),
            generatedAtMs = 1_700_000_000_000L,
        )
        assertTrue(CoreEnergyMpcAndCare.PrivacyShieldEngine.GlasshouseMerklePassport.verifyPassport(pp))
        assertFalse(
            CoreEnergyMpcAndCare.PrivacyShieldEngine.GlasshouseMerklePassport.verifyPassport(
                pp.copy(claims = listOf(CoreEnergyMpcAndCare.PrivacyShieldEngine.SafetyClaim("local_only", "false"))),
            ),
        )
    }
}

package com.houseconsole.app.update

import android.content.pm.PackageInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    private val sampleSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun parseOfferAcceptsValidReleaseManifest() {
        val json = """
            {"versionCode":503120,"versionName":"0.1.503120","apk":"house.apk","sha256":"$sampleSha"}
        """.trimIndent()

        val offer = Updater.parseOffer(json, defaultApk = "house.apk")
        assertEquals(503120, offer.code)
        assertEquals("0.1.503120", offer.name)
        assertEquals("house.apk", offer.apk)
        assertEquals(sampleSha, offer.sha256)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseOfferRejectsPathTraversalApkName() {
        val json = """{"versionCode":503120,"versionName":"0.1.503120","apk":"../evil.apk"}"""
        Updater.parseOffer(json, defaultApk = "house.apk")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseOfferRejectsMissingSha256() {
        val json = """{"versionCode":503120,"versionName":"0.1.503120","apk":"house.apk"}"""
        Updater.parseOffer(json, defaultApk = "house.apk")
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseOfferRejectsMalformedSha256() {
        val json = """{"versionCode":503120,"versionName":"0.1.503120","apk":"house.apk","sha256":"not-a-sha"}"""
        Updater.parseOffer(json, defaultApk = "house.apk")
    }

    @Test
    fun checkTransitionsOnlyToAvailableAndNeverStartsDownloadingOrInstalling() {
        val newer = Updater.Offer(code = 503200, name = "0.1.503200", apk = "house.apk", sha256 = sampleSha)
        val next = Updater.nextStatusAfterCheck(newer, currentVersionCode = 503100, currentStatus = Updater.Status.Idle)

        assertTrue("Update check must surface Status.Available, not auto-download/install", next is Updater.Status.Available)
        assertEquals(newer, (next as Updater.Status.Available).offer)

        // Up-to-date manifest clears stale Available back to Idle
        val same = Updater.Offer(code = 503100, name = "0.1.503100", apk = "house.apk")
        assertEquals(
            Updater.Status.Idle,
            Updater.nextStatusAfterCheck(same, currentVersionCode = 503100, currentStatus = next),
        )
    }

    @Test
    fun checkDoesNotClobberInProgressDownloadOrInstall() {
        val offer = Updater.Offer(code = 503200, name = "0.1.503200", apk = "house.apk")
        val downloading = Updater.Status.Downloading(offer, pct = 42)
        val installing = Updater.Status.Installing(offer)

        assertEquals(downloading, Updater.nextStatusAfterCheck(offer, 503100, downloading))
        assertEquals(installing, Updater.nextStatusAfterCheck(offer, 503100, installing))
    }

    @Test
    fun installStatusCallbacksHandleSuccessAbortAndFailureCleanly() {
        val offer = Updater.Offer(code = 503200, name = "0.1.503200", apk = "house.apk")

        assertNull(
            "Pending user confirmation should keep Installing status",
            Updater.nextStatusAfterInstallResult(PackageInstaller.STATUS_PENDING_USER_ACTION, null, offer),
        )
        assertEquals(
            Updater.Status.Idle,
            Updater.nextStatusAfterInstallResult(PackageInstaller.STATUS_SUCCESS, null, offer),
        )
        assertEquals(
            "Cancelling system install sheet should restore Available offer for later retry",
            Updater.Status.Available(offer),
            Updater.nextStatusAfterInstallResult(PackageInstaller.STATUS_FAILURE_ABORTED, "User cancelled", offer),
        )
        val failed = Updater.nextStatusAfterInstallResult(PackageInstaller.STATUS_FAILURE_STORAGE, "Not enough storage", offer)
        assertTrue(failed is Updater.Status.Failed)
        assertEquals("Not enough storage", (failed as Updater.Status.Failed).why)
        assertEquals(offer, failed.offer)
    }

    @Test
    fun bannerVisibilityRespectsDismissedVersionButReappearsForNewerBuildOrActiveProgress() {
        val v1 = Updater.Offer(code = 503200, name = "0.1.503200", apk = "house.apk")
        val v2 = Updater.Offer(code = 503250, name = "0.1.503250", apk = "house.apk")

        assertFalse(Updater.shouldShowBanner(Updater.Status.Idle, null))
        assertTrue(Updater.shouldShowBanner(Updater.Status.Available(v1), null))
        assertFalse("Dismissing v1 hides banner for v1", Updater.shouldShowBanner(Updater.Status.Available(v1), 503200))
        assertTrue("Newer build v2 re-shows banner even if v1 was dismissed", Updater.shouldShowBanner(Updater.Status.Available(v2), 503200))
        assertTrue(Updater.shouldShowBanner(Updater.Status.Downloading(v1, 25), 503200))
        assertTrue(Updater.shouldShowBanner(Updater.Status.Installing(v1), 503200))
        assertTrue(Updater.shouldShowBanner(Updater.Status.Failed("network", v1), 503200))
    }
}

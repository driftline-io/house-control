package com.houseconsole.app

import com.houseconsole.app.core.RtcPrivacyConfig
import com.houseconsole.app.core.RtcPrivacyPolicy
import com.houseconsole.app.doorbell.VisitorSnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityAndBoardReviewTest {

    @Test
    fun rtcPrivacy_rejectsPublicHostsWhenLocalOnly() {
        val pubHost = RtcPrivacyConfig(localOnly = true, customTurnUrl = "turn:turn.evil.com:3478")
        assertTrue(RtcPrivacyPolicy.resolveIceServers(pubHost).isEmpty())

        val lanHost = RtcPrivacyConfig(localOnly = true, customTurnUrl = "turn:192.168.1.50:3478")
        assertEquals(1, RtcPrivacyPolicy.resolveIceServers(lanHost).size)

        val mdnsHost = RtcPrivacyConfig(localOnly = true, customStunUrl = "stun:nas.local:3478")
        assertEquals(1, RtcPrivacyPolicy.resolveIceServers(mdnsHost).size)
    }

    @Test
    fun visitorSnapshots_blocksPathTraversalAndPrunesByTtl() {
        val dir: File = Files.createTempDirectory("hc_sec_snaps").toFile()
        try {
            val store = VisitorSnapshotStore(dir, maxKeep = 5)
            val s1 = store.save(byteArrayOf(1, 2, 3), "camera.front", "Old", ts = 1_000L)!!
            store.save(byteArrayOf(4, 5, 6), "camera.front", "New", ts = 100_000L)!!
            val evil = s1.copy(fileName = "../../etc/passwd")
            // fileFor strips path traversal to canonical basename inside dir
            val safe = store.fileFor(evil)
            assertNotNull(safe)
            assertEquals(dir.canonicalFile, safe!!.parentFile)

            assertEquals(1, store.pruneOlderThan(ttlMs = 50_000L, nowMs = 100_000L))
            assertEquals(1, store.list().size)
        } finally {
            dir.deleteRecursively()
        }
    }
}

package com.houseconsole.app

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.BatteryWatchEntry
import com.houseconsole.app.core.BatteryWatchStatus
import com.houseconsole.app.core.GlancePriorityPolicy
import com.houseconsole.app.core.GlanceSeverity
import com.houseconsole.app.core.HaAutoDiscovery
import com.houseconsole.app.core.RtcPrivacyConfig
import com.houseconsole.app.core.RtcPrivacyPolicy
import com.houseconsole.app.core.RuntimeCapabilityRegistry
import com.houseconsole.app.core.SecurityItemKind
import com.houseconsole.app.core.SecurityReadinessPolicy
import com.houseconsole.app.core.SecuritySensorSnapshot
import com.houseconsole.app.core.WasteBin
import com.houseconsole.app.doorbell.VisitorSnapshotStore
import com.houseconsole.app.kiosk.FleetProfile
import com.houseconsole.app.kiosk.RemoteAdminConfig
import com.houseconsole.app.kiosk.RemoteAdminRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SecurityAndBoardReviewTest {

    @Test
    fun remoteAdmin_failsClosedWithoutTokenAndEscapesHtmlAndJson() {
        val noToken = RemoteAdminConfig(enabled = true, apiToken = "")
        val fleet = FleetProfile(group = "home", theme = "dark")
        assertFalse(RemoteAdminRouter.isAuthorized(null, noToken))
        assertEquals(401, RemoteAdminRouter.handle("GET", "/api/status", "", null, noToken, "Tab", 80, false, fleet).statusCode)
        assertEquals(401, RemoteAdminRouter.handle("POST", "/api/wake", "", null, noToken, "Tab", 80, false, fleet).statusCode)

        val withToken = RemoteAdminConfig(enabled = true, apiToken = "tok-99")
        val nav = RemoteAdminRouter.handle("POST", "/api/navigate", """a"b\c""", "Bearer tok-99", withToken, "Tab", 80, false, fleet)
        assertEquals(200, nav.statusCode)
        assertTrue(nav.body.contains("""\"b\\c"""))

        val html = RemoteAdminRouter.renderSetupHtml("""<script>"x'&</script>""", 50, "g")
        assertFalse(html.contains("<script>\"x'"))
        assertTrue(html.contains("&lt;script&gt;&quot;x&#39;&amp;"))
    }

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

    @Test
    fun autoDiscoveryGlancePriorityAndCapabilityRegistry_workEndToEnd() {
        val draft = HaAutoDiscovery.discover(
            listOf("camera.front_doorbell", "light.kitchen", "sensor.solar_power", "lock.front_door"),
            deviceLocale = "fr-FR",
        )
        assertEquals("fr", draft.detectedLocale)
        assertTrue(draft.moduleAvailability.hasLights)
        assertTrue(draft.moduleAvailability.hasCameras)
        assertEquals(listOf("sensor.gone"), HaAutoDiscovery.missingEntities(listOf("light.kitchen", "sensor.gone"), setOf("light.kitchen")))

        val rep = SecurityReadinessPolicy.evaluate(
            listOf(SecuritySensorSnapshot("binary_sensor.back_door", "Back Door", SecurityItemKind.DOOR, true)),
        )
        val items = GlancePriorityPolicy.collectAttentionItems(
            securityReport = rep,
            bins = listOf(WasteBin("b1", "Recycling", nextDateIso = java.time.LocalDate.now().toString())),
            lowBatteries = listOf(BatteryWatchEntry("sensor.lock_bat", "Front Lock", 8, BatteryWatchStatus.CRITICAL)),
            upkeepTasks = emptyList(),
        )
        assertEquals(GlanceSeverity.CRITICAL, GlancePriorityPolicy.topAlert(items)?.severity)

        val caps = RuntimeCapabilityRegistry.snapshot(AppConfig(homeName = "Oakridge"))
        assertTrue(caps.size >= 12)
        assertNull(GlancePriorityPolicy.topAlert(emptyList()))
    }
}

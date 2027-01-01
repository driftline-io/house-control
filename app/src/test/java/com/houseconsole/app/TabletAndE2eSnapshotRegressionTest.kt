package com.houseconsole.app

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.TabAttentionItem
import com.houseconsole.app.core.TabAttentionSeverity
import com.houseconsole.app.core.TactileAudioEngine
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.ConsoleSettings
import com.houseconsole.app.ui.ConsoleShell
import com.houseconsole.app.ui.DirectPullSlattedBlind
import com.houseconsole.app.ui.LocalAmbientOptics
import com.houseconsole.app.ui.LocalMotionLevel
import com.houseconsole.app.ui.LocalWc
import com.houseconsole.app.ui.MagneticDeadboltThrowControl
import com.houseconsole.app.ui.MotionLevel
import com.houseconsole.app.ui.PhoneMoreNavigationSheet
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.TabAttentionBanner
import com.houseconsole.app.ui.TabSortMode
import com.houseconsole.app.ui.TabSortPill
import com.houseconsole.app.ui.WallReadabilityPreviewCard
import com.houseconsole.app.ui.WcCard
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.app.ui.WeightedRotaryDial
import com.houseconsole.core.ha.CoreTactileAndSpatialPhysics
import com.houseconsole.core.ha.GeneratedSharedContracts
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Tablet (`1280x800dp`) Compose semantic snapshots, pure-JDK RFC 6455 loopback WebSocket
 * E2E smoke test, and coordinator / tactile audio / contract verification tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1280dp-h800dp-xhdpi")
class TabletAndE2eSnapshotRegressionTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun TabletHarness(
        dark: Boolean = false,
        fontScale: Float = 1.0f,
        motionLevel: MotionLevel = MotionLevel.FULL,
        optics: CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec =
            CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec(),
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalWc provides if (dark) WcTokens.Dark else WcTokens.Light,
            LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            LocalMotionLevel provides motionLevel,
            LocalAmbientOptics provides optics,
        ) {
            content()
        }
    }

    private fun collectText(node: SemanticsNode, out: MutableList<String>) {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { out += it.text }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { out += it }
        node.children.forEach { collectText(it, out) }
    }

    private fun renderAndCollect(
        dark: Boolean = false,
        fontScale: Float = 1.0f,
        motionLevel: MotionLevel = MotionLevel.FULL,
        optics: CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec =
            CoreTactileAndSpatialPhysics.AmbientOpticsEngine.SurfaceRimSpec(),
        content: @Composable () -> Unit,
    ): List<String> {
        composeRule.setContent {
            TabletHarness(dark, fontScale, motionLevel, optics, content)
        }
        composeRule.waitForIdle()
        val texts = mutableListOf<String>()
        composeRule.onAllNodes(isRoot(), useUnmergedTree = false).fetchSemanticsNodes()
            .forEach { collectText(it, texts) }
        return texts
    }

    private fun assertTabletTactileAtelier(dark: Boolean, fontScale: Float, motion: MotionLevel) {
        val blind = Entity(
            id = "cover.study_blind",
            state = "open",
            attrs = buildJsonObject {
                put("friendly_name", "Study Blind")
                put("current_position", 65)
            },
            lastChanged = 0.0,
        )
        val lock = Entity(
            id = "lock.front_door",
            state = "locked",
            attrs = buildJsonObject { put("friendly_name", "Front Door") },
            lastChanged = 0.0,
        )

        val out = renderAndCollect(dark = dark, fontScale = fontScale, motionLevel = motion) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WeightedRotaryDial(
                    value = 21.5,
                    min = 16.0,
                    max = 30.0,
                    step = 0.5,
                    color = WcTokens.Amber,
                    label = "COOL TO",
                    now = 22.5,
                    formatValue = { "%.1f°".format(it) },
                    onSet = {},
                )
                DirectPullSlattedBlind(entity = blind, onCommitPosition = {})
                MagneticDeadboltThrowControl(lock = lock, onToggleLock = {})
            }
        }
        assertTrue(out.any { it.contains("COOL TO") })
        assertTrue(out.any { it.contains("21.5") })
        assertTrue(out.any { it.contains("65% open") })
        assertTrue(out.any { it.contains("Front Door") })
    }

    @Test
    fun tabletTactileAtelierRendersLight() = assertTabletTactileAtelier(dark = false, fontScale = 1.0f, motion = MotionLevel.FULL)

    @Test
    fun tabletTactileAtelierRendersDarkLargeStill() = assertTabletTactileAtelier(dark = true, fontScale = 1.3f, motion = MotionLevel.STILL)

    @Test
    fun tabletConsoleShellLightRendersRailAndContent() {
        val out = renderAndCollect(dark = false, fontScale = 1.0f, motionLevel = MotionLevel.FULL) {
            ConsoleShell(Tab.Overview, onTab = {}) {
                Text("Oakridge House")
            }
        }
        assertTrue(out.any { it.contains("Home") })
        assertTrue(out.any { it.contains("Oakridge House") })
    }

    @Test
    fun tabletTabAttentionBannerRendersViewAndDismiss() {
        val items = listOf(
            TabAttentionItem(
                id = "mould:bath",
                tab = Tab.Areas,
                title = "High mould risk · Bathroom",
                detail = "Humidity 88% near dew point.",
                severity = TabAttentionSeverity.IMPORTANT,
                targetSubView = "climate",
                targetAreaId = "bath",
            ),
        )
        val out = renderAndCollect(dark = false, fontScale = 1.0f, motionLevel = MotionLevel.STILL) {
            TabAttentionBanner(items = items, onOpenTarget = {}, onDismiss = {})
        }
        assertTrue(out.any { it.contains("High mould risk") })
        assertTrue(out.any { it.contains("View") })
        assertTrue(out.any { it.contains("Got it") })
    }

    @Test
    fun tabletTabAttentionBannerHidesNoopViewAndClicksFamilyChatView() {
        var opened: TabAttentionItem? = null
        val secLock = TabAttentionItem(
            id = "lock_open:lock.side",
            tab = Tab.Security,
            title = "Side Door unlocked",
            detail = "Review Locks & Cams to lock up.",
            severity = TabAttentionSeverity.IMPORTANT,
            targetSubView = "security",
        )
        val famUnread = TabAttentionItem(
            id = "family:unread",
            tab = Tab.Family,
            title = "1 unread family message",
            detail = "Alex: Home in 10",
            severity = TabAttentionSeverity.IMPORTANT,
            targetSubView = "family",
            stickyUntilResolved = true,
            targetChatPeerId = "family",
            targetMessageId = "m1",
        )
        composeRule.setContent {
            TabletHarness(dark = false, fontScale = 1.0f, motionLevel = MotionLevel.STILL) {
                Column {
                    TabAttentionBanner(items = listOf(secLock), currentSubView = "security", onOpenTarget = {}, onDismiss = {})
                    TabAttentionBanner(items = listOf(famUnread), currentSubView = "family", onOpenTarget = { opened = it }, onDismiss = {})
                }
            }
        }
        composeRule.waitForIdle()
        // Only the family unread item should render a View button (the already-on-security item hides it).
        composeRule.onNodeWithText("View").performClick()
        assertEquals("family", opened?.targetChatPeerId)
        assertEquals("m1", opened?.targetMessageId)
    }

    @Test
    fun phoneMoreSheetRendersCleanNumericAndCriticalBadges() {
        val out = renderAndCollect(dark = true, fontScale = 1.0f, motionLevel = MotionLevel.STILL) {
            PhoneMoreNavigationSheet(
                activeTab = Tab.Areas,
                gridTabs = listOf(Tab.Devices, Tab.Cars, Tab.Security),
                badges = mapOf(Tab.Devices to 1, Tab.Security to 12),
                criticalTabs = setOf(Tab.Security),
                activeTimerCount = 0,
                onDismiss = {},
                onSelectTab = {},
                onCustomizeMenu = null,
                onTimers = null,
                onIntercom = null,
                onYouTubeMusic = null,
                onHomeAssistant = null,
            )
        }
        assertTrue(out.any { it.contains("Manage") })
        assertTrue(out.any { it.contains("Vehicles") })
        assertTrue(out.any { it.contains("Security") })
        assertTrue(out.any { it == "1" })
        assertTrue(out.any { it == "9+" })
    }

    @Test
    fun tabletReadabilitySortAndWcCardOpticsRenderAcrossModes() {
        val activeRim = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = 20.0,
            sunAzimuthDeg = 215.0,
            avgRoomKelvin = 3000,
            isDark = true,
            enabled = true,
            isStill = false,
        )
        val disabledRim = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = 20.0,
            sunAzimuthDeg = 215.0,
            avgRoomKelvin = 3000,
            isDark = true,
            enabled = false,
            isStill = false,
        )
        val stillRim = CoreTactileAndSpatialPhysics.AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg = 20.0,
            sunAzimuthDeg = 215.0,
            avgRoomKelvin = 3000,
            isDark = false,
            enabled = true,
            isStill = true,
        )
        assertTrue(activeRim.alpha > 0f)
        assertEquals(0f, disabledRim.alpha, 1e-6f)
        assertTrue(stillRim.alpha > 0f)

        val out = renderAndCollect(dark = true, fontScale = 1.3f, motionLevel = MotionLevel.STILL, optics = activeRim) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                WallReadabilityPreviewCard(AppConfig(dimScheduleEnabled = true))
                TabSortPill(mode = TabSortMode.ALPHA, onToggle = {})
                WcCard(padding = 16.dp) { Text("Sun-Azimuth Rim Active") }
            }
        }
        assertTrue(out.any { it.contains("READABILITY", ignoreCase = true) })
        assertTrue(out.any { it.contains("A–Z") })
        assertTrue(out.any { it.contains("Sun-Azimuth Rim Active") })
    }

    @Test
    fun coordinatorAudioTiersContractsAndMotionPhysics() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val prefs = ctx.getSharedPreferences("coordinator_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val coord = MainConsoleCoordinator()
        coord.hydrateIfNeeded(prefs)
        coord.openArea("living")
        assertEquals("living", coord.navController.openAreaState.value)
        assertNull(coord.lastReturnedAreaId.value)

        val closed = coord.closeAreaToGrid()
        assertEquals("living", closed)
        assertEquals("living", coord.lastReturnedAreaId.value)
        assertNull(coord.navController.openAreaState.value)
        coord.clearReturnedAreaHighlight()
        assertNull(coord.lastReturnedAreaId.value)

        coord.wakeFromAmbient(swallowWakeTouch = true, nowMs = 1_000L)
        assertTrue(coord.handleWakeTouchOrSwallow(42f, 84f, nowMs = 1_100L))
        assertEquals(42f, coord.wakeBloomOrigin.value?.x)
        assertEquals(84f, coord.wakeBloomOrigin.value?.y)
        assertFalse(coord.handleWakeTouchOrSwallow(10f, 20f, nowMs = 1_500L))

        val saved = ConsoleSettings(theme = "dark", rightNow = false, resetAt = 77L, hidden = setOf("a"), liveOverviewCameraIds = setOf("camera.front"))
        coord.saveConsoleSettings(prefs, saved)
        assertEquals(saved, coord.loadConsoleSettings(prefs))

        assertEquals(0, TactileAudioEngine.tierIndexForPitch(0.88f))
        assertEquals(1, TactileAudioEngine.tierIndexForPitch(1.00f))
        assertEquals(2, TactileAudioEngine.tierIndexForPitch(1.12f))
        assertEquals(1, TactileAudioEngine.tierIndexForPitch(Float.NaN))

        assertEquals(HouseControlProtocol.PROTOCOL_VERSION, GeneratedSharedContracts.MANIFEST.protocolVersion)
        assertEquals(HouseControlProtocol.TRACKED_SECTIONS, GeneratedSharedContracts.TRACKED_SECTIONS)
        assertEquals(21.0, CoreTactileAndSpatialPhysics.RotaryDialPhysics.computeFlingTarget(20.0, 500.0, 16.0, 30.0, 0.5), 1e-6)
        assertTrue(CoreTactileAndSpatialPhysics.DeadboltThrowPhysics.crossedMidDetent(0.45f, 0.55f))
    }

    @Test
    fun loopbackWebSocketAuthAndPingSmokeTest() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        server.soTimeout = 5_000
        val serverErr = AtomicReference<Throwable?>(null)
        val serverThread = thread(start = true, isDaemon = true, name = "loopback-ws") {
            try {
                server.accept().use { sock ->
                    sock.soTimeout = 5_000
                    val rawIn = BufferedInputStream(sock.getInputStream())
                    val dataIn = DataInputStream(rawIn)
                    val out = sock.getOutputStream()

                    val reqLines = mutableListOf<String>()
                    val buf = StringBuilder()
                    while (true) {
                        val b = rawIn.read()
                        if (b == -1) break
                        buf.append(b.toChar())
                        if (buf.endsWith("\r\n\r\n")) {
                            reqLines += buf.toString().split("\r\n").filter { it.isNotEmpty() }
                            break
                        }
                    }
                    val wsKey = reqLines.first { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                        .substringAfter(":").trim()
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1")
                            .digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.UTF_8)),
                    )
                    out.write(
                        ("HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(StandardCharsets.US_ASCII),
                    )
                    out.flush()

                    writeWsText(out, """{"type":"auth_required"}""")
                    val authFrame = readWsText(dataIn)
                    assertTrue("Expected auth frame, got $authFrame", authFrame.contains("\"auth\""))
                    writeWsText(out, """{"type":"auth_ok"}""")

                    val pingFrame = readWsText(dataIn)
                    assertTrue("Expected ping frame, got $pingFrame", pingFrame.contains("house_control/ping"))
                    writeWsText(out, """{"id":1,"type":"result","success":true,"result":{"protocol_version":"2.1.0"}}""")
                    out.write(byteArrayOf(0x88.toByte(), 0x00))
                    out.flush()
                    runCatching { while (dataIn.read() != -1) Unit }
                }
            } catch (t: Throwable) {
                serverErr.set(t)
            } finally {
                runCatching { server.close() }
            }
        }

        val done = CountDownLatch(1)
        val received = mutableListOf<String>()
        val clientErr = AtomicReference<Throwable?>(null)
        val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        val ws = client.newWebSocket(
            Request.Builder().url("ws://127.0.0.1:${server.localPort}/api/websocket").build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    received += text
                    when {
                        text.contains("auth_required") -> webSocket.send("""{"type":"auth","access_token":"tok"}""")
                        text.contains("auth_ok") -> webSocket.send("""{"id":1,"type":"house_control/ping"}""")
                        text.contains("\"result\"") -> {
                            webSocket.close(1000, "done")
                            done.countDown()
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (done.count > 0L) clientErr.set(t)
                    done.countDown()
                }
            },
        )
        try {
            assertTrue("Loopback WebSocket timed out", done.await(5, TimeUnit.SECONDS))
            serverThread.join(2_000)
            assertNull("Client WS error: ${clientErr.get()}", clientErr.get())
            assertNull("Server WS error: ${serverErr.get()}", serverErr.get())
            assertTrue(received.any { it.contains("protocol_version") && it.contains("2.1.0") })
        } finally {
            ws.cancel()
            runCatching { server.close() }
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }
    }

    private fun writeWsText(out: OutputStream, text: String) {
        val payload = text.toByteArray(StandardCharsets.UTF_8)
        out.write(0x81)
        out.write(payload.size)
        out.write(payload)
        out.flush()
    }

    private fun readWsText(input: DataInputStream): String {
        val b0 = input.readUnsignedByte()
        assertEquals("Expected text frame", 0x1, b0 and 0x0F)
        val b1 = input.readUnsignedByte()
        val masked = (b1 and 0x80) != 0
        var len = b1 and 0x7F
        if (len == 126) len = input.readUnsignedShort()
        val mask = if (masked) ByteArray(4).also { input.readFully(it) } else null
        val payload = ByteArray(len)
        input.readFully(payload)
        if (mask != null) {
            for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        }
        return String(payload, StandardCharsets.UTF_8)
    }
}

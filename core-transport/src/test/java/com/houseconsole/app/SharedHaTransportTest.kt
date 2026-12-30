package com.houseconsole.app

import com.houseconsole.app.core.SecretKeyValueStore
import com.houseconsole.app.core.SharedHaHttpFactory
import com.houseconsole.app.core.SharedTlsPinStore
import com.houseconsole.app.core.SharedTofuTlsManager
import com.houseconsole.app.ha.SharedHaWsEngine
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsCertPin
import com.houseconsole.core.ha.CoreReliabilityAndRules.TlsPinVerdict
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private class MemorySecretStore : SecretKeyValueStore {
    private val map = ConcurrentHashMap<String, String>()
    override fun get(name: String): String? = map[name]
    override fun put(name: String, value: String?) {
        if (value == null) map.remove(name) else map[name] = value
    }
}

class SharedHaTransportTest {
    @Test
    fun pinStoreStoresVerifiesAndClearsInMemory() {
        val secrets = MemorySecretStore()
        val store = SharedTlsPinStore(secrets)
        val mgr = SharedTofuTlsManager(store)
        val pin = TlsCertPin(hostPort = "ha.example.com:443", sha256Hex = "spki:abcdef", subjectCn = "ha.example.com")
        store.pin(pin)
        assertEquals(TlsPinVerdict.MATCHED, store.verify("ha.example.com:443", "spki:abcdef"))
        assertEquals(TlsPinVerdict.MISMATCH, store.verify("ha.example.com:443", "spki:123456"))
        assertEquals(TlsPinVerdict.UNPINNED, store.verify("other.local:8123", "spki:abcdef"))
        mgr.dismissPendingReview()
        store.unpin("ha.example.com:443")
        assertTrue(store.allPins().isEmpty())
        store.pin(pin)
        store.clearInMemory()
        assertTrue(store.allPins().isEmpty())
    }

    @Test
    fun httpFactoryBlocksCleartextToRemoteHosts() {
        val client = SharedHaHttpFactory.buildClient(tlsManager = null, isLocalUrl = { it.contains("127.0.0.1") })
        val noRedir = SharedHaHttpFactory.buildNoRedirectClient(client)
        assertEquals(false, noRedir.followRedirects)
        try {
            client.newCall(Request.Builder().url("http://example.com/api/config").build()).execute()
            fail("Expected IOException blocking cleartext HTTP to remote host")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("Blocked cleartext HTTP"))
        }
    }

    @Test
    fun restServiceCallAndLoopbackWebSocketEngineWorkEndToEnd() = runBlocking {
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val ready = CountDownLatch(1)
        val serverThread = thread(isDaemon = true) {
            ready.countDown()
            runCatching {
                // Request 1: REST /api/services/light/turn_on
                server.accept().use { sock ->
                    val r = BufferedReader(InputStreamReader(sock.getInputStream()))
                    var line = r.readLine()
                    var contentLen = 0
                    while (!line.isNullOrEmpty()) {
                        if (line.lowercase().startsWith("content-length:")) contentLen = line.substringAfter(':').trim().toInt()
                        line = r.readLine()
                    }
                    repeat(contentLen) { r.read() }
                    sock.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n[]".toByteArray())
                    sock.getOutputStream().flush()
                }
                // Request 2: WebSocket handshake + auth + RPC + alert_answer + close
                server.accept().use { sock ->
                    val input = sock.getInputStream()
                    val out = sock.getOutputStream()
                    val headerBuf = StringBuilder()
                    while (!headerBuf.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) return@thread
                        headerBuf.append(b.toChar())
                    }
                    val key = headerBuf.lines().first { it.lowercase().startsWith("sec-websocket-key:") }.substringAfter(':').trim()
                    val accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
                    )
                    out.write(
                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
                    )
                    out.flush()

                    fun sendText(s: String) {
                        val data = s.toByteArray(Charsets.UTF_8)
                        out.write(0x81)
                        if (data.size < 126) out.write(data.size)
                        else { out.write(126); out.write((data.size shr 8) and 0xFF); out.write(data.size and 0xFF) }
                        out.write(data)
                        out.flush()
                    }

                    fun readClientText(): String? {
                        val b0 = input.read()
                        if (b0 < 0 || (b0 and 0x0F) == 0x8) return null
                        val b1 = input.read()
                        val masked = (b1 and 0x80) != 0
                        var len = b1 and 0x7F
                        if (len == 126) len = ((input.read() and 0xFF) shl 8) or (input.read() and 0xFF)
                        val mask = if (masked) ByteArray(4) { input.read().toByte() } else ByteArray(0)
                        val payload = ByteArray(len) { i ->
                            val raw = input.read().toByte()
                            if (masked) (raw.toInt() xor mask[i % 4].toInt()).toByte() else raw
                        }
                        return String(payload, Charsets.UTF_8)
                    }

                    sendText("""{"type":"auth_required"}""")
                    val authMsg = readClientText().orEmpty()
                    assertTrue(authMsg.contains("tok-123"))
                    sendText("""{"type":"auth_ok"}""")

                    repeat(2) {
                        val msg = readClientText() ?: return@repeat
                        val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(msg)?.groupValues?.get(1) ?: "1"
                        if (msg.contains("alert_answer")) {
                            sendText("""{"id":$id,"type":"result","success":true,"result":{"call":{"call_id":"c1","preset":"doorbell","state":"answered","title":"Door","body":"Hi"}}}""")
                        } else {
                            sendText("""{"id":$id,"type":"result","success":true,"result":{"ok":true}}""")
                        }
                    }
                    sendText("""{"id":99,"type":"event","event":{}}""")
                }
            }
        }
        ready.await(2, TimeUnit.SECONDS)

        val http = SharedHaHttpFactory.buildClient(isLocalUrl = { true })
        val noRedir = SharedHaHttpFactory.buildNoRedirectClient(http)
        val restRes = SharedHaWsEngine.callRestService(
            noRedirectHttp = noRedir,
            baseUrl = "http://127.0.0.1:$port",
            token = "tok-123",
            domain = "light",
            service = "turn_on",
            entityIds = listOf("light.kitchen"),
            data = buildJsonObject { put("brightness_pct", 50) },
            isLocalUrl = { true },
        )
        assertTrue(restRes.isSuccess)

        val engine = SharedHaWsEngine(http)
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = launch {
            runCatching {
                engine.connectAndRun(
                    wsUrl = "ws://127.0.0.1:$port/api/websocket",
                    tokenProvider = { "tok-123" },
                    onAuthOk = { e ->
                        launch {
                            val r = e.rpc("ping") as JsonObject
                            assertEquals("true", (r["ok"] as JsonPrimitive).content)
                            val call = e.answerAlertCall("c1", "tv")
                            assertEquals("c1", call?.callId)
                            e.close("test_done")
                            done.complete(Unit)
                        }
                    },
                    onEntityEvent = { _, _ -> },
                )
            }
        }
        kotlinx.coroutines.withTimeout(5_000L) { done.await() }
        job.cancel()
        server.close()
        serverThread.join(1_000)
    }
}

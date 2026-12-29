package com.houseconsole.app.ha

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.AppConfigStore
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.core.Secrets
import com.houseconsole.app.core.ServiceCallSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.KeyGenerator
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HaSocketLoopbackTest {

    /** Minimal self-contained RFC 6455 + HTTP loopback server emulating Home Assistant. */
    private class LoopbackHaServer(
        private val rejectServiceCalls: Boolean = false,
        private val return401OnConfig: Boolean = false,
        private val sendMalformedAfterAuth: Boolean = false,
    ) : AutoCloseable {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = server.localPort
        val connections = AtomicInteger(0)
        val receivedTypes = CopyOnWriteArrayList<String>()
        private val activeSockets = CopyOnWriteArrayList<Socket>()
        @Volatile private var activeWsOut: OutputStream? = null
        private val running = AtomicBoolean(true)
        private val acceptThread = Thread({
            while (running.get()) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                activeSockets += sock
                Thread({ handleClient(sock) }, "ha-loopback-conn").apply { isDaemon = true; start() }
            }
        }, "ha-loopback-accept").apply { isDaemon = true; start() }

        fun dropActiveConnection() {
            activeSockets.forEach { runCatching { it.close() } }
            activeSockets.clear()
        }

        private fun handleClient(sock: Socket) {
            try {
                sock.soTimeout = 10_000
                val inp = BufferedInputStream(sock.getInputStream())
                val out = sock.getOutputStream()
                val headerBuf = StringBuilder()
                while (true) {
                    val b = inp.read()
                    if (b < 0) return
                    headerBuf.append(b.toChar())
                    if (headerBuf.endsWith("\r\n\r\n")) break
                    if (headerBuf.length > 8192) return
                }
                val headers = headerBuf.toString().lines()
                val reqLine = headers.firstOrNull().orEmpty()
                val wsKey = headers.firstOrNull { it.startsWith("Sec-WebSocket-Key:", ignoreCase = true) }
                    ?.substringAfter(':')?.trim()

                if (wsKey == null) {
                    val (status, body) = when {
                        return401OnConfig && reqLine.contains("/api/config") -> "401 Unauthorized" to """{"message":"Invalid auth"}"""
                        reqLine.contains("/api/config") -> "200 OK" to """{"location_name":"Loopback House"}"""
                        else -> "404 Not Found" to "{}"
                    }
                    val resp = "HTTP/1.1 $status\r\nContent-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body"
                    out.write(resp.toByteArray(Charsets.UTF_8))
                    out.flush()
                    return
                }

                val accept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1").digest((wsKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.UTF_8)),
                )
                val upgrade = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
                out.write(upgrade.toByteArray(Charsets.UTF_8))
                out.flush()
                connections.incrementAndGet()
                activeWsOut = out

                sendText(out, """{"type":"auth_required","ha_version":"2026.12.0"}""")
                while (running.get() && !sock.isClosed) {
                    val text = readFrame(inp) ?: break
                    val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
                    val type = obj["type"]?.jsonPrimitive?.content.orEmpty()
                    val id = obj["id"]?.jsonPrimitive?.intOrNull
                    receivedTypes += type
                    when (type) {
                        "auth" -> {
                            sendText(out, """{"type":"auth_ok","ha_version":"2026.12.0"}""")
                            if (sendMalformedAfterAuth) {
                                sendText(out, "{not-valid-json")
                            }
                        }
                        "auth/current_user" -> if (id != null) sendResult(out, id, buildJsonObject {
                            put("id", "u_admin"); put("name", "Admin"); put("is_admin", true); put("is_owner", true)
                        })
                        "get_config" -> if (id != null) sendResult(out, id, buildJsonObject {
                            put("time_zone", "UTC")
                            put("country", "AU")
                            put("unit_system", buildJsonObject { put("temperature", "°C"); put("length", "km") })
                        })
                        "subscribe_entities" -> if (id != null) {
                            sendResult(out, id, JsonObject(emptyMap()))
                            sendText(out, buildJsonObject {
                                put("id", id)
                                put("type", "event")
                                put("event", buildJsonObject {
                                    put("a", buildJsonObject {
                                        put("light.kitchen", buildJsonObject {
                                            put("s", "on")
                                            put("a", buildJsonObject { put("friendly_name", "Kitchen Light") })
                                            put("lc", 1_700_000_000.0)
                                        })
                                    })
                                })
                            }.toString())
                        }
                        "call_service" -> if (id != null) {
                            if (rejectServiceCalls) {
                                sendText(out, buildJsonObject {
                                    put("id", id)
                                    put("type", "result")
                                    put("success", false)
                                    put("error", buildJsonObject { put("code", "service_failed"); put("message", "Denied by loopback") })
                                }.toString())
                            } else {
                                sendResult(out, id, JsonObject(emptyMap()))
                            }
                        }
                        "config/area_registry/list",
                        "config/entity_registry/list",
                        "config/device_registry/list",
                        "config/floor_registry/list",
                        "config/label_registry/list",
                        "config/auth/list",
                        -> if (id != null) sendText(out, """{"id":$id,"type":"result","success":true,"result":[]}""")
                        else -> if (id != null) sendText(out, """{"id":$id,"type":"result","success":false,"error":{"code":"unknown","message":"unsupported"}}""")
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { sock.close() }
                activeSockets.remove(sock)
            }
        }

        private fun sendResult(out: OutputStream, id: Int, result: JsonObject) {
            sendText(out, buildJsonObject { put("id", id); put("type", "result"); put("success", true); put("result", result) }.toString())
        }

        private fun sendText(out: OutputStream, text: String) {
            val payload = text.toByteArray(Charsets.UTF_8)
            val frame = ByteArrayOutputStream()
            frame.write(0x81)
            when {
                payload.size < 126 -> frame.write(payload.size)
                payload.size <= 0xFFFF -> {
                    frame.write(126)
                    frame.write((payload.size ushr 8) and 0xFF)
                    frame.write(payload.size and 0xFF)
                }
                else -> {
                    frame.write(127)
                    val len = payload.size.toLong()
                    for (s in 56 downTo 0 step 8) frame.write(((len ushr s) and 0xFF).toInt())
                }
            }
            frame.write(payload)
            synchronized(out) { out.write(frame.toByteArray()); out.flush() }
        }

        private fun readFrame(inp: InputStream): String? {
            val b0 = inp.read(); if (b0 < 0) return null
            val b1 = inp.read(); if (b1 < 0) return null
            val opcode = b0 and 0x0F
            if (opcode == 0x08) return null
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) len = ((inp.read().toLong() shl 8) or inp.read().toLong())
            else if (len == 127L) {
                len = 0L
                repeat(8) { len = (len shl 8) or (inp.read().toLong() and 0xFF) }
            }
            if (len < 0 || len > 1_048_576) return null
            val mask = ByteArray(4)
            if (masked) inp.readNBytes(mask, 0, 4)
            val data = ByteArray(len.toInt())
            var off = 0
            while (off < data.size) {
                val n = inp.read(data, off, data.size - off)
                if (n <= 0) return null
                off += n
            }
            if (masked) for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            return if (opcode == 0x01) String(data, Charsets.UTF_8) else ""
        }

        override fun close() {
            running.set(false)
            dropActiveConnection()
            runCatching { server.close() }
            acceptThread.join(1000)
        }
    }

    private fun awaitCondition(timeoutMs: Long = 8_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(25)
        }
        fail("Timed out waiting for condition after ${timeoutMs}ms")
    }

    @Test
    fun loopbackHandshake_malformedFrame_serviceFailure_andReconnect(): Unit = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val http = OkHttpClient.Builder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).build()
        val secrets = Secrets(ctx).also { s ->
            val testKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            Secrets::class.java.getDeclaredField("cachedKey").apply { isAccessible = true; set(s, testKey) }
        }
        val store = AppConfigStore(ctx, secrets)
        val server = LoopbackHaServer(rejectServiceCalls = true, return401OnConfig = true, sendMalformedAfterAuth = true)
        val auth = Auth(ctx, http, secrets, store)
        val ha = HaSocket(scope, http, auth)
        try {
            store.save(AppConfig(haLocalUrl = "http://127.0.0.1:${server.port}", authMode = AppConfig.AUTH_TOKEN, setupComplete = true))
            Endpoints.init(ctx, store)
            auth.saveLongLivedToken("test-llat-token")

            // 1. HTTP 401 on /api/config surfaces clearly
            val badCfg = auth.testConnection("http://127.0.0.1:${server.port}", "wrong-token")
            assertTrue(badCfg.isFailure)
            assertTrue(badCfg.exceptionOrNull()?.message.orEmpty().contains("401"))

            // 2. Real WS handshake + malformed non-JSON frame tolerated + entities populated
            ha.start()
            awaitCondition { ha.link.value == HaSocket.Link.Online && ha.entities.value.containsKey("light.kitchen") }
            val firstEpoch = ha.sessionEpoch
            assertEquals("on", ha.entities.value["light.kitchen"]?.state)
            assertTrue("auth" in server.receivedTypes)

            // 3. executeServiceCalls propagates HA error refusal
            val thrown = runCatching {
                withTimeout(5_000L) {
                    ha.executeServiceCalls(listOf(ServiceCallSpec("light", "turn_off", "light.kitchen")))
                }
            }.exceptionOrNull()
            assertNotNull(thrown)
            assertTrue(thrown!!.message.orEmpty().contains("Denied by loopback"))

            // 4. Abrupt disconnect transitions Offline and reconnect() restores Online with higher sessionEpoch
            server.dropActiveConnection()
            awaitCondition { ha.link.value == HaSocket.Link.Offline }
            ha.reconnect()
            awaitCondition { ha.link.value == HaSocket.Link.Online && ha.sessionEpoch > firstEpoch }
            assertTrue(server.connections.get() >= 2)
        } finally {
            Endpoints.setTestConfig(null)
            ha.stop()
            scope.cancel()
            server.close()
        }
    }
}

package com.houseconsole.app.core

import android.content.Context
import androidx.core.content.edit
import android.util.Log
import com.houseconsole.app.HouseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/**
 * Local RBAC-Scoped MCP (Model Context Protocol) JSON-RPC 2.0 Gateway.
 *
 * Security invariants:
 * - Off by default, and settings are strictly device-local (not synced via shared config).
 * - Binds strictly to loopback `127.0.0.1` unless admin explicitly enables LAN access.
 * - Requires a constant-time per-install Bearer token stored in [Secrets].
 * - Never exposes or permits unlock, alarm disarm, or camera snapshot writes; write tools
 *   require BOTH explicit `allowWrites` toggle AND an unrestricted HA admin session.
 */
object LocalMcpGateway {
    private const val TAG = "LocalMcpGateway"
    private const val PREF_ENABLED = "mcp_enabled"
    private const val PREF_ALLOW_LAN = "mcp_allow_lan"
    private const val PREF_ALLOW_WRITES = "mcp_allow_writes"
    private const val PREF_PORT = "mcp_port"
    private const val PREF_ALLOWED_WRITE_ENTITIES = "mcp_allowed_write_entities"
    private const val SECRET_TOKEN = "local_mcp_bearer_token"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val BLOCKED_WRITE_DOMAINS = setOf("lock", "alarm_control_panel", "siren", "camera")
    private val SENSITIVE_SCENE_KEYWORDS = setOf("lock", "unlock", "alarm", "arm", "disarm", "garage", "gate", "door", "security", "siren")
    private val authFailures = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()
    private val auditLog = java.util.ArrayDeque<String>()
    private const val MAX_AUDIT_ENTRIES = 64
    private const val MAX_AUTH_TRACKED_CLIENTS = 64
    private const val AUTH_LOCKOUT_THRESHOLD = 5
    private const val AUTH_BASE_LOCKOUT_MS = 30_000L
    private const val AUTH_MAX_LOCKOUT_MS = 300_000L

    data class Config(
        val enabled: Boolean = false,
        val allowLan: Boolean = false,
        val allowWrites: Boolean = false,
        val port: Int = 8765,
        val token: String = "",
        val allowedWriteEntities: Set<String> = emptySet(),
    )

    @Volatile private var serverJob: Job? = null
    @Volatile private var activeSocket: ServerSocket? = null

    fun loadConfig(context: Context, secrets: Secrets): Config {
        val prefs = context.getSharedPreferences("local_mcp", Context.MODE_PRIVATE)
        val token = ensureToken(secrets)
        val allowlist = prefs.getStringSet(PREF_ALLOWED_WRITE_ENTITIES, emptySet())
            ?.map { it.trim().lowercase() }
            ?.filter { it.startsWith("light.") || it.startsWith("scene.") }
            ?.toSet()
            .orEmpty()
        return Config(
            enabled = prefs.getBoolean(PREF_ENABLED, false),
            allowLan = prefs.getBoolean(PREF_ALLOW_LAN, false),
            allowWrites = prefs.getBoolean(PREF_ALLOW_WRITES, false),
            port = prefs.getInt(PREF_PORT, 8765).coerceIn(1024, 65535),
            token = token,
            allowedWriteEntities = allowlist,
        )
    }

    fun saveConfig(
        context: Context,
        enabled: Boolean,
        allowLan: Boolean,
        allowWrites: Boolean,
        port: Int = 8765,
        allowedWriteEntities: Set<String>? = null,
    ) {
        context.getSharedPreferences("local_mcp", Context.MODE_PRIVATE).edit {
            putBoolean(PREF_ENABLED, enabled)
            putBoolean(PREF_ALLOW_LAN, allowLan)
            putBoolean(PREF_ALLOW_WRITES, allowWrites)
            putInt(PREF_PORT, port.coerceIn(1024, 65535))
            if (allowedWriteEntities != null) {
                val cleaned = allowedWriteEntities.map { it.trim().lowercase() }
                    .filter { it.startsWith("light.") || it.startsWith("scene.") }
                    .toSet()
                putStringSet(PREF_ALLOWED_WRITE_ENTITIES, cleaned)
            }
        }
    }

    internal fun isWriteEntityAllowed(entityId: String, allowlist: Set<String>): Boolean {
        if (allowlist.isEmpty()) return false
        val norm = entityId.trim().lowercase()
        return allowlist.any { it.trim().lowercase() == norm }
    }

    fun rotateToken(secrets: Secrets): String {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val next = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        secrets.put(SECRET_TOKEN, next)
        return next
    }

    private fun ensureToken(secrets: Secrets): String =
        secrets.get(SECRET_TOKEN)?.takeIf { it.length >= 16 } ?: rotateToken(secrets)

    fun syncRuntime(app: HouseApp, scope: CoroutineScope) {
        val cfg = loadConfig(app, app.secrets)
        stop()
        if (!cfg.enabled) return
        serverJob = scope.launch(Dispatchers.IO) {
            var ss: ServerSocket? = null
            try {
                val bindAddr = if (cfg.allowLan) {
                    val lanIp = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                        .filter { it.isUp && !it.isLoopback }
                        .flatMap { it.inetAddresses.toList() }
                        .firstOrNull { it is java.net.Inet4Address && it.isSiteLocalAddress }
                    lanIp ?: InetAddress.getByName("127.0.0.1")
                } else {
                    InetAddress.getByName("127.0.0.1")
                }
                if (cfg.allowLan) {
                    Log.w(TAG, "LAN MCP enabled on ${bindAddr.hostAddress}:${cfg.port} — use only on a trusted LAN or behind TLS proxy")
                }
                ss = ServerSocket(cfg.port, 16, bindAddr)
                activeSocket = ss
                val clientGate = kotlinx.coroutines.sync.Semaphore(8)
                supervisorScope {
                    while (isActive && !ss.isClosed) {
                        val client = runCatching { ss.accept() }.getOrNull() ?: break
                        if (!clientGate.tryAcquire()) {
                            runCatching { writeHttp(client, 429, """{"error":"Server busy"}"""); client.close() }
                            continue
                        }
                        launch(Dispatchers.IO) {
                            try {
                                handleClient(client, app, loadConfig(app, app.secrets))
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                            } finally {
                                clientGate.release()
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Log.w(TAG, "MCP server stopped: ${err.message}")
            } finally {
                runCatching { ss?.close() }
                if (activeSocket === ss) activeSocket = null
            }
        }
    }

    fun stop() {
        serverJob?.cancel()
        serverJob = null
        runCatching { activeSocket?.close() }
        activeSocket = null
    }

    internal fun constantTimeEquals(a: String, b: String): Boolean =
        com.houseconsole.core.ha.CoreSecurityUtils.constantTimeEquals(a, b)

    internal suspend fun handleJsonRpc(
        rawBody: String,
        app: HouseApp,
        allowWrites: Boolean,
        allowedWriteEntities: Set<String> = emptySet(),
    ): String {
        val req = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
            ?: return jsonRpcError(null, -32700, "Parse error")
        val idEl = req["id"]
        val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
        val params = (req["params"] as? JsonObject) ?: JsonObject(emptyMap())

        val ents = app.ha.accessibleEntities()
        val areas = app.ha.accessibleAreas()
        val areaOf = app.ha.areaOf.value.filterKeys { it in ents }
        val cfg = app.config.current
        val user = app.ha.currentUser.value
        val isAdmin = app.ha.isAdmin.value
        val restricted = app.ha.isRestrictedOrChildSession()
        val canWrite = allowWrites && isAdmin && !restricted

        return when (method) {
            "initialize" -> jsonRpcResult(
                idEl,
                buildJsonObject {
                    put("protocolVersion", "2024-11-05")
                    put("serverInfo", buildJsonObject { put("name", "house-console-mcp"); put("version", "1.0") })
                    put("capabilities", buildJsonObject { put("tools", buildJsonObject {}) })
                },
            )
            "tools/list" -> {
                val tools = buildJsonArray {
                    add(toolDef("house_overview", "Read current home overview counts (lights on, temperatures, lock state)."))
                    add(toolDef("list_areas", "List visible rooms and their entity counts."))
                    add(toolDef("get_energy_status", "Read current solar, load, battery, and grid power metrics."))
                    if (canWrite) {
                        add(toolDef("control_light", "Turn on or off a specific light.<name> entity."))
                        add(toolDef("activate_scene", "Activate a scene.<name> entity."))
                        add(toolDef("propose_home_plan", "Save a draft floorplan proposal JSON (<=64KB) for user review. Never mutates live config."))
                    }
                }
                jsonRpcResult(idEl, buildJsonObject { put("tools", tools) })
            }
            "tools/call" -> {
                val name = (params["name"] as? JsonPrimitive)?.content.orEmpty()
                val args = (params["arguments"] as? JsonObject) ?: JsonObject(emptyMap())
                when (name) {
                    "house_overview" -> {
                        val lightsOn = ents.values.count { it.domain == "light" && it.on }
                        val lightsTotal = ents.values.count { it.domain == "light" && it.available }
                        val climates = ents.values.filter { it.domain == "climate" && it.available }
                        val avgTemp = climates.mapNotNull { it.double("current_temperature") }.average().takeIf { !it.isNaN() }
                        val lock = EntityResolver.primaryLock(cfg, ents)
                        jsonRpcToolText(
                            idEl,
                            buildJsonObject {
                                put("home", EntityResolver.homeName(cfg, ents))
                                put("user", user?.name ?: "unknown")
                                put("lightsOn", lightsOn)
                                put("lightsTotal", lightsTotal)
                                avgTemp?.let { put("indoorTempC", (it * 10).toInt() / 10.0) }
                                lock?.let { put("primaryLock", it.state) }
                            }.toString(),
                        )
                    }
                    "list_areas" -> {
                        val arr = buildJsonArray {
                            areas.forEach { a ->
                                val count = areaOf.values.count { it == a.id }
                                add(buildJsonObject { put("id", a.id); put("name", a.name); put("entities", count) })
                            }
                        }
                        jsonRpcToolText(idEl, arr.toString())
                    }
                    "get_energy_status" -> {
                        val en = EnergyNow(ents)
                        jsonRpcToolText(
                            idEl,
                            buildJsonObject {
                                en.solarKw?.let { put("solarKw", it) }
                                en.loadKw?.let { put("loadKw", it) }
                                en.soc?.let { put("batterySocPct", it) }
                                en.importKw?.let { put("gridImportKw", it) }
                                en.exportKw?.let { put("gridExportKw", it) }
                            }.toString(),
                        )
                    }
                    "control_light" -> {
                        if (!canWrite) return jsonRpcError(idEl, -32001, "Writes disabled or non-admin session")
                        val entityId = (args["entity_id"] as? JsonPrimitive)?.content.orEmpty()
                        val state = (args["state"] as? JsonPrimitive)?.content?.lowercase().orEmpty()
                        if (!entityId.startsWith("light.") || entityId !in ents) {
                            return jsonRpcError(idEl, -32602, "Unknown light entity_id")
                        }
                        val dom = entityId.substringBefore('.')
                        if (dom in BLOCKED_WRITE_DOMAINS) return jsonRpcError(idEl, -32003, "Domain blocked")
                        if (!isWriteEntityAllowed(entityId, allowedWriteEntities)) {
                            recordAudit("BLOCKED control_light $entityId (allowlist)")
                            return jsonRpcError(idEl, -32003, "Entity not in MCP write allowlist")
                        }
                        val svc = if (state == "off") "turn_off" else "turn_on"
                        val callRes = runCatching { app.ha.callService("light", svc, entityId) }
                        if (callRes.isFailure) return jsonRpcError(idEl, -32000, callRes.exceptionOrNull()?.message ?: "Light call failed")
                        jsonRpcToolText(
                            idEl,
                            buildJsonObject {
                                put("ok", true)
                                put("entity_id", entityId)
                                put("service", svc)
                            }.toString(),
                        )
                    }
                    "activate_scene" -> {
                        if (!canWrite) return jsonRpcError(idEl, -32001, "Writes disabled or non-admin session")
                        val entityId = (args["entity_id"] as? JsonPrimitive)?.content.orEmpty()
                        val scene = ents[entityId]
                        if (!entityId.startsWith("scene.") || scene == null) {
                            return jsonRpcError(idEl, -32602, "Unknown scene entity_id")
                        }
                        if (isSensitiveScene(entityId, scene.name)) {
                            recordAudit("BLOCKED activate_scene $entityId")
                            return jsonRpcError(idEl, -32003, "Scenes affecting locks, alarms, or entry covers are blocked over MCP")
                        }
                        if (!isWriteEntityAllowed(entityId, allowedWriteEntities)) {
                            recordAudit("BLOCKED activate_scene $entityId (allowlist)")
                            return jsonRpcError(idEl, -32003, "Scene not in MCP write allowlist")
                        }
                        val sceneRes = runCatching { app.ha.callService("scene", "turn_on", entityId) }
                        if (sceneRes.isFailure) return jsonRpcError(idEl, -32000, sceneRes.exceptionOrNull()?.message ?: "Scene call failed")
                        recordAudit("OK activate_scene $entityId")
                        jsonRpcToolText(
                            idEl,
                            buildJsonObject {
                                put("ok", true)
                                put("entity_id", entityId)
                            }.toString(),
                        )
                    }
                    "propose_home_plan" -> {
                        if (!canWrite) return jsonRpcError(idEl, -32001, "Writes disabled or non-admin session")
                        val rawPlan = (args["proposal_json"] as? JsonPrimitive)?.content
                            ?: (args["proposal_json"] as? JsonObject)?.toString()
                            ?: args.toString()
                        val saved = FloorplanProposalEngine.saveProposal(app.filesDir, rawPlan)
                        if (saved.isFailure) return jsonRpcError(idEl, -32602, saved.exceptionOrNull()?.message ?: "Invalid proposal")
                        recordAudit("OK propose_home_plan draft")
                        jsonRpcToolText(idEl, buildJsonObject { put("ok", true); put("draft", true); put("rooms", saved.getOrThrow().rooms.size) }.toString())
                    }
                    else -> jsonRpcError(idEl, -32601, "Unknown tool: $name")
                }
            }
            else -> jsonRpcError(idEl, -32601, "Method not found: $method")
        }
    }

    private const val MAX_HEADER_LINE_BYTES = 8_192
    private const val MAX_HEADERS = 64
    private const val MAX_BODY_BYTES = 65_536

    internal fun readAsciiLine(input: InputStream, maxBytes: Int = MAX_HEADER_LINE_BYTES): String? {
        val out = ByteArrayOutputStream()
        var sawAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (sawAny) out.toString(Charsets.ISO_8859_1.name()) else null
            sawAny = true
            if (b == '\n'.code) break
            if (b == '\r'.code) continue
            if (out.size() >= maxBytes) throw IllegalArgumentException("Header line exceeds $maxBytes bytes")
            out.write(b)
        }
        return out.toString(Charsets.ISO_8859_1.name())
    }

    internal fun readExactBodyUtf8(input: InputStream, contentLen: Int): String {
        val bounded = contentLen.coerceIn(0, MAX_BODY_BYTES)
        val buf = ByteArray(bounded)
        var off = 0
        while (off < bounded) {
            val read = input.read(buf, off, bounded - off)
            if (read <= 0) break
            off += read
        }
        return String(buf, 0, off, Charsets.UTF_8)
    }

    private suspend fun handleClient(socket: Socket, app: HouseApp, cfg: Config) {
        socket.use { s ->
            s.soTimeout = 5_000
            val peerAddr = s.inetAddress
            val peerIp = peerAddr?.hostAddress.orEmpty()
            if (peerAddr == null || !(peerAddr.isLoopbackAddress || peerAddr.isSiteLocalAddress)) {
                return
            }
            val nowMs = System.currentTimeMillis()
            val lockEntry = authFailures[peerIp]
            if (lockEntry != null && lockEntry.second > nowMs) {
                writeHttp(s, 429, """{"error":"Too many failed attempts"}""")
                return
            }
            val input = BufferedInputStream(s.getInputStream())
            val reqLine = runCatching { readAsciiLine(input) }.getOrNull() ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 2 || parts[0].uppercase() != "POST") {
                writeHttp(s, 405, """{"error":"POST required"}""")
                return
            }
            var contentLen = 0
            var authHeader = ""
            var hostHeader = ""
            var originHeader = ""
            var headerCount = 0
            while (true) {
                val h = runCatching { readAsciiLine(input) }.getOrElse {
                    writeHttp(s, 400, """{"error":"Header too large"}""")
                    return
                } ?: break
                if (h.isEmpty()) break
                if (++headerCount > MAX_HEADERS) {
                    writeHttp(s, 431, """{"error":"Too many headers"}""")
                    return
                }
                val colon = h.indexOf(':')
                if (colon > 0) {
                    val k = h.substring(0, colon).trim().lowercase()
                    val v = h.substring(colon + 1).trim()
                    when (k) {
                        "content-length" -> {
                            val parsed = v.toIntOrNull()
                            if (parsed == null || parsed < 0 || parsed > MAX_BODY_BYTES) {
                                writeHttp(s, 400, """{"error":"Invalid Content-Length"}""")
                                return
                            }
                            contentLen = parsed
                        }
                        "authorization" -> authHeader = v
                        "host" -> hostHeader = v
                        "origin" -> originHeader = v
                    }
                }
            }
            // Block browser DNS-rebinding / cross-origin calls against the local MCP socket
            if (originHeader.isNotEmpty() || hostHeader.isEmpty() || !isAllowedHost(hostHeader, cfg.port, cfg.allowLan)) {
                writeHttp(s, 403, """{"error":"Forbidden host or origin"}""")
                return
            }
            val supplied = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                authHeader.substring(7).trim()
            } else ""
            if (supplied.isBlank() || !constantTimeEquals(supplied, cfg.token)) {
                recordAuthFailure(peerIp, nowMs)
                writeHttp(s, 401, """{"error":"Unauthorized"}""")
                return
            }
            authFailures.remove(peerIp)
            val body = readExactBodyUtf8(input, contentLen)
            val reply = handleJsonRpc(body, app, cfg.allowWrites, cfg.allowedWriteEntities)
            writeHttp(s, 200, reply)
        }
    }

    private val SCENE_SPLIT_REGEX = Regex("[^a-z0-9]+")

    internal fun isSensitiveScene(entityId: String, friendlyName: String): Boolean {
        val hay = "${entityId.lowercase()} ${friendlyName.lowercase()}"
        val tokens = hay.split(SCENE_SPLIT_REGEX)
        return tokens.any { it in SENSITIVE_SCENE_KEYWORDS }
    }

    internal fun isAllowedHost(hostHeader: String, port: Int, allowLan: Boolean = false): Boolean {
        val h = hostHeader.trim().lowercase()
        val hostOnly = if (h.startsWith("[")) h.substringBefore("]").removePrefix("[") else h.substringBefore(":")
        if (hostOnly == "localhost" || hostOnly == "127.0.0.1" || hostOnly == "::1") return true
        if (!allowLan || !h.endsWith(":$port")) return false
        // Accept numeric IP literals only — never perform DNS lookup on attacker-supplied Host headers.
        return com.houseconsole.core.ha.CoreWledAndAudioDsp.isStrictPrivateIpv4(hostOnly)
    }

    private fun recordAuthFailure(peerIp: String, nowMs: Long) {
        if (authFailures.size >= MAX_AUTH_TRACKED_CLIENTS && !authFailures.containsKey(peerIp)) {
            val expired = authFailures.entries.filter { it.value.second in 1..nowMs }.map { it.key }
            if (expired.isNotEmpty()) expired.forEach { authFailures.remove(it) }
            else authFailures.entries.minByOrNull { it.value.second }?.key?.let { authFailures.remove(it) }
        }
        val prev = authFailures[peerIp]?.first ?: 0
        val fails = prev + 1
        val lockMs = if (fails >= AUTH_LOCKOUT_THRESHOLD) {
            val shift = (fails - AUTH_LOCKOUT_THRESHOLD).coerceAtMost(4)
            (AUTH_BASE_LOCKOUT_MS shl shift).coerceAtMost(AUTH_MAX_LOCKOUT_MS)
        } else 0L
        authFailures[peerIp] = fails to (if (lockMs > 0L) nowMs + lockMs else 0L)
        recordAudit("AUTH_FAIL $peerIp (#$fails)")
    }

    private fun recordAudit(entry: String) {
        synchronized(auditLog) {
            if (auditLog.size >= MAX_AUDIT_ENTRIES) auditLog.removeFirst()
            auditLog.addLast("${java.time.Instant.now()} $entry")
        }
        Log.i(TAG, "MCP audit: $entry")
    }

    fun recentAuditEntries(): List<String> = synchronized(auditLog) { auditLog.toList() }

    private fun writeHttp(s: Socket, code: Int, jsonBody: String) {
        val statusText = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            405 -> "Method Not Allowed"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            else -> "Error"
        }
        val payload = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = "HTTP/1.1 $code $statusText\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
        s.getOutputStream().apply {
            write(headers.toByteArray(Charsets.US_ASCII))
            write(payload)
            flush()
        }
    }

    private fun toolDef(name: String, desc: String): JsonObject = buildJsonObject {
        put("name", name)
        put("description", desc)
        put("inputSchema", buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) })
    }

    private fun jsonRpcToolText(id: JsonElement?, text: String): String =
        jsonRpcResult(
            id,
            buildJsonObject {
                put("content", buildJsonArray {
                    add(buildJsonObject { put("type", "text"); put("text", text) })
                })
            },
        )

    private fun jsonRpcResult(id: JsonElement?, result: JsonObject): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            id?.let { put("id", it) }
            put("result", result)
        }.toString()

    private fun jsonRpcError(id: JsonElement?, code: Int, msg: String): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            id?.let { put("id", it) }
            put("error", buildJsonObject { put("code", code); put("message", msg) })
        }.toString()
}

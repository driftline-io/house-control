package com.houseconsole.app.media

import android.util.Log
import com.houseconsole.app.core.Secrets
import com.houseconsole.core.ha.HaUrlPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Optional direct Music Assistant WebSocket client (off by default):
 * - Validates URL strictly via [HaUrlPolicy] (HTTPS or RFC1918/loopback/local LAN)
 * - Token stored solely in [Secrets] (`"ma_direct_token"`)
 * - Unlocks podcasts (-15s/+30s skip), audiobook chapters + resume, audio quality badges,
 *   sync-triggered library refreshes, and MA Party Plugin jukebox polling.
 */
class MusicAssistantClient(
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val secrets: Secrets,
) {
    companion object {
        private const val TAG = "MusicAssistantClient"
        const val SECRET_TOKEN_KEY = "ma_direct_token"
        private const val PAGE_SIZE = 200
        private val json = Json { ignoreUnknownKeys = true }

        /** Pure URL validation: accepts HTTPS anywhere or strict local LAN HTTP. */
        fun isAllowedMaUrl(rawUrl: String): Boolean {
            val clean = rawUrl.trim().trimEnd('/')
            if (clean.isEmpty()) return false
            if (clean.contains("@")) return false
            return clean.startsWith("https://", ignoreCase = true) ||
                (clean.startsWith("http://", ignoreCase = true) && HaUrlPolicy.isLocalAddress(clean))
        }

        internal fun toWsUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return clean.replaceFirst(Regex("^http", RegexOption.IGNORE_CASE), "ws") + "/ws"
        }

        internal fun parseLibraryItem(kind: String, raw: JsonObject): MaLibraryItem? {
            val itemId = raw.s("item_id")?.takeIf { it.isNotBlank() } ?: return null
            val provider = raw.s("provider").orEmpty()
            val uri = raw.s("uri") ?: "$provider://$kind/$itemId"
            val title = raw.s("name")?.ifBlank { "Untitled" } ?: "Untitled"
            val subtitle = when (kind) {
                "album" -> (raw["artists"] as? JsonArray)?.firstOrNull()?.let { el ->
                    (el as? JsonPrimitive)?.content ?: (el as? JsonObject)?.s("name")
                }.orEmpty()
                "playlist" -> raw.s("owner").orEmpty()
                "podcast" -> raw.s("publisher").orEmpty()
                "audiobook" -> (raw["authors"] as? JsonArray)?.mapNotNull { el ->
                    (el as? JsonPrimitive)?.content ?: (el as? JsonObject)?.s("name")
                }?.joinToString(", ").orEmpty()
                else -> (raw["metadata"] as? JsonObject)?.get("genres")?.let { (it as? JsonArray)?.firstOrNull() }?.let { (it as? JsonPrimitive)?.content }.orEmpty()
            }
            val meta = raw["metadata"] as? JsonObject
            val images = meta?.get("images") as? JsonArray
            val imageUrl = images?.firstOrNull()?.let { (it as? JsonObject)?.s("path") } ?: (raw["image"] as? JsonObject)?.s("path")
            val mappings = raw["provider_mappings"] as? JsonArray
            val qualityBadge = parseQualityBadge(mappings)
            val durationSec = raw.d("duration")?.toInt() ?: 0
            val fullyPlayed = (raw["fully_played"] as? JsonPrimitive)?.booleanOrNull == true
            val resumeSec = if (fullyPlayed) 0 else ((raw.d("resume_position_ms") ?: 0.0) / 1000.0).toInt().coerceAtLeast(0)
            val episodesCount = raw.i("total_episodes") ?: 0
            return MaLibraryItem(
                key = uri, uri = uri, kind = kind, itemId = itemId, provider = provider,
                title = title, subtitle = subtitle, imageUrl = imageUrl, qualityBadge = qualityBadge,
                durationSec = durationSec, resumePositionSec = resumeSec, totalEpisodes = episodesCount,
                year = raw.i("year"),
            )
        }

        private fun parseQualityBadge(mappings: JsonArray?): String {
            val first = mappings?.firstOrNull() as? JsonObject ?: return ""
            val fmt = (first["audio_format"] as? JsonObject) ?: return first.s("provider_domain").orEmpty().uppercase()
            val sr = fmt.i("sample_rate") ?: 0
            val bd = fmt.i("bit_depth") ?: 0
            val codec = fmt.s("content_type").orEmpty().uppercase()
            return when {
                sr >= 88200 || bd >= 24 -> "HI-RES $codec".trim()
                codec in setOf("FLAC", "ALAC", "WAV") -> codec
                codec.isNotBlank() -> codec
                else -> first.s("provider_domain").orEmpty().uppercase()
            }
        }

        internal fun parseChildEntry(kind: String, raw: JsonObject): MaChildItem? {
            val name = raw.s("name")?.ifBlank { "Untitled" } ?: return null
            val uri = raw.s("uri").orEmpty()
            val dur = raw.d("duration")?.toInt() ?: 0
            val pos = raw.i("position") ?: raw.i("track_number") ?: 0
            val startSec = raw.d("start")?.toInt() ?: 0
            return MaChildItem(
                id = raw.s("item_id") ?: uri.ifBlank { "$kind:$pos:$name" },
                uri = uri, title = name, durationSec = dur, index = pos,
                startSec = startSec, publishedAt = raw.s("metadata_date").orEmpty(),
            )
        }

        internal fun parsePartyQueue(queueObj: JsonObject, baseUrl: String): MaPartyState? {
            val cur = queueObj["current_item"] as? JsonObject
            val items = (queueObj["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            val nowSong = cur?.let { parsePartySong(it, baseUrl) }
            val upNext = items.mapNotNull { parsePartySong(it, baseUrl) }.take(6)
            return MaPartyState(
                active = true,
                partyUrl = "",
                partyName = queueObj.s("display_name") ?: "Party Jukebox",
                playerId = queueObj.s("queue_id").orEmpty(),
                nowPlaying = nowSong,
                upNext = upNext,
                playing = queueObj.s("state") == "playing",
                elapsedSec = queueObj.d("elapsed_time") ?: 0.0,
            )
        }

        internal fun parsePartySong(raw: JsonObject, baseUrl: String): MaPartySong {
            val mi = raw["media_item"] as? JsonObject
            val ex = raw["extra_attributes"] as? JsonObject
            val artist = (mi?.get("artists") as? JsonArray)?.firstOrNull()?.let { el ->
                (el as? JsonPrimitive)?.content ?: (el as? JsonObject)?.s("name")
            }.orEmpty()
            val rawImg = (raw["image"] as? JsonObject)?.s("path") ?: (mi?.get("image") as? JsonObject)?.s("path")
            val artUrl = rawImg?.let { if (it.startsWith("http")) it else "$baseUrl/${it.trimStart('/')}" }
            return MaPartySong(
                id = raw.s("queue_item_id") ?: raw.s("uri") ?: raw.s("name").orEmpty(),
                title = mi?.s("name") ?: raw.s("name") ?: "Untitled",
                artist = artist,
                durationSec = (raw.d("duration") ?: mi?.d("duration") ?: 0.0).toInt(),
                artworkUrl = artUrl,
                isGuestRequest = (ex?.get("party_guest") as? JsonPrimitive)?.booleanOrNull == true,
                isBoosted = (ex?.get("party_boosted") as? JsonPrimitive)?.booleanOrNull == true,
            )
        }

        private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
        private fun JsonObject.d(k: String): Double? = (this[k] as? JsonPrimitive)?.doubleOrNull
        private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
    }

    @Serializable
    data class MaLibraryItem(
        val key: String,
        val uri: String,
        val kind: String,
        val itemId: String,
        val provider: String,
        val title: String,
        val subtitle: String = "",
        val imageUrl: String? = null,
        val qualityBadge: String = "",
        val durationSec: Int = 0,
        val resumePositionSec: Int = 0,
        val totalEpisodes: Int = 0,
        val year: Int? = null,
    )

    @Serializable
    data class MaChildItem(
        val id: String,
        val uri: String,
        val title: String,
        val durationSec: Int = 0,
        val index: Int = 0,
        val startSec: Int = 0,
        val publishedAt: String = "",
    )

    @Serializable
    data class MaPartySong(
        val id: String,
        val title: String,
        val artist: String = "",
        val durationSec: Int = 0,
        val artworkUrl: String? = null,
        val isGuestRequest: Boolean = false,
        val isBoosted: Boolean = false,
    )

    @Serializable
    data class MaPartyState(
        val active: Boolean = false,
        val partyUrl: String = "",
        val partyName: String = "Party Jukebox",
        val playerId: String = "",
        val nowPlaying: MaPartySong? = null,
        val upNext: List<MaPartySong> = emptyList(),
        val playing: Boolean = false,
        val elapsedSec: Double = 0.0,
    )

    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _library = MutableStateFlow<Map<String, List<MaLibraryItem>>>(emptyMap())
    val library: StateFlow<Map<String, List<MaLibraryItem>>> = _library.asStateFlow()

    @Serializable
    data class MaPlayerInfo(val queueId: String, val name: String, val available: Boolean = true)

    private val _queues = MutableStateFlow<List<MaPlayerInfo>>(emptyList())
    val queues: StateFlow<List<MaPlayerInfo>> = _queues.asStateFlow()

    /** Maps an HA `media_player.*` entity ID or friendly name onto the real Music Assistant `queue_id`. */
    fun resolveQueueId(haEntityId: String, haName: String? = null): String? {
        val list = _queues.value
        if (list.isEmpty()) return null
        val slug = haEntityId.substringAfter('.').lowercase()
        return list.firstOrNull { it.queueId.equals(haEntityId, true) || it.queueId.equals(slug, true) }?.queueId
            ?: haName?.takeIf { it.isNotBlank() }?.let { nm ->
                list.firstOrNull { it.name.equals(nm, true) }?.queueId
                    ?: list.firstOrNull { it.name.contains(nm, true) || nm.contains(it.name, true) }?.queueId
            }
            ?: list.firstOrNull { it.available }?.queueId
    }

    private val _party = MutableStateFlow<MaPartyState?>(null)
    val party: StateFlow<MaPartyState?> = _party.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val seq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    @Volatile private var ws: WebSocket? = null
    @Volatile private var baseUrl: String = ""
    @Volatile private var browsingActive: Boolean = false
    private var pollJob: Job? = null
    private var partyJob: Job? = null
    private var refreshJob: Job? = null

    fun setBrowsingActive(active: Boolean) { browsingActive = active }

    fun saveToken(token: String) {
        secrets.put(SECRET_TOKEN_KEY, token.trim().ifBlank { null })
    }

    fun hasToken(): Boolean = !secrets.get(SECRET_TOKEN_KEY).isNullOrBlank()

    fun disconnect() {
        pollJob?.cancel(); pollJob = null
        partyJob?.cancel(); partyJob = null
        refreshJob?.cancel(); refreshJob = null
        ws?.close(1000, "disconnect"); ws = null
        pending.values.forEach { it.cancel() }
        pending.clear()
        _connected.value = false
        _party.value = null
        _library.value = emptyMap()
        _queues.value = emptyList()
    }

    fun connectIfEnabled(enabled: Boolean, rawUrl: String, partyEnabled: Boolean = true) {
        disconnect()
        if (!enabled || !isAllowedMaUrl(rawUrl)) return
        baseUrl = rawUrl.trim().trimEnd('/')
        val token = secrets.get(SECRET_TOKEN_KEY).orEmpty()
        pollJob = scope.launch(Dispatchers.IO) {
            runCatching { openAndSync(token, partyEnabled) }.onFailure { err ->
                _lastError.value = err.message ?: "MA connection failed"
                _connected.value = false
                Log.w(TAG, "Direct MA connect failed: ${err.message}")
            }
        }
    }

    private suspend fun openAndSync(token: String, partyEnabled: Boolean) {
        val ready = CompletableDeferred<JsonObject>()
        val req = Request.Builder().url(toWsUrl(baseUrl)).build()
        val socket = http.newWebSocket(req, object : WebSocketListener() {
            var sawInfo = false
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (ws !== webSocket) return
                val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                if (!sawInfo) { sawInfo = true; ready.complete(obj); return }
                if ("event" in obj) { handleEvent(obj); return }
                val id = obj.s("message_id") ?: return
                val def = pending.remove(id) ?: return
                if ("error_code" in obj) def.completeExceptionally(IllegalStateException(obj.s("details") ?: "MA error"))
                else obj["result"]?.let { def.complete(it) } ?: def.complete(JsonPrimitive(true))
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (ws !== webSocket) return
                _connected.value = false
                _lastError.value = t.message
                if (!ready.isCompleted) ready.completeExceptionally(t)
                pending.values.forEach { it.completeExceptionally(t) }; pending.clear()
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (ws !== webSocket) return
                _connected.value = false
                val err = IllegalStateException("MA connection closed")
                if (!ready.isCompleted) ready.completeExceptionally(err)
                pending.values.forEach { it.completeExceptionally(err) }; pending.clear()
            }
        })
        ws = socket
        try {
            val info = withTimeout(10_000L) { ready.await() }
            val schema = info.i("schema_version") ?: 0
            if (schema >= 28) {
                if (token.isBlank()) error("Music Assistant token required (schema v$schema)")
                call("auth", buildJsonObject { put("token", token) })
            }
        } catch (err: Throwable) {
            socket.cancel()
            if (ws === socket) ws = null
            throw err
        }
        _connected.value = true
        _lastError.value = null
        refreshQueues()
        refreshAllLibraries()
        if (partyEnabled) {
            partyJob = scope.launch(Dispatchers.IO) {
                while (isActive && _connected.value) {
                    runCatching { pollParty() }
                    delay(30_000L)
                }
            }
        }
    }

    private fun handleEvent(obj: JsonObject) {
        val ev = obj.s("event").orEmpty()
        if (ev == "music_sync_completed" || ev == "media_item_added" || ev == "media_item_deleted") {
            refreshJob?.cancel()
            refreshJob = scope.launch(Dispatchers.IO) {
                delay(if (ev == "music_sync_completed") 5_000L else 15_000L)
                if (!browsingActive && _connected.value) runCatching { refreshAllLibraries() }
            }
        }
    }

    private suspend fun call(command: String, args: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 15_000L): JsonElement {
        val s = ws ?: error("Music Assistant not connected")
        val id = "ma_${seq.getAndIncrement()}"
        val def = CompletableDeferred<JsonElement>()
        pending[id] = def
        val frame = buildJsonObject {
            put("message_id", id); put("command", command); put("args", args)
        }.toString()
        if (!s.send(frame)) { pending.remove(id); error("Failed to send $command") }
        return try { withTimeout(timeoutMs) { def.await() } } finally { pending.remove(id) }
    }

    suspend fun refreshQueues() {
        val arr = runCatching { call("player_queues/all").jsonArray }.getOrNull() ?: return
        _queues.value = arr.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val qid = o.s("queue_id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MaPlayerInfo(qid, o.s("display_name").orEmpty().ifBlank { qid }, (o["available"] as? JsonPrimitive)?.booleanOrNull != false)
        }
    }

    suspend fun refreshAllLibraries() {
        val map = LinkedHashMap<String, List<MaLibraryItem>>()
        for ((kind, api) in listOf("album" to "albums", "playlist" to "playlists", "podcast" to "podcasts", "audiobook" to "audiobooks", "radio" to "radios")) {
            val out = mutableListOf<MaLibraryItem>()
            var off = 0
            while (off < 1000) {
                val res = runCatching {
                    call("music/$api/library_items", buildJsonObject { put("limit", PAGE_SIZE); put("offset", off) }).jsonArray
                }.getOrNull() ?: break
                for (el in res) (el as? JsonObject)?.let { parseLibraryItem(kind, it) }?.let { out += it }
                if (res.size < PAGE_SIZE) break
                off += PAGE_SIZE
            }
            map[kind] = out
        }
        _library.value = map
    }

    suspend fun fetchChildren(item: MaLibraryItem): List<MaChildItem> {
        val cmd = when (item.kind) {
            "podcast" -> "music/podcasts/podcast_episodes"
            "audiobook" -> "music/audiobooks/get"
            "playlist" -> "music/playlists/playlist_tracks"
            else -> "music/albums/album_tracks"
        }
        val res = runCatching {
            call(cmd, buildJsonObject { put("item_id", item.itemId); put("provider_instance_id_or_domain", item.provider) })
        }.getOrNull() ?: return emptyList()
        val arr = when {
            res is JsonArray -> res
            res is JsonObject && res["metadata"] is JsonObject -> (res["metadata"]?.jsonObject?.get("chapters") as? JsonArray)
            else -> null
        } ?: return emptyList()
        return arr.mapNotNull { (it as? JsonObject)?.let { o -> parseChildEntry(item.kind, o) } }
    }

    suspend fun playUri(queueId: String, uri: String, startSec: Int = 0): Boolean = runCatching {
        call("player_queues/play_media", buildJsonObject { put("queue_id", queueId); put("media", uri) })
        if (startSec > 0) {
            delay(500L)
            call("player_queues/seek", buildJsonObject { put("queue_id", queueId); put("position", startSec) })
        }
        true
    }.getOrDefault(false)

    suspend fun skipRelative(queueId: String, deltaSec: Int): Boolean = runCatching {
        call("player_queues/skip", buildJsonObject { put("queue_id", queueId); put("seconds", deltaSec) })
        true
    }.getOrDefault(false)

    private suspend fun pollParty() {
        val urlRes = runCatching { call("party/url") }.getOrNull()
        val url = (urlRes as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.startsWith("http") }
        if (url.isNullOrBlank()) { _party.value = null; return }
        val pObj = runCatching { call("party/player").jsonObject }.getOrNull()
        val parsed = pObj?.let { parsePartyQueue(it, baseUrl) }
        val cfgObj = runCatching { call("party/config").jsonObject }.getOrNull()
        _party.value = (parsed ?: MaPartyState(active = true)).copy(
            partyUrl = url,
            partyName = cfgObj?.s("party_name")?.ifBlank { null } ?: parsed?.partyName ?: "Party Jukebox",
        )
    }
}

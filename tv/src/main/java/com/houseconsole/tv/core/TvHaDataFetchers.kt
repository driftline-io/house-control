package com.houseconsole.tv.core

import com.houseconsole.core.ha.CoreFrigateParser
import com.houseconsole.core.ha.CoreNvrEventClip
import com.houseconsole.core.ha.CoreNvrTimelineMath
import com.houseconsole.core.ha.HaUrlPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

internal object TvHaDataFetchers {
    fun computeVisibleState(
        cur: TvLiveState,
        rawEntities: Map<String, TvEntity>,
        rawAreas: List<TvArea>,
        rawAreaOf: Map<String, String>,
        rawHidden: Set<String>,
        rawLabelsOf: Map<String, Set<String>>,
    ): TvLiveState {
        val user = cur.currentUser
        val cfg = cur.sharedConfig
        val policy = TvAccessControl.resolveActivePolicy(
            userId = user?.id,
            userName = user?.name,
            isAdmin = user?.isAdmin == true,
            policies = cfg.resolvedUserAccessPolicies(),
        )
        val personId = rawEntities.values.firstOrNull {
            it.domain == "person" && user != null && (it.str("user_id") == user.id || it.name.equals(user.name, true))
        }?.id
        val role = TvAccessControl.resolvePersonRole(personId, rawLabelsOf, rawEntities)
        val isChild = user?.isAdmin != true && role == TvPersonRole.CHILD

        val unhidden = rawEntities.filterKeys { it !in rawHidden || it.startsWith("person.") }
        val visibleEntities = if (user == null || (!user.isAdmin && !cur.policyReady)) {
            emptyMap()
        } else {
            TvAccessControl.filterEntities(unhidden, rawAreaOf, policy, isRestrictedChild = isChild, config = cfg.entities)
        }
        val visibleAreas = if (user == null || (!user.isAdmin && !cur.policyReady)) {
            emptyList()
        } else {
            TvAccessControl.filterAreas(rawAreas, policy)
        }
        return cur.copy(
            entities = rawEntities,
            visibleEntities = visibleEntities,
            areas = rawAreas,
            visibleAreas = visibleAreas,
            areaOf = rawAreaOf,
            labelsOf = rawLabelsOf,
            activePolicy = policy,
            personRole = role,
        )
    }

    suspend fun callService(
        st: TvLiveState,
        domain: String,
        service: String,
        entityId: String?,
        data: Map<String, JsonElement>,
        hasWs: Boolean,
        rpc: suspend (String, Map<String, JsonElement>) -> JsonElement,
    ): Boolean {
        if (!hasWs || (!st.isAdmin && !st.policyReady)) return false
        val targetId = entityId?.trim().orEmpty()
        val explicitlyAllowed = targetId.isNotEmpty() &&
            st.activePolicy?.allowedEntitiesByArea?.values?.any { targetId in it } == true
        if (TvSensitiveActionPolicy.isBlockedForRestrictedSession(domain, service, st.isRestricted, explicitlyAllowed)) {
            return false
        }
        if (st.isRestricted) {
            if (targetId.equals("all", ignoreCase = true)) return false
            if (targetId.isEmpty() && domain != "tts") return false
            if (targetId.isNotEmpty() && targetId !in st.visibleEntities) return false
        }
        val extra = LinkedHashMap<String, JsonElement>()
        extra["domain"] = JsonPrimitive(domain)
        extra["service"] = JsonPrimitive(service)
        if (targetId.isNotEmpty()) {
            extra["target"] = buildJsonObject { put("entity_id", targetId) }
        }
        if (data.isNotEmpty()) {
            extra["service_data"] = JsonObject(data)
        }
        return runCatching { rpc("call_service", extra); true }.getOrDefault(false)
    }

    fun buildClipDataSourceClient(baseUrl: String, token: String?, noRedirectHttp: OkHttpClient): OkHttpClient {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank() || token.isNullOrBlank()) return noRedirectHttp
        return noRedirectHttp.newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val urlStr = req.url.toString()
                val outReq = if (TvUrlPolicy.sameOrigin(urlStr, base) && req.header("Authorization") == null) {
                    req.newBuilder().header("Authorization", "Bearer $token").build()
                } else {
                    req
                }
                chain.proceed(outReq)
            }
            .build()
    }

    fun selectReachableBaseUrl(cfg: TvConnectionConfig, token: String, noRedirectHttp: OkHttpClient): String? {
        val candidates = listOf(cfg.haLocalUrl, cfg.haRemoteUrl).filter { it.isNotBlank() }.distinct()
        for (url in candidates) {
            if (!TvUrlPolicy.isLocalAddress(url) && !url.startsWith("https://", ignoreCase = true)) continue
            val manifestOk = runCatching {
                val manifestReq = Request.Builder().url("$url/manifest.json").build()
                noRedirectHttp.newCall(manifestReq).execute().use { resp ->
                    resp.isSuccessful && TvUrlPolicy.isValidHaManifest(
                        resp.header("Content-Type"),
                        resp.body.string(),
                    )
                }
            }.getOrDefault(false)
            if (!manifestOk) continue
            val apiOk = runCatching {
                val req = Request.Builder()
                    .url("$url/api/")
                    .header("Authorization", "Bearer $token")
                    .build()
                noRedirectHttp.newCall(req).execute().use { it.isSuccessful || it.code == 401 }
            }.getOrDefault(false)
            if (apiOk) return url
        }
        return null
    }

    suspend fun fetchSharedConfigWithStatus(
        json: Json,
        rpc: suspend (String, Map<String, JsonElement>) -> JsonElement,
    ): Pair<TvSharedHomeConfig, Boolean> {
        val result = runCatching {
            rpc("lovelace/config", mapOf("url_path" to JsonPrimitive("house-console-config")))
        }
        val errMsg = result.exceptionOrNull()?.message.orEmpty()
        val missingDashboard = errMsg.contains("Unable to find", ignoreCase = true) ||
            errMsg.contains("config_not_found", ignoreCase = true) ||
            errMsg.contains("not found", ignoreCase = true)
        if (result.isFailure) return TvSharedHomeConfig() to missingDashboard
        val res = result.getOrNull() as? JsonObject ?: return TvSharedHomeConfig() to true
        val cfgEl = res["house_console_config"]
        if (cfgEl is JsonObject) {
            val decoded = runCatching { json.decodeFromJsonElement<TvSharedHomeConfig>(cfgEl) }.getOrDefault(TvSharedHomeConfig())
            return decoded to true
        }
        val raw = (cfgEl as? JsonPrimitive)?.content
            ?: (res["views"] as? JsonArray)?.firstOrNull()?.let { v ->
                ((v as? JsonObject)?.get("cards") as? JsonArray)?.firstOrNull()?.let { c ->
                    ((c as? JsonObject)?.get("content") as? JsonPrimitive)?.content
                }
            }
            ?: return TvSharedHomeConfig() to true
        val decoded = runCatching { json.decodeFromString<TvSharedHomeConfig>(raw) }.getOrDefault(TvSharedHomeConfig())
        return decoded to true
    }

    fun proxyImage(
        baseUrl: String,
        token: String?,
        path: String,
        isCameraAllowed: (String) -> Boolean,
        noRedirectHttp: OkHttpClient,
    ): ByteArray? {
        val base = baseUrl.trimEnd('/')
        val cleanPath = path.trim()
        if (base.isBlank() || token.isNullOrBlank() || cleanPath.isBlank()) return null
        if (cleanPath.any { it.code < 0x20 || it.code == 0x7F }) return null
        val lowerRaw = cleanPath.lowercase()
        if (".." in cleanPath || "\\" in cleanPath || "%2e" in lowerRaw || "%2f" in lowerRaw || "%5c" in lowerRaw) {
            return null
        }
        val pathPart = if (cleanPath.startsWith("http://", true) || cleanPath.startsWith("https://", true)) {
            runCatching { java.net.URI(cleanPath).rawPath.orEmpty() }.getOrNull() ?: return null
        } else {
            cleanPath.substringBefore('?').substringBefore('#')
        }.lowercase()
        val blockedPrefixes = listOf(
            "/api/config",
            "/api/auth",
            "/api/services",
            "/api/states",
            "/api/lovelace",
            "/api/websocket",
            "/api/hassio",
        )
        if (blockedPrefixes.any { p -> pathPart == p || pathPart.startsWith("$p/") }) return null
        val camMatch = Regex("""/api/camera_proxy(?:_stream)?/(camera\.[a-zA-Z0-9_]+)""").find(cleanPath)
        if (camMatch != null && !isCameraAllowed(camMatch.groupValues[1])) return null
        val fullUrl = when {
            cleanPath.startsWith("http://", true) || cleanPath.startsWith("https://", true) -> {
                if (!TvUrlPolicy.sameOrigin(cleanPath, base)) return null
                cleanPath
            }
            cleanPath.startsWith("/") -> {
                val allowed = cleanPath.startsWith("/api/") || cleanPath.startsWith("/local/") || cleanPath.startsWith("/media/")
                if (!allowed) return null
                "$base$cleanPath"
            }
            else -> return null
        }
        return runCatching {
            val req = Request.Builder().url(fullUrl).header("Authorization", "Bearer $token").build()
            noRedirectHttp.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val len = resp.body.contentLength()
                if (len > 20L * 1024L * 1024L) return@use null
                val bytes = resp.body.bytes()
                if (bytes.size > 20 * 1024 * 1024) null else bytes
            }
        }.getOrNull()
    }
    suspend fun fetchForecasts(
        weatherId: String,
        rpc: suspend (String, Map<String, JsonElement>) -> JsonElement,
    ): List<TvForecastDay> {
        val res = runCatching {
            rpc(
                "call_service",
                mapOf(
                    "domain" to JsonPrimitive("weather"),
                    "service" to JsonPrimitive("get_forecasts"),
                    "target" to buildJsonObject { put("entity_id", weatherId) },
                    "service_data" to buildJsonObject { put("type", "daily") },
                    "return_response" to JsonPrimitive(true),
                ),
            )
        }.getOrNull() as? JsonObject ?: return emptyList()
        val resp = (res["response"] as? JsonObject)?.get(weatherId) as? JsonObject ?: return emptyList()
        return (resp["forecast"] as? JsonArray).orEmpty().mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            TvForecastDay(
                datetime = (obj["datetime"] as? JsonPrimitive)?.content ?: return@mapNotNull null,
                condition = (obj["condition"] as? JsonPrimitive)?.content ?: "sunny",
                highC = (obj["temperature"] as? JsonPrimitive)?.doubleOrNull,
                lowC = (obj["templow"] as? JsonPrimitive)?.doubleOrNull,
                precipPct = (obj["precipitation_probability"] as? JsonPrimitive)?.doubleOrNull?.toInt(),
            )
        }
    }

    fun fetchCalendars(
        calIds: List<String>,
        baseUrl: String,
        token: String,
        homeZone: ZoneId,
        noRedirectHttp: OkHttpClient,
        json: Json,
    ): List<TvCalendarEvent> {
        val now = ZonedDateTime.now(homeZone)
        val startIso = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now)
        val endIso = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(now.plusDays(2))
        val timeFmt = DateTimeFormatter.ofPattern("h:mma", Locale.getDefault())
        val out = ArrayList<TvCalendarEvent>()
        for (cid in calIds) {
            runCatching {
                val url = "$baseUrl/api/calendars/$cid?start=$startIso&end=$endIso"
                if (!TvUrlPolicy.sameOrigin(url, baseUrl)) return@runCatching
                val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
                noRedirectHttp.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val arr = json.parseToJsonElement(resp.body.string()).jsonArray
                    for (el in arr) {
                        val obj = el as? JsonObject ?: continue
                        val summary = (obj["summary"] as? JsonPrimitive)?.content ?: continue
                        val sObj = obj["start"] as? JsonObject
                        val eObj = obj["end"] as? JsonObject
                        val sIso = (sObj?.get("dateTime") as? JsonPrimitive)?.content
                            ?: (sObj?.get("date") as? JsonPrimitive)?.content.orEmpty()
                        val eIso = (eObj?.get("dateTime") as? JsonPrimitive)?.content
                            ?: (eObj?.get("date") as? JsonPrimitive)?.content.orEmpty()
                        val loc = (obj["location"] as? JsonPrimitive)?.content
                        val label = runCatching {
                            val z = ZonedDateTime.parse(sIso).withZoneSameInstant(now.zone)
                            val prefix = if (z.toLocalDate() == now.toLocalDate()) "Today" else z.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
                            "$prefix · ${timeFmt.format(z).lowercase()}"
                        }.getOrDefault("Upcoming")
                        out += TvCalendarEvent(summary, sIso, eIso, loc, label)
                    }
                }
            }
        }
        return out.distinctBy { it.summary + it.startIso }.take(5)
    }

    suspend fun fetchCameraHlsUrl(
        cameraEntityId: String,
        baseUrl: String,
        rpc: suspend (String, Map<String, JsonElement>) -> JsonElement,
    ): String? {
        if (baseUrl.isBlank()) return null
        val res = runCatching {
            rpc(
                "camera/stream",
                mapOf(
                    "entity_id" to JsonPrimitive(cameraEntityId),
                    "format" to JsonPrimitive("hls"),
                ),
            )
        }.getOrNull() as? JsonObject ?: return null
        val relUrl = (res["url"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return null
        return if (relUrl.startsWith("http://", true) || relUrl.startsWith("https://", true)) {
            relUrl.takeIf { TvUrlPolicy.sameOrigin(it, baseUrl) }
        } else {
            "${baseUrl.trimEnd('/')}/${relUrl.trimStart('/')}"
        }
    }

    suspend fun loadNvrClips(
        cameraEntityId: String,
        cameraName: String,
        haBase: String,
        token: String?,
        frigateUrlRaw: String,
        isRestricted: Boolean,
        noRedirectHttp: OkHttpClient,
        hasWs: Boolean,
        rpc: suspend (String, Map<String, JsonElement>) -> JsonElement,
        nowMs: Long = System.currentTimeMillis(),
    ): List<CoreNvrEventClip> {
        val pinned = HaUrlPolicy.normalizeUrl(frigateUrlRaw, defaultHttps = false)
        val camSlug = cameraEntityId.substringAfter('.').lowercase()
        val encodedSlug = runCatching { URLEncoder.encode(camSlug, "UTF-8") }.getOrDefault(camSlug)
        val afterSec = ((nowMs - CoreNvrTimelineMath.WINDOW_MS) / 1000L).coerceAtLeast(0L)
        val merged = linkedMapOf<String, CoreNvrEventClip>()

        if (!isRestricted) {
            if (pinned.isNotBlank() && (pinned.startsWith("https://", true) || HaUrlPolicy.isLocalAddress(pinned))) {
                runCatching {
                    val req = Request.Builder().url("${pinned.trimEnd('/')}/api/events?camera=$encodedSlug&limit=30&after=$afterSec").build()
                    noRedirectHttp.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            CoreFrigateParser
                                .parseEventsJson(resp.body.string(), cameraEntityId, haBase, pinned, nowMs)
                                .forEach { merged[it.id] = it }
                        }
                    }
                }
            }
            if (haBase.isNotBlank() && !token.isNullOrBlank()) {
                runCatching {
                    val req = Request.Builder()
                        .url("$haBase/api/frigate/notifications/events?cameras=$encodedSlug&limit=30&after=$afterSec")
                        .header("Authorization", "Bearer $token")
                        .build()
                    noRedirectHttp.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            CoreFrigateParser
                                .parseEventsJson(resp.body.string(), cameraEntityId, haBase, pinned, nowMs)
                                .forEach { merged.putIfAbsent(it.id, it) }
                        }
                    }
                }
            }
        }

        if (hasWs) {
            val roots = listOf("media-source://frigate", "media-source://camera/$camSlug")
            for (root in roots) {
                if (root != "media-source://frigate" && merged.isNotEmpty()) break
                val browse = runCatching {
                    rpc("media_source/browse_media", mapOf("media_content_id" to JsonPrimitive(root))) as? JsonObject
                }.getOrNull() ?: continue
                val items = mutableListOf<Triple<String, String, String?>>()
                CoreFrigateParser.collectMediaSourceItems(browse, camSlug, cameraName, 0, items)
                for ((mediaId, title, thumb) in items.take(15)) {
                    val resolvedRes = runCatching {
                        rpc("media_source/resolve_media", mapOf("media_content_id" to JsonPrimitive(mediaId))) as? JsonObject
                    }.getOrNull()
                    val rawPath = (resolvedRes?.get("url") as? JsonPrimitive)?.content.orEmpty()
                    val safeClip = CoreFrigateParser.normalizeClipUrl(rawPath, haBase, pinned) ?: continue
                    val safeThumb = thumb?.let { CoreFrigateParser.normalizeClipUrl(it, haBase, pinned) }.orEmpty()
                    val realStart = CoreFrigateParser.extractMediaSourceEpochMs(mediaId, title)
                    val realEnd = if (realStart > 0L) realStart + 15_000L else 0L
                    val clipId = CoreFrigateParser.stableMediaSourceClipId(mediaId)
                    merged.putIfAbsent(
                        clipId,
                        CoreNvrEventClip(
                            id = clipId,
                            cameraEntityId = cameraEntityId,
                            frigateCamera = camSlug,
                            label = title.ifBlank { "Recorded Clip" },
                            kind = CoreNvrTimelineMath.classifyLabel(title),
                            startMs = realStart,
                            endMs = realEnd,
                            clipUrl = safeClip,
                            snapshotUrl = safeThumb,
                            source = "media_source",
                        ),
                    )
                }
            }
        }
        return merged.values.sortedWith(
            compareByDescending<CoreNvrEventClip> { if (it.startMs > 0L) it.startMs else Long.MIN_VALUE },
        )
    }
}

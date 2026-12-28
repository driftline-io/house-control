package com.houseconsole.core.ha

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URI
import kotlin.math.roundToInt

/**
 * Clean-room shared TV Room stack, Observed/Inferred/Hybrid power policy,
 * two-sample playback guard, household TV bookmarks/aliases, server sleep timers,
 * and presence-routed room TV voice command resolution.
 */
object CoreTvAndMediaControl {

    const val CMD_CONFIGURE_TV_ROOMS = "house_control/configure_tv_rooms"
    const val CMD_TV_COMMAND = "house_control/tv_command"
    val TV_CAPABILITIES: Set<String> = setOf("tv_rooms", "tv_sleep_timers", "mood_sync")

    fun tvCommandPayload(roomId: String, action: String, param: JsonElement? = null): JsonObject =
        kotlinx.serialization.json.buildJsonObject {
            put("room_id", JsonPrimitive(roomId))
            put("action", JsonPrimitive(action))
            if (param != null) put("param", param)
        }

    val STREAMER_TYPES: Set<String> = setOf("apple_tv", "android_tv", "integrated_android_tv", "webos", "generic")
    val POWER_MODES: Set<String> = setOf("observed", "inferred", "hybrid")
    val FAVORITES_MODES: Set<String> = setOf("inherit", "extend", "custom")
    private val ON_STATES = setOf("on", "playing", "paused", "idle", "buffering")
    private val OFF_STATES = setOf("off", "standby")
    private val CHANNEL_RE = Regex("^[0-9]{1,6}(?:\\.[0-9]{1,3})?$")
    private val YT_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
    private val PKG_RE = Regex("^[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+$")

    @Serializable
    data class TvFavoriteBookmark(
        val id: String,
        val name: String,
        val kind: String = "channel", // "channel" | "app" | "youtube"
        val target: String = "",
        val number: String = "",
        val aliases: List<String> = emptyList(),
    )

    @Serializable
    data class TvRoomSpec(
        val roomId: String,
        val areaId: String = "",
        val name: String = "",
        val streamerType: String = "generic",
        val tvEntity: String = "",
        val streamerMedia: String = "",
        val streamerRemote: String = "",
        val audioEntity: String = "",
        val tvSource: String = "",
        val powerMode: String = "hybrid",
        val unavailableIsOff: Boolean = false,
        val tvWakeViaStreamerCec: Boolean = false,
        val hdmiSettleSeconds: Double = 1.5,
        val volumeLimitPct: Int = 75,
        val volumeStepPct: Int = 3,
        val favoritesMode: String = "inherit",
        val customFavorites: List<TvFavoriteBookmark> = emptyList(),
        val defaultChannel: String = "",
        val guidePipEnabled: Boolean = false,
    )

    @Serializable
    data class TvSleepTimerState(
        val roomId: String,
        val fireAtMs: Long,
        val minutes: Int = 30,
        val actor: String = "",
    )

    @Serializable
    data class TvRoomsState(
        val rooms: List<TvRoomSpec> = emptyList(),
        val householdFavorites: List<TvFavoriteBookmark> = emptyList(),
    )

    data class TvPowerTruth(
        val isOn: Boolean?,
        val quality: String, // "observed" | "inferred" | "unknown"
        val streamerAwakeWhileTvOff: Boolean,
        val statusLabel: String,
    )

    data class TvVoiceResolution(
        val ok: Boolean,
        val roomId: String = "",
        val areaId: String = "",
        val action: String = "",
        val param: String = "",
        val speech: String = "",
    )

    class ApplePlaybackGuard(
        private val monitorSeconds: Double = 0.0,
        private val resumeLimit: Int = 2,
        private val resumeCooldown: Double = 6.0,
    ) {
        private var firstPlayAt: Double? = null
        private var monitorUntil: Double? = null
        private var lastResumeAt: Double? = null
        var resumeCount: Int = 0
            private set
        private var playingSamples = 0
        private var pausedSamples = 0

        fun observe(state: String, nowSec: Double, appActive: Boolean): String {
            if (!appActive) {
                playingSamples = 0
                pausedSamples = 0
                return "wait"
            }
            if (state == "playing") {
                playingSamples++
                pausedSamples = 0
                if (playingSamples >= 2) {
                    if (firstPlayAt == null) {
                        firstPlayAt = nowSec
                        monitorUntil = nowSec + monitorSeconds.coerceAtLeast(0.0)
                    }
                    val mu = monitorUntil
                    if (mu != null && nowSec >= mu) return "success"
                }
                return "wait"
            }
            playingSamples = 0
            if (state != "paused") {
                pausedSamples = 0
                return "wait"
            }
            pausedSamples++
            if (pausedSamples < 2 || resumeCount >= resumeLimit) return "wait"
            val lr = lastResumeAt
            if (lr != null && (nowSec - lr) < resumeCooldown) return "wait"
            resumeCount++
            lastResumeAt = nowSec
            pausedSamples = 0
            monitorUntil = maxOf(monitorUntil ?: 0.0, nowSec + 6.0)
            return "resume"
        }
    }

    fun observedPower(state: String?, unavailableIsOff: Boolean = false): Boolean? {
        val st = state?.trim()?.lowercase().orEmpty()
        return when {
            st in ON_STATES -> true
            st in OFF_STATES -> false
            st == "unavailable" && unavailableIsOff -> false
            else -> null
        }
    }

    fun resolveTvPowerTruth(
        room: TvRoomSpec,
        screenEntityState: String?,
        streamerEntityState: String?,
        inferredOn: Boolean? = null,
    ): TvPowerTruth {
        val screenEid = room.tvEntity.ifBlank { if (room.streamerType == "integrated_android_tv") room.streamerMedia else "" }
        val obs = if (screenEid.isNotBlank()) observedPower(screenEntityState, room.unavailableIsOff) else null
        val mode = if (room.powerMode in POWER_MODES) room.powerMode else "hybrid"
        val resolved = when (mode) {
            "observed" -> obs
            "inferred" -> inferredOn
            else -> obs ?: inferredOn
        }
        val quality = when (mode) {
            "observed" -> if (obs != null) "observed" else "unknown"
            "inferred" -> if (inferredOn != null) "inferred" else "unknown"
            else -> when {
                obs != null -> "observed"
                inferredOn != null -> "inferred"
                else -> "unknown"
            }
        }
        val stState = streamerEntityState?.trim()?.lowercase().orEmpty()
        val streamerAwake = stState in ON_STATES
        val awakeWhileOff = (resolved == false) && room.tvEntity.isNotBlank() && room.streamerMedia.isNotBlank() &&
            room.tvEntity != room.streamerMedia && streamerAwake
        val label = when {
            awakeWhileOff -> "TV off · Streamer awake"
            resolved == true -> "Live"
            resolved == false -> "Off"
            else -> "Status unknown"
        }
        return TvPowerTruth(isOn = resolved, quality = quality, streamerAwakeWhileTvOff = awakeWhileOff, statusLabel = label)
    }

    fun clampVolumePct(volumePct: Double, limitPct: Int = 75): Int {
        val limit = limitPct.coerceIn(10, 100)
        return volumePct.roundToInt().coerceIn(0, limit)
    }

    fun extractYoutubeVideoId(rawUrl: String): String? {
        val txt = rawUrl.trim()
        if (txt.length > 512 || txt.any { it.isWhitespace() }) return null
        if (YT_ID_RE.matches(txt)) return txt
        val uri = runCatching { URI(txt) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase().orEmpty()
        if ((scheme != "http" && scheme != "https") || !uri.userInfo.isNullOrEmpty()) return null
        val host = uri.host?.lowercase().orEmpty()
        val segs = uri.path?.trim('/')?.split('/')?.filter { it.isNotBlank() }.orEmpty()
        val candidate = when {
            host in setOf("youtu.be", "www.youtu.be") && segs.size == 1 -> segs[0]
            host in setOf("youtube.com", "www.youtube.com", "m.youtube.com") -> when {
                segs == listOf("watch") -> uri.rawQuery.orEmpty().split('&')
                    .firstOrNull { it.startsWith("v=") }?.substringAfter("v=").orEmpty()
                segs.size == 2 && segs[0] in setOf("shorts", "live", "embed") -> segs[1]
                else -> ""
            }
            else -> ""
        }
        return candidate.takeIf { YT_ID_RE.matches(it) }
    }

    fun isSafeAppTarget(rawTarget: String): Boolean {
        val t = rawTarget.trim()
        if (t.isEmpty() || t.length > 120 || t.any { it in ";|&$`\n\r" }) return false
        return if ('.' in t) PKG_RE.matches(t) else true
    }

    fun effectiveFavorites(room: TvRoomSpec, household: List<TvFavoriteBookmark>): List<TvFavoriteBookmark> =
        when (room.favoritesMode) {
            "custom" -> room.customFavorites
            "extend" -> {
                val merged = LinkedHashMap<String, TvFavoriteBookmark>()
                household.forEach { merged[it.id] = it }
                room.customFavorites.forEach { merged[it.id] = it }
                merged.values.toList()
            }
            else -> household
        }.take(100)

    fun resolveTvBookmarkTarget(query: String, bookmarks: List<TvFavoriteBookmark>): TvFavoriteBookmark? {
        val q = query.trim()
        if (q.isEmpty()) return null
        bookmarks.firstOrNull { it.number == q || it.target == q }?.let { return it }
        bookmarks.firstOrNull { q in it.aliases }?.let { return it }
        val ql = q.lowercase()
        bookmarks.firstOrNull { it.name.lowercase() == ql }?.let { return it }
        return bookmarks.firstOrNull { ql in it.name.lowercase() }
    }

    fun parseTvRoomsState(obj: JsonObject?): TvRoomsState {
        if (obj == null) return TvRoomsState()
        val favs = (obj["household_favorites"] as? JsonArray)?.mapNotNull { el -> parseBookmark(el as? JsonObject) }.orEmpty()
        val rooms = (obj["rooms"] as? JsonArray)?.mapNotNull { el -> parseRoom(el as? JsonObject) }.orEmpty()
        return TvRoomsState(rooms = rooms, householdFavorites = favs)
    }

    private fun parseBookmark(obj: JsonObject?): TvFavoriteBookmark? {
        if (obj == null) return null
        val id = (obj["id"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { return null }
        val name = (obj["name"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { return null }
        val kind = (obj["kind"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { "channel" }
        val target = (obj["target"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val number = (obj["number"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val aliases = (obj["aliases"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { s -> CHANNEL_RE.matches(s) } }.orEmpty()
        return TvFavoriteBookmark(id = id, name = name, kind = kind, target = target, number = number, aliases = aliases)
    }

    private fun parseRoom(obj: JsonObject?): TvRoomSpec? {
        if (obj == null) return null
        val rid = (obj["room_id"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { return null }
        return TvRoomSpec(
            roomId = rid,
            areaId = (obj["area_id"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            name = (obj["name"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { rid },
            streamerType = (obj["streamer_type"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { "generic" },
            tvEntity = (obj["tv_entity"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            streamerMedia = (obj["streamer_media"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            streamerRemote = (obj["streamer_remote"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            audioEntity = (obj["audio_entity"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            tvSource = (obj["tv_source"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            powerMode = (obj["power_mode"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { "hybrid" },
            unavailableIsOff = (obj["unavailable_is_off"] as? JsonPrimitive)?.booleanOrNull == true,
            tvWakeViaStreamerCec = (obj["tv_wake_via_streamer_cec"] as? JsonPrimitive)?.booleanOrNull == true,
            hdmiSettleSeconds = (obj["hdmi_settle_seconds"] as? JsonPrimitive)?.doubleOrNull ?: 1.5,
            volumeLimitPct = ((obj["volume_limit_pct"] as? JsonPrimitive)?.intOrNull ?: 75).coerceIn(10, 100),
            volumeStepPct = ((obj["volume_step_pct"] as? JsonPrimitive)?.intOrNull ?: 3).coerceIn(1, 10),
            favoritesMode = (obj["favorites_mode"] as? JsonPrimitive)?.content?.trim().orEmpty().ifEmpty { "inherit" },
            customFavorites = (obj["custom_favorites"] as? JsonArray)?.mapNotNull { parseBookmark(it as? JsonObject) }.orEmpty(),
            defaultChannel = (obj["default_channel"] as? JsonPrimitive)?.content?.trim().orEmpty(),
            guidePipEnabled = (obj["guide_pip_enabled"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    fun parseTvSleepTimers(obj: JsonObject?): Map<String, TvSleepTimerState> {
        if (obj == null) return emptyMap()
        return obj.entries.mapNotNull { (rid, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val fireAt = (o["fire_at_ms"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            rid to TvSleepTimerState(
                roomId = rid,
                fireAtMs = fireAt,
                minutes = (o["minutes"] as? JsonPrimitive)?.intOrNull ?: 30,
                actor = (o["actor"] as? JsonPrimitive)?.content.orEmpty(),
            )
        }.toMap()
    }

    /**
     * #5 Fail-closed presence-routed voice TV parser:
     * resolves room from explicit mention -> current [detectedAreaId] -> unique occupied TV room.
     */
    fun resolveTvVoiceCommand(
        utterance: String,
        tvRooms: TvRoomsState,
        detectedAreaId: String? = null,
        presenceState: HouseControlLatterProtocol.PresenceStateSnapshot? = null,
    ): TvVoiceResolution? {
        val low = utterance.trim().lowercase()
        if (low.isBlank()) return null
        val isTvIntent = listOf("tv", "television", "watch ", "pause", "resume", "guide", "mute", "sleep timer", "open ", "channel")
            .any { it in low }
        if (!isTvIntent) return null
        if (tvRooms.rooms.isEmpty()) return null

        val namedRoom = tvRooms.rooms.firstOrNull { r ->
            r.name.isNotBlank() && r.name.lowercase() in low
        }
        val targetRoom = if (namedRoom != null) {
            namedRoom
        } else {
            val fromDet = detectedAreaId?.takeIf { it.isNotBlank() }?.let { aid ->
                tvRooms.rooms.filter { it.areaId == aid }
            }.orEmpty()
            if (fromDet.size == 1) {
                fromDet.first()
            } else {
                val occIds = presenceState?.areas?.values?.filter { it.occupied }?.map { it.areaId }?.toSet().orEmpty()
                val occRooms = tvRooms.rooms.filter { it.areaId in occIds }
                when {
                    occRooms.size == 1 -> occRooms.first()
                    tvRooms.rooms.size == 1 -> tvRooms.rooms.first()
                    occRooms.size > 1 -> return TvVoiceResolution(
                        ok = false,
                        speech = "Multiple rooms have TVs occupied (${occRooms.joinToString { it.name }}). Say the room name.",
                    )
                    else -> return TvVoiceResolution(
                        ok = false,
                        speech = "Which room TV did you mean? Say the room name.",
                    )
                }
            }
        }

        val favs = effectiveFavorites(targetRoom, tvRooms.householdFavorites)
        val sleepMatch = Regex("""(?:turn off|sleep|tv off).*?(\d{1,3})\s*(?:min|minute|minutes|m)\b|\bsleep timer (\d{1,3})\b""").find(low)
        if (sleepMatch != null) {
            val mins = (sleepMatch.groupValues[1].ifEmpty { sleepMatch.groupValues[2] }).toIntOrNull()?.coerceIn(1, 240) ?: 30
            return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "sleep_timer", mins.toString(), "${targetRoom.name} TV sleep timer set for ${mins}m.")
        }
        if ("turn off tv" in low || "tv off" in low || "turn off the tv" in low || "turn off television" in low) {
            return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "power_off", "", "Turning off ${targetRoom.name} TV.")
        }
        if ("turn on tv" in low || "tv on" in low || "turn on the tv" in low) {
            return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "power_on", "", "Turning on ${targetRoom.name} TV.")
        }
        if ("pause" in low) return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "key", "pause", "Paused ${targetRoom.name} TV.")
        if ("resume" in low || "play" in low) return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "key", "play", "Resumed ${targetRoom.name} TV.")
        if ("unmute" in low) return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "mute", "false", "Unmuted ${targetRoom.name} TV.")
        if ("mute" in low) return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "mute", "true", "Muted ${targetRoom.name} TV.")
        if ("guide" in low) return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "key", "guide", "Opening Guide on ${targetRoom.name} TV.")

        val watchTarget = Regex("""(?:watch|open|tune to|channel)\s+(.+)$""").find(low)?.groupValues?.get(1)
            ?.replace(Regex("""\b(?:on|in)\s+(?:the\s+)?${Regex.escape(targetRoom.name.lowercase())}(?:\s+tv)?$"""), "")
            ?.trim()
        if (!watchTarget.isNullOrBlank()) {
            val bm = resolveTvBookmarkTarget(watchTarget, favs)
            if (bm != null) {
                return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "bookmark", bm.id, "Opening ${bm.name} on ${targetRoom.name} TV.")
            }
            if (CHANNEL_RE.matches(watchTarget)) {
                return TvVoiceResolution(true, targetRoom.roomId, targetRoom.areaId, "digits", watchTarget, "Tuning channel $watchTarget on ${targetRoom.name} TV.")
            }
        }
        return null
    }
}

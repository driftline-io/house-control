package com.houseconsole.app.core

import android.graphics.BitmapFactory
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CoreTvAndMediaControl
import com.houseconsole.core.ha.CoreWledAndAudioDsp
import com.houseconsole.core.ha.CoreWledAndAudioDsp.FixtureRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Clean-room media reliability & ambient mood coordinator:
 * - Debounced 80ms + safety-capped volume burst coordinator (fixes slider-drag flooding)
 * - Verified Music Handoff & Role-aware Movie Dim / Music Mood Sync
 * - Dual-mode `house_control` TV Room client (HA Brain first, direct HA fallback)
 */
object MediaControlEngine {

    /** Coalesces rapid volume drags/taps into bounded 80ms dispatches capped at [limitPct]. */
    class MediaVolumeCoordinator(
        private val scope: CoroutineScope,
        private val onCommit: suspend (entityId: String, level01: Float) -> Unit,
    ) {
        private val pending = ConcurrentHashMap<String, Float>()
        private val jobs = ConcurrentHashMap<String, Job>()

        fun enqueueVolume(entityId: String, rawLevel01: Float, limitPct: Int = 100, debounceMs: Long = 80L): Float {
            val clampedPct = CoreTvAndMediaControl.clampVolumePct(rawLevel01.toDouble() * 100.0, limitPct)
            val clamped = (clampedPct / 100f).coerceIn(0f, 1f)
            pending[entityId] = clamped
            val nextJob = scope.launch {
                if (debounceMs > 0L) delay(debounceMs)
                val finalLevel = pending[entityId] ?: return@launch
                try {
                    onCommit(entityId, (finalLevel * 1000f).roundToInt() / 1000f)
                } catch (ce: kotlinx.coroutines.CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Never crash app scope when HA is offline or rejects a debounced volume command.
                }
            }
            jobs.put(entityId, nextJob)?.cancel()
            return clamped
        }

        fun cancelAll() {
            jobs.values.forEach { it.cancel() }
            jobs.clear()
            pending.clear()
        }
    }

    /** Single-flight IR amplifier volume ramp queue (drops unsent steps immediately on button release). */
    class IrAmpVolumeController(
        private val scope: CoroutineScope,
        private val supportsStepsCount: Boolean = false,
        private val onDispatch: suspend (entityId: String, dir: Int, steps: Int) -> Unit,
    ) {
        private val queues = ConcurrentHashMap<String, com.houseconsole.core.ha.CoreReliabilityAndRules.IrAmpStepQueue>()
        private val pumping = ConcurrentHashMap<String, Boolean>()
        private val rampJobs = ConcurrentHashMap<String, Job>()

        fun step(entityId: String, dir: Int) {
            val q = queues.getOrPut(entityId) { com.houseconsole.core.ha.CoreReliabilityAndRules.IrAmpStepQueue(maxPending = 3) }
            q.enqueue(dir)
            if (pumping.putIfAbsent(entityId, true) != null) return
            scope.launch {
                var recheck = true
                while (recheck) {
                    try {
                        while (true) {
                            val batch = q.takeNextBatch(supportsStepsCount) ?: break
                            runCatching { onDispatch(entityId, batch.first, batch.second) }
                        }
                    } finally {
                        pumping.remove(entityId)
                    }
                    recheck = q.pendingCount() != 0 && pumping.putIfAbsent(entityId, true) == null
                }
            }
        }

        fun startRamp(entityId: String, dir: Int): () -> Unit {
            stopRamp(entityId)
            rampJobs[entityId] = scope.launch {
                step(entityId, dir)
                var idx = 0
                while (true) {
                    delay(com.houseconsole.core.ha.CoreReliabilityAndRules.IrAmpStepQueue.rampDelayMs(idx++))
                    step(entityId, dir)
                }
            }
            return { stopRamp(entityId) }
        }

        fun stopRamp(entityId: String) {
            rampJobs.remove(entityId)?.cancel()
            queues[entityId]?.letGo()
        }
    }

    /** Role-aware room mood painting (keeps Overhead low when Bias/Strip fixtures are present). */
    fun buildRoleAwareRoomPaintCalls(
        palette: MoodPainterEngine.MoodPalette,
        lights: List<Entity>,
        fixtureRoles: Map<String, String>,
        labelsOf: Map<String, Set<String>>,
        layered: Boolean = true,
        transitionSec: Int = 3,
    ): List<ServiceCallSpec> {
        val avail = lights.filter { it.available && it.attrs["entity_id"] == null }
        val hasAccentOrBias = avail.any {
            val role = CoreWledAndAudioDsp.inferFixtureRole(it.id, it.name, labelsOf[it.id].orEmpty(), fixtureRoles)
            role == FixtureRole.TV_BIAS || role == FixtureRole.STRIP_ACCENT
        }
        val calls = mutableListOf<ServiceCallSpec>()
        var accentIdx = 0
        for (l in avail) {
            val role = CoreWledAndAudioDsp.inferFixtureRole(l.id, l.name, labelsOf[l.id].orEmpty(), fixtureRoles)
            val modes = l.strings("supported_color_modes").map { it.lowercase() }.toSet()
            val supportsRgb = modes.any { it in setOf("rgb", "rgbw", "rgbww", "hs", "xy") }
            val supportsKelvin = "color_temp" in modes || l.int("min_color_temp_kelvin") != null || l.int("color_temp_kelvin") != null
            val supportsDim = supportsRgb || supportsKelvin || "brightness" in modes || l.attrs["brightness"] != null

            val targetPct = when (role) {
                FixtureRole.OVERHEAD -> if (hasAccentOrBias) (palette.brightnessPct * 0.25f).roundToInt().coerceIn(5, 25) else palette.brightnessPct
                FixtureRole.PATHWAY -> (palette.brightnessPct * 0.35f).roundToInt().coerceIn(8, 30)
                FixtureRole.TV_BIAS, FixtureRole.STRIP_ACCENT, FixtureRole.TASK -> palette.brightnessPct
            }
            val rgbChoice = if (!layered || accentIdx % 2 == 0) palette.primaryRgb else palette.accentRgb
            if (supportsRgb) accentIdx++

            val payload = buildJsonObject {
                if (supportsDim) put("brightness_pct", targetPct.coerceIn(3, 100))
                if (supportsRgb) {
                    put("rgb_color", JsonArray(rgbChoice.map { JsonPrimitive(it.coerceIn(0, 255)) }))
                } else if (supportsKelvin) {
                    val minK = l.int("min_color_temp_kelvin") ?: 2000
                    val maxK = (l.int("max_color_temp_kelvin") ?: 6500).coerceAtLeast(minK)
                    put("color_temp_kelvin", palette.kelvin.coerceIn(minK, maxK))
                }
                if (supportsDim) put("transition", transitionSec.coerceIn(0, 15))
            }
            calls += ServiceCallSpec("light", "turn_on", l.id, payload)
        }
        return calls
    }

    /** Extracts a calm warm-neutral-confident MoodPalette from album/artwork JPEG bytes. */
    fun extractCalmMusicPalette(bytes: ByteArray, title: String): MoodPainterEngine.MoodPalette? {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, 24, 24, true)
        val pixels = IntArray(24 * 24)
        small.getPixels(pixels, 0, 24, 0, 0, 24, 24)
        if (small !== bmp) small.recycle()
        bmp.recycle()
        val raw = MoodPainterEngine.extractPaletteFromArgbPixels(pixels, name = title.ifBlank { "Music Mood" })
        val p = CoreWledAndAudioDsp.lowLumaConfidenceGlow(raw.primaryRgb[0], raw.primaryRgb[1], raw.primaryRgb[2])
        val a = CoreWledAndAudioDsp.lowLumaConfidenceGlow(raw.accentRgb[0], raw.accentRgb[1], raw.accentRgb[2])
        return raw.copy(
            primaryRgb = listOf(p.first, p.second, p.third),
            accentRgb = listOf(a.first, a.second, a.third),
            brightnessPct = raw.brightnessPct.coerceIn(24, 72),
        )
    }

    /** Tracks active music players in opt-in rooms and smoothly syncs room accent lighting to album palettes. */
    class MusicMoodSyncTracker {
        private val lastTrackKeyByArea = mutableMapOf<String, String>()
        private val snapshotsByArea = mutableMapOf<String, List<CapturedEntityState>>()

        fun reset() {
            lastTrackKeyByArea.clear()
            snapshotsByArea.clear()
        }

        suspend fun step(
            syncAreaIds: Set<String>,
            fixtureRoles: Map<String, String>,
            labelsOf: Map<String, Set<String>>,
            entities: Map<String, Entity>,
            areaOf: Map<String, String>,
            movieDimActiveAreaIds: Set<String>,
            fetchImage: suspend (String) -> ByteArray?,
            executeCalls: suspend (List<ServiceCallSpec>) -> Unit,
        ): List<String> {
            val applied = mutableListOf<String>()
            // Clean up any disabled areas
            for (oldArea in (snapshotsByArea.keys - syncAreaIds).toList()) {
                val snap = snapshotsByArea.remove(oldArea).orEmpty()
                lastTrackKeyByArea.remove(oldArea)
                if (snap.isNotEmpty()) executeCalls(SceneSnapshotter.buildRestoreCalls(snap))
            }

            for (areaId in syncAreaIds) {
                if (areaId in movieDimActiveAreaIds) continue
                val areaMedia = entities.values.filter { it.domain == "media_player" && areaOf[it.id] == areaId }
                val playing = areaMedia.firstOrNull {
                    it.state == "playing" &&
                        it.str("media_content_type")?.lowercase() != "channel" &&
                        "podcast" !in (it.str("media_content_type")?.lowercase().orEmpty()) &&
                        "tvshow" !in (it.str("media_content_type")?.lowercase().orEmpty())
                }
                if (playing == null) {
                    val snap = snapshotsByArea.remove(areaId).orEmpty()
                    lastTrackKeyByArea.remove(areaId)
                    if (snap.isNotEmpty()) {
                        executeCalls(SceneSnapshotter.buildRestoreCalls(snap))
                        applied += areaId
                    }
                    continue
                }
                val title = playing.str("media_title").orEmpty()
                val pic = playing.str("entity_picture").orEmpty()
                val trackKey = "${playing.id}|$title|${playing.str("media_artist").orEmpty()}"
                if (lastTrackKeyByArea[areaId] == trackKey || pic.isBlank()) continue

                val bytes = runCatching { fetchImage(pic) }.getOrNull() ?: continue
                val palette = extractCalmMusicPalette(bytes, title) ?: continue
                val roomLights = entities.values.filter {
                    it.domain == "light" && it.available && it.attrs["entity_id"] == null && areaOf[it.id] == areaId
                }
                if (roomLights.isEmpty()) continue
                if (areaId !in snapshotsByArea) {
                    snapshotsByArea[areaId] = SceneSnapshotter.captureAll(roomLights)
                }
                val calls = buildRoleAwareRoomPaintCalls(palette, roomLights, fixtureRoles, labelsOf, layered = true, transitionSec = 3)
                if (calls.isNotEmpty()) {
                    executeCalls(calls)
                    lastTrackKeyByArea[areaId] = trackKey
                    applied += areaId
                }
            }
            return applied
        }
    }

    /** Executes follow-me handoff and confirms target entered playing before pausing source. */
    suspend fun executeVerifiedAudioHandoff(
        ha: HaSocket,
        source: Entity,
        target: Entity,
        targetPlatform: String?,
    ): Result<ChoreographyEngine.AudioHandoffPlan> = runCatching {
        val plan = ChoreographyEngine.buildAudioHandoff(source, target, targetPlatform = targetPlatform)
            ?: error("Handoff unavailable for ${target.name}")
        val pauseCall = plan.calls.lastOrNull { it.domain == "media_player" && it.service == "media_pause" && it.entityId == source.id }
        val nonPauseCalls = if (pauseCall != null) plan.calls.filterNot { it === pauseCall } else plan.calls
        ha.executeServiceCalls(nonPauseCalls)
        if (pauseCall != null) {
            var verified = false
            val deadline = System.currentTimeMillis() + 3_500L
            while (System.currentTimeMillis() < deadline) {
                if (ha.entities.value[target.id]?.state == "playing") {
                    verified = true
                    break
                }
                delay(250L)
            }
            if (verified) ha.executeServiceCalls(listOf(pauseCall))
        }
        plan
    }
}

/** Dual-mode TV Room RPC wrapper (`house_control/tv_command` on Brain, or clean HA service fallback). */
object HaTvRoomClient {
    private val json = kotlinx.serialization.json.Json { encodeDefaults = true; ignoreUnknownKeys = true }

    fun effectiveTvRooms(appConfig: AppConfig, ha: HaSocket): CoreTvAndMediaControl.TvRoomsState {
        val brainRooms = ha.haBrainState.value?.tvRooms
        return if (brainRooms != null && (brainRooms.rooms.isNotEmpty() || brainRooms.householdFavorites.isNotEmpty())) {
            brainRooms
        } else {
            appConfig.entities.tvRooms
        }
    }

    suspend fun saveTvRoomsConfig(
        ha: HaSocket,
        configStore: AppConfigStore,
        next: CoreTvAndMediaControl.TvRoomsState,
    ): Result<Unit> = runCatching {
        if (!ha.isAdmin.value) throw SecurityException("Admin required to configure TV rooms")
        configStore.update { it.copy(entities = it.entities.copy(tvRooms = next)) }
        if (ha.haBrainActive.value && "tv_rooms" in ha.haBrainCapabilities.value) {
            val payload = buildJsonObject {
                put("config", json.encodeToJsonElement(next))
            }
            ha.call(CoreTvAndMediaControl.CMD_CONFIGURE_TV_ROOMS, payload)
        }
    }

    suspend fun dispatchTvCommand(
        ha: HaSocket,
        room: CoreTvAndMediaControl.TvRoomSpec,
        action: String,
        param: JsonElement? = null,
    ): Result<Unit> = runCatching {
        val allowedIds = ha.accessibleEntities().keys
        val targets = listOf(room.tvEntity, room.audioEntity, room.streamerMedia, room.streamerRemote).filter { it.isNotBlank() }
        if (!ha.isAdmin.value && targets.isNotEmpty() && targets.none { it in allowedIds }) {
            throw SecurityException("TV room access restricted")
        }
        val caps = ha.haBrainCapabilities.value
        if (ha.haBrainActive.value && "tv_rooms" in caps) {
            ha.call(CoreTvAndMediaControl.CMD_TV_COMMAND, CoreTvAndMediaControl.tvCommandPayload(room.roomId, action, param))
            return@runCatching
        }
        val mediaId = room.streamerMedia.ifBlank { room.tvEntity }
        val tvId = room.tvEntity.ifBlank { room.streamerMedia }
        val audioId = room.audioEntity.ifBlank { tvId }
        val remoteId = room.streamerRemote
        val pStr = (param as? JsonPrimitive)?.content.orEmpty()
        when (action) {
            "power_on" -> if (tvId.isNotBlank()) ha.callService("media_player", "turn_on", tvId)
            "power_off" -> listOf(room.tvEntity, room.audioEntity, room.streamerMedia).filter { it.isNotBlank() }
                .forEach { ha.callService("media_player", "turn_off", it) }
            "mute" -> if (audioId.isNotBlank()) {
                val muted = pStr.lowercase() !in setOf("false", "0", "off", "no", "")
                ha.callService("media_player", "volume_mute", audioId, buildJsonObject { put("is_volume_muted", muted) })
            }
            "volume" -> if (audioId.isNotBlank()) {
                val pct = CoreTvAndMediaControl.clampVolumePct(pStr.toDoubleOrNull() ?: 25.0, room.volumeLimitPct)
                ha.callService("media_player", "volume_set", audioId, buildJsonObject { put("volume_level", pct / 100.0) })
            }
            "volume_step" -> if (audioId.isNotBlank()) {
                val delta = pStr.toDoubleOrNull() ?: 0.0
                val curLvl = ha.entities.value[audioId]?.double("volume_level")
                if (curLvl != null && curLvl.isFinite()) {
                    val pct = CoreTvAndMediaControl.clampVolumePct(curLvl * 100.0 + delta, room.volumeLimitPct)
                    ha.callService("media_player", "volume_set", audioId, buildJsonObject { put("volume_level", pct / 100.0) })
                } else {
                    ha.callService("media_player", if (delta >= 0) "volume_up" else "volume_down", audioId)
                }
            }
            "source" -> if (tvId.isNotBlank() && pStr.isNotBlank()) {
                ha.callService("media_player", "select_source", tvId, buildJsonObject { put("source", pStr) })
            }
            "favorite", "bookmark" -> if (mediaId.isNotBlank() && pStr.isNotBlank()) {
                val bm = room.customFavorites.firstOrNull { it.id == pStr || it.name.equals(pStr, true) || it.number == pStr }
                if (bm != null) {
                    val svc = if (bm.kind == "app") "select_source" else "play_media"
                    val data = if (bm.kind == "app") buildJsonObject { put("source", bm.target) }
                    else buildJsonObject {
                        put("media_content_id", if (bm.kind == "youtube") "https://www.youtube.com/watch?v=${bm.target}" else bm.target)
                        put("media_content_type", if (bm.kind == "youtube") "url" else "channel")
                    }
                    ha.callService("media_player", svc, mediaId, data)
                }
            }
            "digits" -> {
                val digits = pStr.filter { it.isDigit() }.take(8)
                if (digits.isNotEmpty() && mediaId.isNotBlank()) {
                    ha.callService("media_player", "play_media", mediaId, buildJsonObject {
                        put("media_content_id", digits)
                        put("media_content_type", "channel")
                    })
                }
            }
            "clear_sleep_timer" -> Unit
            "key" -> {
                val mapped = when (pStr.lowercase()) {
                    "up" -> if (room.streamerType == "apple_tv") "up" else "DPAD_UP"
                    "down" -> if (room.streamerType == "apple_tv") "down" else "DPAD_DOWN"
                    "left" -> if (room.streamerType == "apple_tv") "left" else "DPAD_LEFT"
                    "right" -> if (room.streamerType == "apple_tv") "right" else "DPAD_RIGHT"
                    "select", "select_hold" -> if (room.streamerType == "apple_tv") "select" else "DPAD_CENTER"
                    "back" -> if (room.streamerType == "apple_tv") "menu" else "BACK"
                    "home" -> "home"
                    "guide" -> if (room.streamerType == "apple_tv") "top_menu" else "GUIDE"
                    else -> pStr
                }
                if (remoteId.isNotBlank()) {
                    ha.callService(
                        "remote",
                        "send_command",
                        remoteId,
                        buildJsonObject {
                            put("command", mapped)
                            if (pStr == "select_hold") put("hold_secs", 1.1)
                        },
                    )
                } else if (mediaId.isNotBlank() && pStr in setOf("play", "pause", "play_pause", "stop")) {
                    val svc = mapOf("play" to "media_play", "pause" to "media_pause", "play_pause" to "media_play_pause", "stop" to "media_stop")[pStr]!!
                    ha.callService("media_player", svc, mediaId)
                }
            }
        }
    }
}

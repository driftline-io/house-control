package com.houseconsole.app.core

import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

/**
 * #4 Cross-Device Choreography Engine:
 *  1. Movie Dim & Pause-to-Pathway Glow (zero HA YAML; watches TV playback after dusk)
 *  2. Follow-Me Audio Handoff ("Throw Music to This Room")
 *  3. Doorbell / Front-Motion PiP trigger detection (used by Google TV & Wall Tablet Auto-Morphing Ambient)
 */
object ChoreographyEngine {

    private val TV_KEYWORDS = listOf(
        "tv", "apple_tv", "shield", "chromecast", "plex", "kodi", "roku",
        "fire_tv", "google_tv", "bravia", "webos", "samsung", "living_room_tv",
    )
    private val LIVING_KEYWORDS = listOf("living", "lounge", "media", "theatre", "theater", "family", "cinema")
    private val PATHWAY_KEYWORDS = listOf("hall", "kitchen", "entry", "foyer", "corridor", "stairs", "landing")
    private val DOORBELL_TRIGGER_KEYWORDS = listOf(
        "doorbell", "front_door", "front_porch", "porch", "entry", "driveway", "front_yard", "gate",
    )

    data class AudioHandoffPlan(
        val sourceId: String,
        val sourceName: String,
        val targetId: String,
        val targetName: String,
        val mediaTitle: String,
        val calls: List<ServiceCallSpec>,
    )

    data class DoorbellPipTrigger(
        val cameraEntityId: String,
        val cameraName: String,
        val triggerEntityId: String,
        val triggerLabel: String,
        val triggeredAtMs: Long,
    )

    data class MovieStepResult(
        val actionTitle: String,
        val calls: List<ServiceCallSpec>,
    )

    /**
     * Stateful lightweight tracker for Movie Dim & Pause-to-Pathway Glow.
     * Call [step] periodically from the Wall Tablet Brain (or active console) when `choreography.movieDimEnabled` is true.
     */
    class MovieChoreographyTracker(private val confirmSamples: Int = 1) {
        private var lastMediaState: String? = null
        private var pendingState: String? = null
        private var pendingCount: Int = 0
        private var movieDimActive: Boolean = false
        private var activeMovieAreaId: String? = null
        private var trackedTvId: String? = null
        private var pausePathwayActive: Boolean = false
        private var preMovieLights: List<CapturedEntityState> = emptyList()
        private var prePausePathwayLights: List<CapturedEntityState> = emptyList()

        fun activeAreaId(): String? = if (movieDimActive) activeMovieAreaId else null

        fun reset() {
            lastMediaState = null
            pendingState = null
            pendingCount = 0
            movieDimActive = false
            activeMovieAreaId = null
            trackedTvId = null
            pausePathwayActive = false
            preMovieLights = emptyList()
            prePausePathwayLights = emptyList()
        }

        fun step(
            config: AppConfig,
            entities: Map<String, Entity>,
            areas: List<Area>,
            areaOf: Map<String, String>,
            nowMs: Long = System.currentTimeMillis(),
            zoneId: ZoneId = ZoneId.systemDefault(),
            labelsOf: Map<String, Set<String>> = emptyMap(),
        ): MovieStepResult? {
            val ch = config.entities.choreography
            if (!ch.movieDimEnabled) {
                reset()
                return null
            }
            val tv = resolveMoviePlayer(ch, entities, areas, areaOf) ?: run {
                val prevId = trackedTvId
                val prevTv = prevId?.let { entities[it] }
                if ((movieDimActive || pausePathwayActive) && prevTv != null && prevTv.state.lowercase() == "unavailable") {
                    prevTv
                } else return null
            }
            trackedTvId = tv.id
            val state = tv.state.lowercase()
            if (state in setOf("buffering", "unknown")) return null
            if (lastMediaState == null) {
                lastMediaState = state
                return null
            }
            if (state == lastMediaState) {
                pendingState = null; pendingCount = 0
                return null
            }
            if (confirmSamples > 1) {
                if (pendingState != state) {
                    pendingState = state; pendingCount = 1
                    return null
                }
                pendingCount++
                if (pendingCount < confirmSamples) return null
            }
            val prev = lastMediaState
            lastMediaState = state
            pendingState = null; pendingCount = 0

            val hour = Instant.ofEpochMilli(nowMs).atZone(zoneId).hour
            val sun = entities["sun.sun"]
            val isDark = sun?.state == "below_horizon" || (sun?.double("elevation") ?: 5.0) < 2.0 || hour >= 18 || hour < 6
            val movieAreaId = ch.movieAreaId.takeIf { it.isNotBlank() } ?: areaOf[tv.id]

            // Transition -> PLAYING
            if (state == "playing") {
                val calls = mutableListOf<ServiceCallSpec>()
                if (pausePathwayActive && prePausePathwayLights.isNotEmpty()) {
                    calls += SceneSnapshotter.buildRestoreCalls(prePausePathwayLights)
                    pausePathwayActive = false
                    prePausePathwayLights = emptyList()
                }
                if (isDark && !movieDimActive && !movieAreaId.isNullOrBlank()) {
                    val litRoomLights = entities.values.filter {
                        it.domain == "light" && it.available && it.on &&
                            it.attrs["entity_id"] == null && areaOf[it.id] == movieAreaId &&
                            (it.int("brightness") ?: 255) > (ch.movieDimBrightnessPct * 255 / 100 + 10)
                    }
                    if (litRoomLights.isNotEmpty()) {
                        preMovieLights = SceneSnapshotter.captureAll(litRoomLights)
                        movieDimActive = true
                        activeMovieAreaId = movieAreaId
                        litRoomLights.forEach { l ->
                            val role = com.houseconsole.core.ha.CoreWledAndAudioDsp.inferFixtureRole(l.id, l.name, labelsOf[l.id].orEmpty(), config.entities.fixtureRoles)
                            val targetPct = when (role) {
                                com.houseconsole.core.ha.CoreWledAndAudioDsp.FixtureRole.TV_BIAS,
                                com.houseconsole.core.ha.CoreWledAndAudioDsp.FixtureRole.STRIP_ACCENT,
                                -> maxOf(ch.movieDimBrightnessPct, 32).coerceIn(10, 45)
                                else -> ch.movieDimBrightnessPct.coerceIn(5, 45)
                            }
                            calls += ServiceCallSpec(
                                "light",
                                "turn_on",
                                l.id,
                                buildJsonObject {
                                    put("brightness_pct", targetPct)
                                    put("transition", 2)
                                },
                            )
                        }
                    }
                }
                return if (calls.isNotEmpty()) {
                    MovieStepResult("Movie dim (${tv.name})", calls)
                } else null
            }

            // Transition PLAYING -> PAUSED (gentle hallway/kitchen pathway glow!)
            if (state == "paused" && prev == "playing" && isDark && !pausePathwayActive) {
                val pathwayAreaIds = areas.filter { a ->
                    a.id != movieAreaId && PATHWAY_KEYWORDS.any { it in a.name.lowercase() }
                }.map { it.id }.toSet()
                val pathwayLights = entities.values.filter {
                    it.domain == "light" && it.available && it.attrs["entity_id"] == null &&
                        areaOf[it.id] in pathwayAreaIds && (!it.on || (it.int("brightness") ?: 0) < 60)
                }.take(3)
                if (pathwayLights.isNotEmpty()) {
                    prePausePathwayLights = SceneSnapshotter.captureAll(pathwayLights)
                    pausePathwayActive = true
                    val calls = pathwayLights.map { l ->
                        val modes = l.strings("supported_color_modes").map { it.lowercase() }
                        ServiceCallSpec(
                            "light",
                            "turn_on",
                            l.id,
                            buildJsonObject {
                                put("brightness_pct", ch.pausePathwayBrightnessPct.coerceIn(10, 60))
                                if ("color_temp" in modes || l.int("min_color_temp_kelvin") != null) {
                                    put("color_temp_kelvin", 2700)
                                }
                                put("transition", 1)
                            },
                        )
                    }
                    return MovieStepResult("Pause pathway glow (${pathwayLights.size} lights)", calls)
                }
            }

            // Transition -> IDLE / OFF / STANDBY (restore room & pathway lights)
            if (state in setOf("idle", "off", "standby", "unavailable")) {
                val calls = mutableListOf<ServiceCallSpec>()
                if (pausePathwayActive && prePausePathwayLights.isNotEmpty()) {
                    calls += SceneSnapshotter.buildRestoreCalls(prePausePathwayLights)
                    pausePathwayActive = false
                    prePausePathwayLights = emptyList()
                }
                if (movieDimActive && preMovieLights.isNotEmpty()) {
                    calls += SceneSnapshotter.buildRestoreCalls(preMovieLights)
                    movieDimActive = false
                    preMovieLights = emptyList()
                }
                return if (calls.isNotEmpty()) {
                    MovieStepResult("Restored lights after ${tv.name}", calls)
                } else null
            }

            return null
        }
    }

    fun resolveMoviePlayer(
        ch: ChoreographyConfig,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
    ): Entity? {
        ch.movieMediaPlayerId.takeIf { it.isNotBlank() }?.let { id ->
            entities[id]?.takeIf { it.available }?.let { return it }
        }
        val areaById = areas.associateBy { it.id }
        return entities.values
            .filter { it.domain == "media_player" && it.available }
            .sortedByDescending { e ->
                var score = 0
                val dc = e.str("device_class")?.lowercase().orEmpty()
                if (dc == "tv" || dc == "receiver") score += 40
                val blob = "${e.id.lowercase()} ${e.name.lowercase()}"
                if (TV_KEYWORDS.any { it in blob }) score += 30
                val aName = areaOf[e.id]?.let { areaById[it]?.name?.lowercase() }.orEmpty()
                if (LIVING_KEYWORDS.any { it in aName }) score += 25
                if (e.state == "playing") score += 10
                score
            }
            .firstOrNull { e ->
                val dc = e.str("device_class")?.lowercase().orEmpty()
                val blob = "${e.id.lowercase()} ${e.name.lowercase()}"
                dc == "tv" || dc == "receiver" || TV_KEYWORDS.any { it in blob }
            }
    }

    /** Builds a Follow-Me Audio Handoff plan transferring current playback from [source] to [target]. */
    fun buildAudioHandoff(
        source: Entity,
        target: Entity,
        keepSourceGrouped: Boolean = false,
        targetPlatform: String? = null,
    ): AudioHandoffPlan? {
        if (source.id == target.id || !target.available) return null
        val contentId = source.str("media_content_id")?.takeIf { it.isNotBlank() }
        val contentType = source.str("media_content_type")?.takeIf { it.isNotBlank() } ?: "music"
        val title = source.str("media_title")?.takeIf { it.isNotBlank() } ?: source.name
        val vol = source.double("volume_level")
        val supported = target.int("supported_features") ?: 0
        val supportsGrouping = ((supported and 524288) != 0 && ((source.int("supported_features") ?: 0) and 524288) != 0) ||
            (source.attrs.containsKey("group_members") && target.attrs.containsKey("group_members"))

        val calls = mutableListOf<ServiceCallSpec>()
        if (targetPlatform.equals("music_assistant", ignoreCase = true)) {
            calls += ServiceCallSpec(
                "music_assistant",
                "transfer_queue",
                target.id,
                buildJsonObject {
                    put("source_player", source.id)
                    put("auto_play", true)
                },
            )
        } else if (supportsGrouping) {
            calls += ServiceCallSpec(
                "media_player",
                "join",
                source.id,
                buildJsonObject {
                    put("group_members", JsonArray(listOf(JsonPrimitive(target.id))))
                },
            )
            if (!keepSourceGrouped) {
                calls += ServiceCallSpec("media_player", "unjoin", source.id)
            }
        } else if (contentId != null) {
            calls += ServiceCallSpec(
                "media_player",
                "play_media",
                target.id,
                buildJsonObject {
                    put("media_content_id", contentId)
                    put("media_content_type", contentType)
                },
            )
            val pos = source.double("media_position")
            if (pos != null && pos > 3.0) {
                calls += ServiceCallSpec(
                    "media_player",
                    "media_seek",
                    target.id,
                    buildJsonObject { put("seek_position", pos) },
                )
            }
            if (!keepSourceGrouped) {
                calls += ServiceCallSpec("media_player", "media_pause", source.id)
            }
        } else {
            // Fallback when content_id isn't exposed (e.g. Spotify Connect / AirPlay): turn on target & start playback
            calls += ServiceCallSpec("media_player", "media_play", target.id)
            if (!keepSourceGrouped) {
                calls += ServiceCallSpec("media_player", "media_pause", source.id)
            }
        }
        if (vol != null && target.double("volume_level") == null) {
            calls += ServiceCallSpec(
                "media_player",
                "volume_set",
                target.id,
                buildJsonObject { put("volume_level", vol.coerceIn(0.1, 0.7)) },
            )
        }
        return AudioHandoffPlan(
            sourceId = source.id,
            sourceName = source.name,
            targetId = target.id,
            targetName = target.name,
            mediaTitle = title,
            calls = calls,
        )
    }

    /** Returns available destination speakers other than [excludeId] for Follow-Me Audio Handoff. */
    fun discoverHandoffTargets(entities: Map<String, Entity>, excludeId: String): List<Entity> =
        entities.values
            .filter {
                it.domain == "media_player" && it.available && it.id != excludeId &&
                    it.str("device_class")?.lowercase() != "tv"
            }
            .sortedBy { it.name.lowercase() }

    /**
     * Detects a fresh doorbell / front-porch person or motion event for Google TV PiP
     * and Wall Tablet Auto-Morphing Ambient camera pop-in.
     */
    fun detectDoorbellPipTrigger(
        config: AppConfig,
        entities: Map<String, Entity>,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = 25_000L,
    ): DoorbellPipTrigger? {
        val ch = config.entities.choreography
        if (!ch.tvDoorbellPipEnabled) return null

        val camId = ch.tvPipCameraEntityId.takeIf { it.isNotBlank() && entities[it]?.available == true }
            ?: config.entities.doorbellCamera.takeIf { it.isNotBlank() && entities[it]?.available == true }
            ?: EntityResolver.cameras(entities).firstOrNull { c ->
                val low = "${c.id.lowercase()} ${c.name.lowercase()}"
                listOf("doorbell", "front", "porch", "entry", "driveway").any { it in low }
            }?.id
            ?: EntityResolver.cameras(entities).firstOrNull()?.id
            ?: return null
        val camName = entities[camId]?.name ?: "Front Door"

        val triggerEntities = if (ch.tvPipTriggerEntityIds.isNotEmpty()) {
            ch.tvPipTriggerEntityIds.mapNotNull { entities[it] }
        } else {
            entities.values.filter { e ->
                if (!e.available) return@filter false
                val low = "${e.id.lowercase()} ${e.name.lowercase()}"
                val isDoorbellArea = DOORBELL_TRIGGER_KEYWORDS.any { it in low }
                if (!isDoorbellArea) return@filter false
                when (e.domain) {
                    "binary_sensor" -> {
                        val dc = e.str("device_class")?.lowercase().orEmpty()
                        dc in setOf("motion", "occupancy", "sound", "door") ||
                            "doorbell" in low || "ding" in low || "person" in low || "ring" in low || "visitor" in low
                    }
                    "event" -> "doorbell" in low || "chime" in low || "press" in low
                    else -> false
                }
            }
        }

        val activeTrigger = triggerEntities
            .filter { e ->
                val isActive = if (e.domain == "event") true else e.on
                val lcMs = (e.lastChanged * 1000.0).toLong()
                isActive && lcMs > 0L && (nowMs - lcMs) in 0L..maxAgeMs
            }
            .maxByOrNull { it.lastChanged }
            ?: return null

        return DoorbellPipTrigger(
            cameraEntityId = camId,
            cameraName = camName,
            triggerEntityId = activeTrigger.id,
            triggerLabel = activeTrigger.name,
            triggeredAtMs = (activeTrigger.lastChanged * 1000.0).toLong(),
        )
    }
}

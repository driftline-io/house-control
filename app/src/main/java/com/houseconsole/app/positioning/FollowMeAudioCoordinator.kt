package com.houseconsole.app.positioning

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.FollowMeAudioConfig
import com.houseconsole.app.core.PresenceFusionConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.core.ha.CorePresenceFusion
import com.houseconsole.core.ha.HouseControlLatterProtocol
import kotlinx.coroutines.delay

/**
 * Dwell-gated automatic Follow-Me Music Assistant / speaker handoff runtime.
 * Only transfers playback when enabled in [FollowMeAudioConfig], the user dwells
 * in an occupied room for >= `dwellSec` (3–60s), and active music is playing elsewhere.
 */
object FollowMeAudioCoordinator {

    fun pickRoomHandoffTarget(
        areaId: String,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        platformOf: Map<String, String>,
    ): Entity? {
        val inArea = entities.values.filter { e ->
            e.domain == "media_player" &&
                e.available &&
                areaOf[e.id] == areaId &&
                e.str("device_class")?.lowercase() != "tv" &&
                "tv" !in e.id.lowercase()
        }
        return inArea.firstOrNull { platformOf[it.id].equals("music_assistant", ignoreCase = true) }
            ?: inArea.firstOrNull()
    }

    fun resolveTrackedPersonArea(
        cfg: PresenceFusionConfig,
        selfPersonId: String,
        presenceState: HouseControlLatterProtocol.PresenceStateSnapshot?,
        detectedRoom: DetectedRoom?,
    ): String? {
        val personId = cfg.followMeAudio.trackPersonId.ifBlank { selfPersonId }
        val brainArea = if (personId.isNotBlank()) {
            presenceState?.people?.get(personId)?.areaId?.takeIf { it.isNotBlank() }
        } else null
        return brainArea ?: detectedRoom?.areaId
    }

    @Composable
    fun Effect(
        fusionConfig: PresenceFusionConfig,
        selfPersonId: String,
        presenceState: HouseControlLatterProtocol.PresenceStateSnapshot?,
        detectedRoom: DetectedRoom?,
        entities: Map<String, Entity>,
        areaOf: Map<String, String>,
        platformOf: Map<String, String>,
        areas: List<Area>,
        ha: HaSocket,
        onActionInfo: (String) -> Unit,
    ) = rememberFollowMeAudioHandoff(
        fusionConfig, selfPersonId, presenceState, detectedRoom, entities, areaOf, platformOf, areas, ha, onActionInfo,
    )
}

@Composable
internal fun rememberFollowMeAudioHandoff(
    fusionConfig: PresenceFusionConfig,
    selfPersonId: String,
    presenceState: HouseControlLatterProtocol.PresenceStateSnapshot?,
    detectedRoom: DetectedRoom?,
    entities: Map<String, Entity>,
    areaOf: Map<String, String>,
    platformOf: Map<String, String>,
    areas: List<Area>,
    ha: HaSocket,
    onActionInfo: (String) -> Unit,
) {
    val cfg = fusionConfig.followMeAudio
    var dwellAreaId by remember { mutableStateOf<String?>(null) }
    var dwellStartedMs by remember { mutableLongStateOf(0L) }
    var lastHandoffMs by remember { mutableLongStateOf(0L) }
    val latestEntities by rememberUpdatedState(entities)
    val latestAreas by rememberUpdatedState(areas)
    val latestPresence by rememberUpdatedState(presenceState)

    val currentAreaId = FollowMeAudioCoordinator.resolveTrackedPersonArea(
        fusionConfig,
        selfPersonId,
        presenceState,
        detectedRoom,
    )

    LaunchedEffect(cfg.enabled, currentAreaId) {
        if (!cfg.enabled || currentAreaId.isNullOrBlank()) {
            dwellAreaId = null
            dwellStartedMs = 0L
            return@LaunchedEffect
        }
        if (currentAreaId != dwellAreaId) {
            dwellAreaId = currentAreaId
            dwellStartedMs = System.currentTimeMillis()
        }
        delay((cfg.dwellSec.coerceIn(3, 60) * 1000L) + 150L)

        val nowMs = System.currentTimeMillis()
        val ents = latestEntities
        val activeSource = ents.values.firstOrNull {
            it.domain == "media_player" && it.available && it.state.equals("playing", ignoreCase = true)
        } ?: return@LaunchedEffect
        val srcAreaId = areaOf[activeSource.id]
        val dst = FollowMeAudioCoordinator.pickRoomHandoffTarget(currentAreaId, ents, areaOf, platformOf) ?: return@LaunchedEffect
        val brainOcc = latestPresence?.areas?.get(currentAreaId)?.occupied
        val sensorOcc = ents.values.any { e ->
            e.domain == "binary_sensor" && e.available && e.on && areaOf[e.id] == currentAreaId &&
                e.str("device_class")?.lowercase() in setOf("motion", "occupancy", "presence")
        }
        val targetOccupied = (brainOcc == true) || sensorOcc || (detectedRoom?.areaId == currentAreaId)

        val decision = CorePresenceFusion.evaluateMediaFollowMeHandoff(
            enabled = cfg.enabled,
            carriedAreaId = currentAreaId,
            dwellStartedMs = dwellStartedMs,
            dwellSec = cfg.dwellSec,
            nowMs = nowMs,
            lastHandoffMs = lastHandoffMs,
            cooldownSec = cfg.cooldownSec,
            activeSourcePlayerId = activeSource.id,
            activeSourceAreaId = srcAreaId,
            targetPlayerId = dst.id,
            targetAreaOccupied = targetOccupied,
            skipUnoccupied = cfg.skipUnoccupiedAreas,
            targetIsMusicAssistant = cfg.preferMusicAssistantTransfer && platformOf[dst.id].equals("music_assistant", ignoreCase = true),
        )
        if (!decision.shouldHandoff) return@LaunchedEffect

        val plan = ChoreographyEngine.buildAudioHandoff(
            source = activeSource,
            target = dst,
            keepSourceGrouped = false,
            targetPlatform = if (decision.preferTransferQueue) "music_assistant" else platformOf[dst.id],
        ) ?: return@LaunchedEffect
        if (plan.calls.isEmpty()) return@LaunchedEffect

        lastHandoffMs = nowMs
        com.houseconsole.core.ha.suspendRunCatching {
            ha.executeServiceCalls(plan.calls)
            val areaTitle = latestAreas.firstOrNull { it.id == currentAreaId }?.name ?: dst.name
            onActionInfo("Followed to $areaTitle (${plan.targetName})")
        }
    }
}

package com.houseconsole.app

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import com.houseconsole.app.core.ChoreographyEngine
import com.houseconsole.app.core.ClimateIntelligence
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.ApplianceActions
import com.houseconsole.app.ui.CameraSheet
import com.houseconsole.app.ui.CameraWallDialog
import com.houseconsole.app.ui.ClimateActions
import com.houseconsole.app.ui.ClimateSheet
import com.houseconsole.app.ui.CoverActions
import com.houseconsole.app.ui.CoverSheet
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.MediaSheet
import com.houseconsole.app.ui.VacuumSheet
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime

@Composable
internal fun ConsoleDeviceSheetsHost(
    env: MainConsoleEnv,
    covers: CoverActions,
    climate: ClimateActions,
    appliances: ApplianceActions,
    media: MediaActions,
    climateError: String?,
    onClearClimateError: () -> Unit,
    doorbellCam: Entity?,
    doorbellPopup: Boolean,
    gemmaVisionReady: Boolean,
    autoDescribeDoorbell: Boolean,
    fireIntercomEvent: suspend (String, String, String?) -> Unit,
    openCameraWall: Boolean,
    onDismissCameraWall: () -> Unit,
    openCamera: Pair<String, String>?,
    openCameraClipTsMs: Long? = null,
    onDismissCamera: () -> Unit,
    openCover: String?,
    onDismissCover: () -> Unit,
    openClimate: String?,
    onDismissClimate: () -> Unit,
    openVacuum: String?,
    onDismissVacuum: () -> Unit,
    openMedia: String?,
    onDismissMedia: () -> Unit,
    onOpenDoorbellSettings: () -> Unit,
    onCreatePromise: (Entity) -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    if (openCameraWall) {
        val cams = EntityResolver.cameras(entities)
        androidx.compose.runtime.LaunchedEffect(cams.isEmpty()) {
            if (cams.isEmpty()) onDismissCameraWall()
        }
        if (cams.isNotEmpty()) {
            CameraWallDialog(cameras = cams, ha = env.app.ha, still = { e -> env.app.ha.cameraStill(e) }, onClose = onDismissCameraWall)
        }
    }
    androidx.compose.runtime.LaunchedEffect(openClimate) {
        onClearClimateError()
    }
    openCamera?.let { (id, name) ->
        val primaryLock = EntityResolver.primaryLock(appConfig, entities)
        val isFrontDoor = doorbellCam?.id == id
        val doorLocked = if (isFrontDoor && primaryLock != null) primaryLock.state == "locked" else null
        val porchLight = if (isFrontDoor) EntityResolver.doorbellLight(appConfig, entities) else null
        val doorbellSpeaker = if (isFrontDoor) EntityResolver.doorbellSpeaker(appConfig, entities) else null
        val doorbellReplyScript = if (isFrontDoor) EntityResolver.doorbellReplyScript(appConfig, entities) else null
        val broadcastScript = if (isFrontDoor) EntityResolver.broadcastScript(appConfig, entities) else null
        val quickReplies = if (isFrontDoor) EntityResolver.doorbellQuickReplies(appConfig) else emptyList()
        val replyTargetLabel = when {
            !isFrontDoor -> null
            doorbellReplyScript != null -> entities[doorbellReplyScript]?.name ?: "Doorbell Script"
            doorbellSpeaker != null -> doorbellSpeaker.name
            broadcastScript != null -> "House Speakers"
            else -> "Wall Tablet"
        }
        val allowDoorbellControls = !env.guestActive && env.activeAccessPolicy == null && !env.forcedKidMode
        val nowZoned = ZonedDateTime.now(env.homeZone)
        val ringSoundOk = com.houseconsole.app.doorbell.DoorbellCallPolicy.shouldRingAudibly(
            config = appConfig,
            now = nowZoned,
            knockAtNight = env.app.kioskPrefs.ambient.collectAsStateWithLifecycle().value.knockAtNight,
        )
        CameraSheet(
            name = name,
            entityId = id,
            still = { e -> env.app.ha.cameraStill(e) },
            streamUrl = { e -> env.app.ha.cameraStreamUrl(e) },
            ha = env.app.ha,
            pinnedFrigateUrl = appConfig.entities.frigateUrl,
            isDoorbell = isFrontDoor,
            doorbellAlert = doorbellPopup && isFrontDoor,
            doorbellTwoWayEnabled = appConfig.entities.doorbellTwoWayTalk && allowDoorbellControls,
            doorbellAutoUnmuteOnAnswer = appConfig.entities.doorbellAutoUnmuteOnAnswer,
            doorbellRingSound = ringSoundOk,
            doorbellAutoDismissSec = appConfig.entities.doorbellAutoDismissSec,
            doorLocked = doorLocked,
            onDoorLockToggle = if (isFrontDoor && primaryLock != null && allowDoorbellControls) { lock ->
                env.runHa(if (lock) "lock ${primaryLock.name}" else "unlock ${primaryLock.name}") {
                    env.app.ha.callService("lock", if (lock) "lock" else "unlock", primaryLock.id)
                }
            } else null,
            porchLight = porchLight,
            onPorchLightToggle = if (porchLight != null && allowDoorbellControls) ({
                env.runHa("porch light") { env.app.ha.callService("light", "toggle", porchLight.id) }
            }) else null,
            quickReplies = if (allowDoorbellControls) quickReplies else emptyList(),
            replyTargetLabel = if (allowDoorbellControls) replyTargetLabel else null,
            onSendQuickReply = if (isFrontDoor && allowDoorbellControls) ({ msg ->
                val ttsId = EntityResolver.primaryTtsEntity(entities)?.id
                when {
                    doorbellReplyScript != null -> env.app.ha.service(
                        "script",
                        doorbellReplyScript.removePrefix("script."),
                        JsonObject(mapOf("message" to JsonPrimitive(msg))),
                    )
                    doorbellSpeaker != null -> env.app.ha.speakTts(listOf(doorbellSpeaker.id), msg, ttsId)
                    broadcastScript != null -> env.app.ha.service(
                        "script",
                        broadcastScript.removePrefix("script."),
                        JsonObject(mapOf("message" to JsonPrimitive(msg))),
                    )
                    else -> fireIntercomEvent("devices", msg, null)
                }
            }) else null,
            onSendVoiceReply = if (isFrontDoor && allowDoorbellControls) ({ bytes ->
                val mediaId = env.app.ha.uploadLocalMedia("doorbell_reply_${System.currentTimeMillis()}.m4a", bytes, "audio/mp4")
                if (doorbellSpeaker != null) {
                    env.app.ha.playMediaAnnounce(listOf(doorbellSpeaker.id), mediaId, "audio/mp4")
                } else {
                    val allSpeakers = EntityResolver.intercomSpeakers(appConfig, entities).map { it.id }
                    runCatching { fireIntercomEvent("all", "Doorbell voice reply", mediaId) }
                    if (allSpeakers.isNotEmpty()) env.app.ha.playMediaAnnounce(allSpeakers, mediaId, "audio/mp4")
                }
            }) else null,
            onEditDoorbellSettings = if (isFrontDoor && allowDoorbellControls) onOpenDoorbellSettings else null,
            onDescribeWithAi = if (gemmaVisionReady) ({
                runCatching {
                    val bytes = env.app.ha.cameraStill(id)
                    env.app.gemma.describeCameraSnapshot(name, bytes, isDoorbell = isFrontDoor).getOrThrow()
                }
            }) else null,
            onAskWithAi = if (gemmaVisionReady) ({ q ->
                runCatching {
                    val bytes = env.app.ha.cameraStill(id)
                    env.app.gemma.describeCameraSnapshot(name, bytes, isDoorbell = isFrontDoor, question = q).getOrThrow()
                }
            }) else null,
            autoDescribeOnOpen = gemmaVisionReady && autoDescribeDoorbell,
            initialClipEpochMs = openCameraClipTsMs,
            onClose = onDismissCamera,
        )
    }
    openCover?.let { id ->
        entities[id]?.let { e -> CoverSheet(e = e, act = covers, onCreatePromise = onCreatePromise) { onDismissCover() } }
    }
    openClimate?.let { id ->
        entities[id]?.let { e ->
            val activeOv = ClimateIntelligence.activeOverrideFor(e.id, appConfig.entities.climateOverrides, System.currentTimeMillis())
            ClimateSheet(
                e = e,
                entities = entities,
                act = climate,
                error = climateError,
                history = { ids, a, b -> env.app.ha.history(ids, a, b) },
                activeOverride = activeOv,
                onStartOverride = { kind, mins -> env.cmd.startClimateOverride(e, kind, mins) },
                onExtendOverride = { addMin -> env.cmd.extendClimateOverride(e.id, addMin) },
                onCancelOverride = { env.cmd.cancelClimateOverride(e.id) },
            ) { onDismissClimate(); onClearClimateError() }
        }
    }
    openVacuum?.let { id -> entities[id]?.let { e -> VacuumSheet(e, appliances) { onDismissVacuum() } } }
    openMedia?.let { id ->
        entities[id]?.let { e ->
            val targets = remember(e.id, entities) { ChoreographyEngine.discoverHandoffTargets(entities, excludeId = e.id) }
            MediaSheet(
                e = e,
                act = media,
                image = { p -> env.app.ha.proxyImage(p) },
                handoffTargets = targets,
                onHandoff = { target -> env.cmd.handoffAudio(e.id, target.id, entities, env.platformOf[target.id]) },
            ) { onDismissMedia() }
        }
    }
}

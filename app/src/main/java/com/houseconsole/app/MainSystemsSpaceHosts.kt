package com.houseconsole.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.RoomHold
import com.houseconsole.app.ui.ApplianceActions
import com.houseconsole.app.ui.CarsTab
import com.houseconsole.app.ui.DevicesTab
import com.houseconsole.app.ui.EnergyTab
import com.houseconsole.app.ui.EntityRecencyStore
import com.houseconsole.app.ui.FlowsTab
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.MediaTab
import com.houseconsole.app.ui.SpaceSubViewBar
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.WeatherTab
import com.houseconsole.app.ui.mediaDevices
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Composable
internal fun WeatherSpaceHost(
    env: MainConsoleEnv,
    weatherFacts: WeatherFacts?,
    weatherId: String?,
) {
    Box(Modifier.fillMaxSize()) {
        WeatherTab(
            env.entities,
            env.online,
            weatherFacts,
            { calls -> env.runHa("weather action") { calls.forEach { (d, sv, data) -> env.app.ha.service(d, sv, data) } } },
        ) { type -> weatherId?.let { env.app.ha.forecast(it, type) } ?: emptyList() }
    }
}

@Composable
internal fun EnergySpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    energySubView: String,
    onSelectSubView: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    val energyOptions = listOf("energy" to "Energy", "cars" to "Vehicles")
        .filter { it.first in allowedSubViews }
    val activeEnergySub = energySubView.takeIf { key -> energyOptions.any { it.first == key } }
        ?: energyOptions.firstOrNull()?.first
        ?: "energy"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(energyOptions, activeEnergySub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeEnergySub) {
                "cars" -> CarsTab(
                    config = appConfig,
                    entities = entities,
                    wide = env.wide,
                    imageLoader = { p -> env.app.ha.proxyImage(p) },
                    onService = { d, s, data -> env.runHa("$d.$s") { env.app.ha.service(d, s, data) } },
                    onUpdateEv = { idx, updated ->
                        val cur = appConfig.entities.resolvedEvs().toMutableList()
                        if (idx in cur.indices) cur[idx] = updated else cur += updated
                        env.saveAndSyncEntityConfig(appConfig.entities.withEvs(cur))
                    },
                    isAdmin = env.isHaAdmin,
                    onUploadVehiclePhoto = { fileName, bytes -> env.app.ha.uploadImage(fileName, bytes, "image/jpeg") },
                    onDeleteVehiclePhoto = { staleUrl -> env.scope.launch { env.app.ha.deleteUploadedImage(staleUrl) } },
                    onOpenSettings = onOpenSettings,
                )
                else -> EnergyTab(
                    entities = entities,
                    online = env.online,
                    stats = { ids, a, b, period -> env.app.ha.statistics(ids, a, b, period) },
                    onOpenHistory = env.onOpenHistory,
                    onSaveEntityConfig = env.saveAndSyncEntityConfig,
                    onTurnOffEntity = { eid -> env.runHa("turn off $eid") { env.app.ha.callService(eid.substringBefore('.'), "turn_off", eid) } },
                    onRunAutopilotCalls = if (env.activeAccessPolicy == null && !env.forcedKidMode && !env.guestActive) ({ calls, overrides, label ->
                        env.recordUndo(label, calls.mapNotNull { entities[it.entityId] })
                        env.runHa(label) {
                            env.app.ha.executeServiceCalls(calls)
                            if (overrides.isNotEmpty()) {
                                val replaceIds = overrides.map { it.entityId }.toSet()
                                val merged = env.appConfig.entities.climateOverrides.filterNot { it.entityId in replaceIds } + overrides
                                env.saveAndSyncEntityConfig(env.appConfig.entities.copy(climateOverrides = merged))
                            }
                        }
                    }) else null,
                )
            }
        }
    }
}

@Composable
internal fun DevicesSpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    manageSubView: String,
    onSelectSubView: (String) -> Unit,
    media: MediaActions,
    appliances: ApplianceActions,
    gemmaFlowReady: Boolean,
    onOpenMediaLibrary: (String?) -> Unit,
    onLaunchYouTubeMusic: () -> Unit,
    onOpenBrainLog: () -> Unit,
) {
    val entities = env.entities
    val areaOf = env.areaOf
    val manageOptions = listOf("devices" to "Appliances", "media" to "Media", "flows" to "Automations")
        .filter { it.first in allowedSubViews }
    val activeManageSub = manageSubView.takeIf { key -> manageOptions.any { it.first == key } }
        ?: manageOptions.firstOrNull()?.first
        ?: "devices"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(manageOptions, activeManageSub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeManageSub) {
                "media" -> {
                    val detRoom by env.app.positioning.detectedRoom.collectAsState()
                    val brainState by env.app.ha.haBrainState.collectAsState()
                    val maParty by env.app.musicAssistant.party.collectAsState()
                    var showPartyOverlay by remember { mutableStateOf(false) }
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val effectiveTvRooms = com.houseconsole.app.core.HaTvRoomClient.effectiveTvRooms(env.appConfig, env.app.ha)
                    val tvTimers = brainState?.tvSleepTimers.orEmpty()
                    Box(Modifier.fillMaxSize()) {
                    MediaTab(
                        entities,
                        remember(entities.keys, env.deviceOf) { mediaDevices(entities, env.deviceOf) },
                        media,
                        { p -> env.app.ha.proxyImage(p) },
                        onOpen = env.onOpenMedia,
                        kioskEnabled = env.app.kioskPrefs.enabled.collectAsState().value,
                        onLaunchYouTubeMusic = onLaunchYouTubeMusic,
                        areaOf = areaOf,
                        currentRoomAreaId = detRoom?.areaId,
                        currentRoomName = detRoom?.roomName,
                        onBrowseLibrary = onOpenMediaLibrary,
                        areas = env.areas,
                        onFlickThrowAudio = { src, dst, dstAreaId, dstAreaName ->
                            env.cmd.handoffAudio(src, dst, entities, env.platformOf[dst])
                            if (dstAreaId.isNotBlank()) {
                                val roomLights = entities.values.filter { areaOf[it.id] == dstAreaId && it.domain == "light" && it.available && !it.on }
                                if (roomLights.isNotEmpty()) {
                                    val payload = LightDynamics.withTransition(
                                        buildJsonObject { put("brightness_pct", JsonPrimitive(45)); put("color_temp_kelvin", JsonPrimitive(2700)) },
                                        3,
                                    )
                                    env.runHa("Welcome light · $dstAreaName") {
                                        env.app.ha.callService("light", "turn_on", roomLights.map { it.id }, payload)
                                    }
                                }
                            }
                        },
                        tvRoomsState = effectiveTvRooms,
                        tvSleepTimers = tvTimers,
                        uiMode = env.appConfig.uiMode,
                        isAdmin = env.isHaAdmin,
                        onSaveTvRooms = { next ->
                            scope.launch {
                                com.houseconsole.app.core.HaTvRoomClient.saveTvRoomsConfig(env.app.ha, env.app.config, next)
                            }
                        },
                        onTvCommand = { room, actName, param ->
                            scope.launch {
                                com.houseconsole.app.core.HaTvRoomClient.dispatchTvCommand(env.app.ha, room, actName, param)
                            }
                        },
                        onOpenParty = if (maParty?.active == true && env.appConfig.partyJukeboxEnabled) { { showPartyOverlay = true } } else null,
                    )
                    if (showPartyOverlay && maParty != null) {
                        com.houseconsole.app.ui.PartyJukeboxOverlay(party = maParty!!, onDismiss = { showPartyOverlay = false })
                    }
                    }
                }
                "flows" -> FlowsTab(
                    entities = entities,
                    areas = env.areas,
                    areaOf = areaOf,
                    flows = env.appConfig.entities.flows,
                    brainLogs = env.brainLogs,
                    has3d = env.canUse3d,
                    loadLogbook = { a, b -> env.app.ha.logbookEvents(a, b) },
                    onSaveFlow = { flow, mirror -> env.assistant.saveFlow(flow, mirror) },
                    onToggleFlow = { id, on -> env.assistant.toggleFlow(id, on) },
                    onDeleteFlow = { id -> env.assistant.deleteFlow(id) },
                    onRunFlow = { flow -> env.assistant.runFlowNow(flow) },
                    onToggleHaAutomation = { id, on ->
                        env.runHa("automation $id") { env.app.ha.callService("automation", if (on) "turn_on" else "turn_off", id) }
                    },
                    onTriggerHaAutomation = { id -> env.runHa("trigger $id") { env.app.ha.callService("automation", "trigger", id) } },
                    onPauseHaAutomation = { id ->
                        val autoName = entities[id]?.name ?: id
                        val hold = RoomHold("auto:$id", autoName, listOf(id), System.currentTimeMillis() + 2 * 3_600_000L)
                        env.saveAndSyncEntityConfig(env.appConfig.entities.copy(roomHolds = env.appConfig.entities.roomHolds.filterNot { it.areaId == hold.areaId } + hold))
                        env.runHa("pause $autoName 2h") { env.app.ha.callService("automation", "turn_off", id) }
                    },
                    onUndoEntity = { e ->
                        if (e.domain == "lock" && e.state == "locked") {
                            env.onActionError("Unlock ${e.name} directly in Security (hold to unlock).")
                        } else {
                            val svc = when (e.domain) {
                                "cover" -> if (e.state in setOf("open", "opening")) "close_cover" else "open_cover"
                                "lock" -> "lock"
                                else -> if (e.on) "turn_off" else "turn_on"
                            }
                            env.runHa("undo ${e.name}") { env.app.ha.callService(e.domain, svc, e.id) }
                        }
                    },
                    onShowIn3d = env.onOpen3d,
                    onParseFlowWithAi = if (gemmaFlowReady) ({ prompt ->
                        env.app.gemma.parseFlowWithAi(prompt, entities, env.areas, env.appConfig)
                    }) else null,
                    onUndoCalls = { calls, label -> env.runHa("undo $label") { env.app.ha.executeServiceCalls(calls, recordHabit = false) } },
                    onOpenBrainLog = onOpenBrainLog,
                    onExplainEntity = env.onExplainEntity,
                    habitState = env.assistant.habits.state,
                )
                else -> DevicesTab(
                    entities = entities,
                    act = appliances,
                    onOpenVacuum = env.onOpenVacuum,
                    onTogglePool = { id ->
                        EntityRecencyStore.record(id)
                        env.runHa("toggle ${id.substringAfter('.')}") { env.app.ha.callService(id.substringBefore('.'), "toggle", id) }
                    },
                )
            }
        }
    }
}

package com.houseconsole.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.houseconsole.app.core.ClimateIntelligence
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.RoomHold
import com.houseconsole.app.ui.ApplianceActions
import com.houseconsole.app.ui.CarsTab
import com.houseconsole.app.ui.ClimateActions
import com.houseconsole.app.ui.ClimateRules
import com.houseconsole.app.ui.ClimateTab
import com.houseconsole.app.ui.DevicesTab
import com.houseconsole.app.ui.EnergyTab
import com.houseconsole.app.ui.EntityRecencyStore
import com.houseconsole.app.ui.FlowsTab
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.MediaTab
import com.houseconsole.app.ui.SpaceSubViewBar
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.WeatherTab
import com.houseconsole.app.ui.clockMinute
import com.houseconsole.app.ui.mediaDevices
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Composable
internal fun ClimateSpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    climateSubView: String,
    onSelectSubView: (String) -> Unit,
    weatherFacts: WeatherFacts?,
    weatherId: String?,
    climate: ClimateActions,
    climateError: String? = null,
    onClearClimateError: (() -> Unit)? = null,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    val climOptions = listOf("climate" to "Climate", "weather" to "Weather")
        .filter { it.first in allowedSubViews }
    val activeClimSub = climateSubView.takeIf { key -> climOptions.any { it.first == key } }
        ?: climOptions.firstOrNull()?.first
        ?: "climate"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(climOptions, activeClimSub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeClimSub) {
                "weather" -> WeatherTab(
                    entities,
                    env.online,
                    weatherFacts,
                    { calls -> env.runHa("weather action") { calls.forEach { (d, sv, data) -> env.app.ha.service(d, sv, data) } } },
                ) { type -> weatherId?.let { env.app.ha.forecast(it, type) } ?: emptyList() }
                else -> {
                    val climateNow = clockMinute()
                    val mouldRisks = remember(appConfig, entities, env.areas, env.areaOf, env.unitPrefs) {
                        ClimateIntelligence.assessRoomMouldRisks(appConfig, entities, env.areas, env.areaOf, unitPrefs = env.unitPrefs)
                    }
                    val tariffAdvice = remember(appConfig, entities, env.homeZone, env.unitPrefs, climateNow / 60_000L) {
                        ClimateIntelligence.evaluateTariffClimateAdvice(
                            config = appConfig,
                            entities = entities,
                            overrides = appConfig.entities.climateOverrides,
                            nowMs = climateNow,
                            zone = env.homeZone,
                            unitPrefs = env.unitPrefs,
                        )
                    }
                    val virtualThermostats = remember(appConfig.entities.renter.virtualThermostats, entities) {
                        HousingModesEngine.evaluateVirtualThermostats(appConfig.entities.renter.virtualThermostats, entities)
                    }
                    ClimateTab(
                        entities = entities,
                        act = climate,
                        onAllOff = {
                            val activeZones = entities.values.filter {
                                it.domain == "climate" && !ClimateRules.isVehicle(it.id) && it.available && it.state != "off"
                            }
                            if (activeZones.isNotEmpty()) {
                                val zoneIds = activeZones.map { it.id }.toSet()
                                if (appConfig.entities.climateOverrides.any { it.entityId in zoneIds }) {
                                    env.saveAndSyncEntityConfig(
                                        appConfig.entities.copy(climateOverrides = appConfig.entities.climateOverrides.filterNot { it.entityId in zoneIds }),
                                    )
                                }
                                env.recordUndo("Turned off ${activeZones.size} climate zone${if (activeZones.size == 1) "" else "s"}", activeZones)
                                env.runHa("all climate off") { env.app.ha.callService("climate", "turn_off", activeZones.map { it.id }) }
                            }
                        },
                        onOpen = env.onOpenClimate,
                        activeOverrides = appConfig.entities.climateOverrides,
                        mouldRisks = mouldRisks,
                        tariffAdvice = tariffAdvice,
                        tariffClimateConfig = appConfig.entities.tariffClimate,
                        onCancelOverride = { cid -> env.cmd.cancelClimateOverride(cid) },
                        onApplyTariffAdvice = { adv -> env.cmd.applyClimateOverridePlans(adv.plans, adv.title) },
                        onRevertTariffAdvice = { adv -> env.cmd.revertTariffClimateAdvice(adv) },
                        onUpdateTariffClimateConfig = if (env.activeAccessPolicy == null && !env.forcedKidMode) ({ nextTc ->
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(tariffClimate = nextTc))
                        }) else null,
                        onMitigateMould = { risk, preferDry -> env.cmd.mitigateMouldRisk(risk, preferDry) },
                        onOpenArea = env.onNavigateToArea,
                        virtualThermostats = virtualThermostats,
                        onToggleVirtualThermostat = { vtId ->
                            val nextList = appConfig.entities.renter.virtualThermostats.map {
                                if (it.id == vtId) it.copy(enabled = !it.enabled) else it
                            }
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(renter = appConfig.entities.renter.copy(virtualThermostats = nextList)))
                        },
                        onSetVirtualThermostatTarget = { vtId, targetC ->
                            val nextList = appConfig.entities.renter.virtualThermostats.map {
                                if (it.id == vtId) it.copy(targetTempC = targetC) else it
                            }
                            env.saveAndSyncEntityConfig(appConfig.entities.copy(renter = appConfig.entities.renter.copy(virtualThermostats = nextList)))
                        },
                        climateError = climateError,
                        onClearError = onClearClimateError,
                    )
                }
            }
        }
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
                    onRunAutopilotCalls = if (env.activeAccessPolicy == null && !env.forcedKidMode && !env.guestActive) ({ calls, label ->
                        env.recordUndo(label, calls.mapNotNull { entities[it.entityId] })
                        env.runHa(label) { env.app.ha.executeServiceCalls(calls) }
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
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val effectiveTvRooms = com.houseconsole.app.core.HaTvRoomClient.effectiveTvRooms(env.appConfig, env.app.ha)
                    val tvTimers = brainState?.tvSleepTimers.orEmpty()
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
                    )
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

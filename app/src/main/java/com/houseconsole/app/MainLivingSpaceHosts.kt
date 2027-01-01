package com.houseconsole.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.houseconsole.app.core.ClimateIntelligence
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.LightDynamics
import com.houseconsole.app.core.ScrapbookEntry
import com.houseconsole.app.core.SnapshotScrapbook
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.positioning.CalibrationProfile
import com.houseconsole.app.positioning.DetectedRoom
import com.houseconsole.app.ui.AreasGrid
import com.houseconsole.app.ui.CalendarTab
import com.houseconsole.app.ui.ClimateActions
import com.houseconsole.app.ui.ClimateRules
import com.houseconsole.app.ui.ClimateTab
import com.houseconsole.app.ui.CohesiveLightsTab
import com.houseconsole.app.ui.CoverActions
import com.houseconsole.app.ui.CoversTab
import com.houseconsole.app.ui.FamilyChatReadStore
import com.houseconsole.app.ui.FamilyTab
import com.houseconsole.app.ui.HomeTodaySecuritySubPane
import com.houseconsole.app.ui.NetworkTab
import com.houseconsole.app.ui.SecurityTab
import com.houseconsole.app.ui.SpaceSubViewBar
import com.houseconsole.app.ui.clockMinute
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

@Composable
internal fun AreasSpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    roomsSubView: String,
    onSelectSubView: (String) -> Unit,
    covers: CoverActions,
    climate: ClimateActions,
    climateError: String? = null,
    onClearClimateError: (() -> Unit)? = null,
    positioningProfile: CalibrationProfile,
    detectedRoom: DetectedRoom?,
    highlightedAreaId: String? = null,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    val roomOptions = listOf("rooms" to "Rooms", "lights" to "Lights", "covers" to "Blinds", "climate" to "Climate")
        .filter { it.first in allowedSubViews }
    val activeRoomSub = roomsSubView.takeIf { key -> roomOptions.any { it.first == key } }
        ?: roomOptions.firstOrNull()?.first
        ?: "rooms"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(roomOptions, activeRoomSub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeRoomSub) {
                "lights" -> CohesiveLightsTab(
                    summaries = env.summaries,
                    entities = entities,
                    areaOf = env.areaOf,
                    onAllOff = {
                        val lit = env.summaries.flatMap { it.lightIds }.distinct().mapNotNull { entities[it] }.filter { it.on }
                        if (lit.isNotEmpty()) {
                            env.recordUndo("Turned off ${lit.size} light${if (lit.size == 1) "" else "s"}", lit)
                            env.runHa("all lights off") { env.app.ha.callService("light", "turn_off", lit.map { it.id }) }
                        }
                    },
                    onToggleAll = { ls, turnOn -> env.cmd.setGroupLightsPower("Lights", ls, turnOn) },
                    onGroupBrightness = { label, ls, pct -> env.cmd.setGroupLightsBrightness(label, ls, pct) },
                    onApplyPreset = { label, ls, preset, preferLitOnly -> env.cmd.applyGroupLightPreset(label, ls, preset, preferLitOnly) },
                    onGroupKelvin = { label, ls, k -> env.cmd.setGroupLightsKelvin(label, ls, k) },
                    onGroupRgb = { label, ls, rgb -> env.cmd.setGroupLightsRgb(label, ls, rgb) },
                    onArea = { env.onNavigateToArea(it.area.id) },
                    onToggleArea = { s ->
                        val off = s.lightsOn > 0
                        val targetEntities = (if (off) s.lightIds.filter { entities[it]?.on == true } else s.lightIds).mapNotNull { entities[it] }
                        if (targetEntities.isNotEmpty()) {
                            env.recordUndo("${s.area.name}: lights ${if (off) "off" else "on"}", targetEntities)
                            env.runHa("toggle ${s.area.name} lights") {
                                env.app.ha.callService("light", if (off) "turn_off" else "turn_on", targetEntities.map { it.id })
                            }
                        }
                    },
                    onToggleLight = env.toggle,
                    onLightBrightness = env.bright,
                    onLightData = { e, data -> env.runHa("adjust ${e.name}") { env.app.ha.callService("light", "turn_on", e.id, data) } },
                    onActivateScene = { sc -> env.cmd.triggerSceneOrScriptWithUndo(sc, entities, env.areaOf) },
                    onLightCall = { service, ids, data ->
                        val targetEntities = ids.mapNotNull { entities[it] }
                        if (targetEntities.isNotEmpty()) {
                            env.recordUndo("${if (service == "turn_off") "Off" else "On"}: ${targetEntities.size} light${if (targetEntities.size == 1) "" else "s"}", targetEntities)
                            env.runHa("lights $service") { env.app.ha.callService("light", service, ids, data) }
                        }
                    },
                    areas = env.areas,
                    isAdmin = env.isHaAdmin,
                )
                "covers" -> CoversTab(
                    entities = entities,
                    act = covers,
                    onOpenAll = {
                        val targets = entities.values.filter { e ->
                            if (e.domain != "cover" || EntityResolver.isEvEntity(appConfig, e.id)) return@filter false
                            if (EntityResolver.isGarageOrGateCover(e)) return@filter false
                            if (!e.available || e.state == "opening") return@filter false
                            val pos = e.int("current_position")
                            if (pos != null) pos < 100 else e.state != "open"
                        }
                        if (targets.isNotEmpty()) {
                            env.recordUndo("Opened ${targets.size} cover${if (targets.size == 1) "" else "s"}", targets)
                            env.runHa("open all covers") { env.app.ha.callService("cover", "open_cover", targets.map { it.id }) }
                        }
                    },
                    onCloseAll = {
                        val targets = entities.values.filter { e ->
                            if (e.domain != "cover" || EntityResolver.isEvEntity(appConfig, e.id)) return@filter false
                            if (!e.available || e.state == "closing") return@filter false
                            val pos = e.int("current_position")
                            if (pos != null) pos > 0 else (e.state == "open" || e.state == "opening")
                        }
                        if (targets.isNotEmpty()) {
                            env.recordUndo("Closed ${targets.size} cover${if (targets.size == 1) "" else "s"}", targets)
                            env.runHa("close all covers") { env.app.ha.callService("cover", "close_cover", targets.map { it.id }) }
                        }
                    },
                    onOpen = env.onOpenCover,
                )
                "climate" -> {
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
                else -> AreasGrid(
                    summaries = env.summaries,
                    wide = env.wide,
                    entities = entities,
                    areaOf = env.areaOf,
                    calibration = positioningProfile,
                    detectedAreaId = detectedRoom?.areaId,
                    fusedPresence = env.haBrainState?.presenceState,
                    onThrowAudio = { src, dst, _ -> env.cmd.handoffAudio(src, dst, entities, env.platformOf[dst]) },
                    onPaintRoomLights = { _, lightIds, turnOn, brightnessPct, kelvin ->
                        if (lightIds.isNotEmpty()) {
                            env.runHa("floorplan lights") {
                                if (turnOn) {
                                    val bri = ((brightnessPct / 100f) * 255f).toInt().coerceIn(1, 255)
                                    val base = buildJsonObject {
                                        put("brightness", JsonPrimitive(bri))
                                        put("color_temp_kelvin", JsonPrimitive(kelvin))
                                    }
                                    env.app.ha.callService("light", "turn_on", lightIds, LightDynamics.withTransition(base, 1))
                                } else {
                                    env.app.ha.callService("light", "turn_off", lightIds)
                                }
                            }
                        }
                    },
                    loadHistory = { ids, a, b -> env.app.ha.history(ids, a, b, significantChangesOnly = true, minimalResponse = true, noAttributes = true) },
                    onApplyHorizonHour = { targetHour ->
                        val target = LightDynamics.circadianTarget(targetHour, indoorLux = null)
                        val litLights = entities.values.filter { it.domain == "light" && it.on && it.available && it.attrs["entity_id"] == null }
                        if (litLights.isNotEmpty()) {
                            val bri = ((target.brightnessPct / 100f) * 255f).toInt().coerceIn(1, 255)
                            val base = buildJsonObject { put("brightness", JsonPrimitive(bri)); put("color_temp_kelvin", JsonPrimitive(target.kelvin)) }
                            val payload = LightDynamics.withTransition(base, 3)
                            env.recordUndo("Horizon · ${target.phaseLabel}", litLights)
                            env.runHa("Horizon · ${target.phaseLabel}") { env.app.ha.callService("light", "turn_on", litLights.map { it.id }, payload) }
                        }
                    },
                    highlightedAreaId = highlightedAreaId,
                ) { env.onNavigateToArea(it) }
            }
        }
    }
}

@Composable
internal fun FamilySpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    familySubView: String,
    onSelectSubView: (String) -> Unit,
    canPauseOwnLocation: Boolean,
    familyMessages: List<FamilyMessage>,
    notifyServices: Set<String>,
    pendingFamilyChat: PendingFamilyChatNav?,
    onClearPendingChat: () -> Unit,
    familyReadByThread: Map<String, Long>,
    onMarkReadByThread: (String, Long) -> Unit,
) {
    val ctx = LocalContext.current
    val famOptions = listOf("family" to "Family & Chat", "calendar" to "Calendar")
        .filter { it.first in allowedSubViews }
    val activeFamSub = familySubView.takeIf { key -> famOptions.any { it.first == key } }
        ?: famOptions.firstOrNull()?.first
        ?: "family"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(famOptions, activeFamSub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeFamSub) {
                "calendar" -> CalendarTab(
                    rest = env.rest,
                    online = env.online,
                    entities = env.entities,
                    onCreateEvent = { calId, summary, start, end, allDay, loc, desc ->
                        env.app.ha.createCalendarEvent(calId, summary, start, end, allDay, loc, desc)
                    },
                )
                else -> FamilyTab(
                    config = env.appConfig,
                    entities = env.entities,
                    wide = env.wide,
                    isAdmin = env.isHaAdmin,
                    haUserId = env.haUser?.id,
                    haUserName = env.haUser?.name,
                    canPauseLocation = canPauseOwnLocation,
                    hideExactGps = UserAccessControl.shouldHideExactGps(env.activeAccessPolicy),
                    manager = env.app.familyLocator,
                    imageLoader = { p -> env.app.ha.proxyImage(p) },
                    historyLoader = { ids, a, b -> env.app.ha.history(ids, a, b, timeoutMs = 25_000L) },
                    onUpdateFamilyConfig = { nextFl -> env.saveAndSyncEntityConfig(env.appConfig.entities.copy(familyLocator = nextFl)) },
                    messages = familyMessages,
                    notifyServices = notifyServices,
                    thisDeviceId = env.deviceId,
                    isTabletMode = env.isTabletMode,
                    senderPersonId = env.familySenderId,
                    initialChatPeerId = pendingFamilyChat?.peerId,
                    initialChatMessageId = pendingFamilyChat?.messageId,
                    initialChatNonce = pendingFamilyChat?.nonce ?: 0L,
                    onInitialChatHandled = onClearPendingChat,
                    lastReadByThread = familyReadByThread,
                    onMarkThreadRead = { threadKey, ts ->
                        FamilyChatReadStore.markRead(ctx, threadKey, ts)
                        onMarkReadByThread(threadKey, ts)
                    },
                    onRefreshMessages = {
                        if (env.isHaAdmin) env.app.ha.ingestRelayedFamilyMessages()
                        env.app.ha.loadFamilyMessages()
                    },
                    onSendMessage = if (!env.guestActive) ({ recipientId, recipientName, text ->
                        runCatching {
                            env.app.ha.sendFamilyMessage(env.familySenderId, env.familySenderName, env.deviceId, recipientId, recipientName, text)
                        }
                    }) else null,
                    onSendVoiceMessage = if (!env.guestActive) ({ recipientId, recipientName, clip ->
                        runCatching {
                            env.app.ha.sendFamilyVoiceMessage(
                                env.familySenderId, env.familySenderName, env.deviceId,
                                recipientId, recipientName, clip.bytes, clip.durationSec, clip.waveform,
                            )
                        }
                    }) else null,
                    onResolveVoiceUrl = { mediaId -> env.app.ha.resolveTrustedIntercomMediaUrl(mediaId) },
                    onRingPhone = { svc -> HouseholdDFeatures.ringLostPhone(env.app.ha, svc) },
                )
            }
        }
    }
}

@Composable
internal fun SecuritySpaceHost(
    env: MainConsoleEnv,
    allowedSubViews: Set<String>,
    securitySubView: String,
    onSelectSubView: (String) -> Unit,
    scrapbook: SnapshotScrapbook,
    scrapbookEntries: List<ScrapbookEntry>,
    onOpenVacationSchedule: () -> Unit,
    onOpenHealth: () -> Unit,
) {
    val secOptions = listOf("security" to "Locks & Cams", "home_today" to "Home Today", "network" to "Network")
        .filter { (key, _) ->
            when (key) {
                "home_today" -> !env.forcedKidMode && ("home_today" in allowedSubViews || "security" in allowedSubViews)
                else -> key in allowedSubViews
            }
        }
    val activeSecSub = securitySubView.takeIf { key -> secOptions.any { it.first == key } }
        ?: secOptions.firstOrNull()?.first
        ?: if ("network" in allowedSubViews) "network" else "security"
    Column(Modifier.fillMaxSize()) {
        SpaceSubViewBar(secOptions, activeSecSub) { onSelectSubView(it) }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeSecSub) {
                "home_today" -> HomeTodaySecuritySubPane(
                    allEntities = env.entities,
                    areaOf = env.areaOf,
                    areas = env.areas,
                    appConfig = env.appConfig,
                    onUpdateEntityConfig = if (env.isHaAdmin && !env.forcedKidMode) env.saveAndSyncEntityConfig else null,
                    onOpenSecurity = if ("security" in allowedSubViews) ({ onSelectSubView("security") }) else null,
                    onOpenVisit = { visit ->
                        val camId = env.appConfig.entities.doorbellCamera.ifBlank {
                            EntityResolver.cameras(env.entities).firstOrNull()?.id.orEmpty()
                        }
                        if (camId.isNotBlank()) {
                            env.onOpenCameraAt(camId, env.entities[camId]?.name ?: "Doorbell Camera", visit.ts)
                        }
                    },
                )
                "network" -> NetworkTab(
                    entities = env.entities,
                    wide = env.wide,
                    imageLoader = { p -> env.app.ha.proxyImage(p) },
                    onService = { d, s, data -> env.runHa("$d.$s") { env.app.ha.service(d, s, data) } },
                    historyLoader = { ids, a, b -> env.app.ha.history(ids, a, b, timeoutMs = 15_000L) },
                    onToggleRedactIds = { on -> env.app.config.update { it.copy(redactHardwareIds = on) } },
                    wanProbeOk = if (env.app.kioskPrefs.wanMonitorEnabled.collectAsStateWithLifecycle().value && env.wanSnapshot.state != com.houseconsole.core.ha.CoreVoiceAndProviderPolicy.WanState.UNKNOWN) {
                        env.wanSnapshot.state == com.houseconsole.core.ha.CoreVoiceAndProviderPolicy.WanState.ONLINE
                    } else null,
                    haBrainState = if (env.isHaAdmin) env.haBrainState else null,
                    onAckSentinel = { incId, dismiss, clearResolved ->
                        env.scope.launch { env.app.ha.ackSentinelIncident(incId, dismiss, clearResolved) }
                    },
                )
                else -> SecurityTab(
                    entities = env.entities,
                    areas = env.areas,
                    areaOf = env.areaOf,
                    labelsOf = env.labelsOf,
                    config = env.appConfig,
                    ha = env.app.ha,
                    still = { id -> env.app.ha.cameraStill(id) },
                    snapshots = scrapbookEntries,
                    snapshotFile = { scrapbook.fileOf(it) },
                    healthReport = env.healthReport,
                    vacationConfig = env.appConfig.entities.vacation,
                    vacationActive = env.vacationActive,
                    has3d = env.canUse3d,
                    onAlarmAction = { id, svc, code ->
                        val data = if (!code.isNullOrBlank()) JsonObject(mapOf("code" to JsonPrimitive(code))) else JsonObject(emptyMap())
                        env.runHa(svc) { env.app.ha.callService("alarm_control_panel", svc, id, data) }
                    },
                    onToggleLock = { lockEnt ->
                        val svc = if (lockEnt.state == "locked") "unlock" else "lock"
                        env.runHa("$svc ${lockEnt.name}") { env.app.ha.callService("lock", svc, lockEnt.id) }
                    },
                    onOpenCamera = { cam -> env.onOpenCamera(cam.id, cam.name) },
                    onToggleVacation = { on -> env.assistant.setVacation(env.appConfig.entities.vacation.copy(enabled = on)) },
                    onOpenVacationSchedule = onOpenVacationSchedule,
                    onOpenHealth = onOpenHealth,
                    onShowIn3d = { areaId, banner -> env.onOpen3d(areaId, banner) },
                    onExplainEntity = env.onExplainEntity,
                )
            }
        }
    }
}

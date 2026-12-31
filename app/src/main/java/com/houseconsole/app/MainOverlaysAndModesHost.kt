package com.houseconsole.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.houseconsole.app.core.ActiveLifeEventMode
import com.houseconsole.app.core.AmbientSettings
import com.houseconsole.app.core.ChameleonVeilPolicy
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.GuestPassEngine
import com.houseconsole.app.core.HomeProfile
import com.houseconsole.app.core.HouseUnits
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.HousingModesEngine
import com.houseconsole.app.core.LifeEventModesEngine
import com.houseconsole.app.core.LocalAlarm
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.SavedScene
import com.houseconsole.app.core.SceneSnapshotter
import com.houseconsole.app.core.SharedTimer
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.HaSocket
import com.houseconsole.app.intercom.ActiveLanCall
import com.houseconsole.app.kiosk.WallPanelLiveState
import com.houseconsole.app.ui.ActivateLifeModeDialog
import com.houseconsole.app.ui.AlarmEvaluator
import com.houseconsole.app.ui.AmbientDisplayOverlay
import com.houseconsole.app.ui.BatonManagerDialog
import com.houseconsole.app.ui.CaptureMoodDialog
import com.houseconsole.app.ui.ChameleonVeilOverlay
import com.houseconsole.app.ui.EmergencyOverlayHost
import com.houseconsole.app.ui.GuestModeSetupDialog
import com.houseconsole.app.ui.GuestModeState
import com.houseconsole.app.ui.GuestModeStore
import com.houseconsole.app.ui.GuestWelcomePackDialog
import com.houseconsole.app.ui.HomeSwitcherDialog
import com.houseconsole.app.ui.LanPeerCallOverlay
import com.houseconsole.app.ui.LivingModesHubDialog
import com.houseconsole.app.ui.LocalMotionLevel
import com.houseconsole.app.ui.LocalReducedMotion
import com.houseconsole.app.ui.ManageMoodDialog
import com.houseconsole.app.ui.MediaActions
import com.houseconsole.app.ui.MoodPainterDialog
import com.houseconsole.app.ui.MotionLevel
import com.houseconsole.app.ui.OrderOutcomeHost
import com.houseconsole.app.ui.PartDOverlayDialogs
import com.houseconsole.app.ui.PreFlightLeavingDialog
import com.houseconsole.app.ui.RingingAlertOverlay
import com.houseconsole.app.ui.StormSurvivalDialog
import com.houseconsole.app.ui.TlsPinHost
import com.houseconsole.app.ui.TouchOriginWakeBloom
import com.houseconsole.app.ui.WeatherFacts
import com.houseconsole.app.ui.clockMinute
import com.houseconsole.app.ui.rainWarning
import com.houseconsole.app.ui.rememberReducedMotion
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

@Composable
internal fun ConsoleMoodAndGuestDialogsHost(
    env: MainConsoleEnv,
    captureMoodReq: CaptureMoodReq?,
    onSetCaptureMoodReq: (CaptureMoodReq?) -> Unit,
    manageMood: SavedScene?,
    onDismissManageMood: () -> Unit,
    onUpsertSavedMood: (SavedScene) -> Unit,
    onDeleteSavedMood: (String) -> Unit,
    chameleonState: ChameleonVeilPolicy.State,
    onUnlockChameleon: () -> Unit,
    showGuestSetup: Boolean,
    guestState: GuestModeState,
    guestStore: GuestModeStore,
    onGuestStateChange: (GuestModeState) -> Unit,
    onEnteredGuestMode: () -> Unit,
    onOpenGuestWelcomePack: () -> Unit,
    haAccounts: List<HaSocket.HaAccount>,
    onDismissGuestSetup: () -> Unit,
) {
    val entities = env.entities
    val appConfig = env.appConfig
    captureMoodReq?.let { req ->
        CaptureMoodDialog(
            scopeLabel = req.scopeLabel,
            areaId = req.areaId,
            candidates = req.candidates,
            existingScene = req.existing,
            onSave = onUpsertSavedMood,
            onDelete = req.existing?.let { { id -> onDeleteSavedMood(id) } },
            onClose = { onSetCaptureMoodReq(null) },
        )
    }
    manageMood?.let { mood ->
        ManageMoodDialog(
            mood = mood,
            onOverwriteNow = {
                val fresh = SceneSnapshotter.captureAll(mood.states.mapNotNull { entities[it.entityId] })
                if (fresh.isNotEmpty()) {
                    onUpsertSavedMood(mood.copy(states = fresh, createdAt = System.currentTimeMillis()))
                }
            },
            onEdit = {
                val cands = if (mood.areaId != null) {
                    env.areaOf.filterValues { it == mood.areaId }.keys.mapNotNull { entities[it] }
                } else {
                    entities.values.filter { it.domain in SceneSnapshotter.MOOD_DOMAINS && it.available }
                }
                onSetCaptureMoodReq(
                    CaptureMoodReq(
                        scopeLabel = mood.areaName ?: env.homeName,
                        areaId = mood.areaId,
                        candidates = cands,
                        existing = mood,
                    ),
                )
            },
            onDelete = { onDeleteSavedMood(mood.id) },
            onClose = onDismissManageMood,
        )
    }
    if (chameleonState.isVeiled) {
        val wxSummary = EntityResolver.currentWeatherTemp(appConfig, entities)?.let { c ->
            "${HouseUnits.formatCanonicalTempC(c, env.unitPrefs, decimals = 0)} outside"
        }
        ChameleonVeilOverlay(
            homeName = EntityResolver.homeName(appConfig, entities),
            reason = chameleonState.reason,
            weatherSummary = wxSummary,
            onUnlock = onUnlockChameleon,
        )
    }
    if (showGuestSetup) {
        GuestModeSetupDialog(
            initial = guestState,
            summaries = env.summaries,
            onSave = { next, newPin ->
                val saved = guestStore.save(next, newPin)
                onGuestStateChange(saved)
                if (next.wifiSsid.isNotBlank() || next.wifiPassword.isNotBlank() || next.welcomeNote.isNotBlank()) {
                    val stay = appConfig.entities.guestStay
                    env.saveAndSyncEntityConfig(
                        appConfig.entities.copy(
                            guestStay = stay.copy(
                                wifiSsid = next.wifiSsid.ifBlank { stay.wifiSsid },
                                wifiPassword = next.wifiPassword.ifBlank { stay.wifiPassword },
                            ),
                        ),
                    )
                }
                if (saved.active) {
                    env.scope.launch { env.app.wearSync.clearWatchCredentials() }
                    onEnteredGuestMode()
                }
            },
            onOpenWelcomePack = if (env.isHaAdmin && !env.forcedKidMode) onOpenGuestWelcomePack else null,
            entities = entities,
            areaOf = env.areaOf,
            homeName = env.homeName,
            haUrl = appConfig.haLocalUrl.ifBlank { appConfig.haRemoteUrl },
            haAccounts = haAccounts,
            onCreateGuestPass = if (env.isHaAdmin && !env.forcedKidMode) ({ policy ->
                env.saveAndSyncEntityConfig(
                    appConfig.entities.copy(
                        userAccessPolicies = GuestPassEngine.withPolicyReplaced(appConfig.entities.userAccessPolicies, policy),
                    ),
                )
            }) else null,
            onClose = onDismissGuestSetup,
        )
    }
}

@Composable
internal fun ConsoleOverlaysAndModesHost(
    env: MainConsoleEnv,
    rawAreas: List<Area>,
    haAccounts: List<HaSocket.HaAccount>,
    weatherFacts: WeatherFacts?,
    familyMessages: List<FamilyMessage>,
    media: MediaActions,
    acknowledgedEmergencyId: String?,
    onAcknowledgeEmergency: (String) -> Unit,
    activateLifeModeKind: String?,
    onDismissActivateLifeMode: () -> Unit,
    onActivateLifeEventMode: (String, String, Int) -> Unit,
    onEndLifeEventMode: (ActiveLifeEventMode) -> Unit,
    showStormSurvivalDialog: Boolean,
    onDismissStormSurvival: () -> Unit,
    moodPainterAreaId: String?,
    onClearMoodPainter: () -> Unit,
    openLivingModesHub: Boolean,
    onSetLivingModesHub: (Boolean) -> Unit,
    openBatonsDialog: Boolean,
    onSetBatonsDialog: (Boolean) -> Unit,
    openPreFlightDialog: Boolean,
    onSetPreFlightDialog: (Boolean) -> Unit,
    openHomeSwitcher: Boolean,
    onSetHomeSwitcher: (Boolean) -> Unit,
    openGuestWelcomePack: Boolean,
    onSetGuestWelcomePack: (Boolean) -> Unit,
    activeSweepReceipt: SafetyAndTruthHelpers.SweepReceipt?,
    onSetSweepReceipt: (SafetyAndTruthHelpers.SweepReceipt?) -> Unit,
    sweepRetryInFlight: Boolean,
    onSetSweepRetryInFlight: (Boolean) -> Unit,
    dismissedComingName: String?,
    onSetDismissedComingName: (String?) -> Unit,
    explainEntityId: String?,
    onSetExplainEntityId: (String?) -> Unit,
    pendingDoubleDoseBaton: HouseholdLivingEngine.BatonStatus?,
    onSetPendingDoubleDoseBaton: (HouseholdLivingEngine.BatonStatus?) -> Unit,
    onCommitBatonToggle: (HouseholdLivingEngine.BatonStatus) -> Unit,
    onSwitchHomeProfile: (HomeProfile) -> Unit,
    onRefreshCareHomeGlances: suspend () -> Unit,
    onRemoveCareHomeGlance: (String) -> Unit,
    wakeBloomOrigin: Offset?,
    onClearWakeBloom: () -> Unit,
    ambientActive: Boolean,
    ambientPreview: Boolean,
    ambientCfg: AmbientSettings,
    kioskActiveForAmbient: Boolean,
    screenHealthActive: Boolean,
    wallPanelState: WallPanelLiveState,
    sharedTimers: List<SharedTimer>,
    sunriseProgress: Float,
    onWakeFromAmbient: () -> Unit,
    onWakeAtFromAmbient: ((Offset?) -> Unit)? = null,
    onOpenTimersFromAmbient: () -> Unit,
    ringingTimer: SharedTimer?,
    ringingAlarm: LocalAlarm?,
    localAlarms: List<LocalAlarm>,
    onStopAlarmRingtone: () -> Unit,
    activeLanCall: ActiveLanCall?,
    activeLanFrame: ByteArray?,
) {
    val app = env.app
    val entities = env.entities
    val areas = env.areas
    val areaOf = env.areaOf
    val appConfig = env.appConfig
    val scope = env.scope

    EmergencyOverlayHost(
        entities = entities,
        areas = areas,
        areaOf = areaOf,
        appConfig = appConfig,
        ownerPersonId = env.assistant.ownerPersonId(),
        canRunEmergencyControls = !env.guestActive && env.activeAccessPolicy == null && !env.forcedKidMode,
        canUse3d = env.canUse3d,
        acknowledgedEmergencyId = acknowledgedEmergencyId,
        onAcknowledge = onAcknowledgeEmergency,
        onRunCalls = { calls -> env.runHa("emergency choreography") { app.ha.executeServiceCalls(calls) } },
        onOpenRoom = { areaId -> env.onNavigateToArea(areaId) },
        onShowIn3d = { areaId, banner -> env.onOpen3d(areaId, banner) },
    )

    activateLifeModeKind?.let { kind ->
        ActivateLifeModeDialog(
            kind = kind,
            areas = areas,
            onConfirm = { areaId, durationMin ->
                onActivateLifeEventMode(kind, areaId, durationMin)
                onDismissActivateLifeMode()
            },
            onClose = onDismissActivateLifeMode,
        )
    }
    if (showStormSurvivalDialog) {
        val dialogStorm = remember(appConfig, entities) {
            LifeEventModesEngine.evaluateStormSurvival(appConfig, entities)
        }
        StormSurvivalDialog(
            status = dialogStorm,
            onShedSingle = { cand ->
                entities[cand.entityId]?.let { env.recordUndo("Shed ${cand.name}", listOf(it)) }
                env.runHa("shed ${cand.name}") { app.ha.executeServiceCalls(listOf(cand.shutoffCall)) }
            },
            onShedAllAndArm = {
                onActivateLifeEventMode(LifeEventModesEngine.KIND_STORM_OUTAGE, "", 240)
                onDismissStormSurvival()
            },
            onDisarm = {
                appConfig.entities.lifeEventModes.activeModes
                    .firstOrNull { it.kind == LifeEventModesEngine.KIND_STORM_OUTAGE }
                    ?.let(onEndLifeEventMode)
                onDismissStormSurvival()
            },
            onClose = onDismissStormSurvival,
        )
    }
    moodPainterAreaId?.let { aid ->
        val area = areas.firstOrNull { it.id == aid }
        if (area != null) {
            val roomEntIds = areaOf.filterValues { it == aid }.keys
            val roomLights = roomEntIds.mapNotNull { entities[it] }.filter { it.domain == "light" && it.available }
            val roomCovers = roomEntIds.mapNotNull { entities[it] }.filter {
                it.domain == "cover" && it.available && !EntityResolver.isEvEntity(appConfig, it.id)
            }
            MoodPainterDialog(
                roomName = area.name,
                lights = roomLights,
                covers = roomCovers,
                onApply = { palette, calls ->
                    val affected = calls.mapNotNull { entities[it.entityId] }.distinctBy { it.id }
                    if (affected.isNotEmpty()) env.recordUndo("Painted ${area.name} · ${palette.name}", affected)
                    if (calls.isNotEmpty()) {
                        env.runHa("paint ${area.name}") { app.ha.executeServiceCalls(calls) }
                    }
                    onClearMoodPainter()
                },
                onClose = onClearMoodPainter,
            )
        } else {
            onClearMoodPainter()
        }
    }

    if (openLivingModesHub) {
        LivingModesHubDialog(
            appConfig = appConfig,
            entities = entities,
            onUpdateAppConfig = { transform -> app.config.update(transform) },
            onSaveEntityConfig = env.saveAndSyncEntityConfig,
            onOpenBatons = { onSetLivingModesHub(false); onSetBatonsDialog(true) },
            onOpenHomeSwitcher = { onSetLivingModesHub(false); onSetHomeSwitcher(true) },
            onOpenGuestPack = { onSetLivingModesHub(false); onSetGuestWelcomePack(true) },
            onOpenPreFlight = { onSetLivingModesHub(false); onSetPreFlightDialog(true) },
            areas = rawAreas,
            haAccounts = haAccounts,
            onClose = { onSetLivingModesHub(false) },
        )
    }
    if (openBatonsDialog) {
        BatonManagerDialog(
            config = appConfig.entities.batons,
            onSave = { nextBatons ->
                env.saveAndSyncEntityConfig(appConfig.entities.copy(batons = nextBatons))
                onSetBatonsDialog(false)
            },
            onClose = { onSetBatonsDialog(false) },
        )
    }
    if (openPreFlightDialog) {
        val pfNowMs = clockMinute()
        val pfRain = rainWarning(weatherFacts, entities) != null
        val pfReport = remember(appConfig, entities, areaOf, pfRain, pfNowMs / 60_000L) {
            HouseholdLivingEngine.evaluatePreFlightCheck(
                config = appConfig,
                entities = entities,
                areaOf = areaOf,
                rainSoon = pfRain,
                nowMs = pfNowMs,
            )
        }
        val pfArrival = remember(appConfig, entities, pfNowMs / 60_000L) {
            HouseholdLivingEngine.buildArrivalChoreography(
                config = appConfig,
                entities = entities,
                isFirstHome = true,
                hourOfDay = ZonedDateTime.now().hour,
            )
        }
        PreFlightLeavingDialog(
            report = pfReport,
            arrivalPlan = pfArrival,
            onFixItem = { item ->
                if (item.fixCalls.isNotEmpty()) {
                    env.recordUndo(item.title, item.fixCalls.mapNotNull { entities[it.entityId] })
                    env.runHa(item.title) { app.ha.executeServiceCalls(item.fixCalls) }
                }
            },
            onFixAll = {
                if (pfReport.allFixCalls.isNotEmpty()) {
                    env.recordUndo("Leaving (${pfReport.allFixCalls.size} actions)", pfReport.allFixCalls.mapNotNull { entities[it.entityId] }.distinctBy { it.id })
                    onSetPreFlightDialog(false)
                    scope.launch { onSetSweepReceipt(SafetyAndTruthHelpers.executeSweepWithReceipt(app.ha, "Leaving", entities, pfReport.allFixCalls, zoneId = env.homeZone)) }
                }
            },
            onTestArrival = {
                if (pfArrival.calls.isNotEmpty()) env.runHa(pfArrival.label) { app.ha.executeServiceCalls(pfArrival.calls) }
            },
            onClose = { onSetPreFlightDialog(false) },
        )
    }
    val comingResponder = remember(familyMessages) { HouseholdDFeatures.activeResponderName(familyMessages) }
    PartDOverlayDialogs(
        comingResponder?.takeIf { it != dismissedComingName }, { onSetDismissedComingName(comingResponder) }, activeSweepReceipt, sweepRetryInFlight,
        { r -> if (!sweepRetryInFlight && r.isNotEmpty()) { onSetSweepRetryInFlight(true); scope.launch { try { onSetSweepReceipt(SafetyAndTruthHelpers.retrySweepWithReceipt(app.ha, activeSweepReceipt, entities, r, env.homeZone)) } finally { onSetSweepRetryInFlight(false) } } } },
        { onSetSweepReceipt(null) }, explainEntityId, entities, env.brainLogs, appConfig.entities.flows,
        { fid -> env.assistant.toggleFlow(fid, false) }, { onSetExplainEntityId(null) }, pendingDoubleDoseBaton,
        { bs -> onSetPendingDoubleDoseBaton(null); onCommitBatonToggle(bs) }, { onSetPendingDoubleDoseBaton(null) },
    )
    if (openHomeSwitcher) {
        HomeSwitcherDialog(
            activeHomeId = appConfig.activeHomeId.ifBlank { "primary" },
            activeHomeName = env.homeName,
            savedHomes = appConfig.savedHomes,
            onSwitch = onSwitchHomeProfile,
            onAddHome = { prof, token ->
                app.auth.saveHomeToken(prof.id, token)
                app.config.update { cur -> cur.copy(savedHomes = cur.savedHomes.filterNot { it.id == prof.id } + prof) }
                if (prof.role == "care") scope.launch { onRefreshCareHomeGlances() }
            },
            onDeleteHome = { pid ->
                app.auth.deleteHomeToken(pid)
                app.config.update { cur -> cur.copy(savedHomes = cur.savedHomes.filterNot { it.id == pid }) }
                onRemoveCareHomeGlance(pid)
            },
            onClose = { onSetHomeSwitcher(false) },
        )
    }
    TlsPinHost(app, allowUnauthenticatedPin = false, isHaAdmin = env.isHaAdmin && !env.guestActive)
    OrderOutcomeHost(app)
    TouchOriginWakeBloom(wakeBloomOrigin, onClearWakeBloom)
    if (openGuestWelcomePack) {
        GuestWelcomePackDialog(
            homeName = env.homeName,
            guestStay = appConfig.entities.guestStay,
            isAdmin = env.isHaAdmin && !env.guestActive,
            onSave = { nextStay -> env.saveAndSyncEntityConfig(appConfig.entities.copy(guestStay = nextStay)) },
            onClose = { onSetGuestWelcomePack(false) },
        )
    }

    BackHandler(ambientActive && !env.guestActive) { onWakeFromAmbient() }
    var lastApproachAtMs by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var lastApproachMotion by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var lastApproachFace by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var lastApproachFaceConf by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var approachTickMs by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.houseconsole.app.kiosk.MotionWakeService.presenceEvents.collect { sig ->
            lastApproachAtMs = System.currentTimeMillis()
            lastApproachMotion = sig.motion
            lastApproachFace = sig.face
            lastApproachFaceConf = sig.faceConfidence
            approachTickMs = lastApproachAtMs
        }
    }
    androidx.compose.runtime.LaunchedEffect(ambientActive, lastApproachAtMs) {
        if (ambientActive && lastApproachAtMs > 0L) {
            kotlinx.coroutines.delay(18_200L)
            approachTickMs = System.currentTimeMillis()
        }
    }
    val approachTier = com.houseconsole.core.ha.CoreTactileAndSpatialPhysics.ApproachBloomEngine.evaluateTier(
        hasMotion = lastApproachMotion,
        hasFace = lastApproachFace,
        faceConfidence = lastApproachFaceConf,
        bleNearestRssiDbm = null,
        lastApproachAgoMs = if (lastApproachAtMs > 0L) (approachTickMs - lastApproachAtMs).coerceAtLeast(0L) else Long.MAX_VALUE,
        ambientActive = ambientActive && !env.guestActive,
    )
    val ambientMotionLvl = MotionLevel.resolve(appConfig.motionLevel, rememberReducedMotion())
    val ambientStill = ambientMotionLvl == MotionLevel.STILL
    AnimatedVisibility(
        visible = ambientActive && !env.guestActive,
        enter = if (ambientStill) EnterTransition.None else androidx.compose.animation.fadeIn(tween(450)),
        exit = if (ambientStill) ExitTransition.None else androidx.compose.animation.fadeOut(tween(260)),
    ) {
        val ambientReduced = ambientMotionLvl != MotionLevel.FULL
        val firstSummary = env.summaries.firstOrNull { it.lightsOn > 0 } ?: env.summaries.firstOrNull()
        CompositionLocalProvider(
            LocalMotionLevel provides ambientMotionLvl,
            LocalReducedMotion provides ambientReduced,
        ) {
            AmbientDisplayOverlay(
                entities = entities,
                lightsOn = env.summaries.sumOf { it.lightsOn },
                rest = env.rest,
                online = env.online,
                onWake = onWakeFromAmbient,
                onWakeAt = onWakeAtFromAmbient,
                settings = ambientCfg,
                timers = sharedTimers,
                sunriseProgress = sunriseProgress,
                proxyArt = { p -> app.ha.proxyImage(p) },
                onMediaAction = { id, svc -> media.call(id, svc) },
                onChangeMode = { nextMode -> app.kioskPrefs.setAmbient(ambientCfg.copy(mode = nextMode)) },
                onOpenTimers = onOpenTimersFromAmbient,
                screenHealthCare = kioskActiveForAmbient && screenHealthActive,
                isPreview = ambientPreview,
                isNightDarkMode = wallPanelState.isNight,
                approachTier = approachTier,
                approachPersonName = env.appConfig.homeName.takeIf { it.isNotBlank() },
                approachAreaName = firstSummary?.area?.name,
                approachLightsOn = firstSummary?.lightsOn ?: env.summaries.sumOf { it.lightsOn },
                approachTempC = firstSummary?.temp,
                onApproachAction = { actionId ->
                    when (actionId) {
                        "lights" -> {
                            val ids = firstSummary?.lightIds.orEmpty()
                            if (ids.isNotEmpty()) {
                                val off = (firstSummary?.lightsOn ?: 0) > 0
                                env.runHa("approach lights") { app.ha.callService("light", if (off) "turn_off" else "turn_on", ids) }
                            }
                        }
                        "media" -> {
                            val mp = entities.values.firstOrNull { it.domain == "media_player" && it.state == "playing" }
                            mp?.let { media.call(it.id, "media_play_pause") }
                        }
                        else -> onWakeFromAmbient()
                    }
                },
            )
        }
    }
    if (!env.guestActive) {
        RingingAlertOverlay(
            ringingTimer = ringingTimer,
            ringingAlarm = ringingAlarm,
            onAddMinuteTimer = { tid ->
                val now = System.currentTimeMillis()
                env.saveAndSyncEntityConfig(
                    appConfig.entities.copy(
                        sharedTimers = sharedTimers.map { tm ->
                            if (tm.id == tid) tm.copy(endEpochMs = now + 60_000L, durationSec = tm.durationSec + 60, dismissed = false) else tm
                        },
                    ),
                )
            },
            onDismissTimer = { tid ->
                env.saveAndSyncEntityConfig(appConfig.entities.copy(sharedTimers = sharedTimers.filterNot { it.id == tid }))
            },
            onSnoozeAlarm = { aid ->
                onStopAlarmRingtone()
                val snoozeUntil = System.currentTimeMillis() + 9 * 60_000L
                val key = AlarmEvaluator.fireKey(ZonedDateTime.now())
                app.kioskPrefs.setAlarms(localAlarms.map { if (it.id == aid) it.copy(snoozedUntilMs = snoozeUntil, lastFiredKey = key) else it })
            },
            onStopAlarm = { aid ->
                onStopAlarmRingtone()
                val key = AlarmEvaluator.fireKey(ZonedDateTime.now())
                app.kioskPrefs.setAlarms(
                    localAlarms.map { a ->
                        if (a.id != aid) a
                        else a.copy(snoozedUntilMs = 0L, lastFiredKey = key, enabled = if (a.weekdays.isEmpty()) false else a.enabled)
                    },
                )
            },
        )
    }
    activeLanCall?.let { call ->
        LanPeerCallOverlay(
            call = call,
            remoteFrameBytes = activeLanFrame,
            onAccept = { app.lanPeers.acceptIncoming() },
            onHangup = { app.lanPeers.declineOrHangup() },
        )
    }
}

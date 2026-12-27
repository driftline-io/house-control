package com.houseconsole.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.FamilyAlertRule
import com.houseconsole.app.core.FamilyLocatorConfig
import com.houseconsole.app.core.FamilyPlace
import com.houseconsole.app.core.FamilyTagConfig
import com.houseconsole.app.family.DetectedTrip
import com.houseconsole.app.family.DrivingEventKind
import com.houseconsole.app.family.FamilyLocatorCore
import com.houseconsole.app.family.FamilyLocatorManager
import com.houseconsole.app.family.FamilyMemberStatus
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.family.GpsPoint
import com.houseconsole.app.family.LocalTrackerStatus
import com.houseconsole.app.family.MotionState
import com.houseconsole.app.family.PlaceSearchResult
import com.houseconsole.app.family.ResolvedPlace
import com.houseconsole.app.family.RoadEta
import com.houseconsole.app.family.TrackedTagStatus
import com.houseconsole.app.family.WeeklyDrivingReport
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private enum class FamilyPanelTab(val label: String, val icon: String) {
    People("People", "account-group"),
    Messages("Messages", "message"),
    Alerts("Alerts & Places", "bell-ring"),
    Tags("Tags & Cars", "tag-outline"),
    Phones("Phones", "cellphone-check"),
}

private enum class ReportMetric(val label: String, val icon: String) {
    Drives("All drives", "steering"),
    Speeding("Speeding", "speedometer"),
    HardBrake("Hard brake", "car-brake-alert"),
    RapidAccel("Rapid accel", "rocket-launch"),
}

@Composable
fun FamilyTab(
    config: AppConfig,
    entities: Map<String, Entity>,
    wide: Boolean,
    isAdmin: Boolean,
    haUserId: String? = null,
    haUserName: String? = null,
    canPauseLocation: Boolean = isAdmin,
    hideExactGps: Boolean = false,
    manager: FamilyLocatorManager,
    imageLoader: suspend (String) -> ByteArray,
    historyLoader: suspend (List<String>, Long, Long) -> Map<String, List<JsonObject>>,
    onUpdateFamilyConfig: (FamilyLocatorConfig) -> Unit,
    messages: List<FamilyMessage> = emptyList(),
    notifyServices: Set<String> = emptySet(),
    thisDeviceId: String = "",
    isTabletMode: Boolean = wide,
    senderPersonId: String = FamilyMessaging.HOME_ID,
    initialChatPeerId: String? = null,
    onInitialChatHandled: () -> Unit = {},
    lastReadByThread: Map<String, Long> = emptyMap(),
    onMarkThreadRead: (String, Long) -> Unit = { _, _ -> },
    onRefreshMessages: suspend () -> Unit = {},
    onSendMessage: (suspend (recipientId: String, recipientName: String, text: String) -> Result<FamilyMessage>)? = null,
    onSendVoiceMessage: (suspend (recipientId: String, recipientName: String, clip: RecordedVoiceClip) -> Result<FamilyMessage>)? = null,
    onResolveVoiceUrl: (suspend (String) -> String?)? = null,
    onRingPhone: (suspend (String) -> Result<Unit>)? = null,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val flCfg = config.entities.familyLocator
    val imperial = flCfg.useImperialUnits
    val nowMs = clockMinute()
    val nowSec = nowMs / 1000.0

    val trackerStatus by manager.trackerStatus.collectAsState()
    val selfMemberId = remember(haUserId, haUserName, entities, trackerStatus.deviceSlug) {
        FamilyLocatorCore.resolveSelfMemberId(haUserId, haUserName, entities, trackerStatus.deviceSlug)
    }
    val localSensorId = remember(trackerStatus.deviceSlug) {
        trackerStatus.deviceSlug.takeIf { it.isNotBlank() }?.let { "sensor.house_console_${it}_location" }
    }
    val activePauseUntilMs = remember(trackerStatus.pausedUntilMs, flCfg.pausedMembers, selfMemberId, localSensorId, entities, nowMs) {
        val synced = maxOf(
            selfMemberId?.let { flCfg.pausedMembers[it] } ?: 0L,
            localSensorId?.let { flCfg.pausedMembers[it] } ?: 0L,
            localSensorId?.let { entities[it]?.double("paused_until_ms")?.toLong() } ?: 0L,
        )
        maxOf(trackerStatus.pausedUntilMs, synced).takeIf { it > nowMs } ?: 0L
    }
    fun applySelfPause(untilMs: Long) {
        val now = System.currentTimeMillis()
        val cleanUntil = if (untilMs > now) untilMs else 0L
        manager.setLocalPauseUntil(cleanUntil, personId = selfMemberId)
        val keys = listOfNotNull(selfMemberId, localSensorId).distinct()
        if (keys.isNotEmpty()) {
            val nextMap = flCfg.pausedMembers.filterValues { it > now }.toMutableMap()
            if (cleanUntil > now) {
                keys.forEach { nextMap[it] = cleanUntil }
            } else {
                keys.forEach { nextMap.remove(it) }
            }
            onUpdateFamilyConfig(flCfg.copy(pausedMembers = nextMap))
        }
    }

    val places = remember(entities, flCfg.places) { FamilyLocatorCore.collectPlaces(entities, flCfg) }
    val homePlace = remember(places) { places.firstOrNull { it.id == "zone.home" } }
    val allMembers = remember(config, entities, trackerStatus, (nowSec / 30).toLong(), hideExactGps) {
        val raw = FamilyLocatorCore.buildFamilyMembers(config, entities, nowSec, includeHidden = true, localTracker = trackerStatus)
        if (!hideExactGps) raw else raw.map { m ->
            m.copy(
                lat = null,
                lon = null,
                accuracyM = null,
                placeName = if (m.inHomeZone) "Home" else "Away",
                speedKmh = null,
                bearingDeg = null,
                straightDistanceHomeKm = null,
                motionState = MotionState.STATIONARY,
            )
        }
    }
    val hiddenSet = remember(flCfg.hiddenPersonIds) { flCfg.hiddenPersonIds.toSet() }
    val visibleMembers = remember(allMembers, hiddenSet) { allMembers.filter { it.personId !in hiddenSet } }
    val hiddenMembers = remember(allMembers, hiddenSet) { allMembers.filter { it.personId in hiddenSet } }
    val tags = remember(config, entities, places, hideExactGps) {
        val raw = FamilyLocatorCore.buildTrackedTags(config, entities, places)
        if (!hideExactGps) raw else raw.map { tag ->
            tag.copy(
                lat = null,
                lon = null,
                stateLabel = if (tag.stateLabel.equals("Home", ignoreCase = true)) "Home" else "Hidden",
            )
        }
    }

    val mapController = remember { FamilyMapController() }
    var mapMode by remember { mutableStateOf("street") } // "street" | "satellite" | "3d"
    var historyHours by remember { mutableIntStateOf(24) } // 24 | 72 | 168
    var showRetrace by remember { mutableStateOf(false) }
    var panelTab by remember { mutableStateOf(FamilyPanelTab.People) }
    var selectedPersonId by remember { mutableStateOf<String?>(null) }
    var followSelected by remember { mutableStateOf(false) }
    var showDrivingReport by remember { mutableStateOf(false) }
    var selectedTrip by remember { mutableStateOf<DetectedTrip?>(null) }
    var snappedTripCoords by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }

    var showAddPlace by remember { mutableStateOf(false) }
    var showAddAlert by remember { mutableStateOf(false) }
    var alertPreselectPerson by remember { mutableStateOf<String?>(null) }
    var showAddTag by remember { mutableStateOf(false) }
    var showPauseDialog by remember { mutableStateOf(false) }
    var activeChatPeerId by remember { mutableStateOf<String?>(null) }

    val effectiveSenderId = remember(senderPersonId, selfMemberId, isTabletMode) {
        if (senderPersonId.isNotBlank() && senderPersonId != FamilyMessaging.HOME_ID) senderPersonId
        else if (!isTabletMode && !selfMemberId.isNullOrBlank()) selfMemberId
        else FamilyMessaging.HOME_ID
    }
    val totalUnreadMessages = remember(messages, effectiveSenderId, lastReadByThread, thisDeviceId, isTabletMode) {
        FamilyMessaging.totalUnreadCount(messages, effectiveSenderId, lastReadByThread, thisDeviceId, isTabletMode)
    }

    LaunchedEffect(initialChatPeerId) {
        val target = initialChatPeerId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        activeChatPeerId = target
        panelTab = FamilyPanelTab.Messages
        onInitialChatHandled()
    }

    fun openChatWith(peerId: String) {
        activeChatPeerId = peerId
        panelTab = FamilyPanelTab.Messages
        showDrivingReport = false
    }

    // Cached async enrichments: road ETA home, street names, person avatars, GPS tracks & detected trips
    val roadEtas = remember { mutableStateMapOf<String, RoadEta>() }
    val streetNames = remember { mutableStateMapOf<String, String>() }
    val avatarDataUrls = remember { mutableStateMapOf<String, String>() }
    val tracksByPerson = remember { mutableStateMapOf<String, List<GpsPoint>>() }
    val tripsByPerson = remember { mutableStateMapOf<String, List<DetectedTrip>>() }
    var weeklyReport by remember { mutableStateOf<WeeklyDrivingReport?>(null) }
    var loadingHistory by remember { mutableStateOf(false) }
    var loadingReport by remember { mutableStateOf(false) }

    val selectedMember = remember(selectedPersonId, allMembers) {
        selectedPersonId?.let { id -> allMembers.firstOrNull { it.personId == id } }
    }

    // Load proxied avatar photos once per person
    LaunchedEffect(visibleMembers.map { it.personId to it.picturePath }) {
        for (m in visibleMembers) {
            val pic = m.picturePath?.takeIf { it.isNotBlank() } ?: continue
            if (avatarDataUrls.containsKey(m.personId)) continue
            runCatching {
                val bytes = imageLoader(pic)
                if (bytes.isNotEmpty() && bytes.size < 512_000) {
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    avatarDataUrls[m.personId] = "data:image/jpeg;base64,$b64"
                }
            }
        }
    }

    // Enrich away family members with real road ETA home (OSRM) and street name (Nominatim) when opted in
    LaunchedEffect(visibleMembers.map { Triple(it.personId, it.lat, it.lon) }, homePlace, flCfg.externalMapLookupsEnabled, hideExactGps) {
        if (!flCfg.externalMapLookupsEnabled || hideExactGps) {
            roadEtas.clear()
            streetNames.clear()
            return@LaunchedEffect
        }
        for (m in visibleMembers) {
            val lat = m.lat ?: continue
            val lon = m.lon ?: continue
            if (!m.inHomeZone && homePlace != null) {
                manager.network.fetchRoadEtaHome(lat, lon, homePlace.lat, homePlace.lon)?.let {
                    roadEtas[m.personId] = it
                }
            }
            if (m.placeName == null) {
                manager.network.reverseGeocode(lat, lon)?.let { streetNames[m.personId] = it }
            }
        }
    }

    // Fetch 24h / 3d / 7d GPS history from Home Assistant recorder for all visible, non-paused members
    LaunchedEffect(visibleMembers.map { it.trackerId ?: it.personId }, flCfg.pausedMembers, historyHours, flCfg.speedingThresholdKmh, hideExactGps) {
        if (hideExactGps) { tracksByPerson.clear(); tripsByPerson.clear(); return@LaunchedEffect }
        val nowMs = System.currentTimeMillis()
        val activeMembers = visibleMembers.filter { m -> maxOf(flCfg.pausedMembers[m.personId] ?: 0L, m.trackerId?.let { flCfg.pausedMembers[it] } ?: 0L) <= nowMs }
        visibleMembers.filterNot { it in activeMembers }.forEach { m ->
            tracksByPerson.remove(m.personId); tripsByPerson.remove(m.personId); m.trackerId?.let { tracksByPerson.remove(it); tripsByPerson.remove(it) }
        }
        val ids = activeMembers.mapNotNull { it.trackerId ?: it.personId }.distinct()
        if (ids.isEmpty()) return@LaunchedEffect
        loadingHistory = true
        val startMs = nowMs - historyHours * 3_600_000L
        val raw = runCatching { historyLoader(ids, startMs, nowMs) }.getOrNull().orEmpty()
        for (m in visibleMembers) {
            val key = m.trackerId ?: m.personId
            val pts = FamilyLocatorCore.extractGpsTrackFromHaHistory(raw[key].orEmpty())
            tracksByPerson[m.personId] = pts
            tripsByPerson[m.personId] = FamilyLocatorCore.detectTrips(
                points = pts,
                nowSec = nowMs / 1000.0,
                speedingThresholdKmh = flCfg.speedingThresholdKmh.toDouble(),
            )
        }
        loadingHistory = false
    }

    // Load 28-day history when Driving Report is opened for a person
    LaunchedEffect(showDrivingReport, selectedPersonId, flCfg.speedingThresholdKmh, hideExactGps) {
        if (hideExactGps) {
            showDrivingReport = false
            weeklyReport = null
            return@LaunchedEffect
        }
        if (!showDrivingReport || selectedMember == null) return@LaunchedEffect
        loadingReport = true
        val key = selectedMember.trackerId ?: selectedMember.personId
        val nowMs = System.currentTimeMillis()
        val startMs = nowMs - 28L * 86_400_000L
        val raw = runCatching { historyLoader(listOf(key), startMs, nowMs) }.getOrNull().orEmpty()
        val pts = FamilyLocatorCore.extractGpsTrackFromHaHistory(raw[key].orEmpty())
        val trips = FamilyLocatorCore.detectTrips(
            points = pts,
            nowSec = nowMs / 1000.0,
            speedingThresholdKmh = flCfg.speedingThresholdKmh.toDouble(),
            includeWalks = false,
        )
        weeklyReport = FamilyLocatorCore.buildWeeklyDrivingReport(trips, nowMs)
        loadingReport = false
    }

    // Snap selected trip to real roads via OSRM (with automatic off-road fallback)
    LaunchedEffect(selectedTrip?.id, flCfg.externalMapLookupsEnabled) {
        val trip = selectedTrip
        if (trip == null) {
            snappedTripCoords = emptyList()
            return@LaunchedEffect
        }
        snappedTripCoords = if (trip.isDrive && flCfg.externalMapLookupsEnabled) {
            manager.network.snapRouteToRoads(trip.id, trip.points)
        } else {
            trip.points.map { it.lat to it.lon }
        }
    }

    val activeRetracePoints = remember(showRetrace, selectedPersonId, tracksByPerson.toMap()) {
        if (!showRetrace) emptyList()
        else if (selectedPersonId != null) tracksByPerson[selectedPersonId].orEmpty()
        else tracksByPerson.values.firstOrNull { it.size >= 2 }.orEmpty()
    }

    val mapBlock: @Composable (Modifier) -> Unit = { mod ->
        if (hideExactGps) {
            Box(
                mod
                    .rise()
                    .clip(RoundedCornerShape(22.dp))
                    .background(t.surface)
                    .border(1.dp, t.border, RoundedCornerShape(22.dp))
                    .padding(22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdiIcon("shield-home", t.accent, Modifier.size(34.dp))
                    Text("Home / Away Presence Mode", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                    val atHome = visibleMembers.count { it.inHomeZone }
                    Text(
                        "$atHome of ${visibleMembers.size} at home · Exact GPS coordinates and street addresses are hidden for this account.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else Box(
            mod
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, t.border, RoundedCornerShape(22.dp)),
        ) {
            FamilyMapView(
                controller = mapController,
                dark = t.dark,
                mapMode = mapMode,
                members = visibleMembers,
                places = places,
                tags = tags,
                selectedPersonId = selectedPersonId,
                followSelected = followSelected,
                selectedTrip = selectedTrip,
                snappedTripCoords = snappedTripCoords,
                retracePoints = activeRetracePoints,
                showRetrace = showRetrace,
                imperial = imperial,
                externalTilesEnabled = flCfg.externalMapLookupsEnabled,
                avatarDataUrls = avatarDataUrls.toMap(),
                onSelectPerson = { id ->
                    selectedPersonId = id
                    followSelected = true
                    selectedTrip = null
                    showDrivingReport = false
                    panelTab = FamilyPanelTab.People
                },
                onSelectTag = { tagId ->
                    val tg = tags.firstOrNull { it.id == tagId }
                    if (tg?.lat != null && tg.lon != null) {
                        followSelected = false
                        selectedTrip = null
                        mapController.focus(tg.lat, tg.lon, 16.0)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            if (wide) {
                // Top-left floating pills: History window (24h / 3d / 7d) + Retrace toggle
                Row(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(24 to "24h", 72 to "3d", 168 to "7d").forEach { (h, lbl) ->
                        MapOverlayPill(
                            label = lbl,
                            active = historyHours == h,
                            accent = Color(0xFF1684C4),
                            onClick = { historyHours = h },
                        )
                    }
                    MapOverlayPill(
                        label = if (showRetrace) "Retrace · On" else "Retrace",
                        active = showRetrace,
                        accent = Color(0xFF9387F7),
                        onClick = { showRetrace = !showRetrace },
                    )
                }

                // Top-right floating pills: Street / Sat / 3D + Fit All + Zoom
                Column(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("street" to "Map", "satellite" to "Sat", "3d" to "3D").forEach { (m, lbl) ->
                            MapOverlayPill(
                                label = lbl,
                                active = mapMode == m,
                                accent = Color(0xFF1684C4),
                                onClick = { mapMode = m },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        MapIconOverlayBtn("fit-to-screen") {
                            followSelected = false
                            selectedTrip = null
                            mapController.fitAll()
                        }
                        MapIconOverlayBtn("plus") { mapController.zoomIn() }
                        MapIconOverlayBtn("minus") { mapController.zoomOut() }
                    }
                }
            } else {
                // Compact phone overlay: stacked left pills + vertical right zoom rail (zero collision)
                Column(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf(24 to "24h", 72 to "3d", 168 to "7d").forEach { (h, lbl) ->
                            MapOverlayPill(
                                label = lbl,
                                active = historyHours == h,
                                accent = Color(0xFF1684C4),
                                onClick = { historyHours = h },
                            )
                        }
                        MapOverlayPill(
                            label = if (showRetrace) "Retrace · On" else "Retrace",
                            active = showRetrace,
                            accent = Color(0xFF9387F7),
                            onClick = { showRetrace = !showRetrace },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("street" to "Map", "satellite" to "Sat", "3d" to "3D").forEach { (m, lbl) ->
                            MapOverlayPill(
                                label = lbl,
                                active = mapMode == m,
                                accent = Color(0xFF1684C4),
                                onClick = { mapMode = m },
                            )
                        }
                    }
                }
                Column(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    MapIconOverlayBtn("fit-to-screen") {
                        followSelected = false
                        selectedTrip = null
                        mapController.fitAll()
                    }
                    MapIconOverlayBtn("plus") { mapController.zoomIn() }
                    MapIconOverlayBtn("minus") { mapController.zoomOut() }
                }
            }

            // Bottom floating Live Speedometer / Follow HUD when a person is selected
            if (selectedMember != null && selectedTrip == null) {
                val spd = selectedMember.speedKmh ?: 0.0
                val isMoving = selectedMember.motionState == MotionState.DRIVING || selectedMember.motionState == MotionState.WALKING
                val eta = roadEtas[selectedMember.personId]
                val street = selectedMember.placeName ?: streetNames[selectedMember.personId]
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xE60B1220))
                        .border(
                            1.dp,
                            if (selectedMember.motionState == MotionState.DRIVING) Color(0x99119B67) else Color(0x441684C4),
                            RoundedCornerShape(18.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color(0x261684C4))
                            .border(
                                2.dp,
                                if (selectedMember.motionState == MotionState.DRIVING) Color(0xFF119B67) else Color(0xFF1684C4),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isMoving) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    "${FamilyLocatorCore.formatSpeedNumber(spd, imperial)}",
                                    style = WcType.headlineSm.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                )
                                Text(
                                    FamilyLocatorCore.formatSpeedUnit(imperial).uppercase(),
                                    style = WcType.label.copy(fontSize = 7.5.sp),
                                    color = Color(0xFF8A8F98),
                                )
                            }
                        } else {
                            Text(
                                selectedMember.initials,
                                style = WcType.body.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                selectedMember.name,
                                style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                selectedMember.motionState.label,
                                style = WcType.label.copy(fontSize = 9.5.sp),
                                color = if (selectedMember.motionState == MotionState.DRIVING) Color(0xFF34D399) else Color(0xFF1684C4),
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Text(
                            listOfNotNull(
                                street?.let { if (selectedMember.placeName == null) "Near $it" else it },
                                eta?.takeIf { !selectedMember.inHomeZone }?.let {
                                    "${FamilyLocatorCore.formatDuration(it.durationMin.toDouble())} · ${FamilyLocatorCore.formatDistance(it.distanceKm, imperial)} home"
                                },
                                FamilyLocatorCore.formatRelativeAgo(selectedMember.lastUpdatedSec, nowSec).takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = Color(0xFFC5C8CE),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x22FFFFFF))
                            .clickable {
                                followSelected = false
                                selectedPersonId = null
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        MdiIcon("close", Color.White, Modifier.size(16.dp))
                    }
                }
            }

            // Bottom trip inspection pill when viewing a trip route
            if (selectedTrip != null) {
                val trip = selectedTrip!!
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xE60B1220))
                        .border(1.dp, Color(0x881684C4), RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon(if (trip.isDrive) "steering" else "walk", Color(0xFF1684C4), Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${if (trip.isDrive) "Drive" else "Walk"} · ${FamilyLocatorCore.formatDistance(trip.distanceKm, imperial)} · ${FamilyLocatorCore.formatDuration(trip.durationMin)}",
                            style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                        )
                        Text(
                            "Avg ${FamilyLocatorCore.formatSpeed(trip.avgSpeedKmh, imperial)} · Top ${FamilyLocatorCore.formatSpeed(trip.topSpeedKmh, imperial)}" +
                                if (trip.events.isNotEmpty()) " · ${trip.events.size} event${if (trip.events.size == 1) "" else "s"}" else "",
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = Color(0xFFC5C8CE),
                        )
                    }
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x28FFFFFF))
                            .clickable { selectedTrip = null }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("Close", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }
    }

    val panelBlock: @Composable (Modifier) -> Unit = { mod ->
        Column(mod) {
            // Sub-tab switcher strip
            Row(
                Modifier
                    .rise()
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FamilyPanelTab.entries.forEach { tab ->
                    if (tab == FamilyPanelTab.Messages && onSendMessage == null) return@forEach
                    val active = panelTab == tab
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) t.accent else t.surface)
                            .border(1.dp, if (active) Color.Transparent else t.border, RoundedCornerShape(50))
                            .clickable {
                                panelTab = tab
                                if (tab != FamilyPanelTab.People) showDrivingReport = false
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MdiIcon(tab.icon, if (active) Color.White else t.inkMuted, Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            tab.label,
                            style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                            color = if (active) Color.White else t.ink,
                        )
                        if (tab == FamilyPanelTab.Messages && totalUnreadMessages > 0) {
                            Spacer(Modifier.width(6.dp))
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (active) Color.White.copy(alpha = 0.25f) else Color(0xFFD93832))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "$totalUnreadMessages",
                                    style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                                    color = Color.White,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            when (panelTab) {
                FamilyPanelTab.People -> {
                    if (selectedMember != null && showDrivingReport && !hideExactGps) {
                        DrivingReportPanel(
                            member = selectedMember,
                            report = weeklyReport,
                            loading = loadingReport,
                            imperial = imperial,
                            onBack = { showDrivingReport = false },
                            onSelectDrive = { drive ->
                                selectedTrip = drive
                                followSelected = false
                            },
                        )
                    } else if (selectedMember != null) {
                        PersonDetailPanel(
                            member = selectedMember,
                            trips = tripsByPerson[selectedMember.personId].orEmpty(),
                            selectedTripId = selectedTrip?.id,
                            loadingHistory = loadingHistory,
                            places = places,
                            eta = roadEtas[selectedMember.personId],
                            street = streetNames[selectedMember.personId],
                            imperial = imperial,
                            followActive = followSelected,
                            isAdmin = isAdmin,
                            hideExactGps = hideExactGps,
                            onBack = {
                                selectedPersonId = null
                                followSelected = false
                                selectedTrip = null
                            },
                            onToggleFollow = {
                                followSelected = !followSelected
                                if (followSelected && selectedMember.lat != null && selectedMember.lon != null) {
                                    selectedTrip = null
                                    mapController.focus(selectedMember.lat, selectedMember.lon, 15.5)
                                }
                            },
                            onOpenDrivingReport = { if (!hideExactGps) showDrivingReport = true },
                            onNewAlert = {
                                alertPreselectPerson = selectedMember.personId
                                showAddAlert = true
                            },
                            onSelectTrip = { trip ->
                                selectedTrip = if (selectedTrip?.id == trip.id) null else trip
                                if (selectedTrip != null) followSelected = false
                            },
                            onHideFromMap = {
                                onUpdateFamilyConfig(
                                    flCfg.copy(hiddenPersonIds = (flCfg.hiddenPersonIds + selectedMember.personId).distinct()),
                                )
                                selectedPersonId = null
                                followSelected = false
                            },
                            onMessagePerson = if (onSendMessage != null && !selectedMember.personId.equals(effectiveSenderId, ignoreCase = true)) {
                                { openChatWith(selectedMember.personId) }
                            } else null,
                        )
                    } else {
                        PeopleListPanel(
                            members = visibleMembers, hiddenMembers = hiddenMembers, tripsByPerson = tripsByPerson,
                            roadEtas = roadEtas, streetNames = streetNames, entities = entities,
                            nowSec = nowSec, imperial = imperial, isAdmin = isAdmin, canPauseLocation = canPauseLocation,
                            activePauseUntilMs = activePauseUntilMs, selfPersonId = effectiveSenderId, messages = messages,
                            lastReadByThread = lastReadByThread, thisDeviceId = thisDeviceId, isTabletMode = isTabletMode,
                            onPauseClick = { showPauseDialog = true }, onResumePause = { applySelfPause(0L) },
                            onSelectPerson = { m ->
                                selectedPersonId = m.personId; followSelected = true; selectedTrip = null
                                if (m.lat != null && m.lon != null) mapController.focus(m.lat, m.lon, 15.5)
                            },
                            onMessagePerson = if (onSendMessage != null) ({ m -> openChatWith(m.personId) }) else null,
                            onOpenFamilyChat = if (onSendMessage != null) ({ openChatWith(FamilyMessaging.FAMILY_GROUP_ID) }) else null,
                            onUnhidePerson = { id -> onUpdateFamilyConfig(flCfg.copy(hiddenPersonIds = flCfg.hiddenPersonIds.filterNot { it == id })) },
                            onRingPhone = onRingPhone,
                        )
                    }
                }
                FamilyPanelTab.Messages -> {
                    if (onSendMessage != null) {
                        FamilyMessagesPanel(
                            members = allMembers,
                            entities = entities,
                            notifyServices = notifyServices,
                            messages = messages,
                            selfPersonId = effectiveSenderId,
                            thisDeviceId = thisDeviceId,
                            isTabletMode = isTabletMode,
                            roadEtas = roadEtas,
                            lastReadByThread = lastReadByThread,
                            activePeerId = activeChatPeerId,
                            onSelectPeer = { activeChatPeerId = it },
                            onMarkThreadRead = onMarkThreadRead,
                            onRefresh = onRefreshMessages,
                            onSendMessage = onSendMessage,
                            onSendVoiceMessage = onSendVoiceMessage,
                            onResolveVoiceUrl = onResolveVoiceUrl,
                        )
                    }
                }
                FamilyPanelTab.Alerts -> {
                    AlertsAndPlacesPanel(
                        alerts = flCfg.alerts,
                        places = places,
                        members = allMembers,
                        isAdmin = isAdmin,
                        onAddAlert = { alertPreselectPerson = visibleMembers.firstOrNull()?.personId; showAddAlert = true },
                        onToggleAlert = { ruleId, enabled ->
                            onUpdateFamilyConfig(
                                flCfg.copy(alerts = flCfg.alerts.map { if (it.id == ruleId) it.copy(enabled = enabled) else it }),
                            )
                        },
                        onDeleteAlert = { ruleId ->
                            onUpdateFamilyConfig(flCfg.copy(alerts = flCfg.alerts.filterNot { it.id == ruleId }))
                        },
                        onAddPlace = { showAddPlace = true },
                        onFocusPlace = { pl ->
                            followSelected = false
                            selectedTrip = null
                            mapController.focus(pl.lat, pl.lon, 15.5)
                        },
                        onDeleteCustomPlace = { placeId ->
                            onUpdateFamilyConfig(flCfg.copy(places = flCfg.places.filterNot { it.id == placeId }))
                        },
                    )
                }
                FamilyPanelTab.Tags -> {
                    TagsAndCarsPanel(
                        tags = tags,
                        isAdmin = isAdmin,
                        nowSec = nowSec,
                        onFocusTag = { tg ->
                            if (tg.lat != null && tg.lon != null) {
                                followSelected = false
                                selectedTrip = null
                                mapController.focus(tg.lat, tg.lon, 16.0)
                            }
                        },
                        onAddTag = { showAddTag = true },
                        onRemoveTag = { tagId ->
                            onUpdateFamilyConfig(flCfg.copy(tags = flCfg.tags.filterNot { it.id == tagId }))
                        },
                    )
                }
                FamilyPanelTab.Phones -> {
                    PhonesPanel(
                        config = config, entities = entities, selfPersonId = selfMemberId,
                        trackerStatus = trackerStatus, members = visibleMembers, nowSec = nowSec,
                        canPauseLocation = canPauseLocation, activePauseUntilMs = activePauseUntilMs,
                        onOpenPause = { showPauseDialog = true }, onResumePause = { applySelfPause(0L) },
                        onStopSharing = { applySelfPause(System.currentTimeMillis() + 86_400_000L); manager.setLocalTrackingEnabled(false) },
                        onRingPhone = onRingPhone, externalMapLookupsEnabled = flCfg.externalMapLookupsEnabled,
                        isAdmin = isAdmin, onToggleExternalMapLookups = { enabled -> onUpdateFamilyConfig(flCfg.copy(externalMapLookupsEnabled = enabled)) },
                        manager = manager,
                    )
                }
            }
        }
    }

    if (wide) {
        Row(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            mapBlock(Modifier.weight(1.25f).fillMaxHeight())
            panelBlock(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            mapBlock(Modifier.fillMaxWidth().height(290.dp))
            panelBlock(Modifier.fillMaxWidth().weight(1f))
        }
    }

    // Dialog: Add Saved Place (with Nominatim search + radius slider)
    if (showAddPlace) {
        AddFamilyPlaceDialog(
            homeLat = homePlace?.lat,
            homeLon = homePlace?.lon,
            externalMapLookupsEnabled = flCfg.externalMapLookupsEnabled,
            network = manager.network,
            onDismiss = { showAddPlace = false },
            onSave = { name, lat, lon, radius, icon ->
                val place = FamilyPlace(
                    id = "place_${System.currentTimeMillis()}",
                    name = name,
                    lat = lat,
                    lon = lon,
                    radiusMeters = radius,
                    icon = icon,
                )
                onUpdateFamilyConfig(flCfg.copy(places = flCfg.places + place))
                scope.launch { manager.tryCreateHaZone(name, lat, lon, radius, icon) }
                showAddPlace = false
                mapController.focus(lat, lon, 15.5)
            },
        )
    }

    // Dialog: Add Smart Alert
    if (showAddAlert) {
        AddFamilyAlertDialog(
            members = visibleMembers.ifEmpty { allMembers },
            places = places,
            preselectedPersonId = alertPreselectPerson,
            speedingThresholdKmh = flCfg.speedingThresholdKmh,
            imperial = imperial,
            onDismiss = { showAddAlert = false },
            onSave = { rule ->
                onUpdateFamilyConfig(flCfg.copy(alerts = flCfg.alerts + rule))
                showAddAlert = false
            },
        )
    }

    // Dialog: Add Tag / Extra Tracker
    if (showAddTag) {
        val usedIds = tags.map { it.entityId }.toSet()
        val availableTrackers = remember(entities, usedIds) {
            entities.values
                .filter { it.domain == "device_tracker" && it.id !in usedIds && it.double("latitude") != null }
                .sortedBy { it.name.lowercase() }
        }
        AddFamilyTagDialog(
            trackers = availableTrackers,
            onDismiss = { showAddTag = false },
            onSave = { tag ->
                onUpdateFamilyConfig(flCfg.copy(tags = flCfg.tags + tag))
                showAddTag = false
            },
        )
    }

    if (showPauseDialog && canPauseLocation) {
        PauseLocationDialog(
            activePauseUntilMs = activePauseUntilMs,
            onDismiss = { showPauseDialog = false },
            onSelectUntil = { untilMs ->
                applySelfPause(untilMs)
                showPauseDialog = false
            },
        )
    }
}

/* ========================================================================== */
/* PANEL 1: PEOPLE LIST, PERSON DETAIL + TRIPS, & DRIVING REPORT              */
/* ========================================================================== */

@Composable
private fun PeopleListPanel(
    members: List<FamilyMemberStatus>, hiddenMembers: List<FamilyMemberStatus>,
    tripsByPerson: Map<String, List<DetectedTrip>>, roadEtas: Map<String, RoadEta>, streetNames: Map<String, String>,
    entities: Map<String, Entity>, nowSec: Double, imperial: Boolean, isAdmin: Boolean,
    canPauseLocation: Boolean, activePauseUntilMs: Long, selfPersonId: String,
    messages: List<FamilyMessage>, lastReadByThread: Map<String, Long>, thisDeviceId: String, isTabletMode: Boolean,
    onPauseClick: () -> Unit, onResumePause: () -> Unit, onSelectPerson: (FamilyMemberStatus) -> Unit,
    onMessagePerson: ((FamilyMemberStatus) -> Unit)? = null, onOpenFamilyChat: (() -> Unit)? = null,
    onUnhidePerson: (String) -> Unit, onRingPhone: (suspend (String) -> Result<Unit>)? = null,
) {
    val t = LocalWc.current
    val homeCount = members.count { it.inHomeZone }
    val drivingCount = members.count { it.motionState == MotionState.DRIVING }
    val emerald = Color(0xFF119B67)
    val blue = Color(0xFF1684C4)
    val amber = WcTokens.Amber
    val nowMs = (nowSec * 1000.0).toLong()

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "family_summary_hdr") {
            WcCard(padding = 14.dp) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(blue.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("account-group", blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (members.isEmpty()) "No tracked family members"
                                else if (homeCount == members.size) "Everyone is home (${members.size})"
                                else "$homeCount of ${members.size} home",
                                style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                when {
                                    activePauseUntilMs > nowMs -> "Your location is paused ${FamilyLocatorCore.formatPauseUntil(activePauseUntilMs, nowMs)}"
                                    drivingCount > 0 -> "$drivingCount driving live · tap a person to follow"
                                    members.any { it.healthIssue != null } -> "Phone health alert · check Phones"
                                    else -> "Tap anyone to follow live or inspect trips"
                                },
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = when {
                                    activePauseUntilMs > nowMs -> amber
                                    drivingCount > 0 -> emerald
                                    else -> t.inkMuted
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onOpenFamilyChat != null || canPauseLocation) {
                        FlowRow(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (onOpenFamilyChat != null) {
                                val groupUnread = FamilyMessaging.unreadCountForPeer(
                                    messages, selfPersonId, FamilyMessaging.FAMILY_GROUP_ID,
                                    lastReadByThread[FamilyMessaging.FAMILY_GROUP_ID] ?: 0L, thisDeviceId, isTabletMode,
                                )
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(Color(0xFF6366F1).copy(alpha = 0.16f))
                                        .border(1.dp, Color(0xFF6366F1).copy(alpha = 0.45f), RoundedCornerShape(50))
                                        .clickable(onClick = onOpenFamilyChat)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MdiIcon("message", Color(0xFF6366F1), Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        if (groupUnread > 0) "Chat ($groupUnread)" else "Chat",
                                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                        color = Color(0xFF6366F1),
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            if (canPauseLocation) {
                                val isPaused = activePauseUntilMs > nowMs
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(if (isPaused) amber.copy(alpha = 0.18f) else t.sunken)
                                        .border(1.dp, if (isPaused) amber.copy(alpha = 0.5f) else t.border, RoundedCornerShape(50))
                                        .clickable { if (isPaused) onResumePause() else onPauseClick() }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    MdiIcon(if (isPaused) "play-circle" else "eye-off", if (isPaused) amber else t.inkMuted, Modifier.size(14.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        if (isPaused) "Resume" else "Pause",
                                        style = WcType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                        color = if (isPaused) amber else t.ink,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        items(members, key = { it.personId }) { m ->
            val trips = tripsByPerson[m.personId].orEmpty()
            val eta = if (m.isPaused) null else roadEtas[m.personId]
            val street = if (m.isPaused) null else (m.placeName ?: streetNames[m.personId])
            val badgeColor = when (m.motionState) {
                MotionState.DRIVING -> emerald
                MotionState.WALKING -> Color(0xFF9387F7)
                MotionState.PAUSED -> amber
                MotionState.PHONE_DEAD -> Color(0xFFD93832)
                MotionState.NO_SIGNAL -> amber
                else -> if (m.inHomeZone) emerald else blue
            }
            val memberColor = runCatching { Color(android.graphics.Color.parseColor(m.accentHex)) }.getOrDefault(blue)

            val showMessageBtn = onMessagePerson != null && !m.personId.equals(selfPersonId, ignoreCase = true)
            val notifySvc = if (onRingPhone != null) com.houseconsole.app.core.HouseholdDFeatures.findNotifyServiceForPerson(m.personId, entities) else null
            val ago = FamilyLocatorCore.formatRelativeAgo(m.lastUpdatedSec, nowSec)
            val hasFooterActions = showMessageBtn || trips.isNotEmpty() || notifySvc != null

            WcCard(padding = 14.dp, onClick = { if (!m.isPaused) onSelectPerson(m) }) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(memberColor.copy(alpha = 0.18f))
                            .border(2.dp, memberColor, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(m.initials, style = WcType.bodySm.copy(fontWeight = FontWeight.Bold), color = memberColor)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                m.name,
                                style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                                color = t.ink,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                when (m.motionState) {
                                    MotionState.DRIVING -> "Driving · ${FamilyLocatorCore.formatSpeed(m.speedKmh ?: 0.0, imperial)}"
                                    MotionState.WALKING -> "Walking"
                                    MotionState.PAUSED -> "Paused"
                                    MotionState.PHONE_DEAD -> "Phone dead"
                                    MotionState.NO_SIGNAL -> "No signal"
                                    else -> m.placeName ?: "Away"
                                },
                                style = WcType.bodySm.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
                                color = badgeColor,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (m.isPaused) {
                            Text(
                                "Location hidden ${FamilyLocatorCore.formatPauseUntil(m.pausedUntilMs, nowMs)}",
                                style = WcType.bodySm.copy(fontSize = 12.sp),
                                color = amber,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else if (!street.isNullOrBlank()) {
                            Text(
                                if (m.placeName == null) "Near $street" else street,
                                style = WcType.bodySm.copy(fontSize = 12.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                val hasMeta = (!m.inHomeZone && (eta != null || m.straightDistanceHomeKm != null)) ||
                    m.batteryPct != null || (!hasFooterActions && ago.isNotBlank())
                if (hasMeta) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(start = 54.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!m.inHomeZone && eta != null) {
                            MiniMetaChip(
                                icon = "navigation",
                                label = "${FamilyLocatorCore.formatDuration(eta.durationMin.toDouble())} · ${FamilyLocatorCore.formatDistance(eta.distanceKm, imperial)} home",
                                color = blue,
                            )
                        } else if (!m.inHomeZone && m.straightDistanceHomeKm != null) {
                            MiniMetaChip(
                                icon = "map-marker",
                                label = "${FamilyLocatorCore.formatDistance(m.straightDistanceHomeKm, imperial)} away",
                                color = t.inkMuted,
                            )
                        }
                        m.batteryPct?.let { pct ->
                            val bCol = if (pct <= 15) Color(0xFFD93832) else if (pct <= 30) WcTokens.Amber else t.inkMuted
                            MiniMetaChip(
                                icon = if (m.isCharging) "lightning-bolt" else "battery",
                                label = "$pct%",
                                color = bCol,
                            )
                        }
                        if (!hasFooterActions && ago.isNotBlank()) {
                            Text(ago, style = WcType.bodySm.copy(fontSize = 11.sp), color = t.inkDim, maxLines = 1, softWrap = false)
                        }
                    }
                }
                if (hasFooterActions) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().padding(start = 54.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            ago,
                            style = WcType.bodySm.copy(fontSize = 11.sp),
                            color = t.inkDim,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val messageClick = if (showMessageBtn) onMessagePerson else null
                        if (messageClick != null) {
                            val dmKey = FamilyMessaging.threadKey(selfPersonId, m.personId)
                            val dmUnread = FamilyMessaging.unreadCountForPeer(
                                messages, selfPersonId, m.personId,
                                lastReadByThread[dmKey] ?: 0L, thisDeviceId, isTabletMode,
                            )
                            val msgColor = Color(0xFF6366F1)
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(if (dmUnread > 0) msgColor else msgColor.copy(alpha = 0.14f))
                                    .clickable { messageClick(m) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                MdiIcon("message", if (dmUnread > 0) Color.White else msgColor, Modifier.size(12.dp))
                                Text(
                                    if (dmUnread > 0) "$dmUnread new" else "Message",
                                    style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = if (dmUnread > 0) Color.White else msgColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        if (notifySvc != null) RingLostPhoneChip(m.name, notifySvc, onRingPhone)
                        if (trips.isNotEmpty()) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(blue.copy(alpha = 0.14f))
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(
                                    "${trips.size} trip${if (trips.size == 1) "" else "s"} ›",
                                    style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                                    color = blue,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isAdmin && hiddenMembers.isNotEmpty()) {
            item(key = "hidden_hdr") {
                Text(
                    "HIDDEN FROM MAP",
                    style = WcType.label.copy(fontSize = 10.5.sp, letterSpacing = 1.2.sp),
                    color = t.inkDim,
                    modifier = Modifier.rise().padding(top = 6.dp, start = 4.dp),
                )
            }
            items(hiddenMembers, key = { "hid_${it.personId}" }) { hm ->
                WcCard(padding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(hm.name, style = WcType.bodySm, color = t.inkMuted, modifier = Modifier.weight(1f))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(t.sunken)
                                .clickable { onUnhidePerson(hm.personId) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("Show", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = t.accent)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDetailPanel(
    member: FamilyMemberStatus,
    trips: List<DetectedTrip>,
    selectedTripId: String?,
    loadingHistory: Boolean,
    places: List<ResolvedPlace>,
    eta: RoadEta?,
    street: String?,
    imperial: Boolean,
    followActive: Boolean,
    isAdmin: Boolean,
    hideExactGps: Boolean = false,
    onBack: () -> Unit,
    onToggleFollow: () -> Unit,
    onOpenDrivingReport: () -> Unit,
    onNewAlert: () -> Unit,
    onSelectTrip: (DetectedTrip) -> Unit,
    onHideFromMap: () -> Unit,
    onMessagePerson: (() -> Unit)? = null,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val timeFmt = remember(homeZone) { DateTimeFormatter.ofPattern("h:mm a").withZone(homeZone) }
    val dayFmt = remember(homeZone) { DateTimeFormatter.ofPattern("EEE d MMM").withZone(homeZone) }
    val today = remember(homeZone) { LocalDate.now(homeZone) }
    val totalKm = remember(trips) { trips.sumOf { it.distanceKm } }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "person_hdr") {
            WcCard(padding = 16.dp) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onBack)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("chevron-left", blue, Modifier.size(18.dp))
                    Text("Everyone", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = blue)
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${member.name}'s trips", style = WcType.headlineSm, color = t.ink)
                        Text(
                            "${trips.size} trip${if (trips.size == 1) "" else "s"} · ${FamilyLocatorCore.formatDistance(totalKm, imperial)}" +
                                (eta?.takeIf { !member.inHomeZone }?.let { " · ${FamilyLocatorCore.formatDuration(it.durationMin.toDouble())} home" } ?: ""),
                            style = WcType.bodySm,
                            color = t.inkMuted,
                        )
                        if (!street.isNullOrBlank() && member.placeName == null) {
                            Text("Near $street", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onMessagePerson != null) {
                        ActionPillBtn(
                            icon = "message",
                            label = "Message",
                            filled = true,
                            accent = Color(0xFF6366F1),
                            onClick = onMessagePerson,
                        )
                    }
                    if (!hideExactGps) {
                        ActionPillBtn(
                            icon = "crosshairs-gps",
                            label = if (followActive) "Following" else "Follow live",
                            filled = followActive,
                            accent = emerald,
                            onClick = onToggleFollow,
                        )
                        ActionPillBtn(
                            icon = "steering",
                            label = "Driving report",
                            filled = true,
                            accent = blue,
                            onClick = onOpenDrivingReport,
                        )
                    }
                    if (isAdmin) {
                        ActionPillBtn(
                            icon = "bell-ring",
                            label = "+ Alert",
                            filled = false,
                            accent = WcTokens.Amber,
                            onClick = onNewAlert,
                        )
                        ActionPillBtn(
                            icon = "eye-off",
                            label = "Hide",
                            filled = false,
                            accent = t.inkMuted,
                            onClick = onHideFromMap,
                        )
                    }
                }
            }
        }

        if (loadingHistory) {
            item(key = "loading_trips") {
                WcCard(padding = 16.dp) {
                    Text("Loading GPS history & trips…", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        } else if (trips.isEmpty()) {
            item(key = "empty_trips") {
                WcCard(padding = 16.dp) {
                    Text("No trips detected in this window", style = WcType.bodySm, color = t.inkMuted)
                    Spacer(Modifier.height(4.dp))
                    Text("Try switching to 3d or 7d above, or enable Built-in Adaptive Tracking in Phones.", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkDim)
                }
            }
        } else {
            items(trips, key = { it.id }) { trip ->
                val selected = trip.id == selectedTripId
                val startDay = Instant.ofEpochSecond(trip.startSec.toLong()).atZone(homeZone).toLocalDate()
                val dayLabel = when (startDay) {
                    today -> "Today"
                    today.minusDays(1) -> "Yesterday"
                    else -> dayFmt.format(Instant.ofEpochSecond(trip.startSec.toLong()))
                }
                val fromPlace = FamilyLocatorCore.resolvePlaceName(trip.fromLat, trip.fromLon, places)?.name ?: "Start"
                val toPlace = if (trip.isLive) "Driving now" else (FamilyLocatorCore.resolvePlaceName(trip.toLat, trip.toLon, places)?.name ?: "Stop")
                val accent = when {
                    trip.isLive -> emerald
                    trip.isDrive -> blue
                    else -> Color(0xFF9387F7)
                }

                Box(
                    Modifier
                        .rise()
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (selected) accent.copy(alpha = if (t.dark) 0.16f else 0.10f) else t.surface)
                        .border(1.5.dp, if (selected || trip.isLive) accent else t.border, RoundedCornerShape(18.dp))
                        .clickable { onSelectTrip(trip) }
                        .padding(14.dp),
                ) {
                    Column {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "$dayLabel · ${timeFmt.format(Instant.ofEpochSecond(trip.startSec.toLong()))} – ${if (trip.isLive) "now" else timeFmt.format(Instant.ofEpochSecond(trip.endSec.toLong()))}",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                                modifier = Modifier.weight(1f),
                            )
                            if (trip.isLive) {
                                Text("● LIVE", style = WcType.label.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = emerald)
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "$fromPlace → $toPlace",
                            style = WcType.body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                            color = t.ink,
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            MiniStatTag(FamilyLocatorCore.formatDistance(trip.distanceKm, imperial), accent)
                            MiniStatTag(FamilyLocatorCore.formatDuration(trip.durationMin), t.inkMuted)
                            MiniStatTag("Avg ${FamilyLocatorCore.formatSpeed(trip.avgSpeedKmh, imperial)}", t.inkMuted)
                            MiniStatTag("Top ${FamilyLocatorCore.formatSpeed(trip.topSpeedKmh, imperial)}", t.inkMuted)
                            if (trip.gapSegments.isNotEmpty()) {
                                MiniStatTag("${trip.gapSegments.size} signal gap", WcTokens.Amber)
                            }
                            if (trip.events.isNotEmpty()) {
                                MiniStatTag("${trip.events.size} safety event${if (trip.events.size == 1) "" else "s"}", Color(0xFFD93832))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrivingReportPanel(
    member: FamilyMemberStatus,
    report: WeeklyDrivingReport?,
    loading: Boolean,
    imperial: Boolean,
    onBack: () -> Unit,
    onSelectDrive: (DetectedTrip) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val crimson = Color(0xFFD93832)
    var selectedWeekIdx by remember { mutableIntStateOf(3) }
    var activeMetric by remember { mutableStateOf(ReportMetric.Drives) }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "drv_hdr") {
            WcCard(padding = 16.dp) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onBack)
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("chevron-left", blue, Modifier.size(18.dp))
                    Text("${member.name}'s trips", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = blue)
                }
                Spacer(Modifier.height(6.dp))
                Text("Driving Report · ${member.name}", style = WcType.headlineSm, color = t.ink)
                if (loading) {
                    Spacer(Modifier.height(8.dp))
                    Text("Analyzing 4 weeks of driving telemetry…", style = WcType.bodySm, color = t.inkMuted)
                } else if (report != null) {
                    val wk = report.weeks[selectedWeekIdx]
                    val prevWk = report.weeks.getOrNull(selectedWeekIdx - 1)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${wk.label}: ${FamilyLocatorCore.formatDistance(wk.distanceKm, imperial)} · Top ${FamilyLocatorCore.formatSpeed(wk.topSpeedKmh, imperial)}",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                    Spacer(Modifier.height(12.dp))

                    // 4 Interactive KPI Tiles (tap to switch the 4-week bar chart)
                    fun metricVal(w: com.houseconsole.app.family.DrivingWeekSummary, m: ReportMetric) = when (m) {
                        ReportMetric.Drives -> w.drives
                        ReportMetric.Speeding -> w.speeding
                        ReportMetric.HardBrake -> w.hardBrake
                        ReportMetric.RapidAccel -> w.rapidAccel
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReportMetric.entries.forEach { m ->
                            val v = metricVal(wk, m)
                            val delta = prevWk?.let { v - metricVal(it, m) }
                            val sel = activeMetric == m
                            val accent = when (m) {
                                ReportMetric.Drives -> blue
                                ReportMetric.Speeding -> WcTokens.Amber
                                ReportMetric.HardBrake -> crimson
                                ReportMetric.RapidAccel -> Color(0xFF6C5CE0)
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) accent.copy(alpha = 0.16f) else t.sunken)
                                    .border(1.dp, if (sel) accent else Color.Transparent, RoundedCornerShape(12.dp))
                                    .clickable { activeMetric = m }
                                    .padding(horizontal = 8.dp, vertical = 9.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text("$v", style = WcType.headlineSm.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), color = if (sel) accent else t.ink)
                                Text(m.label, style = WcType.label.copy(fontSize = 8.5.sp), color = t.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (delta != null && delta != 0) {
                                    val bad = m != ReportMetric.Drives && delta > 0
                                    Text(
                                        if (delta > 0) "+$delta" else "$delta",
                                        style = WcType.label.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold),
                                        color = if (bad) crimson else emerald,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    // 4-week bar chart
                    val maxBar = (report.weeks.maxOfOrNull { metricVal(it, activeMetric) } ?: 1).coerceAtLeast(1)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(106.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        report.weeks.forEachIndexed { idx, w ->
                            val v = metricVal(w, activeMetric)
                            val frac = (v.toFloat() / maxBar.toFloat()).coerceIn(0.06f, 1f)
                            val sel = idx == selectedWeekIdx
                            Column(
                                Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { selectedWeekIdx = idx }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                            ) {
                                Text("$v", style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = if (sel) blue else t.inkMuted, maxLines = 1, softWrap = false)
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier
                                        .fillMaxWidth(0.55f)
                                        .height((56f * frac).dp)
                                        .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                        .background(if (sel) blue else t.sunken),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(w.label, style = WcType.label.copy(fontSize = 9.5.sp), color = if (sel) t.ink else t.inkDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        if (!loading && report != null) {
            val drives = report.drivesByWeek.getOrElse(selectedWeekIdx) { emptyList() }
            if (drives.isEmpty()) {
                item(key = "no_wk_drives") {
                    WcCard(padding = 14.dp) {
                        Text("No drives recorded in ${report.weeks.getOrNull(selectedWeekIdx)?.label ?: "this period"}", style = WcType.bodySm, color = t.inkMuted)
                    }
                }
            } else {
                items(drives, key = { it.id }) { drv ->
                    WcCard(padding = 12.dp, onClick = { onSelectDrive(drv) }) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            MdiIcon("steering", blue, Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${FamilyLocatorCore.formatDistance(drv.distanceKm, imperial)} · ${FamilyLocatorCore.formatDuration(drv.durationMin)}",
                                    style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold),
                                    color = t.ink,
                                )
                                Text(
                                    "Top ${FamilyLocatorCore.formatSpeed(drv.topSpeedKmh, imperial)} · ${drv.events.size} safety event${if (drv.events.size == 1) "" else "s"}",
                                    style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                    color = t.inkMuted,
                                )
                            }
                            Text("Map ›", style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = blue)
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* PANEL 2: SMART ALERTS & SAVED PLACES                                       */
/* ========================================================================== */

@Composable
private fun AlertsAndPlacesPanel(
    alerts: List<FamilyAlertRule>,
    places: List<ResolvedPlace>,
    members: List<FamilyMemberStatus>,
    isAdmin: Boolean,
    onAddAlert: () -> Unit,
    onToggleAlert: (String, Boolean) -> Unit,
    onDeleteAlert: (String) -> Unit,
    onAddPlace: () -> Unit,
    onFocusPlace: (ResolvedPlace) -> Unit,
    onDeleteCustomPlace: (String) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)
    val byId = remember(members) { members.associateBy { it.personId } }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "alerts_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SMART FAMILY ALERTS", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (isAdmin) {
                    ActionPillBtn("plus", "New alert", filled = true, accent = blue, onClick = onAddAlert)
                }
            }
        }
        if (alerts.isEmpty()) {
            item(key = "no_alerts") {
                WcCard(padding = 14.dp) {
                    Text(
                        "No family alerts yet. Add alerts like \"Arrives at Home\", \"Leaves Work\", \"Not at School by 8:00\", or \"Is speeding\".",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(alerts, key = { it.id }) { rule ->
                val who = byId[rule.personEntityId]?.name ?: rule.personEntityId.substringAfter('.')
                val desc = when (rule.kind) {
                    "arrive" -> "$who arrives at ${rule.placeName}"
                    "leave" -> "$who leaves ${rule.placeName}"
                    "not_at_by" -> "$who not at ${rule.placeName} by ${rule.byTimeHhMm}"
                    "speeding" -> "$who is speeding"
                    else -> rule.kind
                }
                WcCard(padding = 12.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon(if (rule.kind == "speeding") "speedometer" else "bell-ring", if (rule.enabled) WcTokens.Amber else t.inkDim, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(desc, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                if (rule.weekdays.size == 7 || rule.weekdays.isEmpty()) "Every day" else formatWeekdays(rule.weekdays),
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                            )
                        }
                        if (isAdmin) {
                            Switch(checked = rule.enabled, onCheckedChange = { onToggleAlert(rule.id, it) })
                            Spacer(Modifier.width(4.dp))
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onDeleteAlert(rule.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }

        item(key = "places_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("SAVED PLACES & ZONES", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (isAdmin) {
                    ActionPillBtn("plus", "Add place", filled = false, accent = blue, onClick = onAddPlace)
                }
            }
        }
        if (places.isEmpty()) {
            item(key = "no_places") {
                WcCard(padding = 14.dp) {
                    Text(
                        "No saved places or Home Assistant zones yet. Add frequent places like Work or School for arrival alerts.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(places, key = { it.id }) { pl ->
                WcCard(padding = 12.dp, onClick = { onFocusPlace(pl) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MdiIcon(pl.icon, if (pl.id == "zone.home") Color(0xFF119B67) else blue, Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${pl.radiusMeters.roundToInt()} m radius · ${if (pl.isHaZone) "HA Zone" else "Saved Place"}",
                                style = WcType.bodySm.copy(fontSize = 11.sp),
                                color = t.inkMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isAdmin && !pl.isHaZone) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onDeleteCustomPlace(pl.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* PANEL 3: TAGS, KEYS & VEHICLES                                             */
/* ========================================================================== */

@Composable
private fun TagsAndCarsPanel(
    tags: List<TrackedTagStatus>,
    isAdmin: Boolean,
    nowSec: Double,
    onFocusTag: (TrackedTagStatus) -> Unit,
    onAddTag: () -> Unit,
    onRemoveTag: (String) -> Unit,
) {
    val t = LocalWc.current
    val blue = Color(0xFF1684C4)

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        item(key = "tags_hdr") {
            Row(Modifier.rise().fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TAGS, KEYS & CARS", style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp), color = t.inkMuted, modifier = Modifier.weight(1f))
                if (isAdmin) {
                    ActionPillBtn("plus", "Add tag", filled = true, accent = WcTokens.Amber, onClick = onAddTag)
                }
            }
        }
        if (tags.isEmpty()) {
            item(key = "no_tags") {
                WcCard(padding = 14.dp) {
                    Text(
                        "Pin your family car, AirTags, Tiles, SmartTags, or any Home Assistant GPS tracker onto the same family map.",
                        style = WcType.bodySm,
                        color = t.inkMuted,
                    )
                }
            }
        } else {
            items(tags, key = { it.id }) { tg ->
                WcCard(padding = 13.dp, onClick = { onFocusTag(tg) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background((if (tg.isVehicle) blue else WcTokens.Amber).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon(tg.icon, if (tg.isVehicle) blue else WcTokens.Amber, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tg.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                listOfNotNull(
                                    tg.stateLabel,
                                    tg.batteryPct?.let { "$it%" },
                                    FamilyLocatorCore.formatRelativeAgo(tg.lastUpdatedSec, nowSec).takeIf { it.isNotBlank() },
                                ).joinToString(" · "),
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        if (isAdmin && !tg.isVehicle) {
                            Box(
                                Modifier.size(30.dp).clip(CircleShape).clickable { onRemoveTag(tg.id) },
                                contentAlignment = Alignment.Center,
                            ) { MdiIcon("delete", t.inkDim, Modifier.size(16.dp)) }
                        }
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* PANEL 4: NATIVE ADAPTIVE TRACKER & PHONE DIAGNOSTICS                       */
/* ========================================================================== */

@Composable
private fun PhonesPanel(
    config: AppConfig, entities: Map<String, Entity>, selfPersonId: String?,
    trackerStatus: LocalTrackerStatus, members: List<FamilyMemberStatus>, nowSec: Double,
    canPauseLocation: Boolean, activePauseUntilMs: Long, onOpenPause: () -> Unit, onResumePause: () -> Unit,
    onStopSharing: () -> Unit, onRingPhone: (suspend (String) -> Result<Unit>)?,
    externalMapLookupsEnabled: Boolean, isAdmin: Boolean,
    onToggleExternalMapLookups: (Boolean) -> Unit, manager: FamilyLocatorManager,
) {
    val t = LocalWc.current
    val ctx = LocalContext.current
    val isWall = remember(ctx) { ctx.getSharedPreferences("app", Context.MODE_PRIVATE).getBoolean("wall", false) }
    val blue = Color(0xFF1684C4)
    val emerald = Color(0xFF119B67)
    val crimson = Color(0xFFD93832)

    val amber = Color(0xFFDF840C)

    var permRefreshTick by remember { mutableIntStateOf(0) }
    val hasFineLocation = remember(ctx, permRefreshTick, trackerStatus.hasFineLocation) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasCoarseLocation = remember(ctx, permRefreshTick) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasBgLocation = remember(ctx, permRefreshTick, trackerStatus.hasBackgroundLocation) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    fun openAppLocationSettings() {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", ctx.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    val bgPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permRefreshTick++
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openAppLocationSettings()
        }
    }

    val locPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permRefreshTick++
        val fine = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = res[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine) {
            manager.setLocalTrackingEnabled(true)
        } else if (coarse) {
            // User selected Approximate — keep tracking available if desired, but surface Precise GPS prompt
            manager.setLocalTrackingEnabled(true)
        }
    }

    fun requestPreciseLocation() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        locPermLauncher.launch(perms)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp + LocalBottomDockClearance.current),
    ) {
        if (!isWall) {
            item(key = "native_tracker_card") {
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background((if (trackerStatus.running) emerald else blue).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("crosshairs-gps", if (trackerStatus.running) emerald else blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Built-in Adaptive GPS Tracker", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Adaptive battery-smart GPS · reuses fixes from other apps at zero extra battery",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        val trackerTurnOffLocked = trackerStatus.enabled && !canPauseLocation
                        if (trackerTurnOffLocked) {
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(t.sunken)
                                    .border(1.dp, t.border, RoundedCornerShape(999.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                MdiIcon("lock", t.inkMuted, Modifier.size(13.dp))
                                Text("Active", style = WcType.label.copy(fontSize = 11.sp), color = t.inkMuted)
                            }
                        } else {
                            Switch(
                                checked = trackerStatus.enabled,
                                onCheckedChange = { wantOn ->
                                    if (wantOn) {
                                        if (!hasFineLocation) {
                                            requestPreciseLocation()
                                        } else {
                                            manager.setLocalTrackingEnabled(true)
                                        }
                                    } else {
                                        manager.setLocalTrackingEnabled(false)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Status: ${trackerStatus.modeLabel}" +
                            (if (trackerStatus.bufferedCount > 0) " · ${trackerStatus.bufferedCount} queued offline" else "") +
                            (trackerStatus.lastFix?.accuracyM?.let { " · ±${it.roundToInt()} m" } ?: "") +
                            (if (trackerStatus.passiveFixesCount > 0) " · ${trackerStatus.passiveFixesCount} passive" else ""),
                        style = WcType.bodySm.copy(fontSize = 12.sp),
                        color = if (trackerStatus.permissionMissing) crimson else t.inkMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val gpsColor = if (hasFineLocation) emerald else amber
                        val gpsLabel = when {
                            hasFineLocation -> "Precise GPS"
                            hasCoarseLocation -> "Approximate only"
                            else -> "Location off"
                        }
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(gpsColor.copy(alpha = 0.14f))
                                .border(1.dp, gpsColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                                .clickable { if (!hasFineLocation) requestPreciseLocation() }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(gpsLabel, style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = gpsColor)
                        }
                        val bgColor = if (hasBgLocation) emerald else blue
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(bgColor.copy(alpha = 0.14f))
                                .border(1.dp, bgColor.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
                                .clickable {
                                    if (!hasBgLocation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        if (!hasFineLocation) requestPreciseLocation()
                                        else bgPermLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                    }
                                }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                        ) {
                            Text(
                                if (hasBgLocation) "Background OK" else "Allow all the time ›",
                                style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold),
                                color = bgColor,
                            )
                        }
                        if (!hasFineLocation && hasCoarseLocation) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(amber.copy(alpha = 0.18f))
                                    .border(1.dp, amber.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                                    .clickable { openAppLocationSettings() }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Text("Enable Precise ›", style = WcType.label.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = amber)
                            }
                        }
                    }
                    if (trackerStatus.enabled) {
                        Spacer(Modifier.height(10.dp))
                        @OptIn(ExperimentalLayoutApi::class)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionPillBtn("rocket-launch", "15m Live Boost", filled = manager.isLiveBoostActive(), accent = emerald) {
                                manager.triggerLiveBoost(15)
                            }
                            ActionPillBtn("crosshairs-gps", "Send Fix Now", filled = false, accent = blue) {
                                manager.sendFixNow()
                            }
                        }
                    }
                }
            }
        }

        if (canPauseLocation) {
            item(key = "adult_location_pause") {
                val nowMs = (nowSec * 1000.0).toLong()
                val isPaused = activePauseUntilMs > nowMs
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background((if (isPaused) amber else blue).copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("eye-off", if (isPaused) amber else blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Pause My Location", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                if (isPaused) "Hidden from map & updates paused ${FamilyLocatorCore.formatPauseUntil(activePauseUntilMs, nowMs)}"
                                else "Temporarily hide your map pin & pause GPS updates (adults only)",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = if (isPaused) amber else t.inkMuted,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isPaused) {
                            ActionPillBtn("play-circle", "Resume Now", filled = true, accent = emerald) {
                                onResumePause()
                            }
                            ActionPillBtn("clock-outline", "Change Duration", filled = false, accent = amber) {
                                onOpenPause()
                            }
                        } else {
                            ActionPillBtn("eye-off", "Pause Updates…", filled = false, accent = blue) {
                                onOpenPause()
                            }
                        }
                    }
                }
            }
        }

        if (isAdmin) {
            item(key = "external_map_lookups_privacy") {
                WcCard(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(blue.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) { MdiIcon("shield-lock-outline", blue, Modifier.size(20.dp)) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("External Map Lookups", style = WcType.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = t.ink)
                            Text(
                                "Query public OSRM & Nominatim for driving ETA, road snapping, and street names (coordinates only)",
                                style = WcType.bodySm.copy(fontSize = 11.5.sp),
                                color = t.inkMuted,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(
                            checked = externalMapLookupsEnabled,
                            onCheckedChange = onToggleExternalMapLookups,
                        )
                    }
                }
            }
        }

        item(key = "who_can_see_me") {
            FamilyPrivacyAuditCard(config = config, entities = entities, selfPersonId = selfPersonId, onStopSharing = if (canPauseLocation) onStopSharing else null)
        }
        item(key = "phone_diag_hdr") {
            Text(
                "FAMILY PHONE HEALTH",
                style = WcType.label.copy(fontSize = 11.sp, letterSpacing = 1.2.sp),
                color = t.inkMuted,
                modifier = Modifier.rise().padding(top = 4.dp, start = 4.dp),
            )
        }
        if (members.isEmpty()) {
            item(key = "no_phone_diag") {
                WcCard(padding = 14.dp) {
                    Text("No family phone trackers linked in Home Assistant yet.", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        }
        items(members, key = { "diag_${it.personId}" }) { m ->
            val nowMs = (nowSec * 1000.0).toLong()
            val ok = (m.healthIssue == null && m.lat != null) || m.isPaused
            val col = when {
                m.isPaused -> amber
                m.motionState == MotionState.PHONE_DEAD -> crimson
                m.motionState == MotionState.NO_SIGNAL || m.healthIssue != null -> WcTokens.Amber
                else -> emerald
            }
            val rel = FamilyLocatorCore.formatRelativeAgo(m.lastUpdatedSec, nowSec).takeIf { it.isNotBlank() }
            WcCard(padding = 12.dp) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MdiIcon(if (m.isPaused) "eye-off" else if (ok) "cellphone-check" else "alert", col, Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.name, style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = t.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                m.isPaused -> "Paused ${FamilyLocatorCore.formatPauseUntil(m.pausedUntilMs, nowMs)}"
                                else -> m.healthIssue ?: listOfNotNull(
                                    "Healthy",
                                    rel,
                                    m.accuracyM?.let { "±${it.roundToInt()} m" },
                                ).joinToString(" · ")
                            },
                            style = WcType.bodySm.copy(fontSize = 11.5.sp),
                            color = if (ok && !m.isPaused) t.inkMuted else col,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val notifySvc = if (onRingPhone != null) com.houseconsole.app.core.HouseholdDFeatures.findNotifyServiceForPerson(m.personId, entities) else null
                    if (notifySvc != null) { Spacer(Modifier.width(8.dp)); RingLostPhoneChip(m.name, notifySvc, onRingPhone) }
                    m.batteryPct?.let { pct ->
                        Spacer(Modifier.width(8.dp))
                        Text("$pct%", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = col, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun PauseLocationDialog(
    activePauseUntilMs: Long,
    onDismiss: () -> Unit,
    onSelectUntil: (Long) -> Unit,
) {
    val t = LocalWc.current
    val homeZone = LocalHomeZone.current
    val nowMs = System.currentTimeMillis()
    val tomorrow8AmMs = remember(nowMs, homeZone) {
        java.time.Instant.ofEpochMilli(nowMs)
            .atZone(homeZone)
            .toLocalDate()
            .plusDays(1)
            .atTime(8, 0)
            .atZone(homeZone)
            .toInstant()
            .toEpochMilli()
    }
    val options = listOf(
        "30 minutes" to (nowMs + 30 * 60_000L),
        "1 hour" to (nowMs + 60 * 60_000L),
        "2 hours" to (nowMs + 2 * 60 * 60_000L),
        "4 hours" to (nowMs + 4 * 60 * 60_000L),
        "Until tomorrow (8:00 AM)" to tomorrow8AmMs,
    )

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(t.surface)
                .border(1.dp, t.border, RoundedCornerShape(22.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Pause My Location", style = WcType.headlineSm.copy(fontWeight = FontWeight.SemiBold), color = t.ink)
            Text(
                "Hides your pin on the family map and pauses GPS updates from this phone until the timer expires.",
                style = WcType.bodySm.copy(fontSize = 12.sp),
                color = t.inkMuted,
            )
            options.forEach { (label, untilMs) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(t.sunken)
                        .border(1.dp, t.border.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                        .clickable { onSelectUntil(untilMs) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MdiIcon("clock-outline", Color(0xFFDF840C), Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = WcType.bodySm.copy(fontWeight = FontWeight.Medium), color = t.ink, modifier = Modifier.weight(1f))
                    Text(
                        FamilyLocatorCore.formatPauseUntil(untilMs, nowMs),
                        style = WcType.label.copy(fontSize = 11.sp),
                        color = t.inkDim,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (activePauseUntilMs > nowMs) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF119B67).copy(alpha = 0.16f))
                            .clickable { onSelectUntil(0L) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text("Resume Now", style = WcType.bodySm.copy(fontWeight = FontWeight.SemiBold), color = Color(0xFF119B67))
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text("Cancel", style = WcType.bodySm, color = t.inkMuted)
                }
            }
        }
    }
}

/* ========================================================================== */
/* DIALOGS: ADD PLACE, ADD ALERT, ADD TAG                                     */
/* ========================================================================== */

@Composable
private fun AddFamilyPlaceDialog(
    homeLat: Double?,
    homeLon: Double?,
    externalMapLookupsEnabled: Boolean,
    network: com.houseconsole.app.family.FamilyMapNetwork,
    onDismiss: () -> Unit,
    onSave: (String, Double, Double, Double, String) -> Unit,
) {
    val t = LocalWc.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var latInput by remember(homeLat) { mutableStateOf(homeLat?.let { "%.5f".format(it) }.orEmpty()) }
    var lonInput by remember(homeLon) { mutableStateOf(homeLon?.let { "%.5f".format(it) }.orEmpty()) }
    var results by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var picked by remember { mutableStateOf<PlaceSearchResult?>(null) }
    var radius by remember { mutableStateOf(150f) }
    var icon by remember { mutableStateOf("map-marker") }
    var searching by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("Add Saved Place", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Place name (e.g. School, Office)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            if (externalMapLookupsEnabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Search address") }, singleLine = true, modifier = Modifier.weight(1f))
                    ActionPillBtn("magnify", if (searching) "…" else "Find", filled = true, accent = t.accent) {
                        scope.launch { searching = true; results = network.searchPlaces(query, homeLat, homeLon); searching = false }
                    }
                }
                if (results.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Column(Modifier.heightIn(max = 150.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        results.take(4).forEach { r ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (picked == r) t.accent.copy(alpha = 0.16f) else t.sunken).clickable { picked = r; if (name.isBlank()) name = r.name }.padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text(r.displayName, style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            } else {
                Text("Public address search is off in Privacy settings. Enter coordinates:", style = WcType.bodySm.copy(fontSize = 11.5.sp), color = t.inkMuted)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = latInput, onValueChange = { latInput = it }, label = { Text("Lat") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = lonInput, onValueChange = { lonInput = it }, label = { Text("Lon") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Geofence radius: ${radius.roundToInt()} m", style = WcType.bodySm, color = t.inkMuted)
            Slider(value = radius, onValueChange = { radius = it }, valueRange = 75f..1000f)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("map-marker" to "Pin", "school" to "School", "briefcase" to "Work", "home" to "Home").forEach { (ic, lbl) -> MapOverlayPill(lbl, icon == ic, t.accent) { icon = ic } }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                val latVal = picked?.lat ?: if (!externalMapLookupsEnabled) latInput.trim().toDoubleOrNull() else null
                val lonVal = picked?.lon ?: if (!externalMapLookupsEnabled) lonInput.trim().toDoubleOrNull() else null
                val canSave = latVal != null && lonVal != null && name.isNotBlank()
                ActionPillBtn("check", "Save Place", filled = canSave, accent = Color(0xFF119B67)) { if (canSave) onSave(name.trim(), latVal!!, lonVal!!, radius.toDouble(), icon) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddFamilyAlertDialog(
    members: List<FamilyMemberStatus>,
    places: List<ResolvedPlace>,
    preselectedPersonId: String?,
    speedingThresholdKmh: Int,
    imperial: Boolean,
    onDismiss: () -> Unit,
    onSave: (FamilyAlertRule) -> Unit,
) {
    val t = LocalWc.current
    var personId by remember { mutableStateOf(preselectedPersonId ?: members.firstOrNull()?.personId.orEmpty()) }
    var kind by remember { mutableStateOf("arrive") }
    var placeId by remember { mutableStateOf(places.firstOrNull()?.id.orEmpty()) }
    var byTime by remember { mutableStateOf("08:00") }
    var weekdays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5, 6, 7)) }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("New Family Alert", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            Text("WHO", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                members.forEach { m ->
                    MapOverlayPill(m.name.substringBefore(' '), personId == m.personId, t.accent) { personId = m.personId }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("TRIGGER", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "arrive" to "Arrives at",
                    "leave" to "Leaves",
                    "not_at_by" to "Not there by…",
                    "speeding" to "Speeding (${FamilyLocatorCore.formatSpeed(speedingThresholdKmh.toDouble(), imperial)})",
                ).forEach { (k, lbl) ->
                    MapOverlayPill(lbl, kind == k, t.accent) { kind = k }
                }
            }
            if (kind != "speeding" && places.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("PLACE", style = WcType.label, color = t.inkDim)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    places.forEach { pl ->
                        MapOverlayPill(pl.name, placeId == pl.id, Color(0xFF119B67)) { placeId = pl.id }
                    }
                }
            }
            if (kind == "not_at_by") {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = byTime,
                    onValueChange = { byTime = it },
                    label = { Text("Deadline (24h HH:MM)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("DAYS", style = WcType.label, color = t.inkDim)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(1 to "M", 2 to "T", 3 to "W", 4 to "T", 5 to "F", 6 to "S", 7 to "S").forEach { (d, lbl) ->
                    val on = d in weekdays
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (on) t.accent else t.sunken)
                            .clickable { weekdays = if (on) weekdays - d else weekdays + d },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(lbl, style = WcType.label.copy(fontSize = 11.sp), color = if (on) Color.White else t.inkMuted)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                Spacer(Modifier.width(8.dp))
                val chosenPlace = places.firstOrNull { it.id == placeId }
                val ready = personId.isNotBlank() && (kind == "speeding" || chosenPlace != null)
                ActionPillBtn("check", "Save Alert", filled = ready, accent = Color(0xFF119B67)) {
                    if (ready) {
                        onSave(
                            FamilyAlertRule(
                                id = "alert_${System.currentTimeMillis()}",
                                personEntityId = personId,
                                kind = kind,
                                placeId = chosenPlace?.id.orEmpty(),
                                placeName = chosenPlace?.name.orEmpty(),
                                byTimeHhMm = byTime.trim().ifBlank { "08:00" },
                                weekdays = weekdays.sorted(),
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddFamilyTagDialog(
    trackers: List<Entity>,
    onDismiss: () -> Unit,
    onSave: (FamilyTagConfig) -> Unit,
) {
    val t = LocalWc.current
    var selected by remember { mutableStateOf(trackers.firstOrNull()) }
    var label by remember { mutableStateOf(trackers.firstOrNull()?.name.orEmpty()) }
    var icon by remember { mutableStateOf("tag-outline") }

    Dialog(onDismissRequest = onDismiss) {
        WcCard(padding = 20.dp) {
            Text("Add Tag or Tracker", style = WcType.headlineSm, color = t.ink)
            Spacer(Modifier.height(10.dp))
            if (trackers.isEmpty()) {
                Text("No additional GPS device_tracker entities available in Home Assistant.", style = WcType.bodySm, color = t.inkMuted)
            } else {
                Column(Modifier.heightIn(max = 160.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    trackers.take(8).forEach { tr ->
                        val sel = selected?.id == tr.id
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (sel) t.accent.copy(alpha = 0.16f) else t.sunken)
                                .clickable { selected = tr; label = tr.name }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Text(tr.name, style = WcType.bodySm, color = t.ink)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Display label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("tag-outline" to "Tag", "key-variant" to "Keys", "car-electric" to "Car", "briefcase" to "Bag").forEach { (ic, lbl) ->
                        MapOverlayPill(lbl, icon == ic, WcTokens.Amber) { icon = ic }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                ActionPillBtn("close", "Cancel", filled = false, accent = t.inkMuted, onClick = onDismiss)
                if (selected != null) {
                    Spacer(Modifier.width(8.dp))
                    ActionPillBtn("check", "Add", filled = true, accent = Color(0xFF119B67)) {
                        val tr = selected ?: return@ActionPillBtn
                        onSave(FamilyTagConfig("tag_${System.currentTimeMillis()}", tr.id, label.trim().ifBlank { tr.name }, icon))
                    }
                }
            }
        }
    }
}

/* ========================================================================== */
/* COMPACT SHARED UI HELPERS                                                  */
/* ========================================================================== */

@Composable
private fun MapOverlayPill(label: String, active: Boolean, accent: Color, onClick: () -> Unit) {
    val bg by animateColorAsState(if (active) accent else Color(0xD80B1220), label = "pill_bg")
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, if (active) Color.Transparent else Color(0x38FFFFFF), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = Color.White,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MapIconOverlayBtn(icon: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(Color(0xD80B1220))
            .border(1.dp, Color(0x38FFFFFF), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        MdiIcon(icon, Color.White, Modifier.size(16.dp))
    }
}

@Composable
private fun ActionPillBtn(icon: String, label: String, filled: Boolean, accent: Color, onClick: () -> Unit) {
    val t = LocalWc.current
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) accent else t.sunken)
            .border(1.dp, if (filled) Color.Transparent else accent.copy(alpha = 0.4f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = if (label.isBlank()) 9.dp else 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MdiIcon(icon, if (filled) Color.White else accent, Modifier.size(14.dp))
        if (label.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(
                label,
                style = WcType.bodySm.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                color = if (filled) Color.White else accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MiniMetaChip(icon: String, label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MdiIcon(icon, color, Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.5.sp),
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MiniStatTag(label: String, color: Color) {
    val t = LocalWc.current
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(t.sunken)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            label,
            style = WcType.bodySm.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun formatWeekdays(days: List<Int>): String {
    if (days.sorted() == listOf(1, 2, 3, 4, 5)) return "Weekdays"
    if (days.sorted() == listOf(6, 7)) return "Weekends"
    val names = mapOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 7 to "Sun")
    return days.sorted().mapNotNull { names[it] }.joinToString(", ")
}

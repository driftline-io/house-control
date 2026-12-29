package com.houseconsole.app

import android.app.Application
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.HouseholdBaton
import com.houseconsole.app.core.HouseholdDFeatures
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.NvrEventClip
import com.houseconsole.app.core.NvrEventKind
import com.houseconsole.app.core.SafetyAndTruthHelpers
import com.houseconsole.app.core.ServiceCallSpec
import com.houseconsole.app.core.UserAccessControl
import com.houseconsole.app.core.UserAccessPolicy
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.family.FamilyMessaging
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.AdaptiveHomeScreen
import com.houseconsole.app.ui.AreaSummary
import com.houseconsole.app.ui.Cal
import com.houseconsole.app.ui.CameraClipModeBar
import com.houseconsole.app.ui.CameraClipTimelinePanel
import com.houseconsole.app.ui.CareLogDialog
import com.houseconsole.app.ui.CareLogDoubleDoseDialog
import com.houseconsole.app.ui.ConsoleShell
import com.houseconsole.app.ui.EntityHealthDoctorSection
import com.houseconsole.app.ui.Event
import com.houseconsole.app.ui.GuestModeOverlay
import com.houseconsole.app.ui.GuestModeState
import com.houseconsole.app.ui.GuestPinResult
import com.houseconsole.app.ui.HomeTodaySecuritySubPane
import com.houseconsole.app.ui.BleProximityRadarDialog
import com.houseconsole.app.ui.IntercomQuickDialog
import com.houseconsole.app.ui.LocalMotionLevel
import com.houseconsole.app.ui.LocalReducedMotion
import com.houseconsole.app.ui.MotionLevel
import com.houseconsole.app.ui.OverviewEditBar
import com.houseconsole.app.ui.ScreensAndConsolesFleetCard
import com.houseconsole.app.ui.SecurityCard
import com.houseconsole.app.ui.SeniorFamilyChatDialog
import com.houseconsole.app.ui.SeniorScheduleDialog
import com.houseconsole.app.ui.SpaceSubViewBar
import com.houseconsole.app.ui.SweepReceiptDialog
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.WEBRTC_PLAYER_HTML
import com.houseconsole.app.ui.WallMomentStrip
import com.houseconsole.app.ui.WcTheme
import com.houseconsole.app.ui.WcTokens
import com.houseconsole.app.ui.WhoCanSeeMeDialog
import com.houseconsole.core.ha.EntityHealthDoctor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h915dp", application = Application::class)
class ConsoleUiComponentsTest {

    @get:Rule
    val rule = createComposeRule()

    private fun entity(id: String, state: String, friendlyName: String): Entity = Entity(
        id = id,
        state = state,
        attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive(friendlyName))),
        lastChanged = 1_700_000_000.0,
    )

    @Test
    fun rbacSubViewBarFiltersAndSwitchesSubViews() {
        val lightsOnlyPolicy = UserAccessPolicy(
            userId = "kid_user",
            displayName = "Kid",
            enabled = true,
            allowedTabs = listOf("Lights", "Covers"),
        )
        assertEquals(setOf(Tab.Areas), UserAccessControl.allowedTabs(lightsOnlyPolicy))

        var selectedSub = "lights"
        rule.setContent {
            WcTheme(WcTokens.Light) {
                var active by remember { mutableStateOf("lights") }
                SpaceSubViewBar(
                    options = listOf("lights" to "Lights", "covers" to "Covers"),
                    activeKey = active,
                    onSelect = {
                        active = it
                        selectedSub = it
                    },
                )
            }
        }
        rule.onNodeWithText("Lights").assertIsDisplayed()
        rule.onNodeWithText("Covers").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals("covers", selectedSub) }
    }

    @Test
    fun consoleShellAndSeniorModeRenderHomeDockAndMedsCheckIn() {
        var selectedTab: Tab? = Tab.Overview
        var scheduleOpened = false
        val area = Area("area_living", "Living Room", "Ground")
        val summary = AreaSummary(area, lightsOn = 1, lights = 2, lightIds = listOf("light.living"), coversOpen = 0, covers = 0, temp = 21.0)
        val medsBaton = HouseholdLivingEngine.BatonStatus(
            baton = HouseholdBaton(id = "meds_am", title = "Morning Meds", resetSchedule = "daily"),
            isDone = false,
            isOverdue = true,
            subtitle = "Due now",
        )

        rule.setContent {
            WcTheme(WcTokens.Light) {
                ConsoleShell(
                    tab = Tab.Overview,
                    onTab = { selectedTab = it },
                    tabOrder = Tab.entries,
                ) {
                    AdaptiveHomeScreen(
                        mode = AppConfig.UI_MODE_SENIOR,
                        homeName = "Oakridge House",
                        weatherCond = "sunny",
                        weatherTemp = 22.0,
                        summaries = listOf(summary),
                        entities = mapOf(summary.lightIds.first() to entity("light.living", "on", "Living Light")),
                        batonStatuses = listOf(medsBaton),
                        canSwitchBackToStandard = true,
                        onSwitchToStandard = {},
                        onToggleLightGroup = {},
                        onAllLightsOff = {},
                        onAllClimateOff = {},
                        onOpenArea = {},
                        onOpenClimate = {},
                        onAdjustClimateTemp = { _, _ -> },
                        onToggleBaton = {},
                        onOpenPreFlight = {},
                        onOpenGuestGuide = {},
                        onCallFamily = {},
                        onOpenSettings = {},
                        onOpenSchedule = { scheduleOpened = true },
                    )
                }
            }
        }
        rule.onNodeWithText("Senior Large Mode", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Full View").assertIsDisplayed()
        rule.onNodeWithText("Rooms").assertIsDisplayed()
        rule.onNodeWithText("Family").assertIsDisplayed()
        rule.onNodeWithText("Home").performClick()
        rule.runOnIdle { assertEquals(Tab.Overview, selectedTab) }
        assertFalse(scheduleOpened)
    }

    @Test
    fun seniorScheduleDialogDisplaysUpcomingEvent() {
        val now = ZonedDateTime.now(ZoneId.of("UTC")).withHour(10).withMinute(0).withSecond(0).withNano(0)
        val events = listOf(
            Event(
                cal = Cal("calendar.family", "Family", Color(0xFF1684C4)),
                summary = "Cardiology Checkup",
                allDay = false,
                start = now.plusHours(2),
                end = now.plusHours(3),
                location = "City Clinic",
            ),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                SeniorScheduleDialog(
                    homeName = "Oakridge House",
                    events = events,
                    homeZone = ZoneId.of("UTC"),
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText("TODAY'S SCHEDULE").assertIsDisplayed()
        rule.onNodeWithText("Cardiology Checkup").assertIsDisplayed()
        rule.onNodeWithText("City Clinic").assertIsDisplayed()
    }

    @Test
    fun securityCardRequiresTwoTapsToUnlockDoor() {
        var lockCallState: Boolean? = null
        val entities = mapOf(
            "lock.front_door" to entity("lock.front_door", "locked", "Front Door Lock"),
            "alarm_control_panel.home" to entity("alarm_control_panel.home", "armed_home", "Home Alarm"),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                SecurityCard(
                    entities = entities,
                    onLockToggle = { lockCallState = it },
                    onCamera = { _, _ -> },
                )
            }
        }
        rule.onNodeWithText("Unlock").assertIsDisplayed().performClick()
        rule.runOnIdle { assertNull(lockCallState) }
        rule.onNodeWithText("Tap to unlock").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(false, lockCallState) }
    }

    @Test
    fun sweepReceiptDialogSurfacesFailuresAndRetriesOnlyFailedSpecs() {
        val failedSpec = ServiceCallSpec("switch", "turn_off", "switch.garage_heater")
        val receipt = SafetyAndTruthHelpers.SweepReceipt(
            title = "Goodnight Sweep",
            clock = "22:30",
            succeeded = listOf("Locked Front Door"),
            failed = listOf("Garage Heater offline" to failedSpec),
        )
        var retried: List<ServiceCallSpec> = emptyList()
        rule.setContent {
            WcTheme(WcTokens.Light) {
                SweepReceiptDialog(
                    receipt = receipt,
                    retrying = false,
                    onRetryFailed = { retried = it },
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText("✓ Locked Front Door").assertIsDisplayed()
        rule.onNodeWithText("✕ Garage Heater offline").assertIsDisplayed()
        rule.onNodeWithText("Retry Failed").performClick()
        rule.runOnIdle { assertEquals(listOf(failedSpec), retried) }
    }

    @Test
    fun careLogDialogDisplaysLoggedAndDueItems() {
        val entries = listOf(
            HouseholdDFeatures.CareLogEntry("Morning Meds", "Alice", 1_700_000_000_000L, isDue = false),
            HouseholdDFeatures.CareLogEntry("Feed Dog", "Not yet", 0L, isDue = true),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                CareLogDialog(entries = entries, onClose = {})
            }
        }
        rule.onNodeWithText("Care & Task Log").assertIsDisplayed()
        rule.onNodeWithText("Morning Meds").assertIsDisplayed()
        rule.onNodeWithText("Logged").assertIsDisplayed()
        rule.onNodeWithText("Due").assertIsDisplayed()
    }

    @Test
    fun careLogDoubleDoseDialogBlocksAccidentAndConfirmsExplicitly() {
        var confirmed = false
        var cancelled = false
        val warning = HouseholdDFeatures.DoubleDoseWarning("Morning Meds", "Alice", 18)
        rule.setContent {
            WcTheme(WcTokens.Light) {
                CareLogDoubleDoseDialog(
                    warning = warning,
                    onConfirmAnyway = { confirmed = true },
                    onCancel = { cancelled = true },
                )
            }
        }
        rule.onNodeWithText("Already done recently").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle {
            assertTrue(cancelled)
            assertFalse(confirmed)
        }
        rule.onNodeWithText("Log Anyway").performClick()
        rule.runOnIdle { assertTrue(confirmed) }
    }

    @Test
    fun guestModeOverlayRequiresValidPinBeforeExiting() {
        var exited = false
        val guestArea = AreaSummary(Area("area_guest", "Guest Suite", "1"), 1, 1, listOf("light.guest"), 0, 0, 21.0)
        rule.setContent {
            WcTheme(WcTokens.Light) {
                GuestModeOverlay(
                    state = GuestModeState(
                        active = true,
                        hasPin = true,
                        welcomeNote = "Welcome to Oakridge House",
                        allowedAreaIds = setOf("area_guest"),
                    ),
                    homeName = "Oakridge House",
                    weatherTemp = "22°",
                    summaries = listOf(guestArea),
                    entities = emptyMap(),
                    onVerifyPin = { pin ->
                        if (pin == "1234") GuestPinResult.Success else GuestPinResult.Wrong(2)
                    },
                    onToggleAreaLights = {},
                    onClimateToggle = {},
                    onExitGuestMode = { exited = true },
                )
            }
        }
        rule.onNodeWithText("GUEST MODE · OAKRIDGE HOUSE").assertIsDisplayed()
        rule.onNodeWithText("Welcome to Oakridge House").assertIsDisplayed()
        rule.onNodeWithText("Exit Guest").performClick()
        rule.onNodeWithText("Enter PIN to Exit Guest Mode").assertIsDisplayed()

        rule.onNodeWithText("1").performClick()
        rule.onNodeWithText("Unlock").performClick()
        rule.runOnIdle { assertFalse(exited) }

        rule.onNodeWithText("C").performClick()
        listOf("9", "9", "9", "9").forEach { rule.onNodeWithText(it).performClick() }
        rule.onNodeWithText("Unlock").performClick()
        rule.onNodeWithText("Incorrect PIN (2 tries left)").assertIsDisplayed()
        rule.runOnIdle { assertFalse(exited) }

        listOf("1", "2", "3", "4").forEach { rule.onNodeWithText(it).performClick() }
        rule.onNodeWithText("Unlock").performClick()
        rule.runOnIdle { assertTrue(exited) }
    }

    @Test
    fun setupDoctorConfirmationPreventsSilentConfigMutationUntilApplyFix() {
        val patch = EntityHealthDoctor.DoctorPatch(
            slotKey = "doorbellTrigger",
            slotLabel = "Doorbell trigger",
            fromEntityId = "binary_sensor.doorbell_old",
            toEntityId = "binary_sensor.doorbell_new",
            candidateName = "Front Doorbell",
            reason = "Closest live doorbell binary sensor",
        )
        val issue = EntityHealthDoctor.DoctorIssue(
            id = "miss_doorbell",
            kind = EntityHealthDoctor.DoctorIssueKind.MISSING,
            entityId = "binary_sensor.doorbell_old",
            friendlyName = "Old Doorbell",
            category = "Doorbell",
            detail = "Entity no longer exists in Home Assistant",
            patch = patch,
        )
        val report = EntityHealthDoctor.HealthDoctorReport(
            scannedRefs = 6,
            missingIssues = listOf(issue),
            unavailableIssues = emptyList(),
            unassignedAreaIssues = emptyList(),
            suggestedPatches = listOf(patch),
            generatedAtMs = 1_700_000_000_000L,
        )
        var appliedPatch: EntityHealthDoctor.DoctorPatch? = null
        rule.setContent {
            WcTheme(WcTokens.Light) {
                EntityHealthDoctorSection(
                    report = report,
                    onConfirmApplyPatch = { appliedPatch = it },
                )
            }
        }
        rule.onNodeWithText("Review Fix").assertIsDisplayed().performClick()
        rule.onNodeWithText("Apply Entity Replacement?").assertIsDisplayed()
        rule.runOnIdle { assertNull(appliedPatch) }

        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertNull(appliedPatch) }

        rule.onNodeWithText("Review Fix").performClick()
        rule.onNodeWithText("Apply Fix").performClick()
        rule.runOnIdle { assertEquals(patch, appliedPatch) }
    }

    @Test
    fun cameraClipModeBarAndTimelineFilterClipsAndJumpToLive() {
        var selectedKind = NvrEventKind.ALL
        var selectedClip: NvrEventClip? = null
        var jumpedToLive = false
        val nowMs = 1_700_000_000_000L
        val clips = listOf(
            NvrEventClip("ev1", "camera.front", "front", "Person at Front Door", NvrEventKind.PERSON, nowMs - 300_000L, nowMs - 280_000L, "/api/frigate/notifications/ev1/clip.mp4", "/api/frigate/notifications/ev1/snapshot.jpg", 0.92),
            NvrEventClip("ev2", "camera.front", "front", "Parcel Delivery", NvrEventKind.PACKAGE, nowMs - 600_000L, nowMs - 580_000L, "/api/frigate/notifications/ev2/clip.mp4", "/api/frigate/notifications/ev2/snapshot.jpg", 0.88),
        )

        rule.setContent {
            WcTheme(WcTokens.Light) {
                var showClips by remember { mutableStateOf(false) }
                var kind by remember { mutableStateOf(NvrEventKind.ALL) }
                var clip by remember { mutableStateOf<NvrEventClip?>(null) }
                androidx.compose.foundation.layout.Column {
                    CameraClipModeBar(
                        showClips = showClips,
                        clipCount = clips.size,
                        loading = false,
                        onSelectLive = { showClips = false },
                        onSelectClips = { showClips = true },
                    )
                    if (showClips) {
                        CameraClipTimelinePanel(
                            clips = clips,
                            selectedClip = clip,
                            filterKind = kind,
                            onSelectKind = {
                                kind = it
                                selectedKind = it
                            },
                            scrubFrac = 1f,
                            onScrubFrac = {},
                            nowMs = nowMs,
                            ha = null,
                            onSelectClip = {
                                clip = it
                                selectedClip = it
                            },
                            onJumpToLive = {
                                showClips = false
                                jumpedToLive = true
                            },
                        )
                    }
                }
            }
        }
        rule.onNodeWithText("Live Stream").assertIsDisplayed()
        rule.onNodeWithText("Recorded Clips (2)").assertIsDisplayed().performClick()

        rule.onNodeWithText("24H CLIP TIMELINE").assertIsDisplayed()
        rule.onNodeWithText("Muted by default").assertIsDisplayed()
        rule.onNodeWithText("Person at Front Door").assertIsDisplayed()
        rule.onNodeWithText("Parcel Delivery").assertIsDisplayed()

        rule.onNodeWithText("Package").performClick()
        rule.runOnIdle { assertEquals(NvrEventKind.PACKAGE, selectedKind) }
        rule.onNodeWithText("Person at Front Door").assertDoesNotExist()
        rule.onNodeWithText("Parcel Delivery").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals("ev2", selectedClip?.id) }

        rule.onNodeWithText("Jump to Live").performClick()
        rule.runOnIdle { assertTrue(jumpedToLive) }
    }

    @Test
    fun homeTodaySubPaneRendersReadinessSections() {
        val entities = mapOf(
            "lock.front_door" to entity("lock.front_door", "locked", "Front Door"),
            "sensor.doorbell_battery" to Entity(
                id = "sensor.doorbell_battery",
                state = "12",
                attrs = JsonObject(mapOf("friendly_name" to JsonPrimitive("Doorbell Battery"), "device_class" to JsonPrimitive("battery"), "unit_of_measurement" to JsonPrimitive("%"))),
                lastChanged = 1_700_000_000.0,
            ),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                HomeTodaySecuritySubPane(
                    allEntities = entities,
                    areaOf = mapOf("lock.front_door" to "entry"),
                    appConfig = AppConfig(),
                )
            }
        }
        rule.onNodeWithText("Home Today & Readiness").assertIsDisplayed()
        rule.onNodeWithText("Doorbell Battery").assertIsDisplayed()
    }

    @Test
    fun whoCanSeeMeDialogTriggersStopSharingLocation() {
        var stopped = false
        val summary = HouseholdDFeatures.PrivacyVisibilitySummary(
            locationSharedWith = listOf("Sam", "Alex"),
            externalMapLookupsOn = false,
            isLocationPaused = false,
            aiGatewayOn = false,
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                WhoCanSeeMeDialog(
                    summary = summary,
                    onStopSharingLocation = { stopped = true },
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText("Who Can See Me").assertIsDisplayed()
        rule.onNodeWithText("Location visible to: Sam, Alex").assertIsDisplayed()
        rule.onNodeWithText("Public map lookups: Off (stays inside Home Assistant)").assertIsDisplayed()
        rule.onNodeWithText("Stop Sharing Location").performClick()
        rule.runOnIdle { assertTrue(stopped) }
    }

    @Test
    fun seniorFamilyChatAndWallMomentStripRender() {
        val groupMsg = FamilyMessage(
            id = "msg_1",
            ts = 1_700_000_000_000L,
            senderPersonId = "person.sam",
            senderName = "Sam",
            recipientPersonId = FamilyMessaging.FAMILY_GROUP_ID,
            text = "Arriving home at 5:30",
        )
        val dmVoiceMsg = FamilyMessage(
            id = "msg_dm_voice",
            ts = 1_700_000_060_000L,
            senderPersonId = "person.alice",
            senderName = "Alice",
            recipientPersonId = "person.bob",
            text = "Voice note from Alice",
            audioMediaId = "media-source://local/alice_note.m4a",
            audioDurationSec = 7,
        )
        val moment = HouseholdDFeatures.WallMoment("wm1", "Welcome Home", "Front door unlocked", "home")
        var playedId: String? = null
        var stopped = false

        rule.setContent {
            WcTheme(WcTokens.Light) {
                var activePlayId by remember { mutableStateOf<String?>(null) }
                androidx.compose.foundation.layout.Column {
                    WallMomentStrip(moments = listOf(moment))
                    SeniorFamilyChatDialog(
                        messages = listOf(groupMsg, dmVoiceMsg),
                        homeZone = ZoneId.of("UTC"),
                        onSendMessage = { Result.success(groupMsg) },
                        onClose = {},
                        selfPersonId = "person.bob",
                        people = listOf("person.alice" to "Alice"),
                        onPlayVoice = { m ->
                            playedId = m.id
                            activePlayId = m.id
                        },
                        playingMessageId = activePlayId,
                        onStopVoice = {
                            stopped = true
                            activePlayId = null
                        },
                    )
                }
            }
        }
        rule.onNodeWithText("Family Chat").assertIsDisplayed()
        rule.onNodeWithText("Sam").assertIsDisplayed()
        rule.onNodeWithText("Arriving home at 5:30").assertIsDisplayed()

        rule.onNodeWithText("Alice").assertIsDisplayed().performClick()
        rule.onNodeWithText("Voice note from Alice").assertIsDisplayed()
        rule.onNodeWithText("Play Voice Note (7s)").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals("msg_dm_voice", playedId) }

        rule.onNodeWithText("Stop Voice Note").assertIsDisplayed().performClick()
        rule.runOnIdle { assertTrue(stopped) }
    }

    @Test
    fun screensAndConsolesFleetCardDisplaysOnlineOfflineAndThermals() {
        val entities = mapOf(
            "sensor.house_console_kitchen_battery" to Entity(
                id = "sensor.house_console_kitchen_battery",
                state = "82",
                attrs = JsonObject(
                    mapOf(
                        "friendly_name" to JsonPrimitive("Kitchen Tablet Battery"),
                        "charging" to JsonPrimitive(true),
                    ),
                ),
                lastChanged = 1_700_000_000.0,
            ),
            "sensor.house_console_kitchen_battery_temperature" to entity(
                "sensor.house_console_kitchen_battery_temperature",
                "31.0",
                "Kitchen Tablet Battery Temperature",
            ),
            "binary_sensor.house_console_kitchen_screen" to entity(
                "binary_sensor.house_console_kitchen_screen",
                "on",
                "Kitchen Tablet Screen",
            ),
            "sensor.house_console_hallway_battery" to entity(
                "sensor.house_console_hallway_battery",
                "unavailable",
                "Hallway Tablet Battery",
            ),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                ScreensAndConsolesFleetCard(entities = entities)
            }
        }
        rule.onNodeWithText("Screens & Consoles").assertIsDisplayed()
        rule.onNodeWithText("1/2 online · battery, thermals & screen wake").assertIsDisplayed()
        rule.onNodeWithText("Kitchen Tablet").assertIsDisplayed()
        rule.onNodeWithText("Screen awake").assertIsDisplayed()
        rule.onNodeWithText("31.0°C").assertIsDisplayed()
        rule.onNodeWithText("82% ⚡").assertIsDisplayed()
        rule.onNodeWithText("Hallway Tablet").assertIsDisplayed()
        rule.onNodeWithText("Offline").assertIsDisplayed()
    }

    @Test
    fun bleProximityRadarDialogShowsTargetAndHaProxyRoom() {
        val entities = mapOf(
            "sensor.alice_keys_area" to Entity(
                id = "sensor.alice_keys_area",
                state = "Living Room",
                attrs = JsonObject(
                    mapOf(
                        "friendly_name" to JsonPrimitive("Alice Keys Area"),
                        "area_name" to JsonPrimitive("Living Room"),
                    ),
                ),
                lastChanged = 1_700_000_000.0,
            ),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                BleProximityRadarDialog(
                    initialTargetName = "Alice Keys",
                    entities = entities,
                    onDismiss = {},
                )
            }
        }
        rule.onNodeWithText("ON-DEMAND BLE RADAR").assertIsDisplayed()
        rule.onNodeWithText("Find Alice Keys").assertIsDisplayed()
        rule.onNodeWithText("HA Bluetooth Proxy").assertIsDisplayed()
        rule.onNodeWithText("Last seen in Living Room").assertIsDisplayed()
        rule.onNodeWithText("Select a nearby Bluetooth signal").assertIsDisplayed()
        rule.onNodeWithText("Grant Bluetooth access to start radar").assertIsDisplayed()
        rule.onNodeWithText("Start Radar").assertIsDisplayed()
    }

    @Test
    fun intercomQuickDialogDispatchesQuickPhraseBroadcast() {
        var sentTargetId = ""
        var sentText = ""
        val entities = mapOf(
            "media_player.kitchen_speaker" to entity(
                "media_player.kitchen_speaker",
                "idle",
                "Kitchen Speaker",
            ),
        )
        rule.setContent {
            WcTheme(WcTokens.Light) {
                IntercomQuickDialog(
                    entities = entities,
                    occupiedRoomNames = listOf("Kitchen"),
                    platformOf = mapOf("media_player.kitchen_speaker" to "sonos"),
                    deviceOf = emptyMap(),
                    areaOf = emptyMap(),
                    selfPersonId = "person.alice",
                    allowFamilyTargets = true,
                    history = emptyList(),
                    onPlayHistoryClip = {},
                    onRebroadcastHistory = { _, _ -> "Rebroadcasted" },
                    onSendText = { target, msg ->
                        sentTargetId = target.id
                        sentText = msg
                        "Sent"
                    },
                    onSendVoice = { _, _ -> "Sent" },
                    onClose = {},
                )
            }
        }
        rule.onNodeWithText("Intercom & Broadcast").assertIsDisplayed()
        rule.onNodeWithText("Dinner's ready!").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals("occupied", sentTargetId)
            assertEquals("Dinner's ready!", sentText)
        }
        rule.onNodeWithText("All Speakers").performClick()
        rule.onNodeWithText("Time to go!").performClick()
        rule.runOnIdle {
            assertEquals("all", sentTargetId)
            assertEquals("Time to go!", sentText)
        }
    }

    @Test
    fun motionLevelStillResolvesReducedAndRendersStaticShell() {
        assertEquals(MotionLevel.STILL, MotionLevel.resolve("still", osReduced = false))
        assertEquals(MotionLevel.REDUCED, MotionLevel.resolve("full", osReduced = true))
        var resolvedLevel: MotionLevel? = null
        var resolvedReduced: Boolean? = null
        rule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                LocalMotionLevel provides MotionLevel.STILL,
                LocalReducedMotion provides true,
            ) {
                WcTheme(WcTokens.Light) {
                    resolvedLevel = LocalMotionLevel.current
                    resolvedReduced = LocalReducedMotion.current
                    ConsoleShell(
                        tab = Tab.Overview,
                        onTab = {},
                        tabOrder = Tab.entries,
                    ) {
                        androidx.compose.material3.Text("Static Shell Body")
                    }
                }
            }
        }
        rule.runOnIdle {
            assertEquals(MotionLevel.STILL, resolvedLevel)
            assertEquals(true, resolvedReduced)
        }
        rule.onNodeWithText("Static Shell Body").assertIsDisplayed()
    }

    @Test
    fun webrtcPlayerHtmlOrdersAudioVideoBeforeDataChannelAndAddsWatchdogs() {
        val html = WEBRTC_PLAYER_HTML
        val audioIdx = html.indexOf("pc.addTransceiver('audio'")
        val videoIdx = html.indexOf("pc.addTransceiver('video'")
        val dcIdx = html.indexOf("pc.createDataChannel(res.dataChannel)")
        assertTrue("audio transceiver missing", audioIdx >= 0)
        assertTrue("video transceiver missing", videoIdx > audioIdx)
        assertTrue("data channel must follow audio+video transceivers for Nest SDM", dcIdx > videoIdx)
        assertTrue("ICE state failure handler missing", "pc.oniceconnectionstatechange" in html)
        assertTrue("connect timeout watchdog missing", "connect_timeout" in html)
    }

    @Test
    fun overviewEditBarRendersAllActionsOnNarrowPhoneWidth() {
        rule.setContent {
            WcTheme(WcTokens.Light) {
                androidx.compose.foundation.layout.Box(Modifier.width(360.dp)) {
                    OverviewEditBar(
                        contextLabel = "Evening",
                        autoContextEnabled = true,
                        hiddenCount = 2,
                        onToggleAutoContext = {},
                        onAddCard = {},
                        onOpenListEditor = {},
                        onApplyCalmPreset = {},
                        onDone = {},
                    )
                }
            }
        }
        rule.onNodeWithText("Done").assertIsDisplayed()
        rule.onNodeWithText("Add Card (2)").assertIsDisplayed()
        rule.onNodeWithText("Smart Order · Evening").assertIsDisplayed()
        rule.onNodeWithText("Calm").assertIsDisplayed()
        rule.onNodeWithText("List").assertIsDisplayed()
    }
}

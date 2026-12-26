package com.houseconsole.app.core

import android.content.Context
import com.houseconsole.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

@Serializable
data class CapturedEntityState(
    val entityId: String,
    val domain: String,
    val state: String,
    val brightness: Int? = null,
    val colorMode: String? = null,
    val colorTempKelvin: Int? = null,
    val rgbColor: List<Int>? = null,
    val effect: String? = null,
    val coverPosition: Int? = null,
    val targetTemp: Double? = null,
)

@Serializable
data class SavedScene(
    val id: String,
    val name: String,
    val areaId: String? = null,
    val areaName: String? = null,
    val icon: String = "auto_awesome",
    val createdAt: Long = 0L,
    val states: List<CapturedEntityState> = emptyList(),
)

/** One-off disposable micro-automation ("turn off pool jets in 45m", "close blinds at sunset", "notify when washer finishes"). */
@Serializable
data class HousePromise(
    val id: String,
    val label: String,
    val entityId: String,
    val domain: String,
    val service: String,
    val serviceDataJson: String = "{}",
    val triggerKind: String = "at_time", // "at_time", "sunset", "everyone_away", "entity_state"
    val triggerAtMs: Long = 0L,
    val triggerConditionEntity: String = "",
    val triggerConditionState: String = "",
    val notifyOnly: Boolean = false,
    val createdAt: Long = 0L,
)

/** Family sticky note pinned to the tablet/Overview, optionally triggered when a specific person arrives home. */
@Serializable
data class FamilyNote(
    val id: String,
    val text: String,
    val author: String = "",
    val triggerPersonId: String = "", // blank = always pinned; "person.xxx" = pop up when they arrive home
    val triggerPersonName: String = "",
    val createdAt: Long = 0L,
    val delivered: Boolean = false,
)

/** Temporary pause of a room's HA automations with guaranteed auto-resume at [untilMs]. */
@Serializable
data class RoomHold(
    val areaId: String,
    val areaName: String,
    val automationIds: List<String> = emptyList(),
    val untilMs: Long = 0L,
)

/**
 * Timed climate boost / auto-off / eco / dry / tariff-shift override for any `climate.*` zone,
 * synced across household devices with automatic restore at [untilMs] (zero HA helper YAML required).
 */
@Serializable
data class ClimateOverride(
    val entityId: String,
    val zoneName: String = "",
    val kind: String = "boost", // "boost" | "auto_off" | "eco" | "dry" | "peak_shift" | "precondition"
    val label: String = "",
    val targetTemp: Double? = null,
    val targetMode: String = "",
    val restoreMode: String = "off",
    val restoreTemp: Double? = null,
    val startedAtMs: Long = 0L,
    val untilMs: Long = 0L,
)

/** Tariff & solar-surplus climate automation preferences (opt-in auto mode + sensible defaults for 1-tap advice). */
@Serializable
data class TariffClimateConfig(
    val autoPeakShift: Boolean = false,
    val peakShiftDeltaC: Double = 1.5,
    val autoPrecondition: Boolean = false,
    val preCoolTargetC: Double = 21.5,
    val preHeatTargetC: Double = 22.0,
    val preCoolOutsideThresholdC: Double = 27.0,
    val preHeatOutsideThresholdC: Double = 14.0,
)

/** #2 Pass the Baton: shared, auto-resetting household check-off (dog fed, dishwasher clean/dirty, meds, bins, plants). */
@Serializable
data class HouseholdBaton(
    val id: String,
    val title: String,
    val icon: String = "check-circle-outline",
    val kind: String = "custom", // "pet_feed" | "dishwasher" | "meds" | "bins" | "plants" | "custom"
    val resetSchedule: String = "daily", // "daily" | "twice_daily" | "weekly" | "manual"
    val resetHour: Int = 5,
    val secondResetHour: Int = 16,
    val weekday: Int = 0, // 1..7 ISO Mon..Sun for weekly
    val doneAtMs: Long = 0L,
    val doneBy: String = "",
    val statusNote: String = "",
    val autoSensorEntityId: String = "",
    val autoTriggerState: String = "",
    val nudgeAfterHour: Int = 0, // 0 = off; 1..23 = gentle overdue hint
    val escalateSpeaker: Boolean = false,
)

@Serializable
data class BatonConfig(
    val batons: List<HouseholdBaton> = emptyList(),
    /** ADHD-friendly overwhelm escape hatch: pauses all gentle baton nudges until this epoch ms. */
    val nudgesSnoozedUntilMs: Long = 0L,
)

/** #3 Pre-Flight Leaving Check & Split-Arrival Choreography settings. */
@Serializable
data class DepartureArrivalConfig(
    val checkOpenDoors: Boolean = true,
    val checkSafetyPlugs: Boolean = true,
    val checkActiveClimate: Boolean = true,
    val checkRainForecast: Boolean = true,
    val checkEvRange: Boolean = true,
    val minEvRangeKm: Int = 80,
    val lateArrivalStartHour: Int = 22,
    val lateArrivalEndHour: Int = 6,
    val pathwayLightIds: List<String> = emptyList(),
    val welcomeLightIds: List<String> = emptyList(),
    val autoLatePathway: Boolean = false,
)

/** #4 Pet Thermal & Alone-at-Home Safety Guardian settings. */
@Serializable
data class PetGuardianConfig(
    val enabled: Boolean = false,
    val petNames: String = "Pets",
    val autoArmWhenAway: Boolean = true,
    val manualArmed: Boolean = false,
    val minSafeTempC: Double = 14.0,
    val maxSafeTempC: Double = 28.0,
    val autoRecoverClimate: Boolean = false,
    val recoveryCoolTargetC: Double = 24.0,
    val recoveryHeatTargetC: Double = 19.0,
    val sunsetLightEntityId: String = "",
    val petCameraId: String = "",
    val petAreaId: String = "",
)

/** #6 Saved Home Assistant instance profile for Multi-Home Switcher & Passive Care-Home monitoring. */
@Serializable
data class HomeProfile(
    val id: String,
    val name: String,
    val role: String = "primary", // "primary" | "holiday" | "care" | "rental" | "studio"
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val authMode: String = "token",
    val oauthClientId: String = "",
    val houseLocalUrl: String = "",
    val houseRemoteUrl: String = "",
    val careActivityKeywords: List<String> = listOf("kitchen", "kettle", "fridge", "living", "hall", "motion"),
    val careExpectedByHour: Int = 10,
    val careTempEntityId: String = "",
)

/** #7 Kids' Visual Morning & Bedtime Launchpad step and routine. */
@Serializable
data class KidRoutineStep(
    val id: String,
    val title: String,
    val icon: String = "check",
    val autoEntityId: String = "",
    val autoTargetState: String = "off",
    val doneDateIso: String = "",
)

@Serializable
data class KidRoutine(
    val id: String,
    val name: String = "Morning Launch",
    val kind: String = "morning", // "morning" | "bedtime"
    val enabled: Boolean = true,
    val windowStartHhMm: String = "06:45",
    val targetTimeHhMm: String = "08:15",
    val weekdays: List<Int> = listOf(1, 2, 3, 4, 5),
    val assignedUserIds: List<String> = emptyList(),
    val steps: List<KidRoutineStep> = emptyList(),
    val rewardTitle: String = "",
    val rewardEntityId: String = "",
    val streakDays: Int = 0,
    val lastCompletedDateIso: String = "",
)

/** #8 Renter & Apartment Mode: smart-plug heat/safety guardrails + zero-YAML virtual thermostats. */
@Serializable
data class SafetyPlugRule(
    val entityId: String,
    val label: String = "",
    val kind: String = "heater", // "heater" | "iron" | "hair_tool" | "dehumidifier" | "other"
    val maxMinutesOn: Int = 60,
    val shutoffWhenAway: Boolean = true,
    val powerThresholdW: Double = 15.0,
    val autoShutoff: Boolean = false,
)

@Serializable
data class VirtualThermostatConfig(
    val id: String,
    val name: String,
    val areaId: String = "",
    val switchEntityId: String,
    val tempSensorEntityId: String,
    val mode: String = "heat", // "heat" | "cool"
    val targetTempC: Double = 21.0,
    val hysteresisC: Double = 0.5,
    val enabled: Boolean = true,
)

@Serializable
data class RenterConfig(
    val safetyPlugs: List<SafetyPlugRule> = emptyList(),
    val virtualThermostats: List<VirtualThermostatConfig> = emptyList(),
    val showPlugCosts: Boolean = true,
)

/** #9 Guest & Short-Stay Welcome Pack + Auto-Expiring Stay Guardrails. */
@Serializable
data class HouseGuideItem(
    val id: String,
    val title: String,
    val icon: String = "information-outline",
    val body: String,
    val areaId: String = "",
)

@Serializable
data class GuestStayConfig(
    val enabled: Boolean = false,
    val guestName: String = "",
    val checkoutAtMs: Long = 0L,
    val wifiSsid: String = "",
    val wifiPassword: String = "",
    val emergencyContacts: String = "",
    val checkoutChecklist: List<String> = emptyList(),
    val guideItems: List<HouseGuideItem> = emptyList(),
    val climateMinC: Double = 19.0,
    val climateMaxC: Double = 25.0,
    val suppressAwayAutomations: Boolean = true,
)

/** #10 Share-House & Granny-Flat Laundry Queue + Sub-Meter Cost Split. */
@Serializable
data class ApplianceClaim(
    val entityId: String,
    val applianceName: String = "",
    val claimedBy: String = "",
    val claimedAtMs: Long = 0L,
    val nextInQueue: String = "",
    val nudgedAtMs: Long = 0L,
)

@Serializable
data class SubMeterGroup(
    val id: String,
    val name: String,
    val entityIds: List<String> = emptyList(),
    val dailyBudget: Double = 0.0,
)

@Serializable
data class SharedLivingConfig(
    val enabled: Boolean = false,
    val applianceClaims: List<ApplianceClaim> = emptyList(),
    val subMeters: List<SubMeterGroup> = emptyList(),
)

/** #3 Active situational Life-Event Mode synced across household devices with pre-mode snapshot for clean restore. */
@Serializable
data class ActiveLifeEventMode(
    val id: String,
    val kind: String, // "nap" | "hosting" | "sick_day" | "storm_outage" | "focus_call"
    val label: String = "",
    val areaId: String = "",
    val areaName: String = "",
    val personName: String = "",
    val startedAtMs: Long = 0L,
    val untilMs: Long = 0L, // 0L = manual until turned off
    val muteRoomTts: Boolean = true,
    val hidePrivateAreasOnWall: Boolean = false,
    val restoreStates: List<CapturedEntityState> = emptyList(),
)

@Serializable
data class LifeEventModesConfig(
    val activeModes: List<ActiveLifeEventMode> = emptyList(),
    val stormAutoDetect: Boolean = true,
    val focusOfficePlugId: String = "",
    val focusOnAirLightId: String = "",
)

/** #4 Cross-Device Choreography (Movie Dim + Pause Pathway Glow, Google TV Doorbell PiP). */
@Serializable
data class ChoreographyConfig(
    val movieDimEnabled: Boolean = false,
    val movieMediaPlayerId: String = "",
    val movieAreaId: String = "",
    val movieDimBrightnessPct: Int = 18,
    val pausePathwayBrightnessPct: Int = 30,
    val tvDoorbellPipEnabled: Boolean = true,
    val tvPipCameraEntityId: String = "",
    val tvPipTriggerEntityIds: List<String> = emptyList(),
)

/** #6 Kitchen Fridge Board: compact normalized doodle sketches + weekly meal strip + HA todo shopping list. */
@Serializable
data class FridgeSketchStroke(
    val colorHex: Long = 0xFF0F172AL,
    val widthNorm: Float = 0.014f,
    /** Interleaved normalized coordinates [x0, y0, x1, y1, ...] in 0f..1f. */
    val points: List<Float> = emptyList(),
)

@Serializable
data class FridgeSketchNote(
    val id: String,
    val author: String = "",
    val bgHex: Long = 0xFFFEF3C7L,
    val caption: String = "",
    val strokes: List<FridgeSketchStroke> = emptyList(),
    val createdAtMs: Long = 0L,
)

@Serializable
data class MealPlanEntry(
    val dayOfWeek: Int, // 1 = Mon .. 7 = Sun
    val title: String = "",
    val notes: String = "",
)

@Serializable
data class FridgeBoardConfig(
    val todoEntityId: String = "",
    val sketches: List<FridgeSketchNote> = emptyList(),
    val meals: List<MealPlanEntry> = emptyList(),
)

/** Entity mappings for a single EV / Vehicle. */
@Serializable
data class TariffWindow(
    val label: String = "Period",
    val startHour: Int = 0, // 0..23
    val endHour: Int = 24,  // 1..24 (wraps midnight if startHour > endHour, e.g. 22..7)
    val ratePerKwh: Double = 0.30,
)

@Serializable
data class TariffConfig(
    val enabled: Boolean = true,
    val currencySymbol: String = "$",
    val flatRate: Double = 0.34,
    val useTou: Boolean = false,
    val peakRate: Double = 0.52,
    val shoulderRate: Double = 0.32,
    val offPeakRate: Double = 0.20,
    val peakStartHour: Int = 14,
    val peakEndHour: Int = 20,
    val offPeakStartHour: Int = 22,
    val offPeakEndHour: Int = 7,
    val feedInRate: Double = 0.05,
    val dailySupply: Double = 1.15,
    val importWindows: List<TariffWindow> = emptyList(),
    val exportWindows: List<TariffWindow> = emptyList(),
)

@Serializable
data class EvConfig(
    val name: String = "",
    val prefix: String = "",
    val subtitle: String = "",
    val imageUrl: String = "",
    val drivingImageUrl: String = "",
    val chargingImageUrl: String = "",
    val topDownImageUrl: String = "",
    val batteryLevel: String = "",
    val range: String = "",
    val charging: String = "",
    val power: String = "",
    val cable: String = "",
    val location: String = "",
    val lock: String = "",
    val insideTemp: String = "",
    val climate: String = "",
) {
    fun hasAnyMapping(): Boolean =
        name.isNotBlank() || prefix.isNotBlank() || subtitle.isNotBlank() ||
            imageUrl.isNotBlank() || drivingImageUrl.isNotBlank() || chargingImageUrl.isNotBlank() ||
            topDownImageUrl.isNotBlank() || batteryLevel.isNotBlank() || range.isNotBlank() ||
            charging.isNotBlank() || power.isNotBlank() || cable.isNotBlank() || location.isNotBlank() ||
            lock.isNotBlank() || insideTemp.isNotBlank() || climate.isNotBlank()

    /** Strips device-local `file://` paths so only Home Assistant / remote URLs sync across devices. */
    fun sanitizedForSharedSync(): EvConfig = copy(
        imageUrl = imageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        drivingImageUrl = drivingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        chargingImageUrl = chargingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        topDownImageUrl = topDownImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
    )
}

/** A user-defined saved geofence place on the Family Locator map (augments HA `zone.*` entities). */
@Serializable
data class FamilyPlace(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusMeters: Double = 150.0,
    val icon: String = "map-marker",
)

/**
 * Smart household location/safety alert rule evaluated against family member GPS & zone transitions.
 * [kind]: `"arrive"` | `"leave"` | `"not_at_by"` | `"speeding"`.
 * [weekdays]: ISO day numbers 1 (Mon) .. 7 (Sun).
 */
@Serializable
data class FamilyAlertRule(
    val id: String,
    val enabled: Boolean = true,
    val personEntityId: String,
    val kind: String,
    val placeId: String = "",
    val placeName: String = "",
    val byTimeHhMm: String = "08:00",
    val weekdays: List<Int> = listOf(1, 2, 3, 4, 5),
    val notifyServices: List<String> = emptyList(),
)

/** An extra tracker or tag (keys, AirTag, Tile, SmartTag, extra vehicle) pinned on the Family Locator map. */
@Serializable
data class FamilyTagConfig(
    val id: String,
    val entityId: String,
    val name: String,
    val icon: String = "tag-outline",
)

/** Household-wide Family Locator settings synced via Home Assistant. */
@Serializable
data class FamilyLocatorConfig(
    val places: List<FamilyPlace> = emptyList(),
    val alerts: List<FamilyAlertRule> = emptyList(),
    val tags: List<FamilyTagConfig> = emptyList(),
    val hiddenPersonIds: List<String> = emptyList(),
    val speedingThresholdKmh: Int = 110,
    val useImperialUnits: Boolean = false,
    /** Adult-initiated temporary location pauses (`personOrTrackerId -> resumeAtEpochMs`). */
    val pausedMembers: Map<String, Long> = emptyMap(),
    /** Allow optional third-party OSRM / Nominatim map lookups (road ETA, road snapping, street names). */
    val externalMapLookupsEnabled: Boolean = true,
)

/**
 * Admin-managed per-user access control policy (synced via HA admin-only Lovelace storage).
 * Non-admin users matching [userId] only see allowed tabs, areas, and optional per-area devices.
 */
@Serializable
data class UserAccessPolicy(
    /** Home Assistant user id (`auth/current_user` `id`). */
    val userId: String,
    /** Cached display name for the admin Settings UI. */
    val displayName: String = "",
    /** Whether this restriction policy is active for this user. */
    val enabled: Boolean = true,
    /** Allowed navigation tab names (e.g. "Areas", "Calendar", "Family"). Empty = all tabs allowed. */
    val allowedTabs: List<String> = emptyList(),
    /** Allowed Home Assistant area IDs. Empty = all areas allowed. */
    val allowedAreaIds: List<String> = emptyList(),
    /** Optional per-area entity allowlist (`areaId -> allowed entityIds`). Empty/missing = all devices in that area. */
    val allowedEntitiesByArea: Map<String, List<String>> = emptyMap(),
    /** Optional admin-enforced ergonomic UI mode (`""` = device default, `"simple"`, `"senior"`). */
    val uiMode: String = "",
    /** Share-house / roommate GPS privacy: shows Home/Away only, hides street coordinates & address. */
    val hideExactGps: Boolean = false,
    /** Optional epoch ms expiration for Ephemeral Scoped Guest Passes (0 = non-expiring). */
    val expiresAtMs: Long = 0L,
)

/**
 * Optional entity mappings for specialized home integrations (Solar/Battery, EV, Pool, Appliances,
 * Weather/AQI, Security helpers). All fields default to blank so standard HA domains (rooms, lights,
 * climates, covers, media, calendars, weather, people, locks, alarms, cameras, vacuums) work out of
 * the box via auto-discovery, and any unconfigured optional card cleanly hides itself.
 */
@Serializable
data class EntityConfig(
    // Energy / Solar / Battery (optional; auto-discovered by device_class if blank)
    val pvPower: String = "",
    val pv1Power: String = "",
    val pv2Power: String = "",
    val loadPower: String = "",
    val batteryPower: String = "",
    val gridImportPower: String = "",
    val gridExportPower: String = "",
    val batterySoc: String = "",
    val batteryCapacity: String = "",
    val batterySoh: String = "",
    val batteryTemp: String = "",
    val dailyPv: String = "",
    val dailyGridImport: String = "",
    val dailyGridExport: String = "",
    val dailyBatteryCharge: String = "",
    val dailyBatteryDischarge: String = "",
    val dailyLoad: String = "",
    val forecastToday: String = "",
    val forecastRemaining: String = "",
    val forecastTomorrow: String = "",
    val forecastNow: String = "",
    val forecastCurrentHour: String = "",
    val forecastNextHour: String = "",

    // EV / Vehicle (optional; supports multiple vehicles via `evs`, with legacy single-EV fields kept for backwards compatibility)
    val evs: List<EvConfig> = emptyList(),
    val evName: String = "",
    val evPrefix: String = "",
    val evSubtitle: String = "",
    val evImageUrl: String = "",
    val evDrivingImageUrl: String = "",
    val evChargingImageUrl: String = "",
    val evTopDownImageUrl: String = "",
    val evBatteryLevel: String = "",
    val evRange: String = "",
    val evCharging: String = "",
    val evPower: String = "",
    val evCable: String = "",
    val evLocation: String = "",
    val evLock: String = "",
    val evInsideTemp: String = "",
    val evClimate: String = "",

    // Pool (optional)
    val poolHeater: String = "",
    val poolWaterTemp: String = "",
    val poolPump: String = "",
    val poolLights: String = "",
    val poolJets: String = "",
    val poolBubbles: String = "",
    val poolPh: String = "",
    val poolPhSetpoint: String = "",
    val poolOrp: String = "",
    val poolChlorinator: String = "",
    val poolVacuum: String = "",

    // Appliances (optional)
    val coffeeSwitch: String = "",
    val coffeeSteamBoiler: String = "",
    val coffeeBrewing: String = "",
    val coffeeTankEmpty: String = "",
    val coffeeBackflush: String = "",
    val coffeeTargetTemp: String = "",
    val coffeeStartBackflush: String = "",
    val coffeeTotalCoffees: String = "",
    val coffeeTotalFlushes: String = "",

    val washerSwitch: String = "",
    val washerPower: String = "",
    val washerPhase: String = "",
    val washerProgram: String = "",
    val washerRemaining: String = "",
    val washerProblem: String = "",
    val washerDoor: String = "",
    val washerStart: String = "",
    val washerPause: String = "",
    val washerStop: String = "",
    val washerStatus: String = "",

    val dryerRunning: String = "",
    val dryerPower: String = "",
    val dryerStatus: String = "",

    val dishwasherState: String = "",
    val dishwasherStatus: String = "",
    val dishwasherPower: String = "",
    val dishwasherFinishTime: String = "",
    val dishwasherActiveProgram: String = "",
    val dishwasherSelectedProgram: String = "",
    val dishwasherDoor: String = "",
    val dishwasherStop: String = "",

    // Weather / Air Quality (optional; primary weather.* entity is auto-discovered if blank)
    val weatherEntity: String = "",
    val aqiEntity: String = "",
    val pm25Entity: String = "",
    val uvEntity: String = "",

    // Security / Helpers (optional)
    val doorbellCamera: String = "",
    val doorbellTrigger: String = "",
    val doorbellSpeaker: String = "",
    val doorbellReplyScript: String = "",
    val doorbellLight: String = "",
    val doorbellQuickReplies: List<String> = emptyList(),
    val doorbellPopupEnabled: Boolean = true,
    val doorbellPopupOnPhones: Boolean = true,
    val doorbellAutoUnmuteOnAnswer: Boolean = true,
    val doorbellTwoWayTalk: Boolean = true,
    val doorbellRingSound: Boolean = true,
    val doorbellAutoDismissSec: Int = 60,
    /** #4 Optional 1-tap door/gate opener entity (`lock.*`, `cover.*`, or `switch.*`) shown during doorbell calls. */
    val doorbellOpenerEntity: String = "",
    val doorbellOpenerLabel: String = "Open Door",
    val broadcastScript: String = "",
    val parkingWatch: String = "",
    val greetingSensor: String = "",
    val vacationModeEntity: String = "",
    val rainCovers: List<String> = emptyList(),
    val preconditionClimates: List<String> = emptyList(),
    val preCoolHotTempC: Double = 30.0,
    val excludedEntities: List<String> = emptyList(),

    // Energy Tariff, Power Calibration, Saved Moods, Promises, Family Notes & Pinned Favorites (synced via SharedHomeConfig)
    val tariff: TariffConfig = TariffConfig(),
    val powerOverrides: Map<String, Double> = emptyMap(),
    val powerDependencies: Map<String, String> = emptyMap(),
    val hiddenPowerEntities: List<String> = emptyList(),
    val pinnedFavorites: List<String> = emptyList(),
    val savedScenes: List<SavedScene> = emptyList(),
    val promises: List<HousePromise> = emptyList(),
    val familyNotes: List<FamilyNote> = emptyList(),
    val roomHolds: List<RoomHold> = emptyList(),
    val climateOverrides: List<ClimateOverride> = emptyList(),
    val tariffClimate: TariffClimateConfig = TariffClimateConfig(),

    // Household Assistant (autonomy grants, home admin, wellbeing, notifications, today's plan approval)
    val autonomy: Map<String, Int> = emptyMap(),
    val maintenanceTasks: List<MaintenanceTask> = emptyList(),
    val maintenanceSeeded: Boolean = false,
    val wellbeingAreas: List<String> = emptyList(),
    val wellbeingByHour: Int = 10,
    val rhythmAlerts: Boolean = true,
    val notifyPhones: Boolean = true,
    val dayPlanApproval: DayPlanApproval = DayPlanApproval(),
    val flows: List<HouseFlow> = emptyList(),
    val circadian: CircadianConfig = CircadianConfig(),
    val vacation: VacationConfig = VacationConfig(),
    val batteryTypes: Map<String, String> = emptyMap(),
    val energyAutoJobs: List<EnergyAutoJob> = emptyList(),
    val sharedTimers: List<SharedTimer> = emptyList(),
    val familyLocator: FamilyLocatorConfig = FamilyLocatorConfig(),
    /** Alert/feed IDs acknowledged ("Got it" / X) across household devices (id -> epochMs, pruned to 48h). */
    val acknowledgedAlerts: Map<String, Long> = emptyMap(),
    /** Admin-managed per-user access policies restricting tabs, areas, and per-area devices for non-admin users. */
    val userAccessPolicies: List<UserAccessPolicy> = emptyList(),
    /** #2 Pass the Baton shared household micro-states & ADHD nudge snooze. */
    val batons: BatonConfig = BatonConfig(),
    /** #3 Pre-Flight Leaving Check & Split-Arrival settings. */
    val departureArrival: DepartureArrivalConfig = DepartureArrivalConfig(),
    /** #4 Pet Thermal & Alone-at-Home Safety Guardian settings. */
    val petGuardian: PetGuardianConfig = PetGuardianConfig(),
    /** #7 Kids' Visual Morning & Bedtime Launchpad routines. */
    val kidRoutines: List<KidRoutine> = emptyList(),
    /** #8 Renter & Apartment smart-plug safety rules & virtual thermostats. */
    val renter: RenterConfig = RenterConfig(),
    /** #9 Guest & Short-Stay Welcome Pack & stay guardrails. */
    val guestStay: GuestStayConfig = GuestStayConfig(),
    /** #10 Share-House & Granny-Flat appliance queue & sub-meter split. */
    val sharedLiving: SharedLivingConfig = SharedLivingConfig(),
    /** #3 Situational Life-Event Modes (Nap, Hosting, Sick Day, Storm Outage, Focus). */
    val lifeEventModes: LifeEventModesConfig = LifeEventModesConfig(),
    /** #4 Cross-Device Choreography (Movie Dim + Pause Pathway, Google TV Doorbell PiP). */
    val choreography: ChoreographyConfig = ChoreographyConfig(),
    /** #6 Kitchen Fridge Board (doodle sticky notes, shopping todo list, weekly meals). */
    val fridgeBoard: FridgeBoardConfig = FridgeBoardConfig(),
    /** #8 Whisper-Aware Night Mode (reduces/silences TTS & spoken confirmations during quiet hours or Nap Mode). */
    val whisperNightMode: Boolean = true,
    /** 5.1 Chameleon Veil (user-optional, OFF by default): cloaks wall tablet into frosted guest glass when owner isn't near. */
    val chameleonVeilEnabled: Boolean = false,
    /** 6.1 Horizon Sun Arc (user-optional, OFF by default): drag-arc sun handle across 2D floorplan to scrub room lighting & blinds. */
    val horizonSunArcEnabled: Boolean = false,
    /** 2.2 Attention Gravity: routes doorbell & handoff alerts to the closest active surface when room confidence is high. */
    val attentionGravityEnabled: Boolean = true,
    /** 6.2 House Pulse: subtle 4dp peripheral edge aura and tap-to-feel haptic chords. */
    val housePulseEnabled: Boolean = true,
    /** 4.3 HelioTwin: room IDs pinned for automatic glare-guard shade recommendations. */
    val glareGuardedRoomIds: Set<String> = emptySet(),
    /** Optional LAN-only synchronized audio receiver endpoint (OFF by default). */
    val audioEndpointEnabled: Boolean = false,
    /** Optional LAN auto-discovery & direct peer-to-peer tablet calls (OFF by default). */
    val lanPeerCallsEnabled: Boolean = false,
    /** #1 On-device Baby / Pet / Smoke sound monitor (OFF by default; audio never leaves device). */
    val soundMonitor: com.houseconsole.app.audio.SoundMonitorConfig = com.houseconsole.app.audio.SoundMonitorConfig(),
    /** #2 Scheduled Quiet Hours for intercom chimes and doorbell rings. */
    val quietHours: QuietHoursConfig = QuietHoursConfig(),
    /** #6 Optional HA-local voice message transcription (e.g., Wyoming Whisper STT). */
    val voiceTranscripts: com.houseconsole.app.family.VoiceTranscriptConfig = com.houseconsole.app.family.VoiceTranscriptConfig(),
    /** #8 Local-only STUN/TURN privacy setting for WebRTC / peer calls. */
    val rtcPrivacy: RtcPrivacyConfig = RtcPrivacyConfig(),
    /** #1 Recurring home maintenance log tasks. */
    val upkeepTasks: List<UpkeepTask> = emptyList(),
    /** #2 Chronological front door visits timeline. */
    val frontDoorVisits: List<FrontDoorVisit> = emptyList(),
    /** Multi-station room-presence consensus, doorway hysteresis, thermal occupancy & MQTT/HA contract. */
    val presenceConsensus: com.houseconsole.app.positioning.PresenceConsensusConfig = com.houseconsole.app.positioning.PresenceConsensusConfig(),
    /** kiosk-satellite #1/#2 Remote web admin & fleet sync. */
    val remoteAdmin: com.houseconsole.app.kiosk.RemoteAdminConfig = com.houseconsole.app.kiosk.RemoteAdminConfig(),
    /** kiosk-satellite #3 Alarms & multi-timers. */
    val homeAlarms: List<HomeAlarm> = emptyList(),
    val homeTimers: List<HomeTimer> = emptyList(),
    /** kiosk-satellite #4/#5 Native voice satellite & identity match. */
    val voiceSatellite: com.houseconsole.app.assistant.VoiceSatelliteConfig = com.houseconsole.app.assistant.VoiceSatelliteConfig(),
    val identityMatchProfiles: List<com.houseconsole.app.assistant.IdentityMatchProfile> = emptyList(),
    /** kiosk-satellite #7 Compass edge-swipe navigation. */
    val compassNav: com.houseconsole.app.ui.CompassNavConfig = com.houseconsole.app.ui.CompassNavConfig(),
    /** kiosk-satellite #8 Smart-plug battery charge limiter. */
    val batteryLimiter: com.houseconsole.app.kiosk.BatteryLimiterConfig = com.houseconsole.app.kiosk.BatteryLimiterConfig(),
    /** kiosk-satellite #9 Ambient CPU/GPU pause optimizations. */
    val ambientPerf: com.houseconsole.app.ambient.AmbientPerfConfig = com.houseconsole.app.ambient.AmbientPerfConfig(),
    /** PowerCalc-inspired virtual power profiles (dynamic wattage, standby, rollups & cost). */
    val virtualPowerProfiles: List<VirtualPowerProfile> = emptyList(),
    /** `places`-inspired reverse-geocode display, distance/direction, jitter filter & map links. */
    val places: PlacesConfig = PlacesConfig(),
    /** Paddock #3 Automatically hide tabs/modules with zero configured or discovered entities. */
    val autoHideEmptyModules: Boolean = false,
    /** Paddock #5 Preferred UI locale code ("en", "fr", "es", "de", "it", "pl", "ru", "zh", "ja"). */
    val uiLocale: String = "en",
    /** aura-domu #1 Color-coded waste / bin collection sensors. */
    val wasteBins: List<WasteBin> = emptyList(),
    /** aura-domu #2 Low-battery sensor watch alert threshold (%). */
    val lowBatteryThresholdPct: Int = 25,
    /** ha-security-panel #1–#6 Readiness exclusions, shutter toggle & Alarmo config. */
    val securityPanel: SecurityPanelConfig = SecurityPanelConfig(),
) {
    /** Returns all configured EVs (falling back to legacy single-EV fields if `evs` is empty). */
    fun resolvedEvs(): List<EvConfig> {
        if (evs.isNotEmpty()) return evs.filter { it.hasAnyMapping() }
        val legacy = EvConfig(
            name = evName,
            prefix = evPrefix,
            subtitle = evSubtitle,
            imageUrl = evImageUrl,
            drivingImageUrl = evDrivingImageUrl,
            chargingImageUrl = evChargingImageUrl,
            topDownImageUrl = evTopDownImageUrl,
            batteryLevel = evBatteryLevel,
            range = evRange,
            charging = evCharging,
            power = evPower,
            cable = evCable,
            location = evLocation,
            lock = evLock,
            insideTemp = evInsideTemp,
            climate = evClimate,
        )
        return if (legacy.hasAnyMapping()) listOf(legacy) else emptyList()
    }

    /** Strips device-local `file://` image paths & secrets before persisting household config into Home Assistant. */
    fun sanitizedForSharedSync(): EntityConfig = copy(
        evs = evs.map { it.sanitizedForSharedSync() },
        guestStay = guestStay.copy(wifiPassword = ""),
        remoteAdmin = remoteAdmin.copy(apiToken = ""),
        evImageUrl = evImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        evDrivingImageUrl = evDrivingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        evChargingImageUrl = evChargingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        evTopDownImageUrl = evTopDownImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
    )

    /** True when at least one entity mapping or household customization has been configured. */
    fun hasAnyEntityMapping(): Boolean =
        copy(
            maintenanceTasks = emptyList(),
            maintenanceSeeded = false,
            dayPlanApproval = DayPlanApproval(),
            acknowledgedAlerts = emptyMap(),
        ) != EntityConfig()

    /** Updates `evs` and keeps legacy single-EV fields mirrored to the first EV for backwards compatibility. */
    fun withEvs(list: List<EvConfig>): EntityConfig {
        val first = list.firstOrNull() ?: EvConfig()
        return copy(
            evs = list,
            evName = first.name,
            evPrefix = first.prefix,
            evSubtitle = first.subtitle,
            evImageUrl = first.imageUrl,
            evDrivingImageUrl = first.drivingImageUrl,
            evChargingImageUrl = first.chargingImageUrl,
            evTopDownImageUrl = first.topDownImageUrl,
            evBatteryLevel = first.batteryLevel,
            evRange = first.range,
            evCharging = first.charging,
            evPower = first.power,
            evCable = first.cable,
            evLocation = first.location,
            evLock = first.lock,
            evInsideTemp = first.insideTemp,
            evClimate = first.climate,
        )
    }
}

/**
 * Household-wide configuration synced through Home Assistant (`sensor.house_console_config`),
 * shared across all devices and HA user accounts in the same home. Device/account-specific
 * fields (HA URLs, auth tokens, theme, wall/kiosk mode) are intentionally excluded.
 */
@Serializable
data class SharedHomeConfig(
    val version: Int = 1,
    val updatedAt: Long = 0L,
    val homeName: String = "",
    val enable3d: Boolean = false,
    val houseLocalUrl: String = "",
    val houseRemoteUrl: String = "",
    val otaUrl: String = "",
    val entities: EntityConfig = EntityConfig(),
)

/** Runtime configuration for Home Assistant and optional entity mappings. */
@Serializable
data class AppConfig(
    val homeName: String = "",
    val haLocalUrl: String = "",
    val haRemoteUrl: String = "",
    val authMode: String = AUTH_TOKEN,
    val oauthClientId: String = "",
    val enable3d: Boolean = false,
    /** Optional per-device display override retained for shared-config compatibility. */
    val device3dOverride: Boolean? = null,
    val houseLocalUrl: String = "",
    val houseRemoteUrl: String = "",
    val otaUrl: String = "",
    /** Optional pinned Home Wi-Fi SSID for safe cleartext LAN auto-detection (`Endpoints.atHome()`). */
    val homeWifiSsid: String = "",
    val setupComplete: Boolean = false,
    val entities: EntityConfig = EntityConfig(),
    val lastSyncedConfigAt: Long = 0L,
    /** #5 Per-device ergonomic interface mode: `"standard"` | `"simple"` | `"senior"`. */
    val uiMode: String = UI_MODE_STANDARD,
    /** #6 Active home profile ID and local Multi-Home / Care-Home profiles (tokens stored in Keystore). */
    val activeHomeId: String = "primary",
    val savedHomes: List<HomeProfile> = emptyList(),
    /** Regional display overrides (`"auto"` follows HA `unit_system` / device locale). */
    val unitSystemPref: String = ResolvedUnitPrefs.PREF_AUTO,
    val clockFormatPref: String = ResolvedUnitPrefs.CLOCK_AUTO,
    val englishVariant: String = ResolvedUnitPrefs.LANG_AUTO,
    /** Palette contrast mode: `"auto"` (follows OS High Contrast) | `"standard"` (A2) | `"high"` (A2+ WCAG AA). */
    val highContrastMode: String = CONTRAST_AUTO,
    /** Opt-in privacy-preserving crash & diagnostic telemetry settings. */
    val crashTelemetryEnabled: Boolean = false,
    val crashTelemetryEndpoint: String = "",
    /** Motion (`full|reduced|still`), Dim window, and Light/Dark schedule (used when Theme is Auto). */
    val motionLevel: String = "full",
    val dimScheduleEnabled: Boolean = false, val dimStartHour: Int = 21, val dimEndHour: Int = 5,
    val themeScheduleEnabled: Boolean = false, val darkStartHour: Int = 19, val lightStartHour: Int = 7,
) {
    val hasHaUrl: Boolean get() = haLocalUrl.isNotBlank() || haRemoteUrl.isNotBlank()
    val hasHouseUrl: Boolean get() = houseLocalUrl.isNotBlank() || houseRemoteUrl.isNotBlank()
    val effectiveEnable3d: Boolean get() = device3dOverride ?: enable3d
    val hasHouseServer: Boolean get() = effectiveEnable3d && hasHouseUrl
    val haAuthBase: String get() = haRemoteUrl.ifBlank { haLocalUrl }
    val effectiveOtaUrl: String get() = otaUrl.ifBlank { houseRemoteUrl }

    fun toSharedHomeConfig(updatedAt: Long = System.currentTimeMillis()): SharedHomeConfig = SharedHomeConfig(
        version = 1,
        updatedAt = updatedAt,
        homeName = homeName,
        enable3d = enable3d,
        houseLocalUrl = houseLocalUrl,
        houseRemoteUrl = houseRemoteUrl,
        otaUrl = otaUrl,
        entities = entities.sanitizedForSharedSync(),
    )

    fun withSharedHomeConfig(shared: SharedHomeConfig): AppConfig = copy(
        homeName = shared.homeName.ifBlank { homeName },
        enable3d = shared.enable3d,
        houseLocalUrl = shared.houseLocalUrl,
        houseRemoteUrl = shared.houseRemoteUrl,
        otaUrl = shared.otaUrl,
        entities = shared.entities,
        lastSyncedConfigAt = if (shared.updatedAt > 0L) shared.updatedAt else System.currentTimeMillis(),
    )

    companion object {
        const val AUTH_TOKEN = "token"; const val AUTH_OAUTH = "oauth"
        const val UI_MODE_STANDARD = "standard"; const val UI_MODE_SIMPLE = "simple"; const val UI_MODE_SENIOR = "senior"
        const val HA_CONFIG_STORAGE_URL_PATH = "house-console-config"
        const val HA_CONFIG_ENTITY_ID = "sensor.house_console_config"
        const val HA_CONFIG_EVENT_TYPE = "house_console_config_updated"
        const val HA_INTERCOM_EVENT_TYPE = "house_console_intercom"
        const val CONTRAST_AUTO = "auto"; const val CONTRAST_STANDARD = "standard"; const val CONTRAST_HIGH = "high"

        val HA_CONFIG_YAML_SNIPPET = """
            template:
              - trigger:
                  - trigger: event
                    event_type: house_console_config_updated
                sensor:
                  - name: "House Console Config"
                    unique_id: house_console_config
                    icon: mdi:home-export-outline
                    state: "{{ trigger.event.data.updatedAt | default(now().isoformat()) }}"
                    attributes:
                      config: "{{ trigger.event.data.config }}"
        """.trimIndent()

        private val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /**
         * Wraps [SharedHomeConfig] inside a valid hidden Home Assistant Lovelace storage document
         * (`url_path = "house-console-config"`, `show_in_sidebar = false`, `require_admin = false`).
         * HA natively enforces admin-only writes (`lovelace/config/save`) while allowing all users
         * to read (`lovelace/config`) and persists it in `/config/.storage/` across restarts with zero YAML.
         */
        fun buildLovelaceConfigDoc(shared: SharedHomeConfig): JsonObject = buildJsonObject {
            put("title", "House Console Config")
            put("views", kotlinx.serialization.json.JsonArray(emptyList()))
            put("house_console_config", syncJson.encodeToJsonElement(shared))
        }

        /**
         * Recursively merges [incoming] on top of [existing], preserving any keys present in [existing]
         * that [incoming] does not define (e.g. fields introduced by a newer app version when an older
         * device updates an unrelated setting such as `dayPlanApproval` or `familyNotes`).
         */
        fun mergeJsonPreservingUnknown(existing: JsonObject, incoming: JsonObject): JsonObject = buildJsonObject {
            for ((k, v) in existing) {
                if (k !in incoming) put(k, v)
            }
            for ((k, v) in incoming) {
                val prev = existing[k]
                if (prev is JsonObject && v is JsonObject) {
                    put(k, mergeJsonPreservingUnknown(prev, v))
                } else {
                    put(k, v)
                }
            }
        }

        /** Merges a newly built Lovelace config doc onto the latest remote doc so unknown fields survive mixed-version writes. */
        fun mergeLovelaceConfigDoc(existingDoc: JsonObject?, incomingDoc: JsonObject): JsonObject =
            if (existingDoc == null) incomingDoc else mergeJsonPreservingUnknown(existingDoc, incomingDoc)

        /** Extracts [SharedHomeConfig] from the HA `lovelace/config` response document. */
        fun parseSharedFromLovelaceDoc(doc: JsonObject): SharedHomeConfig? {
            val raw = doc["house_console_config"] ?: return null
            return runCatching {
                when (raw) {
                    is JsonObject -> syncJson.decodeFromString<SharedHomeConfig>(raw.toString())
                    is JsonPrimitive -> if (raw.isString && raw.content.isNotBlank()) {
                        syncJson.decodeFromString<SharedHomeConfig>(raw.content)
                    } else null
                    else -> null
                }
            }.getOrNull()
        }

        fun parseSharedFromHaEntity(state: String, attrs: JsonObject): SharedHomeConfig? {
            val rawConfig = attrs["config"] ?: return null
            val parsed = runCatching {
                when (rawConfig) {
                    is JsonObject -> syncJson.decodeFromString<SharedHomeConfig>(rawConfig.toString())
                    is JsonPrimitive -> if (rawConfig.isString && rawConfig.content.isNotBlank()) {
                        syncJson.decodeFromString<SharedHomeConfig>(rawConfig.content)
                    } else null
                    else -> null
                }
            }.getOrNull() ?: return null
            val stateTs = state.toLongOrNull() ?: 0L
            return if (parsed.updatedAt <= 0L && stateTs > 0L) parsed.copy(updatedAt = stateTs) else parsed
        }

        fun buildHaConfigEventPayload(shared: SharedHomeConfig): JsonObject = buildJsonObject {
            put("updatedAt", shared.updatedAt)
            put("config", syncJson.encodeToJsonElement(shared))
        }

        fun normalizeUrl(raw: String, defaultHttps: Boolean = false): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isBlank()) return ""
            return if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
                trimmed
            } else {
                val isLocalHost = trimmed.startsWith("192.168.") || trimmed.startsWith("10.") ||
                    trimmed.startsWith("172.") || trimmed.startsWith("127.") ||
                    trimmed.startsWith("localhost", ignoreCase = true) ||
                    trimmed.substringBefore('/').substringBefore(':').endsWith(".local", ignoreCase = true)
                val scheme = if (defaultHttps && !isLocalHost) "https" else "http"
                "$scheme://$trimmed"
            }
        }
    }
}

class AppConfigStore(context: Context, private val secrets: Secrets) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val _config = MutableStateFlow(loadInitial(secrets))
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    val current: AppConfig get() = _config.value

    private fun loadInitial(secrets: Secrets): AppConfig {
        val raw = prefs.getString(KEY_JSON, null)
        if (!raw.isNullOrBlank()) {
            runCatching { json.decodeFromString<AppConfig>(raw) }.getOrNull()?.let { parsed ->
                val legacyWifiPass = parsed.entities.guestStay.wifiPassword.trim()
                val secretWifiPass = secrets.get(SECRET_GUEST_WIFI_PASS).orEmpty()
                val effectiveWifiPass = secretWifiPass.ifBlank { legacyWifiPass }
                if (legacyWifiPass.isNotEmpty()) {
                    if (secretWifiPass.isBlank()) secrets.put(SECRET_GUEST_WIFI_PASS, legacyWifiPass)
                    val sanitized = parsed.copy(entities = parsed.entities.copy(guestStay = parsed.entities.guestStay.copy(wifiPassword = "")))
                    persist(sanitized)
                }
                return parsed.copy(entities = parsed.entities.copy(guestStay = parsed.entities.guestStay.copy(wifiPassword = effectiveWifiPass)))
            }
        }
        // Seamless migration for local personal builds that supply BuildConfig defaults via gitignored local.properties
        val hasBuildDefaults = BuildConfig.DEFAULT_HA_LAN.isNotBlank() || BuildConfig.DEFAULT_HA_REMOTE.isNotBlank()
        if (hasBuildDefaults) {
            val hasExistingSession = secrets.get("ha-refresh") != null || secrets.get("ha-llat") != null
            val hasHouse = BuildConfig.DEFAULT_HOUSE_LAN.isNotBlank() || BuildConfig.DEFAULT_HOUSE_REMOTE.isNotBlank()
            val seeded = AppConfig(
                homeName = BuildConfig.DEFAULT_HOME_NAME,
                haLocalUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HA_LAN),
                haRemoteUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HA_REMOTE, defaultHttps = true),
                authMode = if (BuildConfig.DEFAULT_CLIENT_ID.isNotBlank()) AppConfig.AUTH_OAUTH else AppConfig.AUTH_TOKEN,
                oauthClientId = BuildConfig.DEFAULT_CLIENT_ID.trim(),
                enable3d = hasHouse,
                houseLocalUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HOUSE_LAN),
                houseRemoteUrl = AppConfig.normalizeUrl(BuildConfig.DEFAULT_HOUSE_REMOTE, defaultHttps = true),
                setupComplete = hasExistingSession,
            )
            if (hasExistingSession) persist(seeded)
            return seeded
        }
        return AppConfig()
    }

    fun save(updated: AppConfig) {
        val wifiPass = updated.entities.guestStay.wifiPassword.trim()
        if (wifiPass.isNotEmpty()) secrets.put(SECRET_GUEST_WIFI_PASS, wifiPass) else secrets.delete(SECRET_GUEST_WIFI_PASS)
        val clean = updated.copy(
            homeName = updated.homeName.trim(),
            haLocalUrl = AppConfig.normalizeUrl(updated.haLocalUrl),
            haRemoteUrl = AppConfig.normalizeUrl(updated.haRemoteUrl, defaultHttps = true),
            oauthClientId = updated.oauthClientId.trim(),
            houseLocalUrl = AppConfig.normalizeUrl(updated.houseLocalUrl),
            houseRemoteUrl = AppConfig.normalizeUrl(updated.houseRemoteUrl, defaultHttps = true),
            otaUrl = AppConfig.normalizeUrl(updated.otaUrl, defaultHttps = true),
        )
        persist(clean.copy(entities = clean.entities.copy(guestStay = clean.entities.guestStay.copy(wifiPassword = ""))))
        _config.value = clean
        Endpoints.reset()
    }

    /** Wipes synced household entity mappings, secrets, and access policies when signing out. */
    fun clearHouseholdDataOnSignOut() {
        secrets.delete(SECRET_GUEST_WIFI_PASS)
        val cur = _config.value
        val wiped = cur.copy(
            entities = EntityConfig(),
            lastSyncedConfigAt = 0L,
        )
        persist(wiped)
        _config.value = wiped
        Endpoints.reset()
    }

    fun update(transform: (AppConfig) -> AppConfig) = save(transform(_config.value))

    fun exportJson(): String = json.encodeToString(
        _config.value.copy(entities = _config.value.entities.sanitizedForSharedSync()),
    )

    fun importJson(raw: String): Result<AppConfig> = runCatching {
        val parsed = json.decodeFromString<AppConfig>(raw)
        save(parsed.copy(setupComplete = _config.value.setupComplete || parsed.setupComplete))
        _config.value
    }

    /**
     * Applies a household config pulled from Home Assistant (`house-console-config` storage).
     * Returns true if the local config was updated; false if it was already up to date.
     */
    fun applySharedConfig(shared: SharedHomeConfig, force: Boolean = false): Boolean {
        val cur = _config.value
        val localEmpty = !cur.entities.hasAnyEntityMapping() && shared.entities.hasAnyEntityMapping()
        if (!force && !localEmpty) {
            // Use strict `<` so app upgrades that add newly recognized fields still hydrate
            // when `shared.updatedAt == cur.lastSyncedConfigAt` (unchanged configs short-circuit below).
            if (shared.updatedAt > 0L && shared.updatedAt < cur.lastSyncedConfigAt) return false
            if (shared.updatedAt <= 0L && cur.lastSyncedConfigAt > 0L) return false
        }
        val merged = cur.withSharedHomeConfig(shared)
        if (merged == cur) return false
        save(merged)
        return true
    }

    fun markConfigSynced(updatedAt: Long) {
        if (updatedAt > _config.value.lastSyncedConfigAt) {
            save(_config.value.copy(lastSyncedConfigAt = updatedAt))
        }
    }

    private fun persist(cfg: AppConfig) {
        prefs.edit().putString(KEY_JSON, json.encodeToString(cfg)).apply()
    }

    private companion object {
        const val PREFS = "app_config"
        const val KEY_JSON = "config_json"
        const val SECRET_GUEST_WIFI_PASS = "guest-stay-wifi-password"
    }
}

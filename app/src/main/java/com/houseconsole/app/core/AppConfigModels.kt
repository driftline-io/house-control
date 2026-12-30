package com.houseconsole.app.core

import kotlinx.serialization.Serializable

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
    val garage: com.houseconsole.core.ha.EvGarageMeta? = null,
) {
    fun hasAnyMapping(): Boolean =
        name.isNotBlank() || prefix.isNotBlank() || subtitle.isNotBlank() ||
            imageUrl.isNotBlank() || drivingImageUrl.isNotBlank() || chargingImageUrl.isNotBlank() ||
            topDownImageUrl.isNotBlank() || batteryLevel.isNotBlank() || range.isNotBlank() ||
            charging.isNotBlank() || power.isNotBlank() || cable.isNotBlank() || location.isNotBlank() ||
            lock.isNotBlank() || insideTemp.isNotBlank() || climate.isNotBlank() ||
            garage?.manualOnly == true

    /** Strips device-local `file://` paths so only Home Assistant / remote URLs sync across devices. */
    fun sanitizedForSharedSync(): EvConfig = copy(
        imageUrl = imageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        drivingImageUrl = drivingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        chargingImageUrl = chargingImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
        topDownImageUrl = topDownImageUrl.takeUnless { it.trim().startsWith("file://", ignoreCase = true) }.orEmpty(),
    )
}


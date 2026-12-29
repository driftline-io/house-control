package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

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
    val externalMapLookupsEnabled: Boolean = false,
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
    /** Policy schema version (`1` = legacy 15-tab keys, `2` = 7-Space + explicit [allowedSubViews]). */
    val schemaVersion: Int = 1,
    /** Granular sub-view capability tags (e.g. `lights`, `covers`, `network`, `security`, `cars`). */
    val allowedSubViews: List<String> = emptyList(),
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
    /** Optional LAN or HTTPS Frigate NVR base URL (e.g. `http://192.168.1.25:5000`). */
    val frigateUrl: String = "",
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
    /** 6.2 House Pulse: subtle 4dp peripheral edge aura and tap-to-feel haptic chords. */
    val housePulseEnabled: Boolean = true,
    /** Optional LAN-only synchronized audio receiver endpoint (OFF by default). */
    val audioEndpointEnabled: Boolean = false,
    /** Optional LAN auto-discovery & direct peer-to-peer tablet calls (OFF by default). */
    val lanPeerCallsEnabled: Boolean = false,
    /** #2 Scheduled Quiet Hours for intercom chimes and doorbell rings. */
    val quietHours: QuietHoursConfig = QuietHoursConfig(),
    /** #8 Local-only STUN/TURN privacy setting for WebRTC / peer calls. */
    val rtcPrivacy: RtcPrivacyConfig = RtcPrivacyConfig(),
    /** #1 Recurring home maintenance log tasks. */
    val upkeepTasks: List<UpkeepTask> = emptyList(),
    /** #2 Chronological front door visits timeline. */
    val frontDoorVisits: List<FrontDoorVisit> = emptyList(),
    /** Alarms & multi-timers. */
    val homeAlarms: List<HomeAlarm> = emptyList(),
    val homeTimers: List<HomeTimer> = emptyList(),
    /** Native voice assist presets & acknowledgment cues. */
    val voiceSatellite: com.houseconsole.app.assistant.VoiceSatelliteConfig = com.houseconsole.app.assistant.VoiceSatelliteConfig(),
    /** Virtual power profiles (dynamic wattage, standby, rollups & cost). */
    val virtualPowerProfiles: List<VirtualPowerProfile> = emptyList(),
    /** Automatically hide tabs/modules with zero configured or discovered entities. */
    val autoHideEmptyModules: Boolean = false,
    /** Color-coded waste / bin collection sensors. */
    val wasteBins: List<WasteBin> = emptyList(),
    /** Low-battery sensor watch alert threshold (%). */
    val lowBatteryThresholdPct: Int = 25,
    /** Security readiness exclusions, shutter toggle & alarm configuration. */
    val securityPanel: SecurityPanelConfig = SecurityPanelConfig(),
    /** Recurring lighting schedules with smooth gamma fades & rescue. */
    val lightSchedules: List<com.houseconsole.core.ha.LightScheduleRule> = emptyList(),
    /** Per-phase fuse headroom, dynamic spot pricing, safe meter & gas ledger. */
    val energyWatch: EnergyWatchConfig = EnergyWatchConfig(),
    /** Whole-home BLE occupancy fusion, carry priority & Follow-Me audio handoff. */
    val presenceFusion: PresenceFusionConfig = PresenceFusionConfig(),
    /** TV room bundles, fixture roles, music mood sync & local WLED IPs. */
    val tvRooms: com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomsState = com.houseconsole.core.ha.CoreTvAndMediaControl.TvRoomsState(),
    val fixtureRoles: Map<String, String> = emptyMap(),
    val musicMoodSyncAreaIds: List<String> = emptyList(),
    val wledControllers: List<String> = emptyList(),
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
        presenceFusion = presenceFusion.sanitizedForSharedSync(),
        wledControllers = wledControllers.filter { com.houseconsole.core.ha.CoreWledAndAudioDsp.isStrictPrivateIpv4(it) },
        frigateUrl = frigateUrl.trim().let { u ->
            val norm = com.houseconsole.core.ha.HaUrlPolicy.normalizeUrl(u, defaultHttps = false)
            if (norm.startsWith("https://", ignoreCase = true) || com.houseconsole.core.ha.HaUrlPolicy.isLocalAddress(norm)) norm else ""
        },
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
    val device3dOverride: Boolean? = null,
    val houseLocalUrl: String = "",
    val houseRemoteUrl: String = "",
    val otaUrl: String = "",
    val homeWifiSsid: String = "",
    val setupComplete: Boolean = false,
    val entities: EntityConfig = EntityConfig(),
    val lastSyncedConfigAt: Long = 0L,
    val uiMode: String = UI_MODE_STANDARD,
    val activeHomeId: String = "primary",
    val savedHomes: List<HomeProfile> = emptyList(),
    val unitSystemPref: String = ResolvedUnitPrefs.PREF_AUTO,
    val clockFormatPref: String = ResolvedUnitPrefs.CLOCK_AUTO,
    val englishVariant: String = ResolvedUnitPrefs.LANG_AUTO,
    val highContrastMode: String = CONTRAST_AUTO,
    val crashTelemetryEnabled: Boolean = false,
    val crashTelemetryEndpoint: String = "",
    /** Motion (`full|reduced|still`), Dim window, and Light/Dark schedule (used when Theme is Auto). */
    val motionLevel: String = "full",
    val dimScheduleEnabled: Boolean = false, val dimStartHour: Int = 21, val dimEndHour: Int = 5,
    val themeScheduleEnabled: Boolean = false, val darkStartHour: Int = 19, val lightStartHour: Int = 7,
    val preferHaBrain: Boolean = true,
    /** Opt-in screen-share / screenshot privacy mode masking MACs, BSSIDs, LAN IPs & GPS coords on this device. */
    val redactHardwareIds: Boolean = false,
    /** Unified developer-tools gate (diagnostic benchmarks, debug actions, local MCP & raw entity inspection). */
    val showDeveloperTools: Boolean = false,
    /** Optional direct Music Assistant integration & retro media skins / Party Mode Jukebox. */
    val musicAssistantEnabled: Boolean = false,
    val musicAssistantUrl: String = "",
    val partyJukeboxEnabled: Boolean = true,
    /** `"modern"` or `"retro_shelf"` (opt-in CD spines / tape deck / valve radio skins). */
    val mediaDisplaySkin: String = "modern",
    /** Opt-in multi-model & 40-member Open-Meteo weather ensemble confidence fetch. */
    val weatherEnsembleEnabled: Boolean = false,
    /** `"glance"` (calm summaries) or `"tuning"` (charts, journals, priority arrows). */
    val densityMode: String = DENSITY_GLANCE,
    /** Opt-in 2 ms damped impulse micro-acoustics on rotary dial/blind detents (muted in Quiet Hours). */
    val tactileMicroAcoustics: Boolean = false,
    /** Subtle sun-azimuth + room-Kelvin surface rim highlight on cards (static in STILL). */
    val ambientOpticsEnabled: Boolean = true,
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
        entities = shared.entities.copy(climateOverrides = ClimateOverrideScheduler.mergeActiveOverrides(entities.climateOverrides, shared.entities.climateOverrides)),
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
        const val DENSITY_GLANCE = "glance"; const val DENSITY_TUNING = "tuning"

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

        fun normalizeUrl(raw: String, defaultHttps: Boolean = false): String =
            com.houseconsole.core.ha.HaUrlPolicy.normalizeUrl(raw, defaultHttps)
    }
}

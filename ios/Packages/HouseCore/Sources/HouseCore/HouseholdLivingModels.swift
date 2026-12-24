import Foundation

// MARK: - #2 Pass the Baton (Shared Auto-Resetting Household Micro-States)

public struct HouseholdBaton: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var icon: String
    public var kind: String // "pet_feed" | "dishwasher" | "meds" | "bins" | "plants" | "custom"
    public var resetSchedule: String // "daily" | "twice_daily" | "weekly" | "manual"
    public var resetHour: Int
    public var secondResetHour: Int
    public var weekday: Int // 1..7 ISO Mon..Sun
    public var doneAtMs: Int64
    public var doneBy: String
    public var statusNote: String
    public var autoSensorEntityId: String
    public var autoTriggerState: String
    public var nudgeAfterHour: Int
    public var escalateSpeaker: Bool

    public init(
        id: String,
        title: String,
        icon: String = "check-circle-outline",
        kind: String = "custom",
        resetSchedule: String = "daily",
        resetHour: Int = 5,
        secondResetHour: Int = 16,
        weekday: Int = 0,
        doneAtMs: Int64 = 0,
        doneBy: String = "",
        statusNote: String = "",
        autoSensorEntityId: String = "",
        autoTriggerState: String = "",
        nudgeAfterHour: Int = 0,
        escalateSpeaker: Bool = false
    ) {
        self.id = id
        self.title = title
        self.icon = icon
        self.kind = kind
        self.resetSchedule = resetSchedule
        self.resetHour = resetHour
        self.secondResetHour = secondResetHour
        self.weekday = weekday
        self.doneAtMs = doneAtMs
        self.doneBy = doneBy
        self.statusNote = statusNote
        self.autoSensorEntityId = autoSensorEntityId
        self.autoTriggerState = autoTriggerState
        self.nudgeAfterHour = nudgeAfterHour
        self.escalateSpeaker = escalateSpeaker
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "check-circle-outline"
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "custom"
        resetSchedule = try c.decodeIfPresent(String.self, forKey: .resetSchedule) ?? "daily"
        resetHour = try c.decodeIfPresent(Int.self, forKey: .resetHour) ?? 5
        secondResetHour = try c.decodeIfPresent(Int.self, forKey: .secondResetHour) ?? 16
        weekday = try c.decodeIfPresent(Int.self, forKey: .weekday) ?? 0
        doneAtMs = try c.decodeIfPresent(Int64.self, forKey: .doneAtMs) ?? 0
        doneBy = try c.decodeIfPresent(String.self, forKey: .doneBy) ?? ""
        statusNote = try c.decodeIfPresent(String.self, forKey: .statusNote) ?? ""
        autoSensorEntityId = try c.decodeIfPresent(String.self, forKey: .autoSensorEntityId) ?? ""
        autoTriggerState = try c.decodeIfPresent(String.self, forKey: .autoTriggerState) ?? ""
        nudgeAfterHour = try c.decodeIfPresent(Int.self, forKey: .nudgeAfterHour) ?? 0
        escalateSpeaker = try c.decodeIfPresent(Bool.self, forKey: .escalateSpeaker) ?? false
    }
}

public struct BatonConfig: Codable, Equatable, Hashable, Sendable {
    public var batons: [HouseholdBaton]
    public var nudgesSnoozedUntilMs: Int64

    public init(batons: [HouseholdBaton] = [], nudgesSnoozedUntilMs: Int64 = 0) {
        self.batons = batons
        self.nudgesSnoozedUntilMs = nudgesSnoozedUntilMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        batons = try c.decodeIfPresent([HouseholdBaton].self, forKey: .batons) ?? []
        nudgesSnoozedUntilMs = try c.decodeIfPresent(Int64.self, forKey: .nudgesSnoozedUntilMs) ?? 0
    }
}

// MARK: - #3 Pre-Flight Leaving Check & Split-Arrival Choreography

public struct DepartureArrivalConfig: Codable, Equatable, Hashable, Sendable {
    public var checkOpenDoors: Bool
    public var checkSafetyPlugs: Bool
    public var checkActiveClimate: Bool
    public var checkRainForecast: Bool
    public var checkEvRange: Bool
    public var minEvRangeKm: Int
    public var lateArrivalStartHour: Int
    public var lateArrivalEndHour: Int
    public var pathwayLightIds: [String]
    public var welcomeLightIds: [String]
    public var autoLatePathway: Bool

    public init(
        checkOpenDoors: Bool = true,
        checkSafetyPlugs: Bool = true,
        checkActiveClimate: Bool = true,
        checkRainForecast: Bool = true,
        checkEvRange: Bool = true,
        minEvRangeKm: Int = 80,
        lateArrivalStartHour: Int = 22,
        lateArrivalEndHour: Int = 6,
        pathwayLightIds: [String] = [],
        welcomeLightIds: [String] = [],
        autoLatePathway: Bool = false
    ) {
        self.checkOpenDoors = checkOpenDoors
        self.checkSafetyPlugs = checkSafetyPlugs
        self.checkActiveClimate = checkActiveClimate
        self.checkRainForecast = checkRainForecast
        self.checkEvRange = checkEvRange
        self.minEvRangeKm = minEvRangeKm
        self.lateArrivalStartHour = lateArrivalStartHour
        self.lateArrivalEndHour = lateArrivalEndHour
        self.pathwayLightIds = pathwayLightIds
        self.welcomeLightIds = welcomeLightIds
        self.autoLatePathway = autoLatePathway
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        checkOpenDoors = try c.decodeIfPresent(Bool.self, forKey: .checkOpenDoors) ?? true
        checkSafetyPlugs = try c.decodeIfPresent(Bool.self, forKey: .checkSafetyPlugs) ?? true
        checkActiveClimate = try c.decodeIfPresent(Bool.self, forKey: .checkActiveClimate) ?? true
        checkRainForecast = try c.decodeIfPresent(Bool.self, forKey: .checkRainForecast) ?? true
        checkEvRange = try c.decodeIfPresent(Bool.self, forKey: .checkEvRange) ?? true
        minEvRangeKm = try c.decodeIfPresent(Int.self, forKey: .minEvRangeKm) ?? 80
        lateArrivalStartHour = try c.decodeIfPresent(Int.self, forKey: .lateArrivalStartHour) ?? 22
        lateArrivalEndHour = try c.decodeIfPresent(Int.self, forKey: .lateArrivalEndHour) ?? 6
        pathwayLightIds = try c.decodeIfPresent([String].self, forKey: .pathwayLightIds) ?? []
        welcomeLightIds = try c.decodeIfPresent([String].self, forKey: .welcomeLightIds) ?? []
        autoLatePathway = try c.decodeIfPresent(Bool.self, forKey: .autoLatePathway) ?? false
    }
}

// MARK: - #4 Pet Thermal & Alone-at-Home Safety Guardian

public struct PetGuardianConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var petNames: String
    public var autoArmWhenAway: Bool
    public var manualArmed: Bool
    public var minSafeTempC: Double
    public var maxSafeTempC: Double
    public var autoRecoverClimate: Bool
    public var recoveryCoolTargetC: Double
    public var recoveryHeatTargetC: Double
    public var sunsetLightEntityId: String
    public var petCameraId: String
    public var petAreaId: String

    public init(
        enabled: Bool = false,
        petNames: String = "Pets",
        autoArmWhenAway: Bool = true,
        manualArmed: Bool = false,
        minSafeTempC: Double = 14.0,
        maxSafeTempC: Double = 28.0,
        autoRecoverClimate: Bool = false,
        recoveryCoolTargetC: Double = 24.0,
        recoveryHeatTargetC: Double = 19.0,
        sunsetLightEntityId: String = "",
        petCameraId: String = "",
        petAreaId: String = ""
    ) {
        self.enabled = enabled
        self.petNames = petNames
        self.autoArmWhenAway = autoArmWhenAway
        self.manualArmed = manualArmed
        self.minSafeTempC = minSafeTempC
        self.maxSafeTempC = maxSafeTempC
        self.autoRecoverClimate = autoRecoverClimate
        self.recoveryCoolTargetC = recoveryCoolTargetC
        self.recoveryHeatTargetC = recoveryHeatTargetC
        self.sunsetLightEntityId = sunsetLightEntityId
        self.petCameraId = petCameraId
        self.petAreaId = petAreaId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        petNames = try c.decodeIfPresent(String.self, forKey: .petNames) ?? "Pets"
        autoArmWhenAway = try c.decodeIfPresent(Bool.self, forKey: .autoArmWhenAway) ?? true
        manualArmed = try c.decodeIfPresent(Bool.self, forKey: .manualArmed) ?? false
        minSafeTempC = try c.decodeIfPresent(Double.self, forKey: .minSafeTempC) ?? 14.0
        maxSafeTempC = try c.decodeIfPresent(Double.self, forKey: .maxSafeTempC) ?? 28.0
        autoRecoverClimate = try c.decodeIfPresent(Bool.self, forKey: .autoRecoverClimate) ?? false
        recoveryCoolTargetC = try c.decodeIfPresent(Double.self, forKey: .recoveryCoolTargetC) ?? 24.0
        recoveryHeatTargetC = try c.decodeIfPresent(Double.self, forKey: .recoveryHeatTargetC) ?? 19.0
        sunsetLightEntityId = try c.decodeIfPresent(String.self, forKey: .sunsetLightEntityId) ?? ""
        petCameraId = try c.decodeIfPresent(String.self, forKey: .petCameraId) ?? ""
        petAreaId = try c.decodeIfPresent(String.self, forKey: .petAreaId) ?? ""
    }
}

// MARK: - #6 Multi-Home Switcher & Passive Care-Home Profile

public struct HomeProfile: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var role: String // "primary" | "holiday" | "care" | "rental" | "studio"
    public var haLocalUrl: String
    public var haRemoteUrl: String
    public var authMode: String
    public var oauthClientId: String
    public var houseLocalUrl: String
    public var houseRemoteUrl: String
    public var careActivityKeywords: [String]
    public var careExpectedByHour: Int
    public var careTempEntityId: String

    public init(
        id: String,
        name: String,
        role: String = "primary",
        haLocalUrl: String = "",
        haRemoteUrl: String = "",
        authMode: String = "token",
        oauthClientId: String = "",
        houseLocalUrl: String = "",
        houseRemoteUrl: String = "",
        careActivityKeywords: [String] = ["kitchen", "kettle", "fridge", "living", "hall", "motion"],
        careExpectedByHour: Int = 10,
        careTempEntityId: String = ""
    ) {
        self.id = id
        self.name = name
        self.role = role
        self.haLocalUrl = haLocalUrl
        self.haRemoteUrl = haRemoteUrl
        self.authMode = authMode
        self.oauthClientId = oauthClientId
        self.houseLocalUrl = houseLocalUrl
        self.houseRemoteUrl = houseRemoteUrl
        self.careActivityKeywords = careActivityKeywords
        self.careExpectedByHour = careExpectedByHour
        self.careTempEntityId = careTempEntityId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        role = try c.decodeIfPresent(String.self, forKey: .role) ?? "primary"
        haLocalUrl = try c.decodeIfPresent(String.self, forKey: .haLocalUrl) ?? ""
        haRemoteUrl = try c.decodeIfPresent(String.self, forKey: .haRemoteUrl) ?? ""
        authMode = try c.decodeIfPresent(String.self, forKey: .authMode) ?? "token"
        oauthClientId = try c.decodeIfPresent(String.self, forKey: .oauthClientId) ?? ""
        houseLocalUrl = try c.decodeIfPresent(String.self, forKey: .houseLocalUrl) ?? ""
        houseRemoteUrl = try c.decodeIfPresent(String.self, forKey: .houseRemoteUrl) ?? ""
        careActivityKeywords = try c.decodeIfPresent([String].self, forKey: .careActivityKeywords) ?? ["kitchen", "kettle", "fridge", "living", "hall", "motion"]
        careExpectedByHour = try c.decodeIfPresent(Int.self, forKey: .careExpectedByHour) ?? 10
        careTempEntityId = try c.decodeIfPresent(String.self, forKey: .careTempEntityId) ?? ""
    }
}

// MARK: - #7 Kids' Visual Morning & Bedtime Launchpad

public struct KidRoutineStep: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var icon: String
    public var autoEntityId: String
    public var autoTargetState: String
    public var doneDateIso: String

    public init(
        id: String,
        title: String,
        icon: String = "check",
        autoEntityId: String = "",
        autoTargetState: String = "off",
        doneDateIso: String = ""
    ) {
        self.id = id
        self.title = title
        self.icon = icon
        self.autoEntityId = autoEntityId
        self.autoTargetState = autoTargetState
        self.doneDateIso = doneDateIso
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "check"
        autoEntityId = try c.decodeIfPresent(String.self, forKey: .autoEntityId) ?? ""
        autoTargetState = try c.decodeIfPresent(String.self, forKey: .autoTargetState) ?? "off"
        doneDateIso = try c.decodeIfPresent(String.self, forKey: .doneDateIso) ?? ""
    }
}

public struct KidRoutine: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var kind: String // "morning" | "bedtime"
    public var enabled: Bool
    public var windowStartHhMm: String
    public var targetTimeHhMm: String
    public var weekdays: [Int]
    public var assignedUserIds: [String]
    public var steps: [KidRoutineStep]
    public var rewardTitle: String
    public var rewardEntityId: String
    public var streakDays: Int
    public var lastCompletedDateIso: String

    public init(
        id: String,
        name: String = "Morning Launch",
        kind: String = "morning",
        enabled: Bool = true,
        windowStartHhMm: String = "06:45",
        targetTimeHhMm: String = "08:15",
        weekdays: [Int] = [1, 2, 3, 4, 5],
        assignedUserIds: [String] = [],
        steps: [KidRoutineStep] = [],
        rewardTitle: String = "",
        rewardEntityId: String = "",
        streakDays: Int = 0,
        lastCompletedDateIso: String = ""
    ) {
        self.id = id
        self.name = name
        self.kind = kind
        self.enabled = enabled
        self.windowStartHhMm = windowStartHhMm
        self.targetTimeHhMm = targetTimeHhMm
        self.weekdays = weekdays
        self.assignedUserIds = assignedUserIds
        self.steps = steps
        self.rewardTitle = rewardTitle
        self.rewardEntityId = rewardEntityId
        self.streakDays = streakDays
        self.lastCompletedDateIso = lastCompletedDateIso
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? "Morning Launch"
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "morning"
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        windowStartHhMm = try c.decodeIfPresent(String.self, forKey: .windowStartHhMm) ?? "06:45"
        targetTimeHhMm = try c.decodeIfPresent(String.self, forKey: .targetTimeHhMm) ?? "08:15"
        weekdays = try c.decodeIfPresent([Int].self, forKey: .weekdays) ?? [1, 2, 3, 4, 5]
        assignedUserIds = try c.decodeIfPresent([String].self, forKey: .assignedUserIds) ?? []
        steps = try c.decodeIfPresent([KidRoutineStep].self, forKey: .steps) ?? []
        rewardTitle = try c.decodeIfPresent(String.self, forKey: .rewardTitle) ?? ""
        rewardEntityId = try c.decodeIfPresent(String.self, forKey: .rewardEntityId) ?? ""
        streakDays = try c.decodeIfPresent(Int.self, forKey: .streakDays) ?? 0
        lastCompletedDateIso = try c.decodeIfPresent(String.self, forKey: .lastCompletedDateIso) ?? ""
    }
}

// MARK: - #8 Renter & Apartment Mode (Safety Plugs + Virtual Thermostats)

public struct SafetyPlugRule: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String { entityId }
    public var entityId: String
    public var label: String
    public var kind: String // "heater" | "iron" | "hair_tool" | "dehumidifier" | "other"
    public var maxMinutesOn: Int
    public var shutoffWhenAway: Bool
    public var powerThresholdW: Double
    public var autoShutoff: Bool

    public init(
        entityId: String,
        label: String = "",
        kind: String = "heater",
        maxMinutesOn: Int = 60,
        shutoffWhenAway: Bool = true,
        powerThresholdW: Double = 15.0,
        autoShutoff: Bool = false
    ) {
        self.entityId = entityId
        self.label = label
        self.kind = kind
        self.maxMinutesOn = maxMinutesOn
        self.shutoffWhenAway = shutoffWhenAway
        self.powerThresholdW = powerThresholdW
        self.autoShutoff = autoShutoff
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        entityId = try c.decode(String.self, forKey: .entityId)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "heater"
        maxMinutesOn = try c.decodeIfPresent(Int.self, forKey: .maxMinutesOn) ?? 60
        shutoffWhenAway = try c.decodeIfPresent(Bool.self, forKey: .shutoffWhenAway) ?? true
        powerThresholdW = try c.decodeIfPresent(Double.self, forKey: .powerThresholdW) ?? 15.0
        autoShutoff = try c.decodeIfPresent(Bool.self, forKey: .autoShutoff) ?? false
    }
}

public struct VirtualThermostatConfig: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var areaId: String
    public var switchEntityId: String
    public var tempSensorEntityId: String
    public var mode: String // "heat" | "cool"
    public var targetTempC: Double
    public var hysteresisC: Double
    public var enabled: Bool

    public init(
        id: String,
        name: String,
        areaId: String = "",
        switchEntityId: String,
        tempSensorEntityId: String,
        mode: String = "heat",
        targetTempC: Double = 21.0,
        hysteresisC: Double = 0.5,
        enabled: Bool = true
    ) {
        self.id = id
        self.name = name
        self.areaId = areaId
        self.switchEntityId = switchEntityId
        self.tempSensorEntityId = tempSensorEntityId
        self.mode = mode
        self.targetTempC = targetTempC
        self.hysteresisC = hysteresisC
        self.enabled = enabled
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        areaId = try c.decodeIfPresent(String.self, forKey: .areaId) ?? ""
        switchEntityId = try c.decode(String.self, forKey: .switchEntityId)
        tempSensorEntityId = try c.decode(String.self, forKey: .tempSensorEntityId)
        mode = try c.decodeIfPresent(String.self, forKey: .mode) ?? "heat"
        targetTempC = try c.decodeIfPresent(Double.self, forKey: .targetTempC) ?? 21.0
        hysteresisC = try c.decodeIfPresent(Double.self, forKey: .hysteresisC) ?? 0.5
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
    }
}

public struct RenterConfig: Codable, Equatable, Hashable, Sendable {
    public var safetyPlugs: [SafetyPlugRule]
    public var virtualThermostats: [VirtualThermostatConfig]
    public var showPlugCosts: Bool

    public init(
        safetyPlugs: [SafetyPlugRule] = [],
        virtualThermostats: [VirtualThermostatConfig] = [],
        showPlugCosts: Bool = true
    ) {
        self.safetyPlugs = safetyPlugs
        self.virtualThermostats = virtualThermostats
        self.showPlugCosts = showPlugCosts
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        safetyPlugs = try c.decodeIfPresent([SafetyPlugRule].self, forKey: .safetyPlugs) ?? []
        virtualThermostats = try c.decodeIfPresent([VirtualThermostatConfig].self, forKey: .virtualThermostats) ?? []
        showPlugCosts = try c.decodeIfPresent(Bool.self, forKey: .showPlugCosts) ?? true
    }
}

// MARK: - #9 Guest & Short-Stay Welcome Pack + Auto-Expiring Stay Guardrails

public struct HouseGuideItem: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var icon: String
    public var body: String
    public var areaId: String

    public init(
        id: String,
        title: String,
        icon: String = "information-outline",
        body: String,
        areaId: String = ""
    ) {
        self.id = id
        self.title = title
        self.icon = icon
        self.body = body
        self.areaId = areaId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "information-outline"
        body = try c.decodeIfPresent(String.self, forKey: .body) ?? ""
        areaId = try c.decodeIfPresent(String.self, forKey: .areaId) ?? ""
    }
}

public struct GuestStayConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var guestName: String
    public var checkoutAtMs: Int64
    public var wifiSsid: String
    public var wifiPassword: String
    public var emergencyContacts: String
    public var checkoutChecklist: [String]
    public var guideItems: [HouseGuideItem]
    public var climateMinC: Double
    public var climateMaxC: Double
    public var suppressAwayAutomations: Bool

    public init(
        enabled: Bool = false,
        guestName: String = "",
        checkoutAtMs: Int64 = 0,
        wifiSsid: String = "",
        wifiPassword: String = "",
        emergencyContacts: String = "",
        checkoutChecklist: [String] = [],
        guideItems: [HouseGuideItem] = [],
        climateMinC: Double = 19.0,
        climateMaxC: Double = 25.0,
        suppressAwayAutomations: Bool = true
    ) {
        self.enabled = enabled
        self.guestName = guestName
        self.checkoutAtMs = checkoutAtMs
        self.wifiSsid = wifiSsid
        self.wifiPassword = wifiPassword
        self.emergencyContacts = emergencyContacts
        self.checkoutChecklist = checkoutChecklist
        self.guideItems = guideItems
        self.climateMinC = climateMinC
        self.climateMaxC = climateMaxC
        self.suppressAwayAutomations = suppressAwayAutomations
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        guestName = try c.decodeIfPresent(String.self, forKey: .guestName) ?? ""
        checkoutAtMs = try c.decodeIfPresent(Int64.self, forKey: .checkoutAtMs) ?? 0
        wifiSsid = try c.decodeIfPresent(String.self, forKey: .wifiSsid) ?? ""
        wifiPassword = try c.decodeIfPresent(String.self, forKey: .wifiPassword) ?? ""
        emergencyContacts = try c.decodeIfPresent(String.self, forKey: .emergencyContacts) ?? ""
        checkoutChecklist = try c.decodeIfPresent([String].self, forKey: .checkoutChecklist) ?? []
        guideItems = try c.decodeIfPresent([HouseGuideItem].self, forKey: .guideItems) ?? []
        climateMinC = try c.decodeIfPresent(Double.self, forKey: .climateMinC) ?? 19.0
        climateMaxC = try c.decodeIfPresent(Double.self, forKey: .climateMaxC) ?? 25.0
        suppressAwayAutomations = try c.decodeIfPresent(Bool.self, forKey: .suppressAwayAutomations) ?? true
    }
}

// MARK: - #10 Share-House & Granny-Flat Privacy, Laundry Queue & Sub-Meters

public struct ApplianceClaim: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String { entityId }
    public var entityId: String
    public var applianceName: String
    public var claimedBy: String
    public var claimedAtMs: Int64
    public var nextInQueue: String
    public var nudgedAtMs: Int64

    public init(
        entityId: String,
        applianceName: String = "",
        claimedBy: String = "",
        claimedAtMs: Int64 = 0,
        nextInQueue: String = "",
        nudgedAtMs: Int64 = 0
    ) {
        self.entityId = entityId
        self.applianceName = applianceName
        self.claimedBy = claimedBy
        self.claimedAtMs = claimedAtMs
        self.nextInQueue = nextInQueue
        self.nudgedAtMs = nudgedAtMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        entityId = try c.decode(String.self, forKey: .entityId)
        applianceName = try c.decodeIfPresent(String.self, forKey: .applianceName) ?? ""
        claimedBy = try c.decodeIfPresent(String.self, forKey: .claimedBy) ?? ""
        claimedAtMs = try c.decodeIfPresent(Int64.self, forKey: .claimedAtMs) ?? 0
        nextInQueue = try c.decodeIfPresent(String.self, forKey: .nextInQueue) ?? ""
        nudgedAtMs = try c.decodeIfPresent(Int64.self, forKey: .nudgedAtMs) ?? 0
    }
}

public struct SubMeterGroup: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var entityIds: [String]
    public var dailyBudget: Double

    public init(id: String, name: String, entityIds: [String] = [], dailyBudget: Double = 0.0) {
        self.id = id
        self.name = name
        self.entityIds = entityIds
        self.dailyBudget = dailyBudget
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        entityIds = try c.decodeIfPresent([String].self, forKey: .entityIds) ?? []
        dailyBudget = try c.decodeIfPresent(Double.self, forKey: .dailyBudget) ?? 0.0
    }
}

public struct SharedLivingConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var applianceClaims: [ApplianceClaim]
    public var subMeters: [SubMeterGroup]

    public init(
        enabled: Bool = false,
        applianceClaims: [ApplianceClaim] = [],
        subMeters: [SubMeterGroup] = []
    ) {
        self.enabled = enabled
        self.applianceClaims = applianceClaims
        self.subMeters = subMeters
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        applianceClaims = try c.decodeIfPresent([ApplianceClaim].self, forKey: .applianceClaims) ?? []
        subMeters = try c.decodeIfPresent([SubMeterGroup].self, forKey: .subMeters) ?? []
    }
}

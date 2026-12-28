import Foundation

/// A recurring home maintenance job tracked by the Home Admin brain.
public struct MaintenanceTask: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var icon: String
    public var intervalDays: Int
    public var lastDoneMs: Int64
    public var runtimeHours: Int
    public var acHoursAtDone: Double
    public var note: String

    public init(
        id: String,
        title: String,
        icon: String = "wrench",
        intervalDays: Int = 90,
        lastDoneMs: Int64 = 0,
        runtimeHours: Int = 0,
        acHoursAtDone: Double = 0.0,
        note: String = ""
    ) {
        self.id = id
        self.title = title
        self.icon = icon
        self.intervalDays = intervalDays
        self.lastDoneMs = lastDoneMs
        self.runtimeHours = runtimeHours
        self.acHoursAtDone = acHoursAtDone
        self.note = note
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decode(String.self, forKey: .title)
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "wrench"
        intervalDays = try c.decodeIfPresent(Int.self, forKey: .intervalDays) ?? 90
        lastDoneMs = try c.decodeIfPresent(Int64.self, forKey: .lastDoneMs) ?? 0
        runtimeHours = try c.decodeIfPresent(Int.self, forKey: .runtimeHours) ?? 0
        acHoursAtDone = try c.decodeIfPresent(Double.self, forKey: .acHoursAtDone) ?? 0.0
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
    }
}

/// Household approval of today's proposed plan.
public struct DayPlanApproval: Codable, Equatable, Hashable, Sendable {
    public var dateIso: String
    public var approved: Bool
    public var skipped: Bool
    public var disabledStepIds: [String]
    public var approvedBy: String

    public init(
        dateIso: String = "",
        approved: Bool = false,
        skipped: Bool = false,
        disabledStepIds: [String] = [],
        approvedBy: String = ""
    ) {
        self.dateIso = dateIso
        self.approved = approved
        self.skipped = skipped
        self.disabledStepIds = disabledStepIds
        self.approvedBy = approvedBy
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        dateIso = try c.decodeIfPresent(String.self, forKey: .dateIso) ?? ""
        approved = try c.decodeIfPresent(Bool.self, forKey: .approved) ?? false
        skipped = try c.decodeIfPresent(Bool.self, forKey: .skipped) ?? false
        disabledStepIds = try c.decodeIfPresent([String].self, forKey: .disabledStepIds) ?? []
        approvedBy = try c.decodeIfPresent(String.self, forKey: .approvedBy) ?? ""
    }
}

/// A visual or natural-language When -> And -> Then automation flow synced across the household.
public struct HouseFlow: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var enabled: Bool
    public var triggerKind: String
    public var triggerEntityId: String
    public var triggerValue: String
    public var conditionKind: String
    public var conditionEntityId: String
    public var conditionValue: String
    public var actionKind: String
    public var actionEntityId: String
    public var actionValue: String
    public var lastTriggeredMs: Int64
    public var haAutomationId: String
    public var expiresAtMs: Int64

    public init(
        id: String,
        name: String,
        enabled: Bool = true,
        triggerKind: String = "entity_state",
        triggerEntityId: String = "",
        triggerValue: String = "on",
        conditionKind: String = "none",
        conditionEntityId: String = "",
        conditionValue: String = "",
        actionKind: String = "turn_on",
        actionEntityId: String = "",
        actionValue: String = "",
        lastTriggeredMs: Int64 = 0,
        haAutomationId: String = "",
        expiresAtMs: Int64 = 0
    ) {
        self.id = id
        self.name = name
        self.enabled = enabled
        self.triggerKind = triggerKind
        self.triggerEntityId = triggerEntityId
        self.triggerValue = triggerValue
        self.conditionKind = conditionKind
        self.conditionEntityId = conditionEntityId
        self.conditionValue = conditionValue
        self.actionKind = actionKind
        self.actionEntityId = actionEntityId
        self.actionValue = actionValue
        self.lastTriggeredMs = lastTriggeredMs
        self.haAutomationId = haAutomationId
        self.expiresAtMs = expiresAtMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        triggerKind = try c.decodeIfPresent(String.self, forKey: .triggerKind) ?? "entity_state"
        triggerEntityId = try c.decodeIfPresent(String.self, forKey: .triggerEntityId) ?? ""
        triggerValue = try c.decodeIfPresent(String.self, forKey: .triggerValue) ?? "on"
        conditionKind = try c.decodeIfPresent(String.self, forKey: .conditionKind) ?? "none"
        conditionEntityId = try c.decodeIfPresent(String.self, forKey: .conditionEntityId) ?? ""
        conditionValue = try c.decodeIfPresent(String.self, forKey: .conditionValue) ?? ""
        actionKind = try c.decodeIfPresent(String.self, forKey: .actionKind) ?? "turn_on"
        actionEntityId = try c.decodeIfPresent(String.self, forKey: .actionEntityId) ?? ""
        actionValue = try c.decodeIfPresent(String.self, forKey: .actionValue) ?? ""
        lastTriggeredMs = try c.decodeIfPresent(Int64.self, forKey: .lastTriggeredMs) ?? 0
        haAutomationId = try c.decodeIfPresent(String.self, forKey: .haAutomationId) ?? ""
        expiresAtMs = try c.decodeIfPresent(Int64.self, forKey: .expiresAtMs) ?? 0
    }
}

/// Adaptive circadian lighting settings.
public struct CircadianConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var areaIds: [String]
    public var minKelvin: Int
    public var maxKelvin: Int
    public var adjustBrightness: Bool
    public var minBrightnessPct: Int
    public var maxBrightnessPct: Int

    public init(
        enabled: Bool = false,
        areaIds: [String] = [],
        minKelvin: Int = 2200,
        maxKelvin: Int = 5500,
        adjustBrightness: Bool = true,
        minBrightnessPct: Int = 30,
        maxBrightnessPct: Int = 100
    ) {
        self.enabled = enabled
        self.areaIds = areaIds
        self.minKelvin = minKelvin
        self.maxKelvin = maxKelvin
        self.adjustBrightness = adjustBrightness
        self.minBrightnessPct = minBrightnessPct
        self.maxBrightnessPct = maxBrightnessPct
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        areaIds = try c.decodeIfPresent([String].self, forKey: .areaIds) ?? []
        minKelvin = try c.decodeIfPresent(Int.self, forKey: .minKelvin) ?? 2200
        maxKelvin = try c.decodeIfPresent(Int.self, forKey: .maxKelvin) ?? 5500
        adjustBrightness = try c.decodeIfPresent(Bool.self, forKey: .adjustBrightness) ?? true
        minBrightnessPct = try c.decodeIfPresent(Int.self, forKey: .minBrightnessPct) ?? 30
        maxBrightnessPct = try c.decodeIfPresent(Int.self, forKey: .maxBrightnessPct) ?? 100
    }
}

/// Vacation presence simulator settings.
public struct VacationConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var autoAfterHours: Int
    public var areaIds: [String]
    public var activeFromHour: Int
    public var activeUntilHour: Int

    public init(
        enabled: Bool = false,
        autoAfterHours: Int = 24,
        areaIds: [String] = [],
        activeFromHour: Int = 18,
        activeUntilHour: Int = 23
    ) {
        self.enabled = enabled
        self.autoAfterHours = autoAfterHours
        self.areaIds = areaIds
        self.activeFromHour = activeFromHour
        self.activeUntilHour = activeUntilHour
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        autoAfterHours = try c.decodeIfPresent(Int.self, forKey: .autoAfterHours) ?? 24
        areaIds = try c.decodeIfPresent([String].self, forKey: .areaIds) ?? []
        activeFromHour = try c.decodeIfPresent(Int.self, forKey: .activeFromHour) ?? 18
        activeUntilHour = try c.decodeIfPresent(Int.self, forKey: .activeUntilHour) ?? 23
    }
}

/// Armed energy auto-scheduler job.
public struct EnergyAutoJob: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var entityId: String
    public var domain: String
    public var service: String
    public var mode: String
    public var minSolarSurplusKw: Double
    public var minBatteryPct: Int
    public var armed: Bool
    public var oneShot: Bool
    public var createdAtMs: Int64
    public var lastRunMs: Int64

    public init(
        id: String,
        label: String,
        entityId: String,
        domain: String = "switch",
        service: String = "turn_on",
        mode: String = "free_or_solar",
        minSolarSurplusKw: Double = 1.5,
        minBatteryPct: Int = 80,
        armed: Bool = true,
        oneShot: Bool = true,
        createdAtMs: Int64 = 0,
        lastRunMs: Int64 = 0
    ) {
        self.id = id
        self.label = label
        self.entityId = entityId
        self.domain = domain
        self.service = service
        self.mode = mode
        self.minSolarSurplusKw = minSolarSurplusKw
        self.minBatteryPct = minBatteryPct
        self.armed = armed
        self.oneShot = oneShot
        self.createdAtMs = createdAtMs
        self.lastRunMs = lastRunMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decode(String.self, forKey: .label)
        entityId = try c.decode(String.self, forKey: .entityId)
        domain = try c.decodeIfPresent(String.self, forKey: .domain) ?? "switch"
        service = try c.decodeIfPresent(String.self, forKey: .service) ?? "turn_on"
        mode = try c.decodeIfPresent(String.self, forKey: .mode) ?? "free_or_solar"
        minSolarSurplusKw = try c.decodeIfPresent(Double.self, forKey: .minSolarSurplusKw) ?? 1.5
        minBatteryPct = try c.decodeIfPresent(Int.self, forKey: .minBatteryPct) ?? 80
        armed = try c.decodeIfPresent(Bool.self, forKey: .armed) ?? true
        oneShot = try c.decodeIfPresent(Bool.self, forKey: .oneShot) ?? true
        createdAtMs = try c.decodeIfPresent(Int64.self, forKey: .createdAtMs) ?? 0
        lastRunMs = try c.decodeIfPresent(Int64.self, forKey: .lastRunMs) ?? 0
    }
}

/// Household-wide countdown timer synced across every device via SharedHomeConfig.
public struct SharedTimer: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var durationSec: Int
    public var endEpochMs: Int64
    public var pausedRemainingSec: Int
    public var createdBy: String
    public var dismissed: Bool

    public init(
        id: String,
        label: String = "Timer",
        durationSec: Int = 300,
        endEpochMs: Int64 = 0,
        pausedRemainingSec: Int = 0,
        createdBy: String = "",
        dismissed: Bool = false
    ) {
        self.id = id
        self.label = label
        self.durationSec = durationSec
        self.endEpochMs = endEpochMs
        self.pausedRemainingSec = pausedRemainingSec
        self.createdBy = createdBy
        self.dismissed = dismissed
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? "Timer"
        durationSec = try c.decodeIfPresent(Int.self, forKey: .durationSec) ?? 300
        endEpochMs = try c.decodeIfPresent(Int64.self, forKey: .endEpochMs) ?? 0
        pausedRemainingSec = try c.decodeIfPresent(Int.self, forKey: .pausedRemainingSec) ?? 0
        createdBy = try c.decodeIfPresent(String.self, forKey: .createdBy) ?? ""
        dismissed = try c.decodeIfPresent(Bool.self, forKey: .dismissed) ?? false
    }

    public var isPaused: Bool { endEpochMs <= 0 && pausedRemainingSec > 0 }

    public func remainingSec(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Int {
        if dismissed { return 0 }
        if isPaused { return pausedRemainingSec }
        if endEpochMs <= 0 { return 0 }
        return max(0, Int((endEpochMs - nowMs + 999) / 1000))
    }

    public func isRinging(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        !dismissed && !isPaused && endEpochMs > 0 && nowMs >= endEpochMs
    }
}

/// Standalone device-local alarm with optional sunrise screen brightening.
public struct LocalAlarm: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var hour: Int
    public var minute: Int
    public var weekdays: [Int]
    public var enabled: Bool
    public var sunriseMinutes: Int
    public var snoozedUntilMs: Int64
    public var lastFiredKey: String

    public init(
        id: String,
        label: String = "Morning Alarm",
        hour: Int = 7,
        minute: Int = 0,
        weekdays: [Int] = [1, 2, 3, 4, 5],
        enabled: Bool = true,
        sunriseMinutes: Int = 15,
        snoozedUntilMs: Int64 = 0,
        lastFiredKey: String = ""
    ) {
        self.id = id
        self.label = label
        self.hour = hour
        self.minute = minute
        self.weekdays = weekdays
        self.enabled = enabled
        self.sunriseMinutes = sunriseMinutes
        self.snoozedUntilMs = snoozedUntilMs
        self.lastFiredKey = lastFiredKey
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? "Morning Alarm"
        hour = try c.decodeIfPresent(Int.self, forKey: .hour) ?? 7
        minute = try c.decodeIfPresent(Int.self, forKey: .minute) ?? 0
        weekdays = try c.decodeIfPresent([Int].self, forKey: .weekdays) ?? [1, 2, 3, 4, 5]
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        sunriseMinutes = try c.decodeIfPresent(Int.self, forKey: .sunriseMinutes) ?? 15
        snoozedUntilMs = try c.decodeIfPresent(Int64.self, forKey: .snoozedUntilMs) ?? 0
        lastFiredKey = try c.decodeIfPresent(String.self, forKey: .lastFiredKey) ?? ""
    }
}

public struct CurvePoint: Codable, Equatable, Hashable, Sendable {
    public var hour: Int
    public var pct: Int

    public init(hour: Int, pct: Int) {
        self.hour = hour
        self.pct = pct
    }
}

public struct KioskCurveConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var points: [CurvePoint]

    public init(enabled: Bool = false, points: [CurvePoint] = KioskCurveConfig.defaultBrightnessPoints()) {
        self.enabled = enabled
        self.points = points
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? false
        points = try c.decodeIfPresent([CurvePoint].self, forKey: .points) ?? Self.defaultBrightnessPoints()
    }

    public static func defaultBrightnessPoints() -> [CurvePoint] {
        [
            CurvePoint(hour: 0, pct: 12),
            CurvePoint(hour: 6, pct: 25),
            CurvePoint(hour: 8, pct: 75),
            CurvePoint(hour: 13, pct: 95),
            CurvePoint(hour: 19, pct: 65),
            CurvePoint(hour: 22, pct: 18),
        ]
    }

    public static func defaultVolumePoints() -> [CurvePoint] {
        [
            CurvePoint(hour: 0, pct: 20),
            CurvePoint(hour: 7, pct: 55),
            CurvePoint(hour: 12, pct: 75),
            CurvePoint(hour: 20, pct: 50),
            CurvePoint(hour: 22, pct: 25),
        ]
    }
}

/// Pure wrap-around linear interpolator for 24-hour screen brightness & alert volume curves.
public enum CurveInterpolator {
    public static func evaluate(points: [CurvePoint], minuteOfDay: Int) -> Int {
        guard !points.isEmpty else { return 50 }
        var seen = Set<Int>()
        var sorted: [(Int, Int)] = []
        for p in points {
            let minute = min(max(p.hour, 0), 23) * 60
            if seen.insert(minute).inserted {
                sorted.append((minute, min(max(p.pct, 0), 100)))
            }
        }
        sorted.sort { $0.0 < $1.0 }
        if sorted.count == 1 { return sorted[0].1 }

        let m = ((minuteOfDay % 1440) + 1440) % 1440
        let prevIdx = sorted.lastIndex { $0.0 <= m }
        let m0: Int, v0: Int, m1: Int, v1: Int
        if let idx = prevIdx {
            if idx == sorted.count - 1 {
                (m0, v0) = sorted[idx]
                (m1, v1) = (sorted[0].0 + 1440, sorted[0].1)
            } else {
                (m0, v0) = sorted[idx]
                (m1, v1) = sorted[idx + 1]
            }
        } else {
            let last = sorted[sorted.count - 1]
            (m0, v0) = (last.0 - 1440, last.1)
            (m1, v1) = sorted[0]
        }
        let span = max(1, m1 - m0)
        let frac = min(max(Double(m - m0) / Double(span), 0.0), 1.0)
        let val = Int((Double(v0) + Double(v1 - v0) * frac).rounded())
        return min(max(val, 0), 100)
    }
}

public struct AmbientSettings: Codable, Equatable, Hashable, Sendable {
    public static let allModes: [String] = ["clock", "photos", "weather", "night_sky", "energy"]
    public static let defaultModes: Set<String> = Set(allModes)

    public var enabled: Bool
    public var mode: String
    public var enabledModes: Set<String>
    public var clockFace: String
    public var autoNowPlaying: Bool
    public var showLyrics: Bool
    public var immichUrl: String
    public var immichApiKey: String
    public var immichAlbumId: String
    public var localPhotoTreeUri: String
    public var photoIntervalSec: Int
    public var idleTimeoutSec: Int
    public var luxNightEnabled: Bool
    public var luxEntityId: String
    public var enterDarkBelowLux: Double
    public var exitDarkAboveLux: Double
    public var exitHoldSec: Int
    public var nightNotBeforeHour: Int
    public var nightEndsByHour: Int
    public var houseNightEntityId: String
    public var idleReturnHomeMin: Int
    public var leaveAloneOnSensitiveViews: Bool
    public var photosAtNight: Bool
    public var knockAtNight: Bool
    public var reloadAfterHaRestart: Bool

    public init(
        enabled: Bool = true,
        mode: String = "clock",
        enabledModes: Set<String> = AmbientSettings.defaultModes,
        clockFace: String = "digital",
        autoNowPlaying: Bool = true,
        showLyrics: Bool = true,
        immichUrl: String = "",
        immichApiKey: String = "",
        immichAlbumId: String = "",
        localPhotoTreeUri: String = "",
        photoIntervalSec: Int = 30,
        idleTimeoutSec: Int = 180,
        luxNightEnabled: Bool = false,
        luxEntityId: String = "",
        enterDarkBelowLux: Double = 5.0,
        exitDarkAboveLux: Double = 10.0,
        exitHoldSec: Int = 15,
        nightNotBeforeHour: Int = -1,
        nightEndsByHour: Int = -1,
        houseNightEntityId: String = "",
        idleReturnHomeMin: Int = 0,
        leaveAloneOnSensitiveViews: Bool = true,
        photosAtNight: Bool = false,
        knockAtNight: Bool = false,
        reloadAfterHaRestart: Bool = true
    ) {
        self.enabled = enabled
        self.mode = mode
        self.enabledModes = enabledModes
        self.clockFace = clockFace
        self.autoNowPlaying = autoNowPlaying
        self.showLyrics = showLyrics
        self.immichUrl = immichUrl
        self.immichApiKey = immichApiKey
        self.immichAlbumId = immichAlbumId
        self.localPhotoTreeUri = localPhotoTreeUri
        self.photoIntervalSec = photoIntervalSec
        self.idleTimeoutSec = idleTimeoutSec
        self.luxNightEnabled = luxNightEnabled
        self.luxEntityId = luxEntityId
        self.enterDarkBelowLux = enterDarkBelowLux
        self.exitDarkAboveLux = exitDarkAboveLux
        self.exitHoldSec = exitHoldSec
        self.nightNotBeforeHour = nightNotBeforeHour
        self.nightEndsByHour = nightEndsByHour
        self.houseNightEntityId = houseNightEntityId
        self.idleReturnHomeMin = idleReturnHomeMin
        self.leaveAloneOnSensitiveViews = leaveAloneOnSensitiveViews
        self.photosAtNight = photosAtNight
        self.knockAtNight = knockAtNight
        self.reloadAfterHaRestart = reloadAfterHaRestart
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        mode = try c.decodeIfPresent(String.self, forKey: .mode) ?? "clock"
        enabledModes = try c.decodeIfPresent(Set<String>.self, forKey: .enabledModes) ?? Self.defaultModes
        clockFace = try c.decodeIfPresent(String.self, forKey: .clockFace) ?? "digital"
        autoNowPlaying = try c.decodeIfPresent(Bool.self, forKey: .autoNowPlaying) ?? true
        showLyrics = try c.decodeIfPresent(Bool.self, forKey: .showLyrics) ?? true
        immichUrl = try c.decodeIfPresent(String.self, forKey: .immichUrl) ?? ""
        immichApiKey = try c.decodeIfPresent(String.self, forKey: .immichApiKey) ?? ""
        immichAlbumId = try c.decodeIfPresent(String.self, forKey: .immichAlbumId) ?? ""
        localPhotoTreeUri = try c.decodeIfPresent(String.self, forKey: .localPhotoTreeUri) ?? ""
        photoIntervalSec = try c.decodeIfPresent(Int.self, forKey: .photoIntervalSec) ?? 30
        idleTimeoutSec = try c.decodeIfPresent(Int.self, forKey: .idleTimeoutSec) ?? 180
        luxNightEnabled = try c.decodeIfPresent(Bool.self, forKey: .luxNightEnabled) ?? false
        luxEntityId = try c.decodeIfPresent(String.self, forKey: .luxEntityId) ?? ""
        enterDarkBelowLux = try c.decodeIfPresent(Double.self, forKey: .enterDarkBelowLux) ?? 5.0
        exitDarkAboveLux = try c.decodeIfPresent(Double.self, forKey: .exitDarkAboveLux) ?? 10.0
        exitHoldSec = try c.decodeIfPresent(Int.self, forKey: .exitHoldSec) ?? 15
        nightNotBeforeHour = try c.decodeIfPresent(Int.self, forKey: .nightNotBeforeHour) ?? -1
        nightEndsByHour = try c.decodeIfPresent(Int.self, forKey: .nightEndsByHour) ?? -1
        houseNightEntityId = try c.decodeIfPresent(String.self, forKey: .houseNightEntityId) ?? ""
        idleReturnHomeMin = try c.decodeIfPresent(Int.self, forKey: .idleReturnHomeMin) ?? 0
        leaveAloneOnSensitiveViews = try c.decodeIfPresent(Bool.self, forKey: .leaveAloneOnSensitiveViews) ?? true
        photosAtNight = try c.decodeIfPresent(Bool.self, forKey: .photosAtNight) ?? false
        knockAtNight = try c.decodeIfPresent(Bool.self, forKey: .knockAtNight) ?? false
        reloadAfterHaRestart = try c.decodeIfPresent(Bool.self, forKey: .reloadAfterHaRestart) ?? true
    }

    public func effectiveMode() -> String? {
        if enabledModes.contains(mode) { return mode }
        return Self.allModes.first { enabledModes.contains($0) }
    }
}

public struct GestureSettings: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var twoFingerDown: String
    public var twoFingerUp: String
    public var threeFingerTap: String
    public var clapEnabled: Bool
    public var clapAction: String

    public init(
        enabled: Bool = true,
        twoFingerDown: String = "ambient",
        twoFingerUp: String = "security",
        threeFingerTap: String = "all_lights_off",
        clapEnabled: Bool = false,
        clapAction: String = "one_button"
    ) {
        self.enabled = enabled
        self.twoFingerDown = twoFingerDown
        self.twoFingerUp = twoFingerUp
        self.threeFingerTap = threeFingerTap
        self.clapEnabled = clapEnabled
        self.clapAction = clapAction
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        twoFingerDown = try c.decodeIfPresent(String.self, forKey: .twoFingerDown) ?? "ambient"
        twoFingerUp = try c.decodeIfPresent(String.self, forKey: .twoFingerUp) ?? "security"
        threeFingerTap = try c.decodeIfPresent(String.self, forKey: .threeFingerTap) ?? "all_lights_off"
        clapEnabled = try c.decodeIfPresent(Bool.self, forKey: .clapEnabled) ?? false
        clapAction = try c.decodeIfPresent(String.self, forKey: .clapAction) ?? "one_button"
    }
}

public struct PresenceSettings: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var wakeMode: String
    public var publishHaSensors: Bool
    public var deviceSlug: String

    public init(
        enabled: Bool = true,
        wakeMode: String = "motion",
        publishHaSensors: Bool = false,
        deviceSlug: String = ""
    ) {
        self.enabled = enabled
        self.wakeMode = wakeMode
        self.publishHaSensors = publishHaSensors
        self.deviceSlug = deviceSlug
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        wakeMode = try c.decodeIfPresent(String.self, forKey: .wakeMode) ?? "motion"
        publishHaSensors = try c.decodeIfPresent(Bool.self, forKey: .publishHaSensors) ?? false
        deviceSlug = try c.decodeIfPresent(String.self, forKey: .deviceSlug) ?? ""
    }
}

// MARK: - Synced House Brain Activity Log

public struct BrainLogCallSpec: Codable, Equatable, Hashable, Sendable {
    public var domain: String
    public var service: String
    public var entityId: String
    public var dataJson: String

    public init(domain: String, service: String, entityId: String, dataJson: String = "{}") {
        self.domain = domain
        self.service = service
        self.entityId = entityId
        self.dataJson = dataJson
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        domain = try c.decode(String.self, forKey: .domain)
        service = try c.decode(String.self, forKey: .service)
        entityId = try c.decode(String.self, forKey: .entityId)
        dataJson = try c.decodeIfPresent(String.self, forKey: .dataJson) ?? "{}"
    }

    public func toServiceCallSpec() -> ServiceCallSpec {
        let parsed: JSONObject = {
            guard let data = dataJson.data(using: .utf8),
                  let val = try? JSONDecoder().decode(JSONValue.self, from: data),
                  let obj = val.objectValue else {
                return [:]
            }
            return obj
        }()
        return ServiceCallSpec(domain: domain, service: service, entityId: entityId, data: parsed)
    }
}

/// One action or decision recorded by the House Brain and synced via Home Assistant (`house-console-brain-log`).
public struct BrainLogEntry: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var ts: Int64
    public var kind: String
    public var title: String
    public var savedDollars: Double
    public var entryId: String
    public var reason: String
    public var actions: [String]
    public var entityIds: [String]
    public var areaName: String
    public var device: String
    public var autonomous: Bool
    public var undo: [BrainLogCallSpec]

    public var id: String { stableKey }

    public var stableKey: String {
        entryId.isEmpty ? "\(ts / 1000)|\(kind)|\(title)" : entryId
    }

    private enum CodingKeys: String, CodingKey {
        case ts, kind, title, savedDollars
        case entryId = "id"
        case reason, actions, entityIds, areaName, device, autonomous, undo
    }

    public init(
        ts: Int64,
        kind: String,
        title: String,
        savedDollars: Double = 0.0,
        id: String = "",
        reason: String = "",
        actions: [String] = [],
        entityIds: [String] = [],
        areaName: String = "",
        device: String = "",
        autonomous: Bool = false,
        undo: [BrainLogCallSpec] = []
    ) {
        self.ts = ts
        self.kind = kind
        self.title = title
        self.savedDollars = savedDollars
        self.entryId = id
        self.reason = reason
        self.actions = actions
        self.entityIds = entityIds
        self.areaName = areaName
        self.device = device
        self.autonomous = autonomous
        self.undo = undo
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        ts = try c.decode(Int64.self, forKey: .ts)
        kind = try c.decode(String.self, forKey: .kind)
        title = try c.decode(String.self, forKey: .title)
        savedDollars = try c.decodeIfPresent(Double.self, forKey: .savedDollars) ?? 0.0
        entryId = try c.decodeIfPresent(String.self, forKey: .entryId) ?? ""
        reason = try c.decodeIfPresent(String.self, forKey: .reason) ?? ""
        actions = try c.decodeIfPresent([String].self, forKey: .actions) ?? []
        entityIds = try c.decodeIfPresent([String].self, forKey: .entityIds) ?? []
        areaName = try c.decodeIfPresent(String.self, forKey: .areaName) ?? ""
        device = try c.decodeIfPresent(String.self, forKey: .device) ?? ""
        autonomous = try c.decodeIfPresent(Bool.self, forKey: .autonomous) ?? false
        undo = try c.decodeIfPresent([BrainLogCallSpec].self, forKey: .undo) ?? []
    }
}

public struct BrainLogDocument: Codable, Equatable, Sendable {
    public var version: Int
    public var updatedAt: Int64
    public var entries: [BrainLogEntry]

    public init(version: Int = 1, updatedAt: Int64 = 0, entries: [BrainLogEntry] = []) {
        self.version = version
        self.updatedAt = updatedAt
        self.entries = entries
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 1
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        entries = try c.decodeIfPresent([BrainLogEntry].self, forKey: .entries) ?? []
    }
}

public enum BrainLogSync {
    public static let haStorageUrlPath = "house-console-brain-log"
    public static let haDocKey = "house_console_brain_log"
    public static let brainEntityId = "sensor.house_console_brain"

    private static let autonomousKinds: Set<String> = [
        "auto", "plan", "circadian", "vacation", "energy", "promise", "hold", "notify",
    ]

    public static func kindLabel(_ kind: String) -> String {
        switch kind {
        case "auto": return "Auto"
        case "plan": return "Day plan"
        case "flow": return "Flow"
        case "circadian": return "Circadian"
        case "vacation": return "Vacation"
        case "energy": return "Energy"
        case "promise": return "Promise"
        case "hold": return "Hold"
        case "notify": return "Alert"
        case "accepted": return "Accepted"
        case "anomaly": return "Sentinel"
        case "emergency": return "Emergency"
        case "arrival": return "Arrival"
        case "appliance": return "Appliance"
        default: return kind.capitalized
        }
    }

    public static func isBrainAction(_ entry: BrainLogEntry) -> Bool {
        entry.autonomous || autonomousKinds.contains(entry.kind)
    }

    public static func parseFromLovelaceDoc(_ doc: JSONObject) -> [BrainLogEntry] {
        guard let raw = doc[haDocKey] else { return [] }
        let data: Data?
        switch raw {
        case .object:
            data = try? JSONEncoder().encode(raw)
        case .string(let s) where !s.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty:
            data = s.data(using: .utf8)
        default:
            data = nil
        }
        guard let data,
              let parsed = try? JSONDecoder().decode(BrainLogDocument.self, from: data) else {
            return []
        }
        return parsed.entries.sorted { $0.ts > $1.ts }
    }

    /// Reads the live House Brain heartbeat entity (`sensor.house_console_brain`) for status display.
    public static func brainStatusSummary(entities: [String: Entity], nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> String {
        guard let beat = entities[brainEntityId],
              let ts = Int64(beat.state) else {
            return "No active House Brain detected"
        }
        let name = beat.str("device") ?? "Wall Tablet"
        let ageSec = max(0, (nowMs - ts) / 1000)
        if ageSec < 240 {
            return "House Brain active on \(name)"
        }
        let mins = ageSec / 60
        return "Last seen on \(name) (\(mins)m ago)"
    }
}

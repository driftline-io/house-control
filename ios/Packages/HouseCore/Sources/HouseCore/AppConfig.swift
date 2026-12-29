import Foundation
#if canImport(Security)
import Security
#endif

// MARK: - Storage Abstractions

public protocol SecretStore: Sendable {
    func get(_ key: String) -> String?
    func put(_ key: String, value: String?)
}

public protocol KeyValueStore: Sendable {
    func string(forKey key: String) -> String?
    func set(_ value: String?, forKey key: String)
}

public final class InMemorySecretStore: SecretStore, @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [String: String] = [:]

    public init(_ initial: [String: String] = [:]) {
        self.storage = initial
    }

    public func get(_ key: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return storage[key]
    }

    public func put(_ key: String, value: String?) {
        lock.lock()
        defer { lock.unlock() }
        if let value {
            storage[key] = value
        } else {
            storage.removeValue(forKey: key)
        }
    }
}

public final class InMemoryKeyValueStore: KeyValueStore, @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [String: String] = [:]

    public init(_ initial: [String: String] = [:]) {
        self.storage = initial
    }

    public func string(forKey key: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return storage[key]
    }

    public func set(_ value: String?, forKey key: String) {
        lock.lock()
        defer { lock.unlock() }
        if let value {
            storage[key] = value
        } else {
            storage.removeValue(forKey: key)
        }
    }
}

public final class UserDefaultsKeyValueStore: KeyValueStore, @unchecked Sendable {
    private let defaults: UserDefaults

    public init(suiteName: String? = nil) {
        self.defaults = suiteName.flatMap { UserDefaults(suiteName: $0) } ?? .standard
    }

    public func string(forKey key: String) -> String? {
        defaults.string(forKey: key)
    }

    public func set(_ value: String?, forKey key: String) {
        if let value {
            defaults.set(value, forKey: key)
        } else {
            defaults.removeObject(forKey: key)
        }
    }
}

#if canImport(Security)
public final class KeychainSecretStore: SecretStore, @unchecked Sendable {
    public static let defaultService = "com.houseconsole.app.secrets"
    private let service: String
    private let accessGroup: String?

    public init(service: String = KeychainSecretStore.defaultService, accessGroup: String? = nil) {
        self.service = service
        self.accessGroup = accessGroup
    }

    public func get(_ key: String) -> String? {
        if let data = readRaw(key, useAccessGroup: true) {
            return String(data: data, encoding: .utf8)
        }
        if accessGroup != nil, let fallback = readRaw(key, useAccessGroup: false) {
            return String(data: fallback, encoding: .utf8)
        }
        return nil
    }

    private func readRaw(_ key: String, useAccessGroup: Bool) -> Data? {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        if useAccessGroup, let accessGroup {
            query[kSecAttrAccessGroup as String] = accessGroup
        }
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else { return nil }
        return data
    }

    public func put(_ key: String, value: String?) {
        let status = writeRaw(key, value: value, useAccessGroup: true)
        if accessGroup != nil {
            if value == nil {
                _ = writeRaw(key, value: nil, useAccessGroup: false)
            } else if status == errSecMissingEntitlement {
                _ = writeRaw(key, value: value, useAccessGroup: false)
            }
        }
    }

    @discardableResult
    private func writeRaw(_ key: String, value: String?, useAccessGroup: Bool) -> OSStatus {
        var baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
        ]
        if useAccessGroup, let accessGroup {
            baseQuery[kSecAttrAccessGroup as String] = accessGroup
        }
        SecItemDelete(baseQuery as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else { return errSecSuccess }
        var addQuery = baseQuery
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(addQuery as CFDictionary, nil)
    }
}
#endif

// MARK: - Household Config Models (100% JSON parity with Android AppConfig.kt)

public struct CapturedEntityState: Codable, Equatable, Hashable, Sendable {
    public var entityId: String
    public var domain: String
    public var state: String
    public var brightness: Int?
    public var colorMode: String?
    public var colorTempKelvin: Int?
    public var rgbColor: [Int]?
    public var effect: String?
    public var coverPosition: Int?
    public var targetTemp: Double?

    public init(
        entityId: String,
        domain: String,
        state: String,
        brightness: Int? = nil,
        colorMode: String? = nil,
        colorTempKelvin: Int? = nil,
        rgbColor: [Int]? = nil,
        effect: String? = nil,
        coverPosition: Int? = nil,
        targetTemp: Double? = nil
    ) {
        self.entityId = entityId
        self.domain = domain
        self.state = state
        self.brightness = brightness
        self.colorMode = colorMode
        self.colorTempKelvin = colorTempKelvin
        self.rgbColor = rgbColor
        self.effect = effect
        self.coverPosition = coverPosition
        self.targetTemp = targetTemp
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        entityId = try c.decode(String.self, forKey: .entityId)
        domain = try c.decode(String.self, forKey: .domain)
        state = try c.decode(String.self, forKey: .state)
        brightness = try c.decodeIfPresent(Int.self, forKey: .brightness)
        colorMode = try c.decodeIfPresent(String.self, forKey: .colorMode)
        colorTempKelvin = try c.decodeIfPresent(Int.self, forKey: .colorTempKelvin)
        rgbColor = try c.decodeIfPresent([Int].self, forKey: .rgbColor)
        effect = try c.decodeIfPresent(String.self, forKey: .effect)
        coverPosition = try c.decodeIfPresent(Int.self, forKey: .coverPosition)
        targetTemp = try c.decodeIfPresent(Double.self, forKey: .targetTemp)
    }
}

public struct SavedScene: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var areaId: String?
    public var areaName: String?
    public var icon: String
    public var createdAt: Int64
    public var states: [CapturedEntityState]

    public init(
        id: String,
        name: String,
        areaId: String? = nil,
        areaName: String? = nil,
        icon: String = "auto_awesome",
        createdAt: Int64 = 0,
        states: [CapturedEntityState] = []
    ) {
        self.id = id
        self.name = name
        self.areaId = areaId
        self.areaName = areaName
        self.icon = icon
        self.createdAt = createdAt
        self.states = states
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        areaId = try c.decodeIfPresent(String.self, forKey: .areaId)
        areaName = try c.decodeIfPresent(String.self, forKey: .areaName)
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? "auto_awesome"
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        states = try c.decodeIfPresent([CapturedEntityState].self, forKey: .states) ?? []
    }
}

public struct HousePromise: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var entityId: String
    public var domain: String
    public var service: String
    public var serviceDataJson: String
    public var triggerKind: String
    public var triggerAtMs: Int64
    public var triggerConditionEntity: String
    public var triggerConditionState: String
    public var notifyOnly: Bool
    public var createdAt: Int64

    public init(
        id: String,
        label: String,
        entityId: String,
        domain: String,
        service: String,
        serviceDataJson: String = "{}",
        triggerKind: String = "at_time",
        triggerAtMs: Int64 = 0,
        triggerConditionEntity: String = "",
        triggerConditionState: String = "",
        notifyOnly: Bool = false,
        createdAt: Int64 = 0
    ) {
        self.id = id
        self.label = label
        self.entityId = entityId
        self.domain = domain
        self.service = service
        self.serviceDataJson = serviceDataJson
        self.triggerKind = triggerKind
        self.triggerAtMs = triggerAtMs
        self.triggerConditionEntity = triggerConditionEntity
        self.triggerConditionState = triggerConditionState
        self.notifyOnly = notifyOnly
        self.createdAt = createdAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decode(String.self, forKey: .label)
        entityId = try c.decode(String.self, forKey: .entityId)
        domain = try c.decode(String.self, forKey: .domain)
        service = try c.decode(String.self, forKey: .service)
        serviceDataJson = try c.decodeIfPresent(String.self, forKey: .serviceDataJson) ?? "{}"
        triggerKind = try c.decodeIfPresent(String.self, forKey: .triggerKind) ?? "at_time"
        triggerAtMs = try c.decodeIfPresent(Int64.self, forKey: .triggerAtMs) ?? 0
        triggerConditionEntity = try c.decodeIfPresent(String.self, forKey: .triggerConditionEntity) ?? ""
        triggerConditionState = try c.decodeIfPresent(String.self, forKey: .triggerConditionState) ?? ""
        notifyOnly = try c.decodeIfPresent(Bool.self, forKey: .notifyOnly) ?? false
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
    }
}

public struct FamilyNote: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var text: String
    public var author: String
    public var triggerPersonId: String
    public var triggerPersonName: String
    public var createdAt: Int64
    public var delivered: Bool

    public init(
        id: String,
        text: String,
        author: String = "",
        triggerPersonId: String = "",
        triggerPersonName: String = "",
        createdAt: Int64 = 0,
        delivered: Bool = false
    ) {
        self.id = id
        self.text = text
        self.author = author
        self.triggerPersonId = triggerPersonId
        self.triggerPersonName = triggerPersonName
        self.createdAt = createdAt
        self.delivered = delivered
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        text = try c.decode(String.self, forKey: .text)
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        triggerPersonId = try c.decodeIfPresent(String.self, forKey: .triggerPersonId) ?? ""
        triggerPersonName = try c.decodeIfPresent(String.self, forKey: .triggerPersonName) ?? ""
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        delivered = try c.decodeIfPresent(Bool.self, forKey: .delivered) ?? false
    }
}

public struct RoomHold: Codable, Equatable, Hashable, Sendable {
    public var areaId: String
    public var areaName: String
    public var automationIds: [String]
    public var untilMs: Int64

    public init(areaId: String, areaName: String, automationIds: [String] = [], untilMs: Int64 = 0) {
        self.areaId = areaId
        self.areaName = areaName
        self.automationIds = automationIds
        self.untilMs = untilMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        areaId = try c.decode(String.self, forKey: .areaId)
        areaName = try c.decode(String.self, forKey: .areaName)
        automationIds = try c.decodeIfPresent([String].self, forKey: .automationIds) ?? []
        untilMs = try c.decodeIfPresent(Int64.self, forKey: .untilMs) ?? 0
    }
}

public struct ClimateOverride: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String { entityId }
    public var entityId: String
    public var zoneName: String
    public var kind: String
    public var label: String
    public var targetTemp: Double?
    public var targetMode: String
    public var restoreMode: String
    public var restoreTemp: Double?
    public var startedAtMs: Int64
    public var untilMs: Int64

    public init(
        entityId: String,
        zoneName: String = "",
        kind: String = "boost",
        label: String = "",
        targetTemp: Double? = nil,
        targetMode: String = "",
        restoreMode: String = "off",
        restoreTemp: Double? = nil,
        startedAtMs: Int64 = 0,
        untilMs: Int64 = 0
    ) {
        self.entityId = entityId
        self.zoneName = zoneName
        self.kind = kind
        self.label = label
        self.targetTemp = targetTemp
        self.targetMode = targetMode
        self.restoreMode = restoreMode
        self.restoreTemp = restoreTemp
        self.startedAtMs = startedAtMs
        self.untilMs = untilMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        entityId = try c.decode(String.self, forKey: .entityId)
        zoneName = try c.decodeIfPresent(String.self, forKey: .zoneName) ?? ""
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "boost"
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        targetTemp = try c.decodeIfPresent(Double.self, forKey: .targetTemp)
        targetMode = try c.decodeIfPresent(String.self, forKey: .targetMode) ?? ""
        restoreMode = try c.decodeIfPresent(String.self, forKey: .restoreMode) ?? "off"
        restoreTemp = try c.decodeIfPresent(Double.self, forKey: .restoreTemp)
        startedAtMs = try c.decodeIfPresent(Int64.self, forKey: .startedAtMs) ?? 0
        untilMs = try c.decodeIfPresent(Int64.self, forKey: .untilMs) ?? 0
    }
}

public struct TariffClimateConfig: Codable, Equatable, Hashable, Sendable {
    public var autoPeakShift: Bool
    public var peakShiftDeltaC: Double
    public var autoPrecondition: Bool
    public var preCoolTargetC: Double
    public var preHeatTargetC: Double
    public var preCoolOutsideThresholdC: Double
    public var preHeatOutsideThresholdC: Double

    public init(
        autoPeakShift: Bool = false,
        peakShiftDeltaC: Double = 1.5,
        autoPrecondition: Bool = false,
        preCoolTargetC: Double = 21.5,
        preHeatTargetC: Double = 22.0,
        preCoolOutsideThresholdC: Double = 27.0,
        preHeatOutsideThresholdC: Double = 14.0
    ) {
        self.autoPeakShift = autoPeakShift
        self.peakShiftDeltaC = peakShiftDeltaC
        self.autoPrecondition = autoPrecondition
        self.preCoolTargetC = preCoolTargetC
        self.preHeatTargetC = preHeatTargetC
        self.preCoolOutsideThresholdC = preCoolOutsideThresholdC
        self.preHeatOutsideThresholdC = preHeatOutsideThresholdC
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        autoPeakShift = try c.decodeIfPresent(Bool.self, forKey: .autoPeakShift) ?? false
        peakShiftDeltaC = try c.decodeIfPresent(Double.self, forKey: .peakShiftDeltaC) ?? 1.5
        autoPrecondition = try c.decodeIfPresent(Bool.self, forKey: .autoPrecondition) ?? false
        preCoolTargetC = try c.decodeIfPresent(Double.self, forKey: .preCoolTargetC) ?? 21.5
        preHeatTargetC = try c.decodeIfPresent(Double.self, forKey: .preHeatTargetC) ?? 22.0
        preCoolOutsideThresholdC = try c.decodeIfPresent(Double.self, forKey: .preCoolOutsideThresholdC) ?? 27.0
        preHeatOutsideThresholdC = try c.decodeIfPresent(Double.self, forKey: .preHeatOutsideThresholdC) ?? 14.0
    }
}

public struct TariffWindow: Codable, Equatable, Hashable, Sendable {
    public var label: String
    public var startHour: Int
    public var endHour: Int
    public var ratePerKwh: Double

    public init(label: String = "Period", startHour: Int = 0, endHour: Int = 24, ratePerKwh: Double = 0.30) {
        self.label = label
        self.startHour = startHour
        self.endHour = endHour
        self.ratePerKwh = ratePerKwh
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? "Period"
        startHour = try c.decodeIfPresent(Int.self, forKey: .startHour) ?? 0
        endHour = try c.decodeIfPresent(Int.self, forKey: .endHour) ?? 24
        ratePerKwh = try c.decodeIfPresent(Double.self, forKey: .ratePerKwh) ?? 0.30
    }
}

public struct TariffConfig: Codable, Equatable, Hashable, Sendable {
    public var enabled: Bool
    public var currencySymbol: String
    public var flatRate: Double
    public var useTou: Bool
    public var peakRate: Double
    public var shoulderRate: Double
    public var offPeakRate: Double
    public var peakStartHour: Int
    public var peakEndHour: Int
    public var offPeakStartHour: Int
    public var offPeakEndHour: Int
    public var feedInRate: Double
    public var dailySupply: Double
    public var importWindows: [TariffWindow]
    public var exportWindows: [TariffWindow]

    public init(
        enabled: Bool = true,
        currencySymbol: String = "$",
        flatRate: Double = 0.34,
        useTou: Bool = false,
        peakRate: Double = 0.52,
        shoulderRate: Double = 0.32,
        offPeakRate: Double = 0.20,
        peakStartHour: Int = 14,
        peakEndHour: Int = 20,
        offPeakStartHour: Int = 22,
        offPeakEndHour: Int = 7,
        feedInRate: Double = 0.05,
        dailySupply: Double = 1.15,
        importWindows: [TariffWindow] = [],
        exportWindows: [TariffWindow] = []
    ) {
        self.enabled = enabled
        self.currencySymbol = currencySymbol
        self.flatRate = flatRate
        self.useTou = useTou
        self.peakRate = peakRate
        self.shoulderRate = shoulderRate
        self.offPeakRate = offPeakRate
        self.peakStartHour = peakStartHour
        self.peakEndHour = peakEndHour
        self.offPeakStartHour = offPeakStartHour
        self.offPeakEndHour = offPeakEndHour
        self.feedInRate = feedInRate
        self.dailySupply = dailySupply
        self.importWindows = importWindows
        self.exportWindows = exportWindows
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        currencySymbol = try c.decodeIfPresent(String.self, forKey: .currencySymbol) ?? "$"
        flatRate = try c.decodeIfPresent(Double.self, forKey: .flatRate) ?? 0.34
        useTou = try c.decodeIfPresent(Bool.self, forKey: .useTou) ?? false
        peakRate = try c.decodeIfPresent(Double.self, forKey: .peakRate) ?? 0.52
        shoulderRate = try c.decodeIfPresent(Double.self, forKey: .shoulderRate) ?? 0.32
        offPeakRate = try c.decodeIfPresent(Double.self, forKey: .offPeakRate) ?? 0.20
        peakStartHour = try c.decodeIfPresent(Int.self, forKey: .peakStartHour) ?? 14
        peakEndHour = try c.decodeIfPresent(Int.self, forKey: .peakEndHour) ?? 20
        offPeakStartHour = try c.decodeIfPresent(Int.self, forKey: .offPeakStartHour) ?? 22
        offPeakEndHour = try c.decodeIfPresent(Int.self, forKey: .offPeakEndHour) ?? 7
        feedInRate = try c.decodeIfPresent(Double.self, forKey: .feedInRate) ?? 0.05
        dailySupply = try c.decodeIfPresent(Double.self, forKey: .dailySupply) ?? 1.15
        importWindows = try c.decodeIfPresent([TariffWindow].self, forKey: .importWindows) ?? []
        exportWindows = try c.decodeIfPresent([TariffWindow].self, forKey: .exportWindows) ?? []
    }
}

public struct FamilyPlace: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var lat: Double
    public var lon: Double
    public var radiusMeters: Double
    public var icon: String

    public init(
        id: String,
        name: String,
        lat: Double,
        lon: Double,
        radiusMeters: Double = 150.0,
        icon: String = "map-marker"
    ) {
        self.id = id
        self.name = name
        self.lat = lat
        self.lon = lon
        self.radiusMeters = radiusMeters
        self.icon = icon
    }
}

public struct FamilyAlertRule: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var enabled: Bool
    public var personEntityId: String
    public var kind: String
    public var placeId: String
    public var placeName: String
    public var byTimeHhMm: String
    public var weekdays: [Int]
    public var notifyServices: [String]

    public init(
        id: String,
        enabled: Bool = true,
        personEntityId: String,
        kind: String,
        placeId: String = "",
        placeName: String = "",
        byTimeHhMm: String = "08:00",
        weekdays: [Int] = [1, 2, 3, 4, 5],
        notifyServices: [String] = []
    ) {
        self.id = id
        self.enabled = enabled
        self.personEntityId = personEntityId
        self.kind = kind
        self.placeId = placeId
        self.placeName = placeName
        self.byTimeHhMm = byTimeHhMm
        self.weekdays = weekdays
        self.notifyServices = notifyServices
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
        personEntityId = try c.decodeIfPresent(String.self, forKey: .personEntityId) ?? ""
        kind = try c.decodeIfPresent(String.self, forKey: .kind) ?? "arrive"
        placeId = try c.decodeIfPresent(String.self, forKey: .placeId) ?? ""
        placeName = try c.decodeIfPresent(String.self, forKey: .placeName) ?? ""
        byTimeHhMm = try c.decodeIfPresent(String.self, forKey: .byTimeHhMm) ?? "08:00"
        weekdays = try c.decodeIfPresent([Int].self, forKey: .weekdays) ?? [1, 2, 3, 4, 5]
        notifyServices = try c.decodeIfPresent([String].self, forKey: .notifyServices) ?? []
    }
}

public struct FamilyTagConfig: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var entityId: String
    public var name: String
    public var icon: String

    public init(id: String, entityId: String, name: String, icon: String = "tag-outline") {
        self.id = id
        self.entityId = entityId
        self.name = name
        self.icon = icon
    }
}

public struct FamilyLocatorConfig: Codable, Equatable, Hashable, Sendable {
    public var places: [FamilyPlace]
    public var alerts: [FamilyAlertRule]
    public var tags: [FamilyTagConfig]
    public var hiddenPersonIds: [String]
    public var speedingThresholdKmh: Int
    public var useImperialUnits: Bool
    public var pausedMembers: [String: Int64]
    public var externalMapLookupsEnabled: Bool

    public init(
        places: [FamilyPlace] = [],
        alerts: [FamilyAlertRule] = [],
        tags: [FamilyTagConfig] = [],
        hiddenPersonIds: [String] = [],
        speedingThresholdKmh: Int = 110,
        useImperialUnits: Bool = false,
        pausedMembers: [String: Int64] = [:],
        externalMapLookupsEnabled: Bool = false
    ) {
        self.places = places
        self.alerts = alerts
        self.tags = tags
        self.hiddenPersonIds = hiddenPersonIds
        self.speedingThresholdKmh = speedingThresholdKmh
        self.useImperialUnits = useImperialUnits
        self.pausedMembers = pausedMembers
        self.externalMapLookupsEnabled = externalMapLookupsEnabled
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        places = try c.decodeIfPresent([FamilyPlace].self, forKey: .places) ?? []
        alerts = try c.decodeIfPresent([FamilyAlertRule].self, forKey: .alerts) ?? []
        tags = try c.decodeIfPresent([FamilyTagConfig].self, forKey: .tags) ?? []
        hiddenPersonIds = try c.decodeIfPresent([String].self, forKey: .hiddenPersonIds) ?? []
        speedingThresholdKmh = try c.decodeIfPresent(Int.self, forKey: .speedingThresholdKmh) ?? 110
        useImperialUnits = try c.decodeIfPresent(Bool.self, forKey: .useImperialUnits) ?? false
        pausedMembers = try c.decodeIfPresent([String: Int64].self, forKey: .pausedMembers) ?? [:]
        externalMapLookupsEnabled = try c.decodeIfPresent(Bool.self, forKey: .externalMapLookupsEnabled) ?? false
    }
}

public struct EvConfig: Codable, Equatable, Hashable, Sendable {
    public var name: String
    public var prefix: String
    public var subtitle: String
    public var imageUrl: String
    public var drivingImageUrl: String
    public var chargingImageUrl: String
    public var topDownImageUrl: String
    public var batteryLevel: String
    public var range: String
    public var charging: String
    public var power: String
    public var cable: String
    public var location: String
    public var lock: String
    public var insideTemp: String
    public var climate: String

    public init(
        name: String = "",
        prefix: String = "",
        subtitle: String = "",
        imageUrl: String = "",
        drivingImageUrl: String = "",
        chargingImageUrl: String = "",
        topDownImageUrl: String = "",
        batteryLevel: String = "",
        range: String = "",
        charging: String = "",
        power: String = "",
        cable: String = "",
        location: String = "",
        lock: String = "",
        insideTemp: String = "",
        climate: String = ""
    ) {
        self.name = name
        self.prefix = prefix
        self.subtitle = subtitle
        self.imageUrl = imageUrl
        self.drivingImageUrl = drivingImageUrl
        self.chargingImageUrl = chargingImageUrl
        self.topDownImageUrl = topDownImageUrl
        self.batteryLevel = batteryLevel
        self.range = range
        self.charging = charging
        self.power = power
        self.cable = cable
        self.location = location
        self.lock = lock
        self.insideTemp = insideTemp
        self.climate = climate
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        prefix = try c.decodeIfPresent(String.self, forKey: .prefix) ?? ""
        subtitle = try c.decodeIfPresent(String.self, forKey: .subtitle) ?? ""
        imageUrl = try c.decodeIfPresent(String.self, forKey: .imageUrl) ?? ""
        drivingImageUrl = try c.decodeIfPresent(String.self, forKey: .drivingImageUrl) ?? ""
        chargingImageUrl = try c.decodeIfPresent(String.self, forKey: .chargingImageUrl) ?? ""
        topDownImageUrl = try c.decodeIfPresent(String.self, forKey: .topDownImageUrl) ?? ""
        batteryLevel = try c.decodeIfPresent(String.self, forKey: .batteryLevel) ?? ""
        range = try c.decodeIfPresent(String.self, forKey: .range) ?? ""
        charging = try c.decodeIfPresent(String.self, forKey: .charging) ?? ""
        power = try c.decodeIfPresent(String.self, forKey: .power) ?? ""
        cable = try c.decodeIfPresent(String.self, forKey: .cable) ?? ""
        location = try c.decodeIfPresent(String.self, forKey: .location) ?? ""
        lock = try c.decodeIfPresent(String.self, forKey: .lock) ?? ""
        insideTemp = try c.decodeIfPresent(String.self, forKey: .insideTemp) ?? ""
        climate = try c.decodeIfPresent(String.self, forKey: .climate) ?? ""
    }

    public func hasAnyMapping() -> Bool {
        !name.isBlank || !prefix.isBlank || !subtitle.isBlank ||
            !imageUrl.isBlank || !drivingImageUrl.isBlank || !chargingImageUrl.isBlank ||
            !topDownImageUrl.isBlank || !batteryLevel.isBlank || !range.isBlank ||
            !charging.isBlank || !power.isBlank || !cable.isBlank || !location.isBlank ||
            !lock.isBlank || !insideTemp.isBlank || !climate.isBlank
    }

    public func sanitizedForSharedSync() -> EvConfig {
        var copy = self
        if copy.imageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.imageUrl = "" }
        if copy.drivingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.drivingImageUrl = "" }
        if copy.chargingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.chargingImageUrl = "" }
        if copy.topDownImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.topDownImageUrl = "" }
        return copy
    }
}

public struct ActiveLifeEventMode: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var kind: String
    public var label: String
    public var areaId: String
    public var areaName: String
    public var personName: String
    public var startedAtMs: Int64
    public var untilMs: Int64
    public var muteRoomTts: Bool
    public var hidePrivateAreasOnWall: Bool
    public var restoreStates: [CapturedEntityState]

    public init(
        id: String,
        kind: String,
        label: String = "",
        areaId: String = "",
        areaName: String = "",
        personName: String = "",
        startedAtMs: Int64 = 0,
        untilMs: Int64 = 0,
        muteRoomTts: Bool = true,
        hidePrivateAreasOnWall: Bool = false,
        restoreStates: [CapturedEntityState] = []
    ) {
        self.id = id
        self.kind = kind
        self.label = label
        self.areaId = areaId
        self.areaName = areaName
        self.personName = personName
        self.startedAtMs = startedAtMs
        self.untilMs = untilMs
        self.muteRoomTts = muteRoomTts
        self.hidePrivateAreasOnWall = hidePrivateAreasOnWall
        self.restoreStates = restoreStates
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = try c.decode(String.self, forKey: .kind)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        areaId = try c.decodeIfPresent(String.self, forKey: .areaId) ?? ""
        areaName = try c.decodeIfPresent(String.self, forKey: .areaName) ?? ""
        personName = try c.decodeIfPresent(String.self, forKey: .personName) ?? ""
        startedAtMs = try c.decodeIfPresent(Int64.self, forKey: .startedAtMs) ?? 0
        untilMs = try c.decodeIfPresent(Int64.self, forKey: .untilMs) ?? 0
        muteRoomTts = try c.decodeIfPresent(Bool.self, forKey: .muteRoomTts) ?? true
        hidePrivateAreasOnWall = try c.decodeIfPresent(Bool.self, forKey: .hidePrivateAreasOnWall) ?? false
        restoreStates = try c.decodeIfPresent([CapturedEntityState].self, forKey: .restoreStates) ?? []
    }
}

public struct LifeEventModesConfig: Codable, Equatable, Hashable, Sendable {
    public var activeModes: [ActiveLifeEventMode]
    public var stormAutoDetect: Bool
    public var focusOfficePlugId: String
    public var focusOnAirLightId: String

    public init(
        activeModes: [ActiveLifeEventMode] = [],
        stormAutoDetect: Bool = true,
        focusOfficePlugId: String = "",
        focusOnAirLightId: String = ""
    ) {
        self.activeModes = activeModes
        self.stormAutoDetect = stormAutoDetect
        self.focusOfficePlugId = focusOfficePlugId
        self.focusOnAirLightId = focusOnAirLightId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        activeModes = try c.decodeIfPresent([ActiveLifeEventMode].self, forKey: .activeModes) ?? []
        stormAutoDetect = try c.decodeIfPresent(Bool.self, forKey: .stormAutoDetect) ?? true
        focusOfficePlugId = try c.decodeIfPresent(String.self, forKey: .focusOfficePlugId) ?? ""
        focusOnAirLightId = try c.decodeIfPresent(String.self, forKey: .focusOnAirLightId) ?? ""
    }
}

public struct ChoreographyConfig: Codable, Equatable, Hashable, Sendable {
    public var movieDimEnabled: Bool
    public var movieMediaPlayerId: String
    public var movieAreaId: String
    public var movieDimBrightnessPct: Int
    public var pausePathwayBrightnessPct: Int
    public var tvDoorbellPipEnabled: Bool
    public var tvPipCameraEntityId: String
    public var tvPipTriggerEntityIds: [String]

    public init(
        movieDimEnabled: Bool = false,
        movieMediaPlayerId: String = "",
        movieAreaId: String = "",
        movieDimBrightnessPct: Int = 18,
        pausePathwayBrightnessPct: Int = 30,
        tvDoorbellPipEnabled: Bool = true,
        tvPipCameraEntityId: String = "",
        tvPipTriggerEntityIds: [String] = []
    ) {
        self.movieDimEnabled = movieDimEnabled
        self.movieMediaPlayerId = movieMediaPlayerId
        self.movieAreaId = movieAreaId
        self.movieDimBrightnessPct = movieDimBrightnessPct
        self.pausePathwayBrightnessPct = pausePathwayBrightnessPct
        self.tvDoorbellPipEnabled = tvDoorbellPipEnabled
        self.tvPipCameraEntityId = tvPipCameraEntityId
        self.tvPipTriggerEntityIds = tvPipTriggerEntityIds
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        movieDimEnabled = try c.decodeIfPresent(Bool.self, forKey: .movieDimEnabled) ?? false
        movieMediaPlayerId = try c.decodeIfPresent(String.self, forKey: .movieMediaPlayerId) ?? ""
        movieAreaId = try c.decodeIfPresent(String.self, forKey: .movieAreaId) ?? ""
        movieDimBrightnessPct = try c.decodeIfPresent(Int.self, forKey: .movieDimBrightnessPct) ?? 18
        pausePathwayBrightnessPct = try c.decodeIfPresent(Int.self, forKey: .pausePathwayBrightnessPct) ?? 30
        tvDoorbellPipEnabled = try c.decodeIfPresent(Bool.self, forKey: .tvDoorbellPipEnabled) ?? true
        tvPipCameraEntityId = try c.decodeIfPresent(String.self, forKey: .tvPipCameraEntityId) ?? ""
        tvPipTriggerEntityIds = try c.decodeIfPresent([String].self, forKey: .tvPipTriggerEntityIds) ?? []
    }
}

public struct FridgeSketchStroke: Codable, Equatable, Hashable, Sendable {
    public var colorHex: Int64
    public var widthNorm: Float
    public var points: [Float]

    public init(colorHex: Int64 = 0xFF0F172A, widthNorm: Float = 0.014, points: [Float] = []) {
        self.colorHex = colorHex
        self.widthNorm = widthNorm
        self.points = points
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        colorHex = try c.decodeIfPresent(Int64.self, forKey: .colorHex) ?? 0xFF0F172A
        widthNorm = try c.decodeIfPresent(Float.self, forKey: .widthNorm) ?? 0.014
        points = try c.decodeIfPresent([Float].self, forKey: .points) ?? []
    }
}

public struct FridgeSketchNote: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var author: String
    public var bgHex: Int64
    public var caption: String
    public var strokes: [FridgeSketchStroke]
    public var createdAtMs: Int64

    public init(
        id: String,
        author: String = "",
        bgHex: Int64 = 0xFFFEF3C7,
        caption: String = "",
        strokes: [FridgeSketchStroke] = [],
        createdAtMs: Int64 = 0
    ) {
        self.id = id
        self.author = author
        self.bgHex = bgHex
        self.caption = caption
        self.strokes = strokes
        self.createdAtMs = createdAtMs
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        bgHex = try c.decodeIfPresent(Int64.self, forKey: .bgHex) ?? 0xFFFEF3C7
        caption = try c.decodeIfPresent(String.self, forKey: .caption) ?? ""
        strokes = try c.decodeIfPresent([FridgeSketchStroke].self, forKey: .strokes) ?? []
        createdAtMs = try c.decodeIfPresent(Int64.self, forKey: .createdAtMs) ?? 0
    }
}

public struct MealPlanEntry: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: Int { dayOfWeek }
    public var dayOfWeek: Int
    public var title: String
    public var notes: String

    public init(dayOfWeek: Int, title: String = "", notes: String = "") {
        self.dayOfWeek = dayOfWeek
        self.title = title
        self.notes = notes
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        dayOfWeek = try c.decode(Int.self, forKey: .dayOfWeek)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        notes = try c.decodeIfPresent(String.self, forKey: .notes) ?? ""
    }
}

public struct FridgeBoardConfig: Codable, Equatable, Hashable, Sendable {
    public var todoEntityId: String
    public var sketches: [FridgeSketchNote]
    public var meals: [MealPlanEntry]

    public init(todoEntityId: String = "", sketches: [FridgeSketchNote] = [], meals: [MealPlanEntry] = []) {
        self.todoEntityId = todoEntityId
        self.sketches = sketches
        self.meals = meals
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        todoEntityId = try c.decodeIfPresent(String.self, forKey: .todoEntityId) ?? ""
        sketches = try c.decodeIfPresent([FridgeSketchNote].self, forKey: .sketches) ?? []
        meals = try c.decodeIfPresent([MealPlanEntry].self, forKey: .meals) ?? []
    }
}

public struct WasteBin: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var colorHex: Int64
    public var nextDateIso: String
    public var entityId: String

    public init(
        id: String,
        label: String,
        colorHex: Int64 = 0xFF22C55E,
        nextDateIso: String = "",
        entityId: String = ""
    ) {
        self.id = id
        self.label = label
        self.colorHex = colorHex
        self.nextDateIso = nextDateIso
        self.entityId = entityId
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        colorHex = try c.decodeIfPresent(Int64.self, forKey: .colorHex) ?? 0xFF22C55E
        nextDateIso = try c.decodeIfPresent(String.self, forKey: .nextDateIso) ?? ""
        entityId = try c.decodeIfPresent(String.self, forKey: .entityId) ?? ""
    }
}

public struct UpkeepTask: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var title: String
    public var category: String
    public var intervalDays: Int
    public var lastDoneMs: Int64
    public var notes: String
    public var icon: String

    public init(
        id: String,
        title: String,
        category: String = "general",
        intervalDays: Int = 90,
        lastDoneMs: Int64 = 0,
        notes: String = "",
        icon: String = ""
    ) {
        self.id = id
        self.title = title
        self.category = category
        self.intervalDays = intervalDays
        self.lastDoneMs = lastDoneMs
        self.notes = notes
        self.icon = icon
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        category = try c.decodeIfPresent(String.self, forKey: .category) ?? "general"
        intervalDays = try c.decodeIfPresent(Int.self, forKey: .intervalDays) ?? 90
        lastDoneMs = try c.decodeIfPresent(Int64.self, forKey: .lastDoneMs) ?? 0
        notes = try c.decodeIfPresent(String.self, forKey: .notes) ?? ""
        icon = try c.decodeIfPresent(String.self, forKey: .icon) ?? ""
    }
}

public struct FrontDoorVisit: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var ts: Int64
    public var label: String
    public var classification: String
    public var cameraEntity: String
    public var snapshotFileName: String
    public var answered: Bool
    public var note: String

    public init(
        id: String,
        ts: Int64,
        label: String,
        classification: String = "visitor",
        cameraEntity: String = "",
        snapshotFileName: String = "",
        answered: Bool = false,
        note: String = ""
    ) {
        self.id = id
        self.ts = ts
        self.label = label
        self.classification = classification
        self.cameraEntity = cameraEntity
        self.snapshotFileName = snapshotFileName
        self.answered = answered
        self.note = note
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        ts = try c.decodeIfPresent(Int64.self, forKey: .ts) ?? 0
        label = try c.decodeIfPresent(String.self, forKey: .label) ?? ""
        classification = try c.decodeIfPresent(String.self, forKey: .classification) ?? "visitor"
        cameraEntity = try c.decodeIfPresent(String.self, forKey: .cameraEntity) ?? ""
        snapshotFileName = try c.decodeIfPresent(String.self, forKey: .snapshotFileName) ?? ""
        answered = try c.decodeIfPresent(Bool.self, forKey: .answered) ?? false
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
    }
}

public struct EntityConfig: Codable, Equatable, Hashable, Sendable {
    // Energy / Solar / Battery
    public var pvPower: String
    public var pv1Power: String
    public var pv2Power: String
    public var loadPower: String
    public var batteryPower: String
    public var gridImportPower: String
    public var gridExportPower: String
    public var batterySoc: String
    public var batteryCapacity: String
    public var batterySoh: String
    public var batteryTemp: String
    public var dailyPv: String
    public var dailyGridImport: String
    public var dailyGridExport: String
    public var dailyBatteryCharge: String
    public var dailyBatteryDischarge: String
    public var dailyLoad: String
    public var forecastToday: String
    public var forecastRemaining: String
    public var forecastTomorrow: String
    public var forecastNow: String
    public var forecastCurrentHour: String
    public var forecastNextHour: String

    // EV / Vehicle
    public var evs: [EvConfig]
    public var evName: String
    public var evPrefix: String
    public var evSubtitle: String
    public var evImageUrl: String
    public var evDrivingImageUrl: String
    public var evChargingImageUrl: String
    public var evTopDownImageUrl: String
    public var evBatteryLevel: String
    public var evRange: String
    public var evCharging: String
    public var evPower: String
    public var evCable: String
    public var evLocation: String
    public var evLock: String
    public var evInsideTemp: String
    public var evClimate: String

    // Pool
    public var poolHeater: String
    public var poolWaterTemp: String
    public var poolPump: String
    public var poolLights: String
    public var poolJets: String
    public var poolBubbles: String
    public var poolPh: String
    public var poolPhSetpoint: String
    public var poolOrp: String
    public var poolChlorinator: String
    public var poolVacuum: String

    // Appliances
    public var coffeeSwitch: String
    public var coffeeSteamBoiler: String
    public var coffeeBrewing: String
    public var coffeeTankEmpty: String
    public var coffeeBackflush: String
    public var coffeeTargetTemp: String
    public var coffeeStartBackflush: String
    public var coffeeTotalCoffees: String
    public var coffeeTotalFlushes: String

    public var washerSwitch: String
    public var washerPower: String
    public var washerPhase: String
    public var washerProgram: String
    public var washerRemaining: String
    public var washerProblem: String
    public var washerDoor: String
    public var washerStart: String
    public var washerPause: String
    public var washerStop: String
    public var washerStatus: String

    public var dryerRunning: String
    public var dryerPower: String
    public var dryerStatus: String

    public var dishwasherState: String
    public var dishwasherStatus: String
    public var dishwasherPower: String
    public var dishwasherFinishTime: String
    public var dishwasherActiveProgram: String
    public var dishwasherSelectedProgram: String
    public var dishwasherDoor: String
    public var dishwasherStop: String

    // Weather / Air Quality
    public var weatherEntity: String
    public var aqiEntity: String
    public var pm25Entity: String
    public var uvEntity: String

    // Security / Helpers
    public var doorbellCamera: String
    public var doorbellTrigger: String
    public var doorbellSpeaker: String
    public var doorbellOpenerEntity: String
    public var doorbellReplyScript: String
    public var doorbellLight: String
    public var doorbellQuickReplies: [String]
    public var doorbellPopupEnabled: Bool
    public var doorbellPopupOnPhones: Bool
    public var doorbellAutoUnmuteOnAnswer: Bool
    public var doorbellTwoWayTalk: Bool
    public var doorbellRingSound: Bool
    public var doorbellAutoDismissSec: Int
    public var frigateUrl: String
    public var broadcastScript: String
    public var parkingWatch: String
    public var greetingSensor: String
    public var vacationModeEntity: String
    public var rainCovers: [String]
    public var preconditionClimates: [String]
    public var preCoolHotTempC: Double
    public var excludedEntities: [String]

    // Energy Tariff, Power Calibration, Saved Moods, Promises, Family Notes & Pinned Favorites
    public var tariff: TariffConfig
    public var powerOverrides: [String: Double]
    public var powerDependencies: [String: String]
    public var hiddenPowerEntities: [String]
    public var pinnedFavorites: [String]
    public var savedScenes: [SavedScene]
    public var promises: [HousePromise]
    public var familyNotes: [FamilyNote]
    public var roomHolds: [RoomHold]
    public var climateOverrides: [ClimateOverride]
    public var tariffClimate: TariffClimateConfig

    // Household Assistant
    public var autonomy: [String: Int]
    public var maintenanceTasks: [MaintenanceTask]
    public var maintenanceSeeded: Bool
    public var wellbeingAreas: [String]
    public var wellbeingByHour: Int
    public var rhythmAlerts: Bool
    public var notifyPhones: Bool
    public var dayPlanApproval: DayPlanApproval
    public var flows: [HouseFlow]
    public var circadian: CircadianConfig
    public var vacation: VacationConfig
    public var batteryTypes: [String: String]
    public var energyAutoJobs: [EnergyAutoJob]
    public var sharedTimers: [SharedTimer]
    public var familyLocator: FamilyLocatorConfig
    public var acknowledgedAlerts: [String: Int64]
    public var userAccessPolicies: [UserAccessPolicy]
    public var batons: BatonConfig
    public var departureArrival: DepartureArrivalConfig
    public var petGuardian: PetGuardianConfig
    public var kidRoutines: [KidRoutine]
    public var renter: RenterConfig
    public var guestStay: GuestStayConfig
    public var sharedLiving: SharedLivingConfig
    public var lifeEventModes: LifeEventModesConfig
    public var choreography: ChoreographyConfig
    public var fridgeBoard: FridgeBoardConfig
    public var whisperNightMode: Bool
    public var upkeepTasks: [UpkeepTask]
    public var frontDoorVisits: [FrontDoorVisit]
    public var wasteBins: [WasteBin]
    public var lowBatteryThresholdPct: Int
    public var fixtureRoles: [String: String]

    public init(
        pvPower: String = "",
        pv1Power: String = "",
        pv2Power: String = "",
        loadPower: String = "",
        batteryPower: String = "",
        gridImportPower: String = "",
        gridExportPower: String = "",
        batterySoc: String = "",
        batteryCapacity: String = "",
        batterySoh: String = "",
        batteryTemp: String = "",
        dailyPv: String = "",
        dailyGridImport: String = "",
        dailyGridExport: String = "",
        dailyBatteryCharge: String = "",
        dailyBatteryDischarge: String = "",
        dailyLoad: String = "",
        forecastToday: String = "",
        forecastRemaining: String = "",
        forecastTomorrow: String = "",
        forecastNow: String = "",
        forecastCurrentHour: String = "",
        forecastNextHour: String = "",
        evs: [EvConfig] = [],
        evName: String = "",
        evPrefix: String = "",
        evSubtitle: String = "",
        evImageUrl: String = "",
        evDrivingImageUrl: String = "",
        evChargingImageUrl: String = "",
        evTopDownImageUrl: String = "",
        evBatteryLevel: String = "",
        evRange: String = "",
        evCharging: String = "",
        evPower: String = "",
        evCable: String = "",
        evLocation: String = "",
        evLock: String = "",
        evInsideTemp: String = "",
        evClimate: String = "",
        poolHeater: String = "",
        poolWaterTemp: String = "",
        poolPump: String = "",
        poolLights: String = "",
        poolJets: String = "",
        poolBubbles: String = "",
        poolPh: String = "",
        poolPhSetpoint: String = "",
        poolOrp: String = "",
        poolChlorinator: String = "",
        poolVacuum: String = "",
        coffeeSwitch: String = "",
        coffeeSteamBoiler: String = "",
        coffeeBrewing: String = "",
        coffeeTankEmpty: String = "",
        coffeeBackflush: String = "",
        coffeeTargetTemp: String = "",
        coffeeStartBackflush: String = "",
        coffeeTotalCoffees: String = "",
        coffeeTotalFlushes: String = "",
        washerSwitch: String = "",
        washerPower: String = "",
        washerPhase: String = "",
        washerProgram: String = "",
        washerRemaining: String = "",
        washerProblem: String = "",
        washerDoor: String = "",
        washerStart: String = "",
        washerPause: String = "",
        washerStop: String = "",
        washerStatus: String = "",
        dryerRunning: String = "",
        dryerPower: String = "",
        dryerStatus: String = "",
        dishwasherState: String = "",
        dishwasherStatus: String = "",
        dishwasherPower: String = "",
        dishwasherFinishTime: String = "",
        dishwasherActiveProgram: String = "",
        dishwasherSelectedProgram: String = "",
        dishwasherDoor: String = "",
        dishwasherStop: String = "",
        weatherEntity: String = "",
        aqiEntity: String = "",
        pm25Entity: String = "",
        uvEntity: String = "",
        doorbellCamera: String = "",
        doorbellTrigger: String = "",
        doorbellSpeaker: String = "",
        doorbellOpenerEntity: String = "",
        doorbellReplyScript: String = "",
        doorbellLight: String = "",
        doorbellQuickReplies: [String] = [],
        doorbellPopupEnabled: Bool = true,
        doorbellPopupOnPhones: Bool = true,
        doorbellAutoUnmuteOnAnswer: Bool = true,
        doorbellTwoWayTalk: Bool = true,
        doorbellRingSound: Bool = true,
        doorbellAutoDismissSec: Int = 60,
        frigateUrl: String = "",
        broadcastScript: String = "",
        parkingWatch: String = "",
        greetingSensor: String = "",
        vacationModeEntity: String = "",
        rainCovers: [String] = [],
        preconditionClimates: [String] = [],
        preCoolHotTempC: Double = 30.0,
        excludedEntities: [String] = [],
        tariff: TariffConfig = TariffConfig(),
        powerOverrides: [String: Double] = [:],
        powerDependencies: [String: String] = [:],
        hiddenPowerEntities: [String] = [],
        pinnedFavorites: [String] = [],
        savedScenes: [SavedScene] = [],
        promises: [HousePromise] = [],
        familyNotes: [FamilyNote] = [],
        roomHolds: [RoomHold] = [],
        climateOverrides: [ClimateOverride] = [],
        tariffClimate: TariffClimateConfig = TariffClimateConfig(),
        autonomy: [String: Int] = [:],
        maintenanceTasks: [MaintenanceTask] = [],
        maintenanceSeeded: Bool = false,
        wellbeingAreas: [String] = [],
        wellbeingByHour: Int = 10,
        rhythmAlerts: Bool = true,
        notifyPhones: Bool = true,
        dayPlanApproval: DayPlanApproval = DayPlanApproval(),
        flows: [HouseFlow] = [],
        circadian: CircadianConfig = CircadianConfig(),
        vacation: VacationConfig = VacationConfig(),
        batteryTypes: [String: String] = [:],
        energyAutoJobs: [EnergyAutoJob] = [],
        sharedTimers: [SharedTimer] = [],
        familyLocator: FamilyLocatorConfig = FamilyLocatorConfig(),
        acknowledgedAlerts: [String: Int64] = [:],
        userAccessPolicies: [UserAccessPolicy] = [],
        batons: BatonConfig = BatonConfig(),
        departureArrival: DepartureArrivalConfig = DepartureArrivalConfig(),
        petGuardian: PetGuardianConfig = PetGuardianConfig(),
        kidRoutines: [KidRoutine] = [],
        renter: RenterConfig = RenterConfig(),
        guestStay: GuestStayConfig = GuestStayConfig(),
        sharedLiving: SharedLivingConfig = SharedLivingConfig(),
        lifeEventModes: LifeEventModesConfig = LifeEventModesConfig(),
        choreography: ChoreographyConfig = ChoreographyConfig(),
        fridgeBoard: FridgeBoardConfig = FridgeBoardConfig(),
        whisperNightMode: Bool = true,
        upkeepTasks: [UpkeepTask] = [],
        frontDoorVisits: [FrontDoorVisit] = [],
        wasteBins: [WasteBin] = [],
        lowBatteryThresholdPct: Int = 25,
        fixtureRoles: [String: String] = [:]
    ) {
        self.pvPower = pvPower
        self.pv1Power = pv1Power
        self.pv2Power = pv2Power
        self.loadPower = loadPower
        self.batteryPower = batteryPower
        self.gridImportPower = gridImportPower
        self.gridExportPower = gridExportPower
        self.batterySoc = batterySoc
        self.batteryCapacity = batteryCapacity
        self.batterySoh = batterySoh
        self.batteryTemp = batteryTemp
        self.dailyPv = dailyPv
        self.dailyGridImport = dailyGridImport
        self.dailyGridExport = dailyGridExport
        self.dailyBatteryCharge = dailyBatteryCharge
        self.dailyBatteryDischarge = dailyBatteryDischarge
        self.dailyLoad = dailyLoad
        self.forecastToday = forecastToday
        self.forecastRemaining = forecastRemaining
        self.forecastTomorrow = forecastTomorrow
        self.forecastNow = forecastNow
        self.forecastCurrentHour = forecastCurrentHour
        self.forecastNextHour = forecastNextHour
        self.evs = evs
        self.evName = evName
        self.evPrefix = evPrefix
        self.evSubtitle = evSubtitle
        self.evImageUrl = evImageUrl
        self.evDrivingImageUrl = evDrivingImageUrl
        self.evChargingImageUrl = evChargingImageUrl
        self.evTopDownImageUrl = evTopDownImageUrl
        self.evBatteryLevel = evBatteryLevel
        self.evRange = evRange
        self.evCharging = evCharging
        self.evPower = evPower
        self.evCable = evCable
        self.evLocation = evLocation
        self.evLock = evLock
        self.evInsideTemp = evInsideTemp
        self.evClimate = evClimate
        self.poolHeater = poolHeater
        self.poolWaterTemp = poolWaterTemp
        self.poolPump = poolPump
        self.poolLights = poolLights
        self.poolJets = poolJets
        self.poolBubbles = poolBubbles
        self.poolPh = poolPh
        self.poolPhSetpoint = poolPhSetpoint
        self.poolOrp = poolOrp
        self.poolChlorinator = poolChlorinator
        self.poolVacuum = poolVacuum
        self.coffeeSwitch = coffeeSwitch
        self.coffeeSteamBoiler = coffeeSteamBoiler
        self.coffeeBrewing = coffeeBrewing
        self.coffeeTankEmpty = coffeeTankEmpty
        self.coffeeBackflush = coffeeBackflush
        self.coffeeTargetTemp = coffeeTargetTemp
        self.coffeeStartBackflush = coffeeStartBackflush
        self.coffeeTotalCoffees = coffeeTotalCoffees
        self.coffeeTotalFlushes = coffeeTotalFlushes
        self.washerSwitch = washerSwitch
        self.washerPower = washerPower
        self.washerPhase = washerPhase
        self.washerProgram = washerProgram
        self.washerRemaining = washerRemaining
        self.washerProblem = washerProblem
        self.washerDoor = washerDoor
        self.washerStart = washerStart
        self.washerPause = washerPause
        self.washerStop = washerStop
        self.washerStatus = washerStatus
        self.dryerRunning = dryerRunning
        self.dryerPower = dryerPower
        self.dryerStatus = dryerStatus
        self.dishwasherState = dishwasherState
        self.dishwasherStatus = dishwasherStatus
        self.dishwasherPower = dishwasherPower
        self.dishwasherFinishTime = dishwasherFinishTime
        self.dishwasherActiveProgram = dishwasherActiveProgram
        self.dishwasherSelectedProgram = dishwasherSelectedProgram
        self.dishwasherDoor = dishwasherDoor
        self.dishwasherStop = dishwasherStop
        self.weatherEntity = weatherEntity
        self.aqiEntity = aqiEntity
        self.pm25Entity = pm25Entity
        self.uvEntity = uvEntity
        self.doorbellCamera = doorbellCamera
        self.doorbellTrigger = doorbellTrigger
        self.doorbellSpeaker = doorbellSpeaker
        self.doorbellOpenerEntity = doorbellOpenerEntity
        self.doorbellReplyScript = doorbellReplyScript
        self.doorbellLight = doorbellLight
        self.doorbellQuickReplies = doorbellQuickReplies
        self.doorbellPopupEnabled = doorbellPopupEnabled
        self.doorbellPopupOnPhones = doorbellPopupOnPhones
        self.doorbellAutoUnmuteOnAnswer = doorbellAutoUnmuteOnAnswer
        self.doorbellTwoWayTalk = doorbellTwoWayTalk
        self.doorbellRingSound = doorbellRingSound
        self.doorbellAutoDismissSec = doorbellAutoDismissSec
        self.frigateUrl = frigateUrl
        self.broadcastScript = broadcastScript
        self.parkingWatch = parkingWatch
        self.greetingSensor = greetingSensor
        self.vacationModeEntity = vacationModeEntity
        self.rainCovers = rainCovers
        self.preconditionClimates = preconditionClimates
        self.preCoolHotTempC = preCoolHotTempC
        self.excludedEntities = excludedEntities
        self.tariff = tariff
        self.powerOverrides = powerOverrides
        self.powerDependencies = powerDependencies
        self.hiddenPowerEntities = hiddenPowerEntities
        self.pinnedFavorites = pinnedFavorites
        self.savedScenes = savedScenes
        self.promises = promises
        self.familyNotes = familyNotes
        self.roomHolds = roomHolds
        self.climateOverrides = climateOverrides
        self.tariffClimate = tariffClimate
        self.autonomy = autonomy
        self.maintenanceTasks = maintenanceTasks
        self.maintenanceSeeded = maintenanceSeeded
        self.wellbeingAreas = wellbeingAreas
        self.wellbeingByHour = wellbeingByHour
        self.rhythmAlerts = rhythmAlerts
        self.notifyPhones = notifyPhones
        self.dayPlanApproval = dayPlanApproval
        self.flows = flows
        self.circadian = circadian
        self.vacation = vacation
        self.batteryTypes = batteryTypes
        self.energyAutoJobs = energyAutoJobs
        self.sharedTimers = sharedTimers
        self.familyLocator = familyLocator
        self.acknowledgedAlerts = acknowledgedAlerts
        self.userAccessPolicies = userAccessPolicies
        self.batons = batons
        self.departureArrival = departureArrival
        self.petGuardian = petGuardian
        self.kidRoutines = kidRoutines
        self.renter = renter
        self.guestStay = guestStay
        self.sharedLiving = sharedLiving
        self.lifeEventModes = lifeEventModes
        self.choreography = choreography
        self.fridgeBoard = fridgeBoard
        self.whisperNightMode = whisperNightMode
        self.upkeepTasks = upkeepTasks
        self.frontDoorVisits = frontDoorVisits
        self.wasteBins = wasteBins
        self.lowBatteryThresholdPct = lowBatteryThresholdPct
        self.fixtureRoles = fixtureRoles
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        pvPower = try c.decodeIfPresent(String.self, forKey: .pvPower) ?? ""
        pv1Power = try c.decodeIfPresent(String.self, forKey: .pv1Power) ?? ""
        pv2Power = try c.decodeIfPresent(String.self, forKey: .pv2Power) ?? ""
        loadPower = try c.decodeIfPresent(String.self, forKey: .loadPower) ?? ""
        batteryPower = try c.decodeIfPresent(String.self, forKey: .batteryPower) ?? ""
        gridImportPower = try c.decodeIfPresent(String.self, forKey: .gridImportPower) ?? ""
        gridExportPower = try c.decodeIfPresent(String.self, forKey: .gridExportPower) ?? ""
        batterySoc = try c.decodeIfPresent(String.self, forKey: .batterySoc) ?? ""
        batteryCapacity = try c.decodeIfPresent(String.self, forKey: .batteryCapacity) ?? ""
        batterySoh = try c.decodeIfPresent(String.self, forKey: .batterySoh) ?? ""
        batteryTemp = try c.decodeIfPresent(String.self, forKey: .batteryTemp) ?? ""
        dailyPv = try c.decodeIfPresent(String.self, forKey: .dailyPv) ?? ""
        dailyGridImport = try c.decodeIfPresent(String.self, forKey: .dailyGridImport) ?? ""
        dailyGridExport = try c.decodeIfPresent(String.self, forKey: .dailyGridExport) ?? ""
        dailyBatteryCharge = try c.decodeIfPresent(String.self, forKey: .dailyBatteryCharge) ?? ""
        dailyBatteryDischarge = try c.decodeIfPresent(String.self, forKey: .dailyBatteryDischarge) ?? ""
        dailyLoad = try c.decodeIfPresent(String.self, forKey: .dailyLoad) ?? ""
        forecastToday = try c.decodeIfPresent(String.self, forKey: .forecastToday) ?? ""
        forecastRemaining = try c.decodeIfPresent(String.self, forKey: .forecastRemaining) ?? ""
        forecastTomorrow = try c.decodeIfPresent(String.self, forKey: .forecastTomorrow) ?? ""
        forecastNow = try c.decodeIfPresent(String.self, forKey: .forecastNow) ?? ""
        forecastCurrentHour = try c.decodeIfPresent(String.self, forKey: .forecastCurrentHour) ?? ""
        forecastNextHour = try c.decodeIfPresent(String.self, forKey: .forecastNextHour) ?? ""

        evs = try c.decodeIfPresent([EvConfig].self, forKey: .evs) ?? []
        evName = try c.decodeIfPresent(String.self, forKey: .evName) ?? ""
        evPrefix = try c.decodeIfPresent(String.self, forKey: .evPrefix) ?? ""
        evSubtitle = try c.decodeIfPresent(String.self, forKey: .evSubtitle) ?? ""
        evImageUrl = try c.decodeIfPresent(String.self, forKey: .evImageUrl) ?? ""
        evDrivingImageUrl = try c.decodeIfPresent(String.self, forKey: .evDrivingImageUrl) ?? ""
        evChargingImageUrl = try c.decodeIfPresent(String.self, forKey: .evChargingImageUrl) ?? ""
        evTopDownImageUrl = try c.decodeIfPresent(String.self, forKey: .evTopDownImageUrl) ?? ""
        evBatteryLevel = try c.decodeIfPresent(String.self, forKey: .evBatteryLevel) ?? ""
        evRange = try c.decodeIfPresent(String.self, forKey: .evRange) ?? ""
        evCharging = try c.decodeIfPresent(String.self, forKey: .evCharging) ?? ""
        evPower = try c.decodeIfPresent(String.self, forKey: .evPower) ?? ""
        evCable = try c.decodeIfPresent(String.self, forKey: .evCable) ?? ""
        evLocation = try c.decodeIfPresent(String.self, forKey: .evLocation) ?? ""
        evLock = try c.decodeIfPresent(String.self, forKey: .evLock) ?? ""
        evInsideTemp = try c.decodeIfPresent(String.self, forKey: .evInsideTemp) ?? ""
        evClimate = try c.decodeIfPresent(String.self, forKey: .evClimate) ?? ""

        poolHeater = try c.decodeIfPresent(String.self, forKey: .poolHeater) ?? ""
        poolWaterTemp = try c.decodeIfPresent(String.self, forKey: .poolWaterTemp) ?? ""
        poolPump = try c.decodeIfPresent(String.self, forKey: .poolPump) ?? ""
        poolLights = try c.decodeIfPresent(String.self, forKey: .poolLights) ?? ""
        poolJets = try c.decodeIfPresent(String.self, forKey: .poolJets) ?? ""
        poolBubbles = try c.decodeIfPresent(String.self, forKey: .poolBubbles) ?? ""
        poolPh = try c.decodeIfPresent(String.self, forKey: .poolPh) ?? ""
        poolPhSetpoint = try c.decodeIfPresent(String.self, forKey: .poolPhSetpoint) ?? ""
        poolOrp = try c.decodeIfPresent(String.self, forKey: .poolOrp) ?? ""
        poolChlorinator = try c.decodeIfPresent(String.self, forKey: .poolChlorinator) ?? ""
        poolVacuum = try c.decodeIfPresent(String.self, forKey: .poolVacuum) ?? ""

        coffeeSwitch = try c.decodeIfPresent(String.self, forKey: .coffeeSwitch) ?? ""
        coffeeSteamBoiler = try c.decodeIfPresent(String.self, forKey: .coffeeSteamBoiler) ?? ""
        coffeeBrewing = try c.decodeIfPresent(String.self, forKey: .coffeeBrewing) ?? ""
        coffeeTankEmpty = try c.decodeIfPresent(String.self, forKey: .coffeeTankEmpty) ?? ""
        coffeeBackflush = try c.decodeIfPresent(String.self, forKey: .coffeeBackflush) ?? ""
        coffeeTargetTemp = try c.decodeIfPresent(String.self, forKey: .coffeeTargetTemp) ?? ""
        coffeeStartBackflush = try c.decodeIfPresent(String.self, forKey: .coffeeStartBackflush) ?? ""
        coffeeTotalCoffees = try c.decodeIfPresent(String.self, forKey: .coffeeTotalCoffees) ?? ""
        coffeeTotalFlushes = try c.decodeIfPresent(String.self, forKey: .coffeeTotalFlushes) ?? ""

        washerSwitch = try c.decodeIfPresent(String.self, forKey: .washerSwitch) ?? ""
        washerPower = try c.decodeIfPresent(String.self, forKey: .washerPower) ?? ""
        washerPhase = try c.decodeIfPresent(String.self, forKey: .washerPhase) ?? ""
        washerProgram = try c.decodeIfPresent(String.self, forKey: .washerProgram) ?? ""
        washerRemaining = try c.decodeIfPresent(String.self, forKey: .washerRemaining) ?? ""
        washerProblem = try c.decodeIfPresent(String.self, forKey: .washerProblem) ?? ""
        washerDoor = try c.decodeIfPresent(String.self, forKey: .washerDoor) ?? ""
        washerStart = try c.decodeIfPresent(String.self, forKey: .washerStart) ?? ""
        washerPause = try c.decodeIfPresent(String.self, forKey: .washerPause) ?? ""
        washerStop = try c.decodeIfPresent(String.self, forKey: .washerStop) ?? ""
        washerStatus = try c.decodeIfPresent(String.self, forKey: .washerStatus) ?? ""

        dryerRunning = try c.decodeIfPresent(String.self, forKey: .dryerRunning) ?? ""
        dryerPower = try c.decodeIfPresent(String.self, forKey: .dryerPower) ?? ""
        dryerStatus = try c.decodeIfPresent(String.self, forKey: .dryerStatus) ?? ""

        dishwasherState = try c.decodeIfPresent(String.self, forKey: .dishwasherState) ?? ""
        dishwasherStatus = try c.decodeIfPresent(String.self, forKey: .dishwasherStatus) ?? ""
        dishwasherPower = try c.decodeIfPresent(String.self, forKey: .dishwasherPower) ?? ""
        dishwasherFinishTime = try c.decodeIfPresent(String.self, forKey: .dishwasherFinishTime) ?? ""
        dishwasherActiveProgram = try c.decodeIfPresent(String.self, forKey: .dishwasherActiveProgram) ?? ""
        dishwasherSelectedProgram = try c.decodeIfPresent(String.self, forKey: .dishwasherSelectedProgram) ?? ""
        dishwasherDoor = try c.decodeIfPresent(String.self, forKey: .dishwasherDoor) ?? ""
        dishwasherStop = try c.decodeIfPresent(String.self, forKey: .dishwasherStop) ?? ""

        weatherEntity = try c.decodeIfPresent(String.self, forKey: .weatherEntity) ?? ""
        aqiEntity = try c.decodeIfPresent(String.self, forKey: .aqiEntity) ?? ""
        pm25Entity = try c.decodeIfPresent(String.self, forKey: .pm25Entity) ?? ""
        uvEntity = try c.decodeIfPresent(String.self, forKey: .uvEntity) ?? ""

        doorbellCamera = try c.decodeIfPresent(String.self, forKey: .doorbellCamera) ?? ""
        doorbellTrigger = try c.decodeIfPresent(String.self, forKey: .doorbellTrigger) ?? ""
        doorbellSpeaker = try c.decodeIfPresent(String.self, forKey: .doorbellSpeaker) ?? ""
        doorbellOpenerEntity = try c.decodeIfPresent(String.self, forKey: .doorbellOpenerEntity) ?? ""
        doorbellReplyScript = try c.decodeIfPresent(String.self, forKey: .doorbellReplyScript) ?? ""
        doorbellLight = try c.decodeIfPresent(String.self, forKey: .doorbellLight) ?? ""
        doorbellQuickReplies = try c.decodeIfPresent([String].self, forKey: .doorbellQuickReplies) ?? []
        doorbellPopupEnabled = try c.decodeIfPresent(Bool.self, forKey: .doorbellPopupEnabled) ?? true
        doorbellPopupOnPhones = try c.decodeIfPresent(Bool.self, forKey: .doorbellPopupOnPhones) ?? true
        doorbellAutoUnmuteOnAnswer = try c.decodeIfPresent(Bool.self, forKey: .doorbellAutoUnmuteOnAnswer) ?? true
        doorbellTwoWayTalk = try c.decodeIfPresent(Bool.self, forKey: .doorbellTwoWayTalk) ?? true
        doorbellRingSound = try c.decodeIfPresent(Bool.self, forKey: .doorbellRingSound) ?? true
        doorbellAutoDismissSec = try c.decodeIfPresent(Int.self, forKey: .doorbellAutoDismissSec) ?? 60
        frigateUrl = try c.decodeIfPresent(String.self, forKey: .frigateUrl) ?? ""
        broadcastScript = try c.decodeIfPresent(String.self, forKey: .broadcastScript) ?? ""
        parkingWatch = try c.decodeIfPresent(String.self, forKey: .parkingWatch) ?? ""
        greetingSensor = try c.decodeIfPresent(String.self, forKey: .greetingSensor) ?? ""
        vacationModeEntity = try c.decodeIfPresent(String.self, forKey: .vacationModeEntity) ?? ""
        rainCovers = try c.decodeIfPresent([String].self, forKey: .rainCovers) ?? []
        preconditionClimates = try c.decodeIfPresent([String].self, forKey: .preconditionClimates) ?? []
        preCoolHotTempC = try c.decodeIfPresent(Double.self, forKey: .preCoolHotTempC) ?? 30.0
        excludedEntities = try c.decodeIfPresent([String].self, forKey: .excludedEntities) ?? []

        tariff = try c.decodeIfPresent(TariffConfig.self, forKey: .tariff) ?? TariffConfig()
        powerOverrides = try c.decodeIfPresent([String: Double].self, forKey: .powerOverrides) ?? [:]
        powerDependencies = try c.decodeIfPresent([String: String].self, forKey: .powerDependencies) ?? [:]
        hiddenPowerEntities = try c.decodeIfPresent([String].self, forKey: .hiddenPowerEntities) ?? []
        pinnedFavorites = try c.decodeIfPresent([String].self, forKey: .pinnedFavorites) ?? []
        savedScenes = try c.decodeIfPresent([SavedScene].self, forKey: .savedScenes) ?? []
        promises = try c.decodeIfPresent([HousePromise].self, forKey: .promises) ?? []
        familyNotes = try c.decodeIfPresent([FamilyNote].self, forKey: .familyNotes) ?? []
        roomHolds = try c.decodeIfPresent([RoomHold].self, forKey: .roomHolds) ?? []
        climateOverrides = try c.decodeIfPresent([ClimateOverride].self, forKey: .climateOverrides) ?? []
        tariffClimate = try c.decodeIfPresent(TariffClimateConfig.self, forKey: .tariffClimate) ?? TariffClimateConfig()

        autonomy = try c.decodeIfPresent([String: Int].self, forKey: .autonomy) ?? [:]
        maintenanceTasks = try c.decodeIfPresent([MaintenanceTask].self, forKey: .maintenanceTasks) ?? []
        maintenanceSeeded = try c.decodeIfPresent(Bool.self, forKey: .maintenanceSeeded) ?? false
        wellbeingAreas = try c.decodeIfPresent([String].self, forKey: .wellbeingAreas) ?? []
        wellbeingByHour = try c.decodeIfPresent(Int.self, forKey: .wellbeingByHour) ?? 10
        rhythmAlerts = try c.decodeIfPresent(Bool.self, forKey: .rhythmAlerts) ?? true
        notifyPhones = try c.decodeIfPresent(Bool.self, forKey: .notifyPhones) ?? true
        dayPlanApproval = try c.decodeIfPresent(DayPlanApproval.self, forKey: .dayPlanApproval) ?? DayPlanApproval()
        flows = try c.decodeIfPresent([HouseFlow].self, forKey: .flows) ?? []
        circadian = try c.decodeIfPresent(CircadianConfig.self, forKey: .circadian) ?? CircadianConfig()
        vacation = try c.decodeIfPresent(VacationConfig.self, forKey: .vacation) ?? VacationConfig()
        batteryTypes = try c.decodeIfPresent([String: String].self, forKey: .batteryTypes) ?? [:]
        energyAutoJobs = try c.decodeIfPresent([EnergyAutoJob].self, forKey: .energyAutoJobs) ?? []
        sharedTimers = try c.decodeIfPresent([SharedTimer].self, forKey: .sharedTimers) ?? []
        familyLocator = try c.decodeIfPresent(FamilyLocatorConfig.self, forKey: .familyLocator) ?? FamilyLocatorConfig()
        acknowledgedAlerts = try c.decodeIfPresent([String: Int64].self, forKey: .acknowledgedAlerts) ?? [:]
        userAccessPolicies = try c.decodeIfPresent([UserAccessPolicy].self, forKey: .userAccessPolicies) ?? []
        batons = try c.decodeIfPresent(BatonConfig.self, forKey: .batons) ?? BatonConfig()
        departureArrival = try c.decodeIfPresent(DepartureArrivalConfig.self, forKey: .departureArrival) ?? DepartureArrivalConfig()
        petGuardian = try c.decodeIfPresent(PetGuardianConfig.self, forKey: .petGuardian) ?? PetGuardianConfig()
        kidRoutines = try c.decodeIfPresent([KidRoutine].self, forKey: .kidRoutines) ?? []
        renter = try c.decodeIfPresent(RenterConfig.self, forKey: .renter) ?? RenterConfig()
        guestStay = try c.decodeIfPresent(GuestStayConfig.self, forKey: .guestStay) ?? GuestStayConfig()
        sharedLiving = try c.decodeIfPresent(SharedLivingConfig.self, forKey: .sharedLiving) ?? SharedLivingConfig()
        lifeEventModes = try c.decodeIfPresent(LifeEventModesConfig.self, forKey: .lifeEventModes) ?? LifeEventModesConfig()
        choreography = try c.decodeIfPresent(ChoreographyConfig.self, forKey: .choreography) ?? ChoreographyConfig()
        fridgeBoard = try c.decodeIfPresent(FridgeBoardConfig.self, forKey: .fridgeBoard) ?? FridgeBoardConfig()
        whisperNightMode = try c.decodeIfPresent(Bool.self, forKey: .whisperNightMode) ?? true
        upkeepTasks = try c.decodeIfPresent([UpkeepTask].self, forKey: .upkeepTasks) ?? []
        frontDoorVisits = try c.decodeIfPresent([FrontDoorVisit].self, forKey: .frontDoorVisits) ?? []
        wasteBins = try c.decodeIfPresent([WasteBin].self, forKey: .wasteBins) ?? []
        lowBatteryThresholdPct = try c.decodeIfPresent(Int.self, forKey: .lowBatteryThresholdPct) ?? 25
        fixtureRoles = try c.decodeIfPresent([String: String].self, forKey: .fixtureRoles) ?? [:]
    }

    public func resolvedEvs() -> [EvConfig] {
        if !evs.isEmpty { return evs.filter { $0.hasAnyMapping() } }
        let legacy = EvConfig(
            name: evName,
            prefix: evPrefix,
            subtitle: evSubtitle,
            imageUrl: evImageUrl,
            drivingImageUrl: evDrivingImageUrl,
            chargingImageUrl: evChargingImageUrl,
            topDownImageUrl: evTopDownImageUrl,
            batteryLevel: evBatteryLevel,
            range: evRange,
            charging: evCharging,
            power: evPower,
            cable: evCable,
            location: evLocation,
            lock: evLock,
            insideTemp: evInsideTemp,
            climate: evClimate
        )
        return legacy.hasAnyMapping() ? [legacy] : []
    }

    public func hasAnyEntityMapping() -> Bool {
        var stripped = self
        stripped.maintenanceTasks = []
        stripped.maintenanceSeeded = false
        stripped.dayPlanApproval = DayPlanApproval()
        stripped.acknowledgedAlerts = [:]
        return stripped != EntityConfig()
    }

    public func sanitizedForSharedSync() -> EntityConfig {
        var copy = self
        copy.evs = copy.evs.map { $0.sanitizedForSharedSync() }
        if copy.evImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.evImageUrl = "" }
        if copy.evDrivingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.evDrivingImageUrl = "" }
        if copy.evChargingImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.evChargingImageUrl = "" }
        if copy.evTopDownImageUrl.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("file://") { copy.evTopDownImageUrl = "" }
        copy.guestStay.wifiPassword = ""
        let trimmedFrigate = copy.frigateUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedFrigate.isEmpty {
            let norm = AppConfig.normalizeUrl(trimmedFrigate, defaultHttps: false)
            copy.frigateUrl = (norm.lowercased().hasPrefix("https://") || Endpoints.isLocalAddress(norm)) ? norm : ""
        } else {
            copy.frigateUrl = ""
        }
        return copy
    }

    public func withEvs(_ list: [EvConfig]) -> EntityConfig {
        let first = list.first ?? EvConfig()
        var copy = self
        copy.evs = list
        copy.evName = first.name
        copy.evPrefix = first.prefix
        copy.evSubtitle = first.subtitle
        copy.evImageUrl = first.imageUrl
        copy.evDrivingImageUrl = first.drivingImageUrl
        copy.evChargingImageUrl = first.chargingImageUrl
        copy.evTopDownImageUrl = first.topDownImageUrl
        copy.evBatteryLevel = first.batteryLevel
        copy.evRange = first.range
        copy.evCharging = first.charging
        copy.evPower = first.power
        copy.evCable = first.cable
        copy.evLocation = first.location
        copy.evLock = first.lock
        copy.evInsideTemp = first.insideTemp
        copy.evClimate = first.climate
        return copy
    }
}

public struct SharedHomeConfig: Codable, Equatable, Hashable, Sendable {
    public var version: Int
    public var updatedAt: Int64
    public var homeName: String
    public var enable3d: Bool
    public var houseLocalUrl: String
    public var houseRemoteUrl: String
    public var otaUrl: String
    public var entities: EntityConfig

    public init(
        version: Int = 1,
        updatedAt: Int64 = 0,
        homeName: String = "",
        enable3d: Bool = false,
        houseLocalUrl: String = "",
        houseRemoteUrl: String = "",
        otaUrl: String = "",
        entities: EntityConfig = EntityConfig()
    ) {
        self.version = version
        self.updatedAt = updatedAt
        self.homeName = homeName
        self.enable3d = enable3d
        self.houseLocalUrl = houseLocalUrl
        self.houseRemoteUrl = houseRemoteUrl
        self.otaUrl = otaUrl
        self.entities = entities
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 1
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        homeName = try c.decodeIfPresent(String.self, forKey: .homeName) ?? ""
        enable3d = try c.decodeIfPresent(Bool.self, forKey: .enable3d) ?? false
        houseLocalUrl = try c.decodeIfPresent(String.self, forKey: .houseLocalUrl) ?? ""
        houseRemoteUrl = try c.decodeIfPresent(String.self, forKey: .houseRemoteUrl) ?? ""
        otaUrl = try c.decodeIfPresent(String.self, forKey: .otaUrl) ?? ""
        entities = try c.decodeIfPresent(EntityConfig.self, forKey: .entities) ?? EntityConfig()
    }
}

public struct AppConfig: Codable, Equatable, Hashable, Sendable {
    public static let authToken = "token"
    public static let authOAuth = "oauth"
    public static let uiModeStandard = "standard"
    public static let uiModeSimple = "simple"
    public static let uiModeSenior = "senior"
    public static let contrastAuto = "auto"
    public static let contrastStandard = "standard"
    public static let contrastHigh = "high"
    public static let densityGlance = "glance"
    public static let densityTuning = "tuning"
    public static let haConfigStorageUrlPath = "house-console-config"
    public static let haConfigEntityId = "sensor.house_console_config"
    public static let haConfigEventType = "house_console_config_updated"
    public static let haIntercomEventType = "house_console_intercom"

    public var homeName: String
    public var haLocalUrl: String
    public var haRemoteUrl: String
    public var authMode: String
    public var oauthClientId: String
    public var enable3d: Bool
    public var device3dOverride: Bool?
    public var houseLocalUrl: String
    public var houseRemoteUrl: String
    public var otaUrl: String
    public var homeWifiSsid: String
    public var setupComplete: Bool
    public var entities: EntityConfig
    public var lastSyncedConfigAt: Int64
    public var uiMode: String
    public var activeHomeId: String
    public var savedHomes: [HomeProfile]
    public var unitSystemPref: String
    public var clockFormatPref: String
    public var englishVariant: String
    public var highContrastMode: String
    public var crashTelemetryEnabled: Bool
    public var crashTelemetryEndpoint: String
    public var preferHaBrain: Bool
    public var motionLevel: String
    public var dimScheduleEnabled: Bool
    public var dimStartHour: Int
    public var dimEndHour: Int
    public var themeScheduleEnabled: Bool
    public var darkStartHour: Int
    public var lightStartHour: Int
    public var redactHardwareIds: Bool
    public var densityMode: String
    public var mediaDisplaySkin: String
    public var musicAssistantEnabled: Bool
    public var musicAssistantUrl: String

    public init(
        homeName: String = "",
        haLocalUrl: String = "",
        haRemoteUrl: String = "",
        authMode: String = AppConfig.authToken,
        oauthClientId: String = "",
        enable3d: Bool = false,
        device3dOverride: Bool? = nil,
        houseLocalUrl: String = "",
        houseRemoteUrl: String = "",
        otaUrl: String = "",
        homeWifiSsid: String = "",
        setupComplete: Bool = false,
        entities: EntityConfig = EntityConfig(),
        lastSyncedConfigAt: Int64 = 0,
        uiMode: String = AppConfig.uiModeStandard,
        activeHomeId: String = "primary",
        savedHomes: [HomeProfile] = [],
        unitSystemPref: String = ResolvedUnitPrefs.prefAuto,
        clockFormatPref: String = ResolvedUnitPrefs.clockAuto,
        englishVariant: String = ResolvedUnitPrefs.langAuto,
        highContrastMode: String = AppConfig.contrastAuto,
        crashTelemetryEnabled: Bool = false,
        crashTelemetryEndpoint: String = "",
        preferHaBrain: Bool = true,
        motionLevel: String = "full",
        dimScheduleEnabled: Bool = false,
        dimStartHour: Int = 21,
        dimEndHour: Int = 5,
        themeScheduleEnabled: Bool = false,
        darkStartHour: Int = 19,
        lightStartHour: Int = 7,
        redactHardwareIds: Bool = false,
        densityMode: String = AppConfig.densityGlance,
        mediaDisplaySkin: String = "modern",
        musicAssistantEnabled: Bool = false,
        musicAssistantUrl: String = ""
    ) {
        self.homeName = homeName
        self.haLocalUrl = haLocalUrl
        self.haRemoteUrl = haRemoteUrl
        self.authMode = authMode
        self.oauthClientId = oauthClientId
        self.enable3d = enable3d
        self.device3dOverride = device3dOverride
        self.houseLocalUrl = houseLocalUrl
        self.houseRemoteUrl = houseRemoteUrl
        self.otaUrl = otaUrl
        self.homeWifiSsid = homeWifiSsid
        self.setupComplete = setupComplete
        self.entities = entities
        self.lastSyncedConfigAt = lastSyncedConfigAt
        self.uiMode = uiMode
        self.activeHomeId = activeHomeId
        self.savedHomes = savedHomes
        self.unitSystemPref = unitSystemPref
        self.clockFormatPref = clockFormatPref
        self.englishVariant = englishVariant
        self.highContrastMode = highContrastMode
        self.crashTelemetryEnabled = crashTelemetryEnabled
        self.crashTelemetryEndpoint = crashTelemetryEndpoint
        self.preferHaBrain = preferHaBrain
        self.motionLevel = motionLevel
        self.dimScheduleEnabled = dimScheduleEnabled
        self.dimStartHour = dimStartHour
        self.dimEndHour = dimEndHour
        self.themeScheduleEnabled = themeScheduleEnabled
        self.darkStartHour = darkStartHour
        self.lightStartHour = lightStartHour
        self.redactHardwareIds = redactHardwareIds
        self.densityMode = densityMode
        self.mediaDisplaySkin = mediaDisplaySkin
        self.musicAssistantEnabled = musicAssistantEnabled
        self.musicAssistantUrl = musicAssistantUrl
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        homeName = try c.decodeIfPresent(String.self, forKey: .homeName) ?? ""
        haLocalUrl = try c.decodeIfPresent(String.self, forKey: .haLocalUrl) ?? ""
        haRemoteUrl = try c.decodeIfPresent(String.self, forKey: .haRemoteUrl) ?? ""
        authMode = try c.decodeIfPresent(String.self, forKey: .authMode) ?? Self.authToken
        oauthClientId = try c.decodeIfPresent(String.self, forKey: .oauthClientId) ?? ""
        enable3d = try c.decodeIfPresent(Bool.self, forKey: .enable3d) ?? false
        device3dOverride = try c.decodeIfPresent(Bool.self, forKey: .device3dOverride)
        houseLocalUrl = try c.decodeIfPresent(String.self, forKey: .houseLocalUrl) ?? ""
        houseRemoteUrl = try c.decodeIfPresent(String.self, forKey: .houseRemoteUrl) ?? ""
        otaUrl = try c.decodeIfPresent(String.self, forKey: .otaUrl) ?? ""
        homeWifiSsid = try c.decodeIfPresent(String.self, forKey: .homeWifiSsid) ?? ""
        setupComplete = try c.decodeIfPresent(Bool.self, forKey: .setupComplete) ?? false
        entities = try c.decodeIfPresent(EntityConfig.self, forKey: .entities) ?? EntityConfig()
        lastSyncedConfigAt = try c.decodeIfPresent(Int64.self, forKey: .lastSyncedConfigAt) ?? 0
        uiMode = try c.decodeIfPresent(String.self, forKey: .uiMode) ?? Self.uiModeStandard
        activeHomeId = try c.decodeIfPresent(String.self, forKey: .activeHomeId) ?? "primary"
        savedHomes = try c.decodeIfPresent([HomeProfile].self, forKey: .savedHomes) ?? []
        unitSystemPref = try c.decodeIfPresent(String.self, forKey: .unitSystemPref) ?? ResolvedUnitPrefs.prefAuto
        clockFormatPref = try c.decodeIfPresent(String.self, forKey: .clockFormatPref) ?? ResolvedUnitPrefs.clockAuto
        englishVariant = try c.decodeIfPresent(String.self, forKey: .englishVariant) ?? ResolvedUnitPrefs.langAuto
        highContrastMode = try c.decodeIfPresent(String.self, forKey: .highContrastMode) ?? Self.contrastAuto
        crashTelemetryEnabled = try c.decodeIfPresent(Bool.self, forKey: .crashTelemetryEnabled) ?? false
        crashTelemetryEndpoint = try c.decodeIfPresent(String.self, forKey: .crashTelemetryEndpoint) ?? ""
        preferHaBrain = try c.decodeIfPresent(Bool.self, forKey: .preferHaBrain) ?? true
        motionLevel = try c.decodeIfPresent(String.self, forKey: .motionLevel) ?? "full"
        dimScheduleEnabled = try c.decodeIfPresent(Bool.self, forKey: .dimScheduleEnabled) ?? false
        dimStartHour = try c.decodeIfPresent(Int.self, forKey: .dimStartHour) ?? 21
        dimEndHour = try c.decodeIfPresent(Int.self, forKey: .dimEndHour) ?? 5
        themeScheduleEnabled = try c.decodeIfPresent(Bool.self, forKey: .themeScheduleEnabled) ?? false
        darkStartHour = try c.decodeIfPresent(Int.self, forKey: .darkStartHour) ?? 19
        lightStartHour = try c.decodeIfPresent(Int.self, forKey: .lightStartHour) ?? 7
        redactHardwareIds = try c.decodeIfPresent(Bool.self, forKey: .redactHardwareIds) ?? false
        densityMode = try c.decodeIfPresent(String.self, forKey: .densityMode) ?? Self.densityGlance
        mediaDisplaySkin = try c.decodeIfPresent(String.self, forKey: .mediaDisplaySkin) ?? "modern"
        musicAssistantEnabled = try c.decodeIfPresent(Bool.self, forKey: .musicAssistantEnabled) ?? false
        musicAssistantUrl = try c.decodeIfPresent(String.self, forKey: .musicAssistantUrl) ?? ""
    }

    public var hasHaUrl: Bool { !haLocalUrl.isBlank || !haRemoteUrl.isBlank }
    public var hasHouseUrl: Bool { !houseLocalUrl.isBlank || !houseRemoteUrl.isBlank }
    public var effectiveEnable3d: Bool { device3dOverride ?? enable3d }
    public var hasHouseServer: Bool { effectiveEnable3d && hasHouseUrl }
    public var haAuthBase: String { haRemoteUrl.isBlank ? haLocalUrl : haRemoteUrl }
    public var effectiveOtaUrl: String { otaUrl.isBlank ? houseRemoteUrl : otaUrl }

    public func toSharedHomeConfig(updatedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> SharedHomeConfig {
        SharedHomeConfig(
            version: 1,
            updatedAt: updatedAt,
            homeName: homeName,
            enable3d: enable3d,
            houseLocalUrl: houseLocalUrl,
            houseRemoteUrl: houseRemoteUrl,
            otaUrl: otaUrl,
            entities: entities.sanitizedForSharedSync()
        )
    }

    public func withSharedHomeConfig(_ shared: SharedHomeConfig) -> AppConfig {
        var copy = self
        copy.homeName = shared.homeName.isBlank ? homeName : shared.homeName
        copy.enable3d = shared.enable3d
        copy.houseLocalUrl = shared.houseLocalUrl
        copy.houseRemoteUrl = shared.houseRemoteUrl
        copy.otaUrl = shared.otaUrl
        copy.entities = shared.entities
        copy.lastSyncedConfigAt = shared.updatedAt > 0
            ? shared.updatedAt
            : Int64(Date().timeIntervalSince1970 * 1000)
        return copy
    }

    public static func buildLovelaceConfigDoc(_ shared: SharedHomeConfig) -> JSONObject {
        let encoded = (try? JSONValue.fromEncodable(shared)) ?? .object([:])
        return [
            "title": .string("House Console Config"),
            "views": .array([]),
            "house_console_config": encoded,
        ]
    }

    public static func mergeJsonPreservingUnknown(_ existing: JSONObject, _ incoming: JSONObject) -> JSONObject {
        var out = existing
        for (k, v) in incoming {
            if case let .object(prevObj) = existing[k], case let .object(nextObj) = v {
                out[k] = .object(mergeJsonPreservingUnknown(prevObj, nextObj))
            } else if k == "evs", case let .array(prevArr) = existing[k], case let .array(nextArr) = v {
                if nextArr.isEmpty && !prevArr.isEmpty {
                    out[k] = .array(prevArr)
                } else {
                    let mergedArr: [JSONValue] = nextArr.enumerated().map { idx, item in
                        if case let .object(nextObj) = item,
                           idx < prevArr.count,
                           case let .object(prevObj) = prevArr[idx] {
                            return .object(mergeJsonPreservingUnknown(prevObj, nextObj))
                        }
                        return item
                    }
                    out[k] = .array(mergedArr)
                }
            } else {
                out[k] = v
            }
        }
        return out
    }

    public static func mergeLovelaceConfigDoc(_ existingDoc: JSONObject?, _ incomingDoc: JSONObject) -> JSONObject {
        guard let existingDoc else { return incomingDoc }
        return mergeJsonPreservingUnknown(existingDoc, incomingDoc)
    }

    public static func parseSharedFromLovelaceDoc(_ doc: JSONObject) -> SharedHomeConfig? {
        guard let raw = doc["house_console_config"] else { return nil }
        return decodeSharedValue(raw)
    }

    public static func parseSharedFromHaEntity(state: String, attrs: JSONObject) -> SharedHomeConfig? {
        guard let rawConfig = attrs["config"], var parsed = decodeSharedValue(rawConfig) else {
            return nil
        }
        let stateTs = Int64(state) ?? 0
        if parsed.updatedAt <= 0 && stateTs > 0 {
            parsed.updatedAt = stateTs
        }
        return parsed
    }

    public static func buildHaConfigEventPayload(_ shared: SharedHomeConfig) -> JSONObject {
        let encoded = (try? JSONValue.fromEncodable(shared)) ?? .object([:])
        return [
            "updatedAt": .int(shared.updatedAt),
            "config": encoded,
        ]
    }

    public static func normalizeUrl(_ raw: String, defaultHttps: Bool = false) -> String {
        var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while trimmed.hasSuffix("/") {
            trimmed.removeLast()
        }
        if trimmed.isBlank { return "" }
        let low = trimmed.lowercased()
        if low.hasPrefix("http://") || low.hasPrefix("https://") {
            return trimmed
        }
        let scheme = (defaultHttps && !Endpoints.isLocalAddress("http://\(trimmed)")) ? "https" : "http"
        return "\(scheme)://\(trimmed)"
    }

    private static func decodeSharedValue(_ raw: JSONValue) -> SharedHomeConfig? {
        switch raw {
        case .object:
            return try? raw.decode(SharedHomeConfig.self)
        case .string(let s) where !s.isBlank:
            guard let data = s.data(using: .utf8) else { return nil }
            return try? JSONDecoder().decode(SharedHomeConfig.self, from: data)
        default:
            return nil
        }
    }
}

public final class AppConfigStore: @unchecked Sendable {
    private static let keyJson = "house_console.app_config.json"
    private static let keyGuestWifiPass = "guest-stay-wifi-password"

    private let lock = NSLock()
    private let store: KeyValueStore
    private let secrets: SecretStore?
    private var _current: AppConfig
    private var continuations: [UUID: AsyncStream<AppConfig>.Continuation] = [:]
    private let onResetEndpoints: (@Sendable () -> Void)?

    public init(
        store: KeyValueStore = UserDefaultsKeyValueStore(),
        secrets: SecretStore? = nil,
        onResetEndpoints: (@Sendable () -> Void)? = nil
    ) {
        self.store = store
        self.secrets = secrets
        self.onResetEndpoints = onResetEndpoints
        if let raw = store.string(forKey: Self.keyJson),
           !raw.isBlank,
           let data = raw.data(using: .utf8),
           var decoded = try? JSONDecoder().decode(AppConfig.self, from: data) {
            let legacyWifi = decoded.entities.guestStay.wifiPassword.trimmingCharacters(in: .whitespacesAndNewlines)
            if let secrets {
                let storedWifi = secrets.get(Self.keyGuestWifiPass) ?? ""
                let effective = storedWifi.isBlank ? legacyWifi : storedWifi
                if !legacyWifi.isEmpty {
                    if storedWifi.isBlank {
                        secrets.put(Self.keyGuestWifiPass, value: legacyWifi)
                    }
                    decoded.entities.guestStay.wifiPassword = ""
                    let enc = JSONEncoder()
                    enc.outputFormatting = [.prettyPrinted, .sortedKeys]
                    if let d = try? enc.encode(decoded), let s = String(data: d, encoding: .utf8) {
                        store.set(s, forKey: Self.keyJson)
                    }
                }
                decoded.entities.guestStay.wifiPassword = effective
            }
            self._current = decoded
        } else {
            self._current = AppConfig()
        }
    }

    public var current: AppConfig {
        lock.lock()
        defer { lock.unlock() }
        return _current
    }

    public func updates() -> AsyncStream<AppConfig> {
        let id = UUID()
        return AsyncStream { continuation in
            lock.lock()
            let snapshot = _current
            continuations[id] = continuation
            lock.unlock()
            continuation.yield(snapshot)
            continuation.onTermination = { [weak self] _ in
                self?.removeContinuation(id)
            }
        }
    }

    private func removeContinuation(_ id: UUID) {
        lock.lock()
        continuations.removeValue(forKey: id)
        lock.unlock()
    }

    public func save(_ updated: AppConfig) {
        var clean = updated
        clean.homeName = updated.homeName.trimmingCharacters(in: .whitespacesAndNewlines)
        clean.haLocalUrl = AppConfig.normalizeUrl(updated.haLocalUrl)
        clean.haRemoteUrl = AppConfig.normalizeUrl(updated.haRemoteUrl, defaultHttps: true)
        clean.oauthClientId = updated.oauthClientId.trimmingCharacters(in: .whitespacesAndNewlines)
        clean.houseLocalUrl = AppConfig.normalizeUrl(updated.houseLocalUrl)
        clean.houseRemoteUrl = AppConfig.normalizeUrl(updated.houseRemoteUrl, defaultHttps: true)
        clean.otaUrl = AppConfig.normalizeUrl(updated.otaUrl, defaultHttps: true)

        if let secrets {
            let wifiPass = clean.entities.guestStay.wifiPassword.trimmingCharacters(in: .whitespacesAndNewlines)
            secrets.put(Self.keyGuestWifiPass, value: wifiPass.isEmpty ? nil : wifiPass)
        }
        var diskClean = clean
        if secrets != nil {
            diskClean.entities.guestStay.wifiPassword = ""
        }

        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        if let data = try? encoder.encode(diskClean), let str = String(data: data, encoding: .utf8) {
            store.set(str, forKey: Self.keyJson)
        }

        lock.lock()
        _current = clean
        let targets = Array(continuations.values)
        lock.unlock()

        for c in targets {
            c.yield(clean)
        }
        onResetEndpoints?()
    }

    public func clearHouseholdDataOnSignOut() {
        secrets?.put(Self.keyGuestWifiPass, value: nil)
        var copy = current
        copy.entities = EntityConfig()
        copy.lastSyncedConfigAt = 0
        save(copy)
    }

    public func update(_ transform: (inout AppConfig) -> Void) {
        var copy = current
        transform(&copy)
        save(copy)
    }

    public func exportJson() -> String {
        var stripped = current
        stripped.entities = stripped.entities.sanitizedForSharedSync()
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        guard let data = try? encoder.encode(stripped) else { return "{}" }
        return String(decoding: data, as: UTF8.self)
    }

    public func importJson(_ raw: String) -> Result<AppConfig, Error> {
        do {
            guard let data = raw.data(using: .utf8) else {
                throw DecodingError.dataCorrupted(.init(codingPath: [], debugDescription: "Invalid UTF-8"))
            }
            var parsed = try JSONDecoder().decode(AppConfig.self, from: data)
            parsed.setupComplete = current.setupComplete || parsed.setupComplete
            save(parsed)
            return .success(current)
        } catch {
            return .failure(error)
        }
    }

    @discardableResult
    public func applySharedConfig(_ shared: SharedHomeConfig, force: Bool = false) -> Bool {
        let cur = current
        let localEmpty = !cur.entities.hasAnyEntityMapping() && shared.entities.hasAnyEntityMapping()
        if !force && !localEmpty {
            if shared.updatedAt > 0 && shared.updatedAt <= cur.lastSyncedConfigAt { return false }
            if shared.updatedAt <= 0 && cur.lastSyncedConfigAt > 0 { return false }
        }
        let merged = cur.withSharedHomeConfig(shared)
        if merged == cur { return false }
        save(merged)
        return true
    }

    public func markConfigSynced(updatedAt: Int64) {
        if updatedAt > current.lastSyncedConfigAt {
            var copy = current
            copy.lastSyncedConfigAt = updatedAt
            save(copy)
        }
    }
}

public extension String {
    var isBlank: Bool {
        trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var nilIfBlank: String? {
        isBlank ? nil : self
    }
}

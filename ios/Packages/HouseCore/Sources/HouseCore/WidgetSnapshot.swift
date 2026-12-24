import Foundation

// MARK: - Shared App Group Constants

public enum HouseSharedGroup {
    /// Shared App Group identifier linking `HouseConsole` and `HouseWidgets`.
    public static let suiteName = "group.com.houseconsole.shared"
    public static let snapshotKey = "house_console.widget_snapshot.v1"
    /// Shared Keychain access group (suffix) matching `HouseConsole.entitlements` and `HouseWidgets.entitlements`.
    public static let keychainAccessGroup = "com.houseconsole.shared"

    /// Returns the shared App Group `UserDefaults` when available, gracefully falling back to `.standard`.
    public static func sharedDefaults() -> UserDefaults {
        UserDefaults(suiteName: suiteName) ?? .standard
    }
}

// MARK: - Verified Indoor Safety & Leak Sensor Filter

public enum SafetyAlertFilter {
    private static let safetyDeviceClasses: Set<String> = [
        "smoke", "carbon_monoxide", "gas", "moisture", "safety",
    ]

    private static let nonLeakMoistureTokens: Set<String> = [
        "rain", "raining", "rainfall", "raindrop", "raindrops",
        "weather", "bom", "forecast", "precipitation", "precip", "drizzle", "dew",
        "outdoor", "outside",
        "soil", "plant", "plants", "lawn", "garden", "turf", "irrigation", "sprinkler", "sprinklers",
        "windshield", "wiper",
    ]

    /// Returns true if `entity` is an active life-safety or indoor water-leak sensor.
    /// Excludes user-excluded entities, EV sensors, and outdoor weather/rain/soil/garden
    /// `moisture` binary sensors (e.g., `BOM Weather Raining`) via whole-token matching.
    public static func isSafetyEmergencySensor(_ entity: Entity, config: AppConfig) -> Bool {
        guard entity.domain == "binary_sensor", entity.available, entity.isOn else { return false }
        if config.entities.excludedEntities.contains(entity.id) { return false }
        if EntityResolver.isEvEntity(config: config, entityId: entity.id) { return false }
        guard let dc = entity.str("device_class")?.lowercased(), safetyDeviceClasses.contains(dc) else {
            return false
        }
        if dc == "moisture" {
            let idLow = entity.id.lowercased()
            if idLow.contains("weather") || idLow.contains("irrigation") || idLow.contains("sprinkler") {
                return false
            }
            let tokens = tokenize("\(entity.id) \(entity.name)")
            if tokens.contains(where: { nonLeakMoistureTokens.contains($0) }) {
                return false
            }
        }
        return true
    }

    private static func tokenize(_ text: String) -> Set<String> {
        var out: Set<String> = []
        var current = ""
        for scalar in text.lowercased().unicodeScalars {
            if CharacterSet.alphanumerics.contains(scalar) {
                current.unicodeScalars.append(scalar)
            } else if !current.isEmpty {
                out.insert(current)
                current.removeAll(keepingCapacity: true)
            }
        }
        if !current.isEmpty { out.insert(current) }
        return out
    }
}

// MARK: - Widget Snapshot Model

public struct WidgetSnapshot: Codable, Equatable, Sendable {
    public var homeName: String
    public var updatedAtMs: Int64
    public var isOnline: Bool

    public var lightsOn: Int
    public var lightsTotal: Int
    public var litLightIds: [String]

    public var climatesActive: Int
    public var indoorTempC: Double?

    public var coversOpen: Int
    public var coversTotal: Int
    public var openCoverIds: [String]

    public var primaryLockId: String?
    public var primaryLockName: String?
    public var primaryLockLocked: Bool?
    public var alarmState: String?

    public var peopleHome: [String]
    public var weatherCondition: String?
    public var weatherTempC: Double?

    public var solarKw: Double?
    public var loadKw: Double?
    public var gridKw: Double?
    public var batterySoc: Double?
    public var batteryKw: Double?
    public var freePower: Bool

    public var evName: String?
    public var evBatteryPct: Double?
    public var evRangeKm: Double?
    public var evState: String?

    public var activeAlertTitle: String?
    public var activeAlertArea: String?
    public var activeAlertIsLeak: Bool

    public var has3DHouse: Bool
    public var isRestricted: Bool
    public var isFahrenheit: Bool
    public var isImperialDistance: Bool

    public var peopleHomeCount: Int { peopleHome.count }

    public func formattedIndoorTemp(decimals: Int = 0, includeUnit: Bool = false) -> String? {
        guard let t = indoorTempC else { return nil }
        return HouseUnits.formatDisplayTemp(
            HouseUnits.cToDisplay(t, isFahrenheit: isFahrenheit),
            decimals: decimals,
            includeUnit: includeUnit,
            isFahrenheit: isFahrenheit
        )
    }

    public func formattedWeatherTemp(decimals: Int = 0, includeUnit: Bool = false) -> String? {
        guard let t = weatherTempC else { return nil }
        return HouseUnits.formatDisplayTemp(
            HouseUnits.cToDisplay(t, isFahrenheit: isFahrenheit),
            decimals: decimals,
            includeUnit: includeUnit,
            isFahrenheit: isFahrenheit
        )
    }

    public func formattedEvRange() -> String? {
        guard let r = evRangeKm else { return nil }
        return HouseUnits.formatDistanceKm(r, imperial: isImperialDistance)
    }

    public init(
        homeName: String = "Home",
        updatedAtMs: Int64 = 0,
        isOnline: Bool = false,
        lightsOn: Int = 0,
        lightsTotal: Int = 0,
        litLightIds: [String] = [],
        climatesActive: Int = 0,
        indoorTempC: Double? = nil,
        coversOpen: Int = 0,
        coversTotal: Int = 0,
        openCoverIds: [String] = [],
        primaryLockId: String? = nil,
        primaryLockName: String? = nil,
        primaryLockLocked: Bool? = nil,
        alarmState: String? = nil,
        peopleHome: [String] = [],
        weatherCondition: String? = nil,
        weatherTempC: Double? = nil,
        solarKw: Double? = nil,
        loadKw: Double? = nil,
        gridKw: Double? = nil,
        batterySoc: Double? = nil,
        batteryKw: Double? = nil,
        freePower: Bool = false,
        evName: String? = nil,
        evBatteryPct: Double? = nil,
        evRangeKm: Double? = nil,
        evState: String? = nil,
        activeAlertTitle: String? = nil,
        activeAlertArea: String? = nil,
        activeAlertIsLeak: Bool = false,
        has3DHouse: Bool = false,
        isRestricted: Bool = false,
        isFahrenheit: Bool = false,
        isImperialDistance: Bool = false
    ) {
        self.homeName = homeName
        self.updatedAtMs = updatedAtMs
        self.isOnline = isOnline
        self.lightsOn = lightsOn
        self.lightsTotal = lightsTotal
        self.litLightIds = litLightIds
        self.climatesActive = climatesActive
        self.indoorTempC = indoorTempC
        self.coversOpen = coversOpen
        self.coversTotal = coversTotal
        self.openCoverIds = openCoverIds
        self.primaryLockId = primaryLockId
        self.primaryLockName = primaryLockName
        self.primaryLockLocked = primaryLockLocked
        self.alarmState = alarmState
        self.peopleHome = peopleHome
        self.weatherCondition = weatherCondition
        self.weatherTempC = weatherTempC
        self.solarKw = solarKw
        self.loadKw = loadKw
        self.gridKw = gridKw
        self.batterySoc = batterySoc
        self.batteryKw = batteryKw
        self.freePower = freePower
        self.evName = evName
        self.evBatteryPct = evBatteryPct
        self.evRangeKm = evRangeKm
        self.evState = evState
        self.activeAlertTitle = activeAlertTitle
        self.activeAlertArea = activeAlertArea
        self.activeAlertIsLeak = activeAlertIsLeak
        self.has3DHouse = has3DHouse
        self.isRestricted = isRestricted
        self.isFahrenheit = isFahrenheit
        self.isImperialDistance = isImperialDistance
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        homeName = try c.decodeIfPresent(String.self, forKey: .homeName) ?? "Home"
        updatedAtMs = try c.decodeIfPresent(Int64.self, forKey: .updatedAtMs) ?? 0
        isOnline = try c.decodeIfPresent(Bool.self, forKey: .isOnline) ?? false
        lightsOn = try c.decodeIfPresent(Int.self, forKey: .lightsOn) ?? 0
        lightsTotal = try c.decodeIfPresent(Int.self, forKey: .lightsTotal) ?? 0
        litLightIds = try c.decodeIfPresent([String].self, forKey: .litLightIds) ?? []
        climatesActive = try c.decodeIfPresent(Int.self, forKey: .climatesActive) ?? 0
        indoorTempC = try c.decodeIfPresent(Double.self, forKey: .indoorTempC)
        coversOpen = try c.decodeIfPresent(Int.self, forKey: .coversOpen) ?? 0
        coversTotal = try c.decodeIfPresent(Int.self, forKey: .coversTotal) ?? 0
        openCoverIds = try c.decodeIfPresent([String].self, forKey: .openCoverIds) ?? []
        primaryLockId = try c.decodeIfPresent(String.self, forKey: .primaryLockId)
        primaryLockName = try c.decodeIfPresent(String.self, forKey: .primaryLockName)
        primaryLockLocked = try c.decodeIfPresent(Bool.self, forKey: .primaryLockLocked)
        alarmState = try c.decodeIfPresent(String.self, forKey: .alarmState)
        peopleHome = try c.decodeIfPresent([String].self, forKey: .peopleHome) ?? []
        weatherCondition = try c.decodeIfPresent(String.self, forKey: .weatherCondition)
        weatherTempC = try c.decodeIfPresent(Double.self, forKey: .weatherTempC)
        solarKw = try c.decodeIfPresent(Double.self, forKey: .solarKw)
        loadKw = try c.decodeIfPresent(Double.self, forKey: .loadKw)
        gridKw = try c.decodeIfPresent(Double.self, forKey: .gridKw)
        batterySoc = try c.decodeIfPresent(Double.self, forKey: .batterySoc)
        batteryKw = try c.decodeIfPresent(Double.self, forKey: .batteryKw)
        freePower = try c.decodeIfPresent(Bool.self, forKey: .freePower) ?? false
        evName = try c.decodeIfPresent(String.self, forKey: .evName)
        evBatteryPct = try c.decodeIfPresent(Double.self, forKey: .evBatteryPct)
        evRangeKm = try c.decodeIfPresent(Double.self, forKey: .evRangeKm)
        evState = try c.decodeIfPresent(String.self, forKey: .evState)
        activeAlertTitle = try c.decodeIfPresent(String.self, forKey: .activeAlertTitle)
        activeAlertArea = try c.decodeIfPresent(String.self, forKey: .activeAlertArea)
        activeAlertIsLeak = try c.decodeIfPresent(Bool.self, forKey: .activeAlertIsLeak) ?? false
        has3DHouse = try c.decodeIfPresent(Bool.self, forKey: .has3DHouse) ?? false
        isRestricted = try c.decodeIfPresent(Bool.self, forKey: .isRestricted) ?? false
        isFahrenheit = try c.decodeIfPresent(Bool.self, forKey: .isFahrenheit) ?? false
        isImperialDistance = try c.decodeIfPresent(Bool.self, forKey: .isImperialDistance) ?? false
    }

    public var batteryStateLabel: String {
        guard let kw = batteryKw else { return "Steady" }
        if kw > 0.1 { return "Charging" }
        if kw < -0.1 { return "Discharging" }
        return "Steady"
    }

    public var spokenSummary: String {
        var parts: [String] = []
        if lightsOn == 0 {
            parts.append("All lights are off")
        } else if lightsOn == 1 {
            parts.append("1 light is on")
        } else {
            parts.append("\(lightsOn) lights are on")
        }
        if let temp = indoorTempC {
            let disp = Int(HouseUnits.cToDisplay(temp, isFahrenheit: isFahrenheit).rounded())
            parts.append("indoor temperature is \(disp) degrees \(isFahrenheit ? "Fahrenheit" : "Celsius")")
        }
        if let locked = primaryLockLocked {
            let name = primaryLockName ?? "front door"
            parts.append("\(name) is \(locked ? "locked" : "unlocked")")
        }
        if let soc = batterySoc {
            parts.append("home battery is at \(Int(soc.rounded())) percent")
        }
        if let alert = activeAlertTitle {
            let loc = activeAlertArea.map { " in \($0)" } ?? ""
            parts.append("Alert: \(alert)\(loc)")
        }
        return parts.joined(separator: ", ") + "."
    }

    public static let placeholder = WidgetSnapshot(
        homeName: "House Console",
        updatedAtMs: Int64(Date().timeIntervalSince1970 * 1000),
        isOnline: true,
        lightsOn: 3,
        lightsTotal: 18,
        litLightIds: [],
        climatesActive: 1,
        indoorTempC: 22.5,
        coversOpen: 2,
        coversTotal: 6,
        openCoverIds: [],
        primaryLockId: "lock.front_door",
        primaryLockName: "Front Door",
        primaryLockLocked: true,
        peopleHome: ["Alex"],
        weatherCondition: "partlycloudy",
        weatherTempC: 23.0,
        solarKw: 4.8,
        loadKw: 1.9,
        gridKw: -0.4,
        batterySoc: 84.0,
        batteryKw: 2.5,
        activeAlertTitle: nil,
        activeAlertArea: nil,
        activeAlertIsLeak: false,
        has3DHouse: true
    )
}

// MARK: - Snapshot Builder

public enum WidgetSnapshotBuilder {
    public static func build(
        config: AppConfig,
        entities: [String: Entity],
        areas: [String: Area],
        areaOf: [String: String],
        hiddenIds: Set<String> = [],
        isOnline: Bool = true,
        isRestricted: Bool = false,
        haUnitSystem: HaUnitSystem = .metric,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> WidgetSnapshot {
        let prefs = ResolvedUnitPrefs.resolve(config: config, haUnitSystem: haUnitSystem)
        let visible = DomainHelpers.visibleEntities(
            entities,
            hiddenIds: hiddenIds,
            excludedIds: Set(config.entities.excludedEntities)
        )

        let lights = visible.values
            .filter { $0.domain == "light" && $0.attrs["entity_id"] == nil && $0.available }
            .sorted { $0.id < $1.id }
        let litLights = lights.filter(\.isOn)

        let climates = visible.values.filter {
            $0.domain == "climate" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.id != config.entities.poolHeater
        }
        let activeClimates = climates.filter { $0.available && $0.state != "off" }.count
        let temps = climates.compactMap { c -> Double? in
            guard let raw = c.double("current_temperature") else { return nil }
            let unit = c.str("temperature_unit") ?? c.str("unit_of_measurement")
            return HouseUnits.tempToC(raw, entityUnit: unit, haDefaultIsF: ClimateIntelligence.climateEntityIsFahrenheit(c, haDefaultIsF: haUnitSystem.isFahrenheit))
        }
        let avgTemp = temps.isEmpty ? nil : temps.reduce(0, +) / Double(temps.count)

        let covers = visible.values.filter {
            $0.domain == "cover" && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.available
        }
        let openCovers = covers.filter { $0.state == "open" || $0.state == "opening" }

        let lock = EntityResolver.primaryLock(config: config, entities: entities)
        let alarm = EntityResolver.primaryAlarm(entities: entities)
        let peopleHome = EntityResolver.people(entities: entities)
            .filter { $0.state == "home" }
            .map { $0.name.split(separator: " ").first.map(String.init) ?? $0.name }

        let energy = EnergySnapshot.from(config: config, entities: entities)
        let gridKw: Double? = {
            if let imp = energy.importKw {
                return imp - (energy.exportKw ?? 0.0)
            }
            if let exp = energy.exportKw {
                return -exp
            }
            return nil
        }()
        let freePower: Bool = !isRestricted && (
            (energy.solarKw.flatMap { s in energy.loadKw.map { s > $0 + 0.15 } } ?? false) ||
            ((energy.exportKw ?? 0.0) > 0.1) ||
            ((energy.soc ?? 0.0) >= 95.0 && (energy.solarKw ?? 0.0) > 0.3)
        )
        let primaryEv = isRestricted ? nil : energy.vehicles.first
        let evState: String? = primaryEv.map { ev in
            if (ev.speedKmh ?? 0.0) > EntityResolver.evDrivingSpeedKmh { return "Driving" }
            let ch = (ev.charging ?? "").lowercased()
            if ch == "on" || ch == "charging" { return "Charging" }
            return "Parked"
        }

        // Check active alarm or verified indoor safety/leak alert
        var alertTitle: String?
        var alertArea: String?
        var alertIsLeak = false

        if let alarm,
           alarm.state == "triggered" || alarm.state == "pending" {
            alertTitle = alarm.state == "triggered" ? "Alarm Triggered" : "Alarm Pending"
        } else if let sensor = entities.values
            .sorted(by: { $0.id < $1.id })
            .first(where: { SafetyAlertFilter.isSafetyEmergencySensor($0, config: config) }) {
            let dc = sensor.str("device_class")?.lowercased()
            alertIsLeak = (dc == "moisture")
            alertTitle = sensor.name
            if let aid = areaOf[sensor.id] {
                alertArea = areas[aid]?.name
            }
        }

        return WidgetSnapshot(
            homeName: EntityResolver.homeName(config: config, entities: entities),
            updatedAtMs: nowMs,
            isOnline: isOnline,
            lightsOn: litLights.count,
            lightsTotal: lights.count,
            litLightIds: litLights.map(\.id),
            climatesActive: activeClimates,
            indoorTempC: avgTemp,
            coversOpen: openCovers.count,
            coversTotal: covers.count,
            openCoverIds: openCovers.map(\.id),
            primaryLockId: lock?.id,
            primaryLockName: lock?.name,
            primaryLockLocked: lock.map { $0.state == "locked" },
            alarmState: alarm?.state,
            peopleHome: peopleHome,
            weatherCondition: EntityResolver.currentWeatherCondition(config: config, entities: entities),
            weatherTempC: EntityResolver.currentWeatherTempC(config: config, entities: entities, haIsFahrenheit: haUnitSystem.isFahrenheit),
            solarKw: isRestricted ? nil : energy.solarKw,
            loadKw: isRestricted ? nil : energy.loadKw,
            gridKw: isRestricted ? nil : gridKw,
            batterySoc: isRestricted ? nil : energy.soc,
            batteryKw: isRestricted ? nil : energy.batteryKw,
            freePower: freePower,
            evName: primaryEv?.name,
            evBatteryPct: primaryEv?.battery,
            evRangeKm: primaryEv?.range.map {
                HouseUnits.distanceToKm($0, unit: primaryEv?.rangeUnit, haDefaultIsMiles: haUnitSystem.isImperialDistance)
            },
            evState: evState,
            activeAlertTitle: alertTitle,
            activeAlertArea: alertArea,
            activeAlertIsLeak: alertIsLeak,
            has3DHouse: config.hasHouseServer && !isRestricted,
            isRestricted: isRestricted,
            isFahrenheit: prefs.isFahrenheit,
            isImperialDistance: prefs.isImperialDistance
        )
    }
}

// MARK: - App Group Snapshot Persistence

public final class WidgetSnapshotStore: @unchecked Sendable {
    private let store: KeyValueStore

    public init(store: KeyValueStore = UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)) {
        self.store = store
    }

    public func save(_ snapshot: WidgetSnapshot) {
        guard let data = try? JSONEncoder().encode(snapshot),
              let str = String(data: data, encoding: .utf8) else { return }
        store.set(str, forKey: HouseSharedGroup.snapshotKey)
    }

    public func load() -> WidgetSnapshot? {
        guard let str = store.string(forKey: HouseSharedGroup.snapshotKey),
              let data = str.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    public func clear() {
        store.set(nil, forKey: HouseSharedGroup.snapshotKey)
    }
}

// MARK: - Standalone Widget & Siri REST Action Executor

public enum WidgetActionError: Error, LocalizedError, Sendable {
    case notConfigured
    case notSignedIn
    case restricted
    case httpFailure(Int)

    public var errorDescription: String? {
        switch self {
        case .notConfigured: return "Home Assistant is not configured yet. Open House Console to complete setup."
        case .notSignedIn: return "Not signed in to Home Assistant. Open House Console to sign in."
        case .restricted: return "This action is restricted for the signed-in user."
        case .httpFailure(let code): return "Home Assistant returned HTTP \(code)."
        }
    }
}

/// Runs quick HA REST service calls directly from WidgetKit interactive buttons, Control Center widgets,
/// and Siri AppIntents without requiring an active WebSocket connection.
public actor WidgetActionExecutor {
    private let http: HAHTTPTransport
    private let auth: HaAuth
    private let endpoints: Endpoints
    private let configStore: AppConfigStore
    private let snapshotStore: WidgetSnapshotStore

    public init(
        http: HAHTTPTransport = URLSessionHTTPTransport(),
        auth: HaAuth,
        endpoints: Endpoints,
        configStore: AppConfigStore,
        snapshotStore: WidgetSnapshotStore = WidgetSnapshotStore()
    ) {
        self.http = http
        self.auth = auth
        self.endpoints = endpoints
        self.configStore = configStore
        self.snapshotStore = snapshotStore
    }

    public func callService(domain: String, service: String, entityIds: [String], extra: JSONObject = [:]) async throws {
        guard configStore.current.hasHaUrl else { throw WidgetActionError.notConfigured }
        let signedIn = await auth.signedIn
        guard signedIn else { throw WidgetActionError.notSignedIn }
        let token = try await auth.token()
        let base = await endpoints.ha()
        guard let url = URL(string: "\(base)/api/services/\(domain)/\(service)") else {
            throw WidgetActionError.notConfigured
        }
        var payload = extra
        if entityIds.count == 1 {
            payload["entity_id"] = .string(entityIds[0])
        } else if !entityIds.isEmpty {
            payload["entity_id"] = .array(entityIds.map { .string($0) })
        }
        let body = try JSONValue.object(payload).encodedData()
        let res = try await http.send(
            HAHTTPRequest(
                url: url,
                method: "POST",
                headers: [
                    "Authorization": "Bearer \(token)",
                    "Content-Type": "application/json",
                ],
                body: body,
                timeout: 12
            )
        )
        guard res.isSuccessful else {
            throw WidgetActionError.httpFailure(res.statusCode)
        }
    }

    private func fetchLiveState(entityId: String) async throws -> String? {
        guard configStore.current.hasHaUrl else { throw WidgetActionError.notConfigured }
        let signedIn = await auth.signedIn
        guard signedIn else { throw WidgetActionError.notSignedIn }
        let token = try await auth.token()
        let base = await endpoints.ha()
        guard let url = URL(string: "\(base)/api/states/\(entityId)") else { return nil }
        let res = try await http.send(
            HAHTTPRequest(
                url: url,
                method: "GET",
                headers: ["Authorization": "Bearer \(token)"],
                timeout: 8
            )
        )
        guard res.isSuccessful,
              let obj = try? JSONValue.parse(res.data).objectValue else {
            return nil
        }
        return obj.str("state")
    }

    @discardableResult
    public func turnOffAllLights() async throws -> Int {
        var snap = snapshotStore.load() ?? WidgetSnapshot()
        if snap.isRestricted { throw WidgetActionError.restricted }
        let ids = snap.litLightIds
        if !ids.isEmpty {
            try await callService(domain: "light", service: "turn_off", entityIds: ids)
        } else {
            try await callService(domain: "light", service: "turn_off", entityIds: ["all"])
        }
        let turnedOffCount = max(ids.count, snap.lightsOn)
        snap.lightsOn = 0
        snap.litLightIds = []
        snap.updatedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        snapshotStore.save(snap)
        return turnedOffCount
    }

    @discardableResult
    public func togglePrimaryLock(forceLock: Bool? = nil) async throws -> Bool {
        var snap = snapshotStore.load() ?? WidgetSnapshot()
        if snap.isRestricted { throw WidgetActionError.restricted }
        guard let lockId = snap.primaryLockId?.nilIfBlank else {
            return true
        }
        let wantLocked: Bool
        if let forceLock {
            wantLocked = forceLock
        } else {
            // Always verify live lock state from HA so a stale snapshot can never silently unlock a locked door.
            let liveState = try? await fetchLiveState(entityId: lockId)
            let currentlyLocked: Bool
            if let liveState {
                currentlyLocked = (liveState == "locked")
            } else {
                // Fail-safe: if live state cannot be queried, lock rather than unlock.
                currentlyLocked = false
            }
            wantLocked = !currentlyLocked
        }
        try await callService(
            domain: "lock",
            service: wantLocked ? "lock" : "unlock",
            entityIds: [lockId]
        )
        snap.primaryLockLocked = wantLocked
        snap.updatedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        snapshotStore.save(snap)
        return wantLocked
    }

    public func runGoodnight() async throws {
        var snap = snapshotStore.load() ?? WidgetSnapshot()
        if snap.isRestricted { throw WidgetActionError.restricted }
        if !snap.litLightIds.isEmpty {
            try await callService(domain: "light", service: "turn_off", entityIds: snap.litLightIds)
        } else if snap.lightsOn > 0 {
            try await callService(domain: "light", service: "turn_off", entityIds: ["all"])
        }
        if !snap.openCoverIds.isEmpty {
            try await callService(domain: "cover", service: "close_cover", entityIds: snap.openCoverIds)
        }
        if let lockId = snap.primaryLockId?.nilIfBlank,
           snap.primaryLockLocked != true {
            try await callService(domain: "lock", service: "lock", entityIds: [lockId])
            snap.primaryLockLocked = true
        }
        snap.lightsOn = 0
        snap.litLightIds = []
        snap.coversOpen = 0
        snap.openCoverIds = []
        snap.updatedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        snapshotStore.save(snap)
    }

    public func runLeaveHome() async throws {
        try await runGoodnight()
    }
}

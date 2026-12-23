import Foundation

// MARK: - Live Energy Snapshot & Thermal Advice

public struct EvLiveStatus: Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var charging: String?
    public var kw: Double?
    public var cable: String?
    public var battery: Double?
    public var range: Double?
    public var whereLabel: String?
    public var atHome: Bool
    public var speedKmh: Double?
    public var lockEntityId: String
    public var climateEntityId: String
    public var rangeUnit: String?

    public init(
        id: String,
        name: String,
        charging: String? = nil,
        kw: Double? = nil,
        cable: String? = nil,
        battery: Double? = nil,
        range: Double? = nil,
        whereLabel: String? = nil,
        atHome: Bool = true,
        speedKmh: Double? = nil,
        lockEntityId: String = "",
        climateEntityId: String = "",
        rangeUnit: String? = nil
    ) {
        self.id = id
        self.name = name
        self.charging = charging
        self.kw = kw
        self.cable = cable
        self.battery = battery
        self.range = range
        self.whereLabel = whereLabel
        self.atHome = atHome
        self.speedKmh = speedKmh
        self.lockEntityId = lockEntityId
        self.climateEntityId = climateEntityId
        self.rangeUnit = rangeUnit
    }
}

/// Live solar, battery, grid, daily totals, Forecast.Solar, and EV readings resolved from `EntityConfig`.
public struct EnergySnapshot: Equatable, Sendable {
    public var solarKw: Double?
    public var pv1Kw: Double?
    public var pv2Kw: Double?
    public var loadKw: Double?
    public var batteryKw: Double? // + charging, - discharging
    public var importKw: Double?
    public var exportKw: Double?
    public var soc: Double?
    public var capacity: Double?
    public var health: Double?
    public var cellTemp: Double?

    public var dailySolar: Double?
    public var dailyImport: Double?
    public var dailyExport: Double?
    public var dailyCharge: Double?
    public var dailyDischarge: Double?
    public var dailyLoad: Double?

    public var forecastToday: Double?
    public var forecastRemaining: Double?
    public var forecastTomorrow: Double?
    public var forecastNowKw: Double?
    public var forecastThisHour: Double?
    public var forecastNextHour: Double?

    public var vehicles: [EvLiveStatus]

    public var hasAnyData: Bool {
        solarKw != nil || loadKw != nil || batteryKw != nil || importKw != nil || exportKw != nil || soc != nil || !vehicles.isEmpty
    }

    public static func from(config: AppConfig, entities: [String: Entity]) -> EnergySnapshot {
        let ec = config.entities

        func rawDouble(_ id: String) -> Double? {
            guard !id.isBlank, let e = entities[id], e.available else { return nil }
            return Double(e.state)
        }

        func powerKw(_ id: String) -> Double? {
            guard !id.isBlank, let e = entities[id], e.available, let v = Double(e.state) else { return nil }
            let unit = (e.str("unit_of_measurement") ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if unit == "w" { return v / 1000.0 }
            return v
        }

        func stateStr(_ id: String) -> String? {
            guard !id.isBlank, let e = entities[id], e.available else { return nil }
            return e.state
        }

        let vehicles: [EvLiveStatus] = ec.resolvedEvs().enumerated().compactMap { idx, ev in
            let bat = rawDouble(ev.batteryLevel)
            let rng = rawDouble(ev.range)
            if bat == nil && rng == nil { return nil }
            let atHome = EntityResolver.isEvAtHome(ev, entities: entities)
            let speed = EntityResolver.evSpeedKmh(ev, entities: entities)
            let title = ev.name.nilIfBlank ?? "EV \(idx + 1)"
            return EvLiveStatus(
                id: ev.prefix.nilIfBlank ?? "ev_\(idx)",
                name: title,
                charging: stateStr(ev.charging),
                kw: powerKw(ev.power),
                cable: stateStr(ev.cable),
                battery: bat,
                range: rng,
                whereLabel: stateStr(ev.location),
                atHome: atHome,
                speedKmh: speed,
                lockEntityId: ev.lock,
                climateEntityId: ev.climate,
                rangeUnit: entities[ev.range]?.str("unit_of_measurement")
            )
        }

        let forecastNowWatts = rawDouble(ec.forecastNow.nilIfBlank ?? "sensor.power_production_now")
        let forecastNowUnit = (entities[ec.forecastNow.nilIfBlank ?? "sensor.power_production_now"]?.str("unit_of_measurement") ?? "W").lowercased()
        let forecastNowKw = forecastNowWatts.map { forecastNowUnit == "kw" ? $0 : $0 / 1000.0 }

        return EnergySnapshot(
            solarKw: powerKw(ec.pvPower),
            pv1Kw: powerKw(ec.pv1Power),
            pv2Kw: powerKw(ec.pv2Power),
            loadKw: powerKw(ec.loadPower),
            batteryKw: powerKw(ec.batteryPower),
            importKw: powerKw(ec.gridImportPower),
            exportKw: powerKw(ec.gridExportPower),
            soc: rawDouble(ec.batterySoc),
            capacity: rawDouble(ec.batteryCapacity),
            health: rawDouble(ec.batterySoh),
            cellTemp: rawDouble(ec.batteryTemp),
            dailySolar: rawDouble(ec.dailyPv),
            dailyImport: rawDouble(ec.dailyGridImport),
            dailyExport: rawDouble(ec.dailyGridExport),
            dailyCharge: rawDouble(ec.dailyBatteryCharge),
            dailyDischarge: rawDouble(ec.dailyBatteryDischarge),
            dailyLoad: rawDouble(ec.dailyLoad),
            forecastToday: rawDouble(ec.forecastToday.nilIfBlank ?? "sensor.energy_production_today"),
            forecastRemaining: rawDouble(ec.forecastRemaining.nilIfBlank ?? "sensor.energy_production_today_remaining"),
            forecastTomorrow: rawDouble(ec.forecastTomorrow.nilIfBlank ?? "sensor.energy_production_tomorrow"),
            forecastNowKw: forecastNowKw,
            forecastThisHour: rawDouble(ec.forecastCurrentHour.nilIfBlank ?? "sensor.energy_current_hour"),
            forecastNextHour: rawDouble(ec.forecastNextHour.nilIfBlank ?? "sensor.energy_next_hour"),
            vehicles: vehicles
        )
    }

    public static func formatPowerKw(_ kw: Double) -> String {
        let absKw = abs(kw)
        if absKw < 1.0 {
            return "\(Int((kw * 1000.0).rounded())) W"
        }
        return String(format: "%.2f kW", kw)
    }
}

public struct ThermalAdvice: Equatable, Sendable {
    public var mode: String // "cool", "heat", "active"
    public var title: String
    public var detail: String
    public var badge: String
    public var actionable: Bool
    public var calls: [ServiceCallSpec]

    public init(mode: String, title: String, detail: String, badge: String, actionable: Bool, calls: [ServiceCallSpec] = []) {
        self.mode = mode
        self.title = title
        self.detail = detail
        self.badge = badge
        self.actionable = actionable
        self.calls = calls
    }

    public static func evaluate(
        config: AppConfig,
        entities: [String: Entity],
        maxTempNext8h: Double? = nil,
        minTempNext10h: Double? = nil,
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> ThermalAdvice? {
        let snap = EnergySnapshot.from(config: config, entities: entities)
        guard let soc = snap.soc else { return nil }
        let sunUp = entities["sun.sun"]?.state == "above_horizon"
        let solar = max(snap.solarKw ?? 0.0, 0.0)
        let load = max(snap.loadKw ?? 0.0, 0.0)
        let exportKw = max(snap.exportKw ?? 0.0, 0.0)
        let batChg = max(snap.batteryKw ?? 0.0, 0.0)
        let surplus = solar - load

        let outTempC = EntityResolver.currentWeatherTempC(config: config, entities: entities, haIsFahrenheit: haIsFahrenheit)
        let bomMaxC = entities["sensor.bom_weather_max_today"].flatMap { s in Double(s.state).map { HouseUnits.tempToC($0, entityUnit: s.str("unit_of_measurement"), haDefaultIsF: haIsFahrenheit) } }
        let bomMinC = entities["sensor.bom_weather_min_today"].flatMap { s in Double(s.state).map { HouseUnits.tempToC($0, entityUnit: s.str("unit_of_measurement"), haDefaultIsF: haIsFahrenheit) } }
        let maxNextC = maxTempNext8h.map { HouseUnits.tempToC($0, entityUnit: EntityResolver.currentWeatherTempUnit(config: config, entities: entities), haDefaultIsF: haIsFahrenheit) }
        let minNextC = minTempNext10h.map { HouseUnits.tempToC($0, entityUnit: EntityResolver.currentWeatherTempUnit(config: config, entities: entities), haDefaultIsF: haIsFahrenheit) }
        let peakAheadC = [maxNextC, bomMaxC, outTempC].compactMap { $0 }.max()
        let lowAheadC = [minNextC, bomMinC, outTempC].compactMap { $0 }.min()

        let configured = config.entities.preconditionClimates
        let acEntities: [Entity]
        if !configured.isEmpty {
            acEntities = configured.compactMap { id in
                entities[id].flatMap { $0.available ? $0 : nil }
            }
        } else {
            acEntities = Array(
                entities.values
                    .filter {
                        $0.domain == "climate" && $0.available &&
                            !EntityResolver.isEvEntity(config: config, entityId: $0.id) &&
                            $0.id != config.entities.poolHeater &&
                            $0.strings("hvac_modes").contains(where: { $0 == "cool" || $0 == "heat" })
                    }
                    .sorted { $0.id < $1.id }
                    .prefix(4)
            )
        }
        guard !acEntities.isEmpty else { return nil }

        let indoorTempsC = acEntities.compactMap { c -> Double? in
            guard let raw = c.double("current_temperature") else { return nil }
            let isF = HouseUnits.isEntityFahrenheit(c, haDefaultIsF: haIsFahrenheit) || ((c.double("min_temp") ?? 0) > 40.0)
            return HouseUnits.tempToC(raw, entityUnit: isF ? "°F" : "°C", haDefaultIsF: isF)
        }
        let avgIndoorC = indoorTempsC.isEmpty ? nil : indoorTempsC.reduce(0, +) / Double(indoorTempsC.count)

        let hasSolarSurplus = sunUp && solar >= 1.2 && soc >= 75.0 && (surplus >= 0.35 || exportKw >= 0.15 || batChg >= 0.35)
        let hasFullBattery = sunUp && ((soc >= 85.0 && solar >= 0.3) || soc >= 90.0)
        guard hasSolarSurplus || hasFullBattery else { return nil }

        let socPct = Int(soc.rounded())
        let solarTxt = EnergySnapshot.formatPowerKw(solar)
        let hotThresholdC = min(max(config.entities.preCoolHotTempC, 22.0), 45.0)
        let hotDay = (peakAheadC.map { $0 >= hotThresholdC } ?? false) || (outTempC.map { $0 >= hotThresholdC } ?? false)

        if hotDay {
            let targetTempC = 21.0
            let needsCool = acEntities.filter { e in
                let isF = HouseUnits.isEntityFahrenheit(e, haDefaultIsF: haIsFahrenheit) || ((e.double("min_temp") ?? 0) > 40.0)
                let spC = e.double("temperature").map { HouseUnits.tempToC($0, entityUnit: isF ? "°F" : "°C", haDefaultIsF: isF) }
                return e.state != "cool" || (spC.map { $0 > targetTempC + 0.5 } ?? false)
            }
            let alreadyCool = avgIndoorC.map { $0 <= 21.5 } ?? false
            let coolDisp = HouseUnits.formatCanonicalTempC(targetTempC, prefs: unitPrefs, decimals: 0, includeUnit: false)
            if !needsCool.isEmpty && !alreadyCool {
                let calls = needsCool.flatMap { e -> [ServiceCallSpec] in
                    let isF = HouseUnits.isEntityFahrenheit(e, haDefaultIsF: haIsFahrenheit) || ((e.double("min_temp") ?? 0) > 40.0)
                    let nativeTemp = HouseUnits.cToEntityUnit(targetTempC, entityUnit: isF ? "°F" : "°C", haDefaultIsF: isF)
                    return [
                        ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: e.id, data: ["hvac_mode": .string("cool")]),
                        ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: e.id, data: ["temperature": .double(nativeTemp)]),
                    ]
                }
                let names = needsCool.map { $0.name.replacingOccurrences(of: " AC", with: "") }.joined(separator: " & ")
                let peakNote = peakAheadC.map { " (\(HouseUnits.formatCanonicalTempC($0, prefs: unitPrefs, decimals: 0, includeUnit: false)) peak)" } ?? ""
                return ThermalAdvice(
                    mode: "cool",
                    title: hasSolarSurplus ? "Pre-cool to \(coolDisp) on free solar" : "Pre-cool to \(coolDisp) on solar & battery",
                    detail: "Solar \(solarTxt) · Battery \(socPct)%\(peakNote). Run \(names) now to bank cool air before sunset.",
                    badge: hasSolarSurplus ? "Free solar" : "Battery \(socPct)%",
                    actionable: true,
                    calls: calls
                )
            }
            let indoorStr = avgIndoorC.map { HouseUnits.formatCanonicalTempC($0, prefs: unitPrefs, decimals: 1, includeUnit: false) } ?? "—"
            return ThermalAdvice(
                mode: "active",
                title: alreadyCool ? "House pre-cooled on solar" : "Pre-cooling on renewable energy",
                detail: "Solar \(solarTxt) · Battery \(socPct)% · Indoor \(indoorStr).",
                badge: "Optimal",
                actionable: false
            )
        }

        let coldAhead = (lowAheadC.map { $0 <= 13.0 } ?? false) || (outTempC.map { $0 <= 15.0 } ?? false)
        if coldAhead {
            let targetTempC = 22.0
            let needsHeat = acEntities.filter { e in
                let isF = HouseUnits.isEntityFahrenheit(e, haDefaultIsF: haIsFahrenheit) || ((e.double("min_temp") ?? 0) > 40.0)
                let spC = e.double("temperature").map { HouseUnits.tempToC($0, entityUnit: isF ? "°F" : "°C", haDefaultIsF: isF) }
                return e.state != "heat" || (spC.map { $0 < targetTempC - 0.5 } ?? false)
            }
            let alreadyWarm = avgIndoorC.map { $0 >= 21.5 } ?? false
            let heatDisp = HouseUnits.formatCanonicalTempC(targetTempC, prefs: unitPrefs, decimals: 0, includeUnit: false)
            if !needsHeat.isEmpty && !alreadyWarm {
                let calls = needsHeat.flatMap { e -> [ServiceCallSpec] in
                    let isF = HouseUnits.isEntityFahrenheit(e, haDefaultIsF: haIsFahrenheit) || ((e.double("min_temp") ?? 0) > 40.0)
                    let nativeTemp = HouseUnits.cToEntityUnit(targetTempC, entityUnit: isF ? "°F" : "°C", haDefaultIsF: isF)
                    return [
                        ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: e.id, data: ["hvac_mode": .string("heat")]),
                        ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: e.id, data: ["temperature": .double(nativeTemp)]),
                    ]
                }
                let names = needsHeat.map { $0.name.replacingOccurrences(of: " AC", with: "") }.joined(separator: " & ")
                return ThermalAdvice(
                    mode: "heat",
                    title: hasSolarSurplus ? "Pre-heat to \(heatDisp) on free solar" : "Pre-heat to \(heatDisp) on solar & battery",
                    detail: "Solar \(solarTxt) · Battery \(socPct)%. Warm \(names) now before evening tariff.",
                    badge: hasSolarSurplus ? "Free solar" : "Battery \(socPct)%",
                    actionable: true,
                    calls: calls
                )
            }
        }
        return nil
    }
}

// MARK: - Weather Forecast & Meteorological Math

public struct ForecastHour: Equatable, Identifiable, Sendable {
    public var id: Int64 { timeMs }
    public var timeMs: Int64
    public var temp: Double?
    public var condition: String?
    public var rainChance: Double?
    public var rainMm: Double

    public init(timeMs: Int64, temp: Double?, condition: String?, rainChance: Double?, rainMm: Double) {
        self.timeMs = timeMs
        self.temp = temp
        self.condition = condition
        self.rainChance = rainChance
        self.rainMm = rainMm
    }
}

public struct ForecastDay: Equatable, Identifiable, Sendable {
    public var id: Int64 { timeMs }
    public var timeMs: Int64
    public var high: Double?
    public var low: Double?
    public var condition: String?
    public var rainChance: Double?
    public var rainMm: Double?

    public init(timeMs: Int64, high: Double?, low: Double?, condition: String?, rainChance: Double?, rainMm: Double? = nil) {
        self.timeMs = timeMs
        self.high = high
        self.low = low
        self.condition = condition
        self.rainChance = rainChance
        self.rainMm = rainMm
    }
}

public struct RainBrief: Equatable, Sendable {
    public var headline: String
    public var detail: String
    public var levels: [Int]

    public init(headline: String, detail: String, levels: [Int]) {
        self.headline = headline
        self.detail = detail
        self.levels = levels
    }
}

public enum WeatherMath {
    private static let compassPoints = [
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
        "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW",
    ]

    public static func parseISO8601Ms(_ raw: String?) -> Int64? {
        guard let raw, !raw.isBlank else { return nil }
        let fmtFrac = ISO8601DateFormatter()
        fmtFrac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = fmtFrac.date(from: raw) {
            return Int64(d.timeIntervalSince1970 * 1000)
        }
        let fmt = ISO8601DateFormatter()
        fmt.formatOptions = [.withInternetDateTime]
        if let d = fmt.date(from: raw) {
            return Int64(d.timeIntervalSince1970 * 1000)
        }
        let dateOnly = DateFormatter()
        dateOnly.locale = Locale(identifier: "en_US_POSIX")
        dateOnly.dateFormat = "yyyy-MM-dd"
        if let d = dateOnly.date(from: raw) {
            return Int64(d.timeIntervalSince1970 * 1000)
        }
        return nil
    }

    public static func parseHourly(_ list: [JSONObject]) -> [ForecastHour] {
        list.compactMap { o in
            guard let ms = parseISO8601Ms(o.str("datetime")) else { return nil }
            return ForecastHour(
                timeMs: ms,
                temp: o.double("temperature"),
                condition: o.str("condition"),
                rainChance: o.double("precipitation_probability"),
                rainMm: o.double("precipitation") ?? 0.0
            )
        }.sorted { $0.timeMs < $1.timeMs }
    }

    public static func parseDaily(_ list: [JSONObject]) -> [ForecastDay] {
        list.compactMap { o in
            guard let ms = parseISO8601Ms(o.str("datetime")) else { return nil }
            return ForecastDay(
                timeMs: ms,
                high: o.double("temperature"),
                low: o.double("templow"),
                condition: o.str("condition"),
                rainChance: o.double("precipitation_probability"),
                rainMm: o.double("precipitation")
            )
        }.sorted { $0.timeMs < $1.timeMs }
    }

    public static func dewPoint(tempC: Double?, humidityPct: Double?) -> Double? {
        guard let t = tempC, let rh = humidityPct, rh > 0.0 else { return nil }
        let g = log(rh / 100.0) + 17.62 * t / (243.12 + t)
        return ((243.12 * g / (17.62 - g)) * 10.0).rounded() / 10.0
    }

    public static func uvLabel(_ uv: Double?) -> String {
        guard let uv else { return "—" }
        if uv < 3 { return "Low" }
        if uv < 6 { return "Moderate" }
        if uv < 8 { return "High" }
        if uv < 11 { return "Very high" }
        return "Extreme"
    }

    public static func aqiLabel(_ aqi: Double?) -> String {
        guard let aqi else { return "No data" }
        if aqi <= 50 { return "Good" }
        if aqi <= 100 { return "Moderate" }
        if aqi <= 150 { return "Poor" }
        return "Unhealthy"
    }

    public static func humidityComfort(_ pct: Double?) -> String {
        guard let pct else { return "" }
        if pct < 30 { return "Dry" }
        if pct <= 60 { return "Comfortable" }
        if pct <= 80 { return "Humid" }
        return "Very humid"
    }

    public static func windBearing(_ raw: String?) -> Double? {
        guard let raw = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        if let deg = Double(raw) {
            return (deg.truncatingRemainder(dividingBy: 360.0) + 360.0).truncatingRemainder(dividingBy: 360.0)
        }
        if let idx = compassPoints.firstIndex(of: raw.uppercased()) {
            return Double(idx) * 22.5
        }
        return nil
    }

    public static func rainLevel(_ hour: ForecastHour) -> Int {
        let chance = hour.rainChance ?? 100.0
        if chance < 40.0 { return 0 }
        let expected = hour.rainMm * chance / 100.0
        if expected >= 4.0 { return 3 }
        if expected >= 1.0 { return 2 }
        return 1
    }

    public static func rainBrief(hourly: [ForecastHour], rainingNow: Bool = false) -> RainBrief {
        let next12 = Array(hourly.prefix(12))
        let levels = next12.map(rainLevel)
        let firstWetIdx = levels.firstIndex(where: { $0 > 0 })
        let peakMm = next12.map(\.rainMm).max() ?? 0.0
        let peakChance = next12.compactMap(\.rainChance).max() ?? 0.0

        if rainingNow {
            if let dryIdx = levels.firstIndex(where: { $0 == 0 }), dryIdx > 0 {
                return RainBrief(
                    headline: "Raining now",
                    detail: "Expected to ease in about \(dryIdx)h · up to \(String(format: "%.1f", peakMm)) mm/h.",
                    levels: levels
                )
            }
            return RainBrief(
                headline: "Rain continuing",
                detail: "Wet conditions expected across the next 12 hours.",
                levels: levels
            )
        }
        if let idx = firstWetIdx {
            let timing = idx == 0 ? "within the hour" : "in about \(idx)h"
            let peakLabel = levels.max() == 3 ? "Heavy rain" : (levels.max() == 2 ? "Rain" : "Light showers")
            return RainBrief(
                headline: "\(peakLabel) \(timing)",
                detail: "Up to \(Int(peakChance.rounded()))% chance · peak \(String(format: "%.1f", peakMm)) mm/h.",
                levels: levels
            )
        }
        return RainBrief(
            headline: "Dry for the next 12 hours",
            detail: peakChance > 0 ? "Peak rain chance \(Int(peakChance.rounded()))%." : "No rain forecast ahead.",
            levels: levels
        )
    }
}

// MARK: - Ambient Energy Flow Kinematics & Conduit Animator

/// Directed power conduits rendered on the Energy ambient screensaver.
public enum EnergyConduitId: String, CaseIterable, Hashable, Sendable {
    case solarHome
    case solarBattery
    case solarGrid
    case batteryHome
    case batteryGrid
    case gridHome
    case gridBattery
    case homeEv
}

/// Directional live kW flow decomposition between Solar, Battery, Grid, Home, and optional EV charging.
public struct AmbientEnergyFlows: Equatable, Sendable {
    public var solarToHome: Double
    public var solarToBattery: Double
    public var solarToGrid: Double
    public var batteryToHome: Double
    public var batteryToGrid: Double
    public var gridToHome: Double
    public var gridToBattery: Double
    public var homeToEv: Double

    public init(
        solarToHome: Double = 0,
        solarToBattery: Double = 0,
        solarToGrid: Double = 0,
        batteryToHome: Double = 0,
        batteryToGrid: Double = 0,
        gridToHome: Double = 0,
        gridToBattery: Double = 0,
        homeToEv: Double = 0
    ) {
        self.solarToHome = solarToHome
        self.solarToBattery = solarToBattery
        self.solarToGrid = solarToGrid
        self.batteryToHome = batteryToHome
        self.batteryToGrid = batteryToGrid
        self.gridToHome = gridToHome
        self.gridToBattery = gridToBattery
        self.homeToEv = homeToEv
    }

    public static func compute(
        solarKw: Double?,
        loadKw: Double?,
        batteryKw: Double?,
        importKw: Double?,
        exportKw: Double?,
        carKw: Double? = nil
    ) -> AmbientEnergyFlows {
        let solar = max(solarKw ?? 0.0, 0.0)
        let load = max(loadKw ?? 0.0, 0.0)
        let batCharge = max(batteryKw ?? 0.0, 0.0)
        let batDischarge = max(-(batteryKw ?? 0.0), 0.0)
        let imp = max(importKw ?? 0.0, 0.0)
        let exp = max(exportKw ?? 0.0, 0.0)
        let ev = max(carKw ?? 0.0, 0.0)

        let solarToHome = min(solar, load)
        let solarAfterHome = max(solar - solarToHome, 0.0)
        let solarToBattery = min(solarAfterHome, batCharge)
        let solarAfterBat = max(solarAfterHome - solarToBattery, 0.0)
        let solarToGrid = min(solarAfterBat, exp)

        let loadAfterSolar = max(load - solarToHome, 0.0)
        let batteryToHome = min(batDischarge, loadAfterSolar)
        let batAfterHome = max(batDischarge - batteryToHome, 0.0)
        let expRemaining = max(exp - solarToGrid, 0.0)
        let batteryToGrid = min(batAfterHome, expRemaining)

        let loadRemaining = max(loadAfterSolar - batteryToHome, 0.0)
        let gridToHome = min(imp, loadRemaining)
        let impAfterHome = max(imp - gridToHome, 0.0)
        let batChargeRemaining = max(batCharge - solarToBattery, 0.0)
        let gridToBattery = min(impAfterHome, batChargeRemaining)

        return AmbientEnergyFlows(
            solarToHome: solarToHome,
            solarToBattery: solarToBattery,
            solarToGrid: solarToGrid,
            batteryToHome: batteryToHome,
            batteryToGrid: batteryToGrid,
            gridToHome: gridToHome,
            gridToBattery: gridToBattery,
            homeToEv: ev
        )
    }

    public static func from(_ snapshot: EnergySnapshot) -> AmbientEnergyFlows {
        let carKw = snapshot.vehicles.compactMap(\.kw).filter { $0 > 0.05 }.reduce(0.0, +)
        return compute(
            solarKw: snapshot.solarKw,
            loadKw: snapshot.loadKw,
            batteryKw: snapshot.batteryKw,
            importKw: snapshot.importKw,
            exportKw: snapshot.exportKw,
            carKw: carKw > 0.05 ? carKw : nil
        )
    }

    public func kw(for id: EnergyConduitId) -> Double {
        switch id {
        case .solarHome: return solarToHome
        case .solarBattery: return solarToBattery
        case .solarGrid: return solarToGrid
        case .batteryHome: return batteryToHome
        case .batteryGrid: return batteryToGrid
        case .gridHome: return gridToHome
        case .gridBattery: return gridToBattery
        case .homeEv: return homeToEv
        }
    }
}

/// Visual kinematics for a power conduit scaled dynamically from live kW flow.
/// Matches Android `EnergyConduitAnimator.flowKinematics(kw)`.
public struct EnergyConduitKinematics: Equatable, Sendable {
    /// Normalized intensity in `[0.12 .. 1.0]` driving stroke weight, glow, and photon size.
    public let intensity: Double
    /// Travel speed along the normalized conduit `[0 .. 1]` in curve-lengths per second (`0.13 .. 1.00`).
    public let speed: Double
    /// Continuous target number of concurrent dots along a full conduit (`1.0 .. 8.0`).
    public let effectiveDots: Double
    /// Rounded integer dot count (`1 .. 8`).
    public let dotCount: Int
    /// Normalized spacing between consecutive dot launches at the source (`1 / effectiveDots`).
    public let emitSpacing: Double

    public static func forPowerKw(_ kw: Double) -> EnergyConduitKinematics {
        let safeKw = max(0.0, kw)
        let norm = pow(min(safeKw / 10.0, 1.0), 0.58)
        let intensity = 0.12 + 0.88 * norm
        let speed = 0.13 + 0.87 * norm
        let densityNorm = pow(min(max(safeKw - 0.15, 0.0) / 9.85, 1.0), 0.68)
        let effectiveDots = 1.0 + 7.0 * densityNorm
        let dotCount = min(max(Int(effectiveDots.rounded()), 1), 8)
        let emitSpacing = 1.0 / effectiveDots
        return EnergyConduitKinematics(
            intensity: intensity,
            speed: speed,
            effectiveDots: effectiveDots,
            dotCount: dotCount,
            emitSpacing: emitSpacing
        )
    }
}

public struct EnergyConduitSegment: Equatable, Sendable {
    public var tailT: Double
    public var headT: Double
    public var active: Bool
    public var intensity: Double
    public var speed: Double
    public var emitSpacing: Double

    public init(tailT: Double, headT: Double, active: Bool, intensity: Double, speed: Double, emitSpacing: Double) {
        self.tailT = tailT
        self.headT = headT
        self.active = active
        self.intensity = intensity
        self.speed = speed
        self.emitSpacing = emitSpacing
    }
}

public struct EnergyConduitParticle: Equatable, Sendable {
    public var t: Double
    public var speed: Double
    public var intensity: Double

    public init(t: Double, speed: Double, intensity: Double) {
        self.t = t
        self.speed = speed
        self.intensity = intensity
    }
}

public struct EnergyConduitChannel: Equatable, Sendable {
    public var segments: [EnergyConduitSegment] = []
    public var particles: [EnergyConduitParticle] = []

    public init() {}

    public var hasVisibleState: Bool {
        !segments.isEmpty || !particles.isEmpty
    }

    public func sourcePinAlpha() -> Double {
        guard let minTail = segments.map(\.tailT).min() else { return 0.0 }
        return min(max((0.10 - minTail) / 0.10, 0.0), 1.0)
    }

    public func destPinAlpha() -> Double {
        var best = 0.0
        for seg in segments {
            let arrival = min(max((seg.headT - 0.90) / 0.10, 0.0), 1.0)
            let drain = min(max((1.0 - seg.tailT) / 0.10, 0.0), 1.0)
            best = max(best, min(arrival, drain))
        }
        return best
    }
}

/// Stateful frame-driven animator for all 8 directed Energy ambient conduits.
/// Scales both dot travel speed and concurrent dot density smoothly with live kW.
public struct EnergyConduitAnimator: Equatable, Sendable {
    public let activeThresholdKw: Double
    private var channels: [EnergyConduitId: EnergyConduitChannel]

    public init(activeThresholdKw: Double = 0.05) {
        self.activeThresholdKw = activeThresholdKw
        var map: [EnergyConduitId: EnergyConduitChannel] = [:]
        for id in EnergyConduitId.allCases {
            map[id] = EnergyConduitChannel()
        }
        self.channels = map
    }

    public func channel(_ id: EnergyConduitId) -> EnergyConduitChannel {
        channels[id] ?? EnergyConduitChannel()
    }

    public func hasVisibleState(_ id: EnergyConduitId) -> Bool {
        channel(id).hasVisibleState
    }

    public mutating func step(dtSec: Double, flows: AmbientEnergyFlows) {
        let dt = min(max(dtSec, 0.0), 0.05)
        guard dt > 0 else { return }
        for id in EnergyConduitId.allCases {
            stepChannel(id, kw: flows.kw(for: id), dt: dt)
        }
    }

    public mutating func stepChannel(_ id: EnergyConduitId, kw: Double, dt: Double) {
        var ch = channels[id] ?? EnergyConduitChannel()
        let flowing = kw > activeThresholdKw
        let kin = EnergyConduitKinematics.forPowerKw(kw)

        // 1. Handle active / stopped segment transition
        var activeIdx = ch.segments.firstIndex(where: { $0.active })
        if flowing {
            if let idx = activeIdx {
                let blend = min(dt * 3.5, 1.0)
                ch.segments[idx].intensity += (kin.intensity - ch.segments[idx].intensity) * blend
                ch.segments[idx].speed += (kin.speed - ch.segments[idx].speed) * blend
                ch.segments[idx].emitSpacing += (kin.emitSpacing - ch.segments[idx].emitSpacing) * blend
            } else {
                let seg = EnergyConduitSegment(
                    tailT: 0.0,
                    headT: 0.0,
                    active: true,
                    intensity: kin.intensity,
                    speed: kin.speed,
                    emitSpacing: kin.emitSpacing
                )
                ch.segments.insert(seg, at: 0)
                activeIdx = 0
                ch.particles.append(EnergyConduitParticle(t: 0.0, speed: kin.speed, intensity: kin.intensity))
            }
        } else if let idx = activeIdx {
            ch.segments[idx].active = false
            activeIdx = nil
        }

        // 2. Advance every in-flight dot smoothly toward t = 1.0
        var survivingParticles: [EnergyConduitParticle] = []
        survivingParticles.reserveCapacity(ch.particles.count)
        for var p in ch.particles {
            if flowing, let idx = activeIdx {
                let activeSeg = ch.segments[idx]
                if p.t >= activeSeg.tailT && p.t <= activeSeg.headT + 0.03 {
                    let blend = min(dt * 3.0, 1.0)
                    p.speed += (activeSeg.speed - p.speed) * blend
                    p.intensity += (activeSeg.intensity - p.intensity) * blend
                }
            }
            p.t += p.speed * dt
            if p.t < 1.0 {
                survivingParticles.append(p)
            }
        }
        ch.particles = survivingParticles

        // 3. Emit fresh dots strictly at the source (t = 0) while power is flowing
        if flowing, let idx = activeIdx {
            let activeSeg = ch.segments[idx]
            var youngestActiveT = Double.infinity
            for p in ch.particles where p.t <= activeSeg.headT + 0.04 {
                if p.t < youngestActiveT { youngestActiveT = p.t }
            }
            if youngestActiveT >= activeSeg.emitSpacing {
                ch.particles.append(
                    EnergyConduitParticle(
                        t: 0.0,
                        speed: activeSeg.speed,
                        intensity: activeSeg.intensity
                    )
                )
            }
        }

        // 4. Advance segment heads and draining tails
        for i in ch.segments.indices {
            let prevTail = ch.segments[i].tailT
            let prevHead = ch.segments[i].headT
            let segSpeed = ch.segments[i].speed
            ch.segments[i].headT = min(prevHead + segSpeed * dt, 1.0)
            let newHead = ch.segments[i].headT
            if !ch.segments[i].active {
                var trailingParticleT = Double.infinity
                for p in ch.particles {
                    if p.t >= prevTail - 0.02 && p.t <= max(prevHead, newHead) + 0.03 && p.t < trailingParticleT {
                        trailingParticleT = p.t
                    }
                }
                if trailingParticleT.isFinite {
                    let gap = trailingParticleT - ch.segments[i].tailT
                    let tailSpeed = gap > 0.06 ? segSpeed * 1.35 : segSpeed
                    let maxAllowedTail = min(newHead, max(trailingParticleT - 0.025, ch.segments[i].tailT))
                    ch.segments[i].tailT = min(ch.segments[i].tailT + tailSpeed * dt, maxAllowedTail)
                } else {
                    ch.segments[i].tailT = min(ch.segments[i].tailT + segSpeed * 1.35 * dt, newHead)
                }
            }
        }

        // 5. Merge overlapping segments
        if ch.segments.count > 1 {
            ch.segments.sort { $0.tailT < $1.tailT }
            var merged: [EnergyConduitSegment] = [ch.segments[0]]
            for next in ch.segments.dropFirst() {
                let lastIdx = merged.count - 1
                if next.tailT <= merged[lastIdx].headT + 0.005 {
                    merged[lastIdx].headT = max(merged[lastIdx].headT, next.headT)
                    merged[lastIdx].active = merged[lastIdx].active || next.active
                    merged[lastIdx].intensity = max(merged[lastIdx].intensity, next.intensity)
                    merged[lastIdx].emitSpacing = min(merged[lastIdx].emitSpacing, next.emitSpacing)
                } else {
                    merged.append(next)
                }
            }
            ch.segments = merged
        }

        // 6. Remove resolved segments
        ch.segments.removeAll { !$0.active && $0.tailT >= 0.999 }
        channels[id] = ch
    }
}

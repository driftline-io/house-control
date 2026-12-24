import Foundation

public enum PowerSource: String, Equatable, Hashable, Sendable {
    case measured
    case estimated
}

public enum PowerCategory: String, Equatable, Hashable, Sendable {
    case ev
    case climate
    case pool
    case appliance
    case light
    case media
    case fan
    case plug
    case other
}

public struct PowerConsumer: Equatable, Hashable, Identifiable, Sendable {
    public var id: String { key }
    public var key: String
    public var name: String
    public var watts: Double
    public var source: PowerSource
    public var category: PowerCategory
    public var detail: String?
    public var entityId: String?
    public var calibrated: Bool
    public var children: [PowerConsumer]

    public init(
        key: String,
        name: String,
        watts: Double,
        source: PowerSource,
        category: PowerCategory,
        detail: String? = nil,
        entityId: String? = nil,
        calibrated: Bool = false,
        children: [PowerConsumer] = []
    ) {
        self.key = key
        self.name = name
        self.watts = watts
        self.source = source
        self.category = category
        self.detail = detail
        self.entityId = entityId
        self.calibrated = calibrated
        self.children = children
    }
}

public struct TariffPeriod: Equatable, Sendable {
    public var label: String
    public var ratePerKwh: Double
    public var isPeak: Bool
    public var isOffPeak: Bool

    public init(label: String, ratePerKwh: Double, isPeak: Bool, isOffPeak: Bool) {
        self.label = label
        self.ratePerKwh = ratePerKwh
        self.isPeak = isPeak
        self.isOffPeak = isOffPeak
    }
}

public struct HourlyEnergySlice: Equatable, Sendable {
    public var hour: Int
    public var gridInKwh: Double
    public var gridOutKwh: Double
    public var solarKwh: Double

    public init(hour: Int, gridInKwh: Double, gridOutKwh: Double, solarKwh: Double) {
        self.hour = hour
        self.gridInKwh = gridInKwh
        self.gridOutKwh = gridOutKwh
        self.solarKwh = solarKwh
    }
}

public enum TariffCalculator {
    public static func defaultImportWindows(_ tariff: TariffConfig) -> [TariffWindow] {
        [
            TariffWindow(label: "Off-Peak", startHour: tariff.offPeakStartHour, endHour: tariff.offPeakEndHour, ratePerKwh: tariff.offPeakRate),
            TariffWindow(label: "Peak", startHour: tariff.peakStartHour, endHour: tariff.peakEndHour, ratePerKwh: tariff.peakRate),
            TariffWindow(label: "Shoulder", startHour: tariff.offPeakEndHour, endHour: tariff.peakStartHour, ratePerKwh: tariff.shoulderRate),
        ]
    }

    public static func defaultExportWindows(_ tariff: TariffConfig) -> [TariffWindow] {
        [TariffWindow(label: "Standard export", startHour: 0, endHour: 24, ratePerKwh: tariff.feedInRate)]
    }

    public static func currentPeriod(_ tariff: TariffConfig, hourOfDay: Int) -> TariffPeriod {
        let h = ((hourOfDay % 24) + 24) % 24
        if !tariff.importWindows.isEmpty {
            if let matched = tariff.importWindows.first(where: { inWindow(h, start: $0.startHour, end: $0.endHour) }) {
                let maxRate = tariff.importWindows.map(\.ratePerKwh).max() ?? matched.ratePerKwh
                let minRate = tariff.importWindows.map(\.ratePerKwh).min() ?? matched.ratePerKwh
                let isPeak = tariff.importWindows.count > 1 && matched.ratePerKwh >= maxRate - 0.001
                let isOffPeak = tariff.importWindows.count > 1 && matched.ratePerKwh <= minRate + 0.001
                return TariffPeriod(
                    label: matched.label.isBlank ? "Import" : matched.label,
                    ratePerKwh: matched.ratePerKwh,
                    isPeak: isPeak,
                    isOffPeak: isOffPeak
                )
            }
            return TariffPeriod(label: "Standard", ratePerKwh: tariff.flatRate, isPeak: false, isOffPeak: false)
        }
        if !tariff.useTou {
            return TariffPeriod(label: "Flat rate", ratePerKwh: tariff.flatRate, isPeak: false, isOffPeak: false)
        }
        let inPeak = inWindow(h, start: tariff.peakStartHour, end: tariff.peakEndHour)
        let inOffPeak = inWindow(h, start: tariff.offPeakStartHour, end: tariff.offPeakEndHour)
        if inPeak {
            return TariffPeriod(label: "Peak", ratePerKwh: tariff.peakRate, isPeak: true, isOffPeak: false)
        }
        if inOffPeak {
            return TariffPeriod(label: "Off-Peak", ratePerKwh: tariff.offPeakRate, isPeak: false, isOffPeak: true)
        }
        return TariffPeriod(label: "Shoulder", ratePerKwh: tariff.shoulderRate, isPeak: false, isOffPeak: false)
    }

    public static func currentExportPeriod(_ tariff: TariffConfig, hourOfDay: Int) -> TariffPeriod {
        let h = ((hourOfDay % 24) + 24) % 24
        if !tariff.exportWindows.isEmpty,
           let matched = tariff.exportWindows.first(where: { inWindow(h, start: $0.startHour, end: $0.endHour) }) {
            return TariffPeriod(
                label: matched.label.isBlank ? "Export" : matched.label,
                ratePerKwh: matched.ratePerKwh,
                isPeak: false,
                isOffPeak: false
            )
        }
        return TariffPeriod(label: "Feed-in", ratePerKwh: tariff.feedInRate, isPeak: false, isOffPeak: false)
    }

    private static func inWindow(_ hour: Int, start: Int, end: Int) -> Bool {
        let s = min(max(start, 0), 23)
        let e = min(max(end, 0), 24)
        if s == e { return true }
        if s == 0 && e == 24 { return true }
        let eMod = e % 24
        return s < e ? (hour >= s && hour < e) : (hour >= s || hour < eMod)
    }

    public static func costPerHour(watts: Double, ratePerKwh: Double) -> Double {
        (watts / 1000.0) * ratePerKwh
    }

    public static func dailyNetCostHourly(hours: [HourlyEnergySlice], tariff: TariffConfig) -> Double {
        var total = tariff.dailySupply
        for h in hours {
            let impRate = currentPeriod(tariff, hourOfDay: h.hour).ratePerKwh
            let expRate = currentExportPeriod(tariff, hourOfDay: h.hour).ratePerKwh
            total += h.gridInKwh * impRate - h.gridOutKwh * expRate
        }
        return total
    }

    public static func solarSavingsHourly(hours: [HourlyEnergySlice], tariff: TariffConfig) -> Double {
        var total = 0.0
        for h in hours {
            let impRate = currentPeriod(tariff, hourOfDay: h.hour).ratePerKwh
            let expRate = currentExportPeriod(tariff, hourOfDay: h.hour).ratePerKwh
            let selfUsed = max(0.0, h.solarKwh - h.gridOutKwh)
            total += selfUsed * impRate + h.gridOutKwh * expRate
        }
        return total
    }

    public static func dailyNetCost(
        importKwh: Double,
        exportKwh: Double,
        tariff: TariffConfig,
        avgImportRate: Double? = nil,
        avgExportRate: Double? = nil
    ) -> Double {
        let imp = avgImportRate ?? effectiveAvgRate(tariff)
        let exp = avgExportRate ?? effectiveAvgExportRate(tariff)
        return (importKwh * imp) - (exportKwh * exp) + tariff.dailySupply
    }

    public static func solarSavingsToday(
        pvKwh: Double,
        exportKwh: Double,
        tariff: TariffConfig,
        avgImportRate: Double? = nil,
        avgExportRate: Double? = nil
    ) -> Double {
        let imp = avgImportRate ?? effectiveAvgRate(tariff)
        let exp = avgExportRate ?? effectiveAvgExportRate(tariff)
        let selfUsed = max(0.0, pvKwh - exportKwh)
        return selfUsed * imp + exportKwh * exp
    }

    public static func effectiveAvgRate(_ tariff: TariffConfig) -> Double {
        if !tariff.importWindows.isEmpty {
            let sum = (0..<24).reduce(0.0) { $0 + currentPeriod(tariff, hourOfDay: $1).ratePerKwh }
            return sum / 24.0
        }
        return !tariff.useTou
            ? tariff.flatRate
            : (tariff.peakRate * 0.25 + tariff.shoulderRate * 0.45 + tariff.offPeakRate * 0.30)
    }

    public static func effectiveAvgExportRate(_ tariff: TariffConfig) -> Double {
        if !tariff.exportWindows.isEmpty {
            let sum = (0..<24).reduce(0.0) { $0 + currentExportPeriod(tariff, hourOfDay: $1).ratePerKwh }
            return sum / 24.0
        }
        return tariff.feedInRate
    }

    public static func runAdvice(
        solarKw: Double?,
        loadKw: Double?,
        batterySoc: Double?,
        tariff: TariffConfig,
        hourOfDay: Int
    ) -> (String, Bool) {
        let surplusKw = (solarKw ?? 0.0) - (loadKw ?? 0.0)
        let period = currentPeriod(tariff, hourOfDay: hourOfDay)
        if surplusKw >= 1.2 {
            return ("Great time to run appliances · \(String(format: "%.1f", surplusKw)) kW free solar surplus", true)
        }
        if (batterySoc ?? 0.0) >= 85.0 && (solarKw ?? 0.0) >= 1.5 {
            return ("Battery full & sunny · ideal for heavy loads or EV", true)
        }
        if period.isOffPeak {
            return ("Off-peak rate (\(formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))/kWh) · cheapest grid window", true)
        }
        if period.isPeak {
            return ("Peak tariff (\(formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))/kWh) · delay heavy loads if possible", false)
        }
        return ("\(period.label) (\(formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))/kWh)", false)
    }

    public static func formatMoney(_ amount: Double, symbol: String = "$") -> String {
        let sign = amount < -0.005 ? "-" : ""
        return "\(sign)\(symbol)\(String(format: "%.2f", abs(amount)))"
    }

    public static func formatCents(_ ratePerKwh: Double, symbol: String = "$") -> String {
        if ratePerKwh < 1.0 && symbol == "$" {
            return "\(Int((ratePerKwh * 100.0).rounded()))¢"
        }
        return "\(symbol)\(String(format: "%.2f", ratePerKwh))"
    }
}

public struct PowerBreakdownResult: Equatable, Sendable {
    public var totalHouseWatts: Double?
    public var consumers: [PowerConsumer]
    public var measuredWatts: Double
    public var estimatedWatts: Double
    public var untrackedWatts: Double
    public var measuredSensorCount: Int

    public var accountedWatts: Double { measuredWatts + estimatedWatts }
    public var denominatorWatts: Double { max(totalHouseWatts ?? 0.0, max(accountedWatts, 1.0)) }
    public var accountedPct: Int? {
        guard let total = totalHouseWatts, total > 10.0 else { return nil }
        return Int(min(max((accountedWatts / total) * 100.0, 0.0), 100.0).rounded())
    }

    public init(
        totalHouseWatts: Double?,
        consumers: [PowerConsumer],
        measuredWatts: Double,
        estimatedWatts: Double,
        untrackedWatts: Double,
        measuredSensorCount: Int
    ) {
        self.totalHouseWatts = totalHouseWatts
        self.consumers = consumers
        self.measuredWatts = measuredWatts
        self.estimatedWatts = estimatedWatts
        self.untrackedWatts = untrackedWatts
        self.measuredSensorCount = measuredSensorCount
    }
}

public enum PowerBreakdown {
    private static let aggregateKeywords: [String] = [
        "solar", "pv_", "_pv", "inverter", "grid", "import", "export", "feed_in", "feedin",
        "battery", "powerwall", "fronius", "solaredge", "sungrow", "enphase",
        "house_load", "home_load", "total_load", "load_power", "site_power", "active_power_total",
        "power_production", "forecast", "consumption_total", "whole_house", "mains_power",
        "phase_a", "phase_b", "phase_c", "l1_power", "l2_power", "l3_power", "plant_",
    ]
    private static let tvKeywords = ["tv", "television", "oled", "bravia", "samsung", "lg", "projector", "display", "frame", "apple_tv", "shield"]
    private static let speakerKeywords = ["speaker", "sonos", "homepod", "nest", "mini", "hub", "echo", "alexa", "google_home", "bose"]
    private static let inactiveStates: Set<String> = [
        "", "off", "idle", "standby", "stopped", "paused", "none", "inactive",
        "disabled", "closed", "unavailable", "unknown", "false", "0", "error", "fault",
    ]

    public static func compute(
        config: AppConfig,
        entities: [String: Entity],
        totalHouseWatts: Double?
    ) -> PowerBreakdownResult {
        let ec = config.entities
        let hiddenSet = Set(ec.hiddenPowerEntities)
        let overrides = ec.powerOverrides
        let deps = ec.powerDependencies
        var excludedIds = hiddenSet
        for id in [ec.pvPower, ec.pv1Power, ec.pv2Power, ec.loadPower, ec.batteryPower, ec.gridImportPower, ec.gridExportPower, ec.forecastNow, "sensor.power_production_now"] {
            if !id.isBlank { excludedIds.insert(id) }
        }

        func overrideWatts(_ key: String, entityId: String?, defaultW: Double) -> (Double, Bool) {
            if let ov = overrides[key] ?? entityId.flatMap({ overrides[$0] }), ov >= 0.0 {
                return (ov, true)
            }
            return (defaultW, false)
        }

        func dependencyMet(_ key: String, entityId: String?) -> Bool {
            let depId = (deps[key] ?? entityId.flatMap({ deps[$0] }) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if depId.isEmpty { return true }
            guard let dep = entities[depId] else { return false }
            return isEntityActive(dep)
        }

        var consumers: [PowerConsumer] = []
        var measuredSlugs = Set<String>()
        var evPowerIds = Set<String>()
        var measuredSensorCount = 0

        // 1. Configured EV charger power sensors (only counted when EV is at home)
        for ev in ec.resolvedEvs() {
            let powerId = ev.power.trimmingCharacters(in: .whitespacesAndNewlines)
            if powerId.isEmpty || hiddenSet.contains(powerId) { continue }
            guard let e = entities[powerId] else { continue }
            evPowerIds.insert(powerId)
            if !EntityResolver.isEvAtHome(ev, entities: entities) { continue }
            measuredSensorCount += 1
            guard let w = powerWatts(e), w >= 5.0 else { continue }
            measuredSlugs.insert(normalizeSlug(powerId))
            measuredSlugs.insert(normalizeSlug(ev.name))
            consumers.append(PowerConsumer(
                key: "ev:\(powerId)",
                name: ev.name.isBlank ? e.name : ev.name,
                watts: w,
                source: .measured,
                category: .ev,
                detail: "EV charging",
                entityId: powerId
            ))
        }

        // 2. All other real hardware / Powercalc power sensors in HA
        for e in entities.values {
            if e.domain != "sensor" { continue }
            if excludedIds.contains(e.id) || evPowerIds.contains(e.id) { continue }
            if EntityResolver.isEvEntityAway(config: config, entityId: e.id, entities: entities) { continue }
            if !isPowerSensor(e) { continue }
            let lowerId = e.id.lowercased()
            if aggregateKeywords.contains(where: { lowerId.contains($0) }) { continue }

            measuredSensorCount += 1
            measuredSlugs.insert(normalizeSlug(e.id))
            measuredSlugs.insert(normalizeSlug(e.name))

            guard let w = powerWatts(e), w >= 2.0 else { continue }
            consumers.append(PowerConsumer(
                key: "measured:\(e.id)",
                name: cleanSensorName(e.name),
                watts: w,
                source: .measured,
                category: inferCategory(id: e.id, name: e.name),
                detail: "Measured sensor",
                entityId: e.id
            ))
        }

        func hasMeasuredFor(entityId: String, name: String) -> Bool {
            let s1 = normalizeSlug(entityId)
            let s2 = normalizeSlug(name)
            return measuredSlugs.contains { m in
                m.count >= 3 && (
                    m == s1 || m == s2 ||
                        (s1.count >= 4 && (m.contains(s1) || s1.contains(m))) ||
                        (s2.count >= 4 && (m.contains(s2) || s2.contains(m)))
                )
            }
        }

        // 3a. Climate / HVAC
        for e in entities.values {
            if e.domain != "climate" || !e.available || hiddenSet.contains(e.id) { continue }
            if EntityResolver.isEvEntity(config: config, entityId: e.id) { continue }
            if e.id == ec.poolHeater { continue }
            if hasMeasuredFor(entityId: e.id, name: e.name) { continue }
            if !dependencyMet("est:\(e.id)", entityId: e.id) { continue }

            let action = e.str("hvac_action")?.lowercased()
            let st = e.state.lowercased()
            let defaultW: Double
            if action == "heating" || action == "cooling" { defaultW = 1500.0 }
            else if action == "drying" { defaultW = 400.0 }
            else if action == "fan" { defaultW = 120.0 }
            else if action == "idle" || action == "off" { defaultW = 0.0 }
            else if st == "heat" || st == "cool" || st == "heat_cool" || st == "auto" { defaultW = 1200.0 }
            else if st == "dry" { defaultW = 400.0 }
            else if st == "fan_only" { defaultW = 120.0 }
            else { defaultW = 0.0 }

            if defaultW > 0.0 {
                let (watts, cal) = overrideWatts("est:\(e.id)", entityId: e.id, defaultW: defaultW)
                if watts > 0.0 {
                    let modeLabel = (action ?? st).replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()
                    consumers.append(PowerConsumer(
                        key: "est:\(e.id)",
                        name: e.name,
                        watts: watts,
                        source: .estimated,
                        category: .climate,
                        detail: cal ? "\(modeLabel) · calibrated" : "\(modeLabel) · est.",
                        entityId: e.id,
                        calibrated: cal
                    ))
                }
            }
        }

        // 3b. Pool equipment
        func checkPool(_ id: String, label: String, estWatts: Double) {
            if id.isBlank || hiddenSet.contains(id) { return }
            guard let e = entities[id], e.available, !hasMeasuredFor(entityId: e.id, name: e.name) else { return }
            if !dependencyMet("est:pool:\(id)", entityId: id) { return }
            let action = e.str("hvac_action")?.lowercased()
            let active: Bool
            if e.domain == "climate" {
                active = action == "heating" || (action == nil && e.state.lowercased() == "heat")
            } else {
                active = e.isOn
            }
            if active {
                let (watts, cal) = overrideWatts("est:pool:\(id)", entityId: id, defaultW: estWatts)
                if watts > 0.0 {
                    consumers.append(PowerConsumer(
                        key: "est:pool:\(id)",
                        name: e.name.isBlank ? label : e.name,
                        watts: watts,
                        source: .estimated,
                        category: .pool,
                        detail: cal ? "Pool · calibrated" : "Pool · est.",
                        entityId: id,
                        calibrated: cal
                    ))
                }
            }
        }
        checkPool(ec.poolHeater, label: "Pool Heater", estWatts: 2400.0)
        checkPool(ec.poolPump, label: "Pool Pump", estWatts: 750.0)
        checkPool(ec.poolJets, label: "Pool Jets", estWatts: 900.0)
        checkPool(ec.poolBubbles, label: "Pool Bubbles", estWatts: 600.0)

        // 3c. Configured Appliances
        func checkAppliance(stateId: String, powerId: String, label: String, estWatts: Double) {
            if stateId.isBlank || hiddenSet.contains(stateId) { return }
            if !powerId.isBlank, let pe = entities[powerId], powerWatts(pe) != nil { return }
            guard let e = entities[stateId], e.available, !hasMeasuredFor(entityId: e.id, name: label) else { return }
            if !dependencyMet("est:app:\(stateId)", entityId: stateId) { return }
            let st = e.state.lowercased()
            let runStates: Set<String> = ["on", "running", "active", "washing", "drying", "spinning", "heating", "rinse", "rinsing", "brewing"]
            let running = runStates.contains(st) || st.contains("run") || st.contains("wash") || st.contains("dry") || st.contains("heat")
            guard running else { return }
            let (watts, cal) = overrideWatts("est:app:\(stateId)", entityId: stateId, defaultW: estWatts)
            if watts > 0.0 {
                consumers.append(PowerConsumer(
                    key: "est:app:\(stateId)",
                    name: label,
                    watts: watts,
                    source: .estimated,
                    category: .appliance,
                    detail: "\(e.state.capitalizingFirstLetter()) · \(cal ? "calibrated" : "est.")",
                    entityId: stateId,
                    calibrated: cal
                ))
            }
        }
        checkAppliance(stateId: ec.coffeeSwitch, powerId: "", label: "Coffee Machine", estWatts: 1200.0)
        let washerStateId = ec.washerStatus.nilIfBlank ?? ec.washerPhase.nilIfBlank ?? ec.washerSwitch
        checkAppliance(stateId: washerStateId, powerId: ec.washerPower, label: "Washing Machine", estWatts: 600.0)
        let dryerStateId = ec.dryerRunning.nilIfBlank ?? ec.dryerStatus
        checkAppliance(stateId: dryerStateId, powerId: ec.dryerPower, label: "Dryer", estWatts: 1800.0)
        let dishStateId = ec.dishwasherState.nilIfBlank ?? ec.dishwasherStatus
        checkAppliance(stateId: dishStateId, powerId: ec.dishwasherPower, label: "Dishwasher", estWatts: 1200.0)

        // 3d. Active Lights
        let activeLights: [PowerConsumer] = entities.values
            .filter {
                $0.domain == "light" && $0.isOn && !hiddenSet.contains($0.id) &&
                    !hasMeasuredFor(entityId: $0.id, name: $0.name) &&
                    dependencyMet("est:\($0.id)", entityId: $0.id) &&
                    $0.attrs["entity_id"] == nil
            }
            .compactMap { e in
                let bri = min(max(e.double("brightness") ?? 255.0, 0.0), 255.0) / 255.0
                let defaultW = 2.0 + bri * 10.0
                let (watts, cal) = overrideWatts("est:\(e.id)", entityId: e.id, defaultW: defaultW)
                guard watts > 0.0 else { return nil }
                return PowerConsumer(
                    key: "est:\(e.id)",
                    name: e.name,
                    watts: watts,
                    source: .estimated,
                    category: .light,
                    detail: "\(Int((bri * 100.0).rounded()))% brightness · \(cal ? "calibrated" : "est.")",
                    entityId: e.id,
                    calibrated: cal
                )
            }
            .sorted { $0.watts > $1.watts }

        if activeLights.count == 1 {
            consumers.append(activeLights[0])
        } else if activeLights.count > 1 {
            consumers.append(PowerConsumer(
                key: "est:lights_group",
                name: "Lights (\(activeLights.count) on)",
                watts: activeLights.reduce(0.0) { $0 + $1.watts },
                source: .estimated,
                category: .light,
                detail: "Tap to inspect · est.",
                children: activeLights
            ))
        }

        // 3e. Active Media Players
        for e in entities.values {
            if e.domain != "media_player" || e.state.lowercased() != "playing" || hiddenSet.contains(e.id) { continue }
            if EntityResolver.isEvEntity(config: config, entityId: e.id) { continue }
            if hasMeasuredFor(entityId: e.id, name: e.name) { continue }
            if !dependencyMet("est:\(e.id)", entityId: e.id) { continue }
            let lower = "\(e.id.lowercased()) \(e.name.lowercased()) \((e.str("device_class") ?? "").lowercased())"
            let defaultW: Double
            if tvKeywords.contains(where: { lower.contains($0) }) { defaultW = 110.0 }
            else if speakerKeywords.contains(where: { lower.contains($0) }) { defaultW = 8.0 }
            else { defaultW = 25.0 }
            let (watts, cal) = overrideWatts("est:\(e.id)", entityId: e.id, defaultW: defaultW)
            if watts > 0.0 {
                consumers.append(PowerConsumer(
                    key: "est:\(e.id)",
                    name: e.name,
                    watts: watts,
                    source: .estimated,
                    category: .media,
                    detail: cal ? "Playing · calibrated" : "Playing · est.",
                    entityId: e.id,
                    calibrated: cal
                ))
            }
        }

        // 3f. Active Fans
        for e in entities.values {
            if e.domain != "fan" || !e.isOn || hiddenSet.contains(e.id) { continue }
            if hasMeasuredFor(entityId: e.id, name: e.name) { continue }
            if !dependencyMet("est:\(e.id)", entityId: e.id) { continue }
            let pct = min(max(e.double("percentage") ?? 50.0, 0.0), 100.0) / 100.0
            let defaultW = 10.0 + pct * 35.0
            let (watts, cal) = overrideWatts("est:\(e.id)", entityId: e.id, defaultW: defaultW)
            if watts > 0.0 {
                consumers.append(PowerConsumer(
                    key: "est:\(e.id)",
                    name: e.name,
                    watts: watts,
                    source: .estimated,
                    category: .fan,
                    detail: "\(Int((pct * 100.0).rounded()))% speed · \(cal ? "calibrated" : "est.")",
                    entityId: e.id,
                    calibrated: cal
                ))
            }
        }

        let sorted = consumers.sorted { $0.watts > $1.watts }
        let measuredW = sorted.filter { $0.source == .measured }.reduce(0.0) { $0 + $1.watts }
        let estimatedW = sorted.filter { $0.source == .estimated }.reduce(0.0) { $0 + $1.watts }
        let untrackedW = totalHouseWatts.map { max(0.0, $0 - measuredW - estimatedW) } ?? 0.0

        return PowerBreakdownResult(
            totalHouseWatts: totalHouseWatts,
            consumers: sorted,
            measuredWatts: measuredW,
            estimatedWatts: estimatedW,
            untrackedWatts: untrackedW,
            measuredSensorCount: measuredSensorCount
        )
    }

    public static func isEntityActive(_ e: Entity) -> Bool {
        guard e.available else { return false }
        let st = e.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if inactiveStates.contains(st) { return false }
        switch e.domain {
        case "climate":
            if let action = e.str("hvac_action")?.lowercased() {
                return ["heating", "cooling", "drying", "fan"].contains(action)
            }
            return ["heat", "cool", "heat_cool", "auto", "dry", "fan_only"].contains(st)
        case "media_player":
            return st == "playing"
        case "switch", "binary_sensor", "input_boolean", "light", "fan", "pump", "humidifier", "water_heater":
            return e.isOn
        default:
            if let num = Double(e.state) {
                return isPowerSensor(e) ? (powerWatts(e) ?? 0.0) >= 2.0 : abs(num) > 0.0
            }
            return true
        }
    }

    private static func isPowerSensor(_ e: Entity) -> Bool {
        let dc = e.str("device_class")?.lowercased()
        let unit = e.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines)
        return dc == "power" || unit == "W" || unit == "kW"
    }

    private static func powerWatts(_ e: Entity) -> Double? {
        guard let raw = Double(e.state), raw.isFinite else { return nil }
        let unit = e.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines)
        let w = unit?.caseInsensitiveCompare("kW") == .orderedSame ? raw * 1000.0 : raw
        return abs(w)
    }

    private static func normalizeSlug(_ raw: String) -> String {
        let afterDot = raw.split(separator: ".", maxSplits: 1).last.map(String.init) ?? raw
        return afterDot
            .lowercased()
            .replacingRegex("(_power|_wattage|_watts|_current_consumption|_consumption|_electric_consumption_w|_w)$", with: "")
            .replacingRegex("[^a-z0-9]+", with: "_")
            .trimmingCharacters(in: CharacterSet(charactersIn: "_"))
    }

    private static func cleanSensorName(_ name: String) -> String {
        name.replacingRegex("\\s+(Power|Wattage|Watts|Current Consumption)$", with: "", caseInsensitive: true)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func inferCategory(id: String, name: String) -> PowerCategory {
        let t = "\(id.lowercased()) \(name.lowercased())"
        if ["ev", "tesla", "charger", "wallbox"].contains(where: { t.contains($0) }) { return .ev }
        if ["ac", "aircon", "hvac", "climate", "heat_pump"].contains(where: { t.contains($0) }) { return .climate }
        if ["pool", "spa"].contains(where: { t.contains($0) }) { return .pool }
        if ["light", "lamp"].contains(where: { t.contains($0) }) { return .light }
        if ["tv", "speaker", "sonos", "media"].contains(where: { t.contains($0) }) { return .media }
        if t.contains("fan") { return .fan }
        if ["washer", "dryer", "dish", "fridge", "oven"].contains(where: { t.contains($0) }) { return .appliance }
        return .plug
    }
}

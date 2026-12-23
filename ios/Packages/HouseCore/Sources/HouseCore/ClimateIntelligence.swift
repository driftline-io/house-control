import Foundation

/// Pure, unit-testable multi-zone climate intelligence engine:
///  1. Quick Timed Climate Overrides (Boost, Auto-Off, Eco, Dry, Peak Shift, Pre-Condition)
///     that work on any HA `climate.*` entity with zero HA helper YAML and auto-revert on expiry.
///  2. Magnus-Tetens Dew Point & Mould/Condensation Risk Scanner across all indoor rooms
///     with 1-tap `Dry 1h` or `Exhaust On` mitigation.
///  3. Tariff- & Solar-Aware Peak Setpoint Shifting and Solar/Off-Peak Pre-Cool / Pre-Heat advisor.
public enum ClimateIntelligence {

    public static let kindBoost = "boost"
    public static let kindAutoOff = "auto_off"
    public static let kindEco = "eco"
    public static let kindDry = "dry"
    public static let kindPeakShift = "peak_shift"
    public static let kindPrecondition = "precondition"

    private static let outdoorAreaKeywords: [String] = [
        "outdoor", "outside", "garden", "yard", "backyard", "frontyard", "front yard",
        "porch", "patio", "deck", "balcony", "veranda", "verandah", "alfresco", "pool",
        "driveway", "courtyard", "exterior", "carport", "shed", "roof", "street",
    ]

    private static let nonRoomAreaExact: Set<String> = [
        "house", "home", "entire_house", "entire house", "whole_house", "whole house",
        "whole_home", "whole home", "entire_home", "entire home", "property", "all",
        "general", "utility", "plant", "solar", "system", "servers", "network",
    ]

    private static let nonRoomAreaKeywords: [String] = [
        "garage", "carport", "shed", "attic", "roof_space", "roof space", "crawlspace",
        "subfloor", "plant_room", "plant room", "utility_room",
    ]

    private static let nonRoomTempKeywords: [String] = [
        "apparent", "feels", "dew", "min", "max", "forecast", "outdoor", "outside",
        "weather", "bom", "openmeteo", "openweathermap", "tempest", "ambient", "station",
        "battery", "cpu", "processor", "gpu", "soc", "disk", "ssd", "nvme", "chip",
        "water", "fridge", "freezer", "oven", "stove", "boiler", "coffee", "pool",
        "spa", "aquarium", "soil", "hot_water", "colour", "color", "kelvin", "car",
        "ev_", "charger", "inverter", "panel", "core", "motherboard", "board",
        "wine", "kegerator", "cellar",
    ]

    private static let nonRoomHumidityKeywords: [String] = [
        "outdoor", "outside", "forecast", "soil", "plant", "moisture", "fridge",
        "freezer", "absolute", "battery", "car", "ev_", "weather", "bom",
        "openmeteo", "openweathermap", "tempest", "ambient", "station", "rain", "wind", "dew",
    ]

    private static let exhaustFanKeywords: [String] = [
        "exhaust", "extractor", "vent", "dehumid", "bath_fan", "bathroom_fan",
        "ensuite_fan", "laundry_fan", "moisture", "humidity",
    ]

    private static let activeClimateModes: Set<String> = [
        "cool", "heat", "heat_cool", "auto", "dry", "fan_only",
    ]

    public static func isWaterOrPoolClimate(_ entity: Entity, config: AppConfig = AppConfig()) -> Bool {
        if !config.entities.poolHeater.isEmpty && entity.id == config.entities.poolHeater { return true }
        let low = "\(entity.id) \(entity.name)".lowercased()
        let tokens = low.split { !$0.isLetter && !$0.isNumber }.map(String.init)
        return tokens.contains("pool") || tokens.contains("spa") ||
            low.contains("hot_water") || low.contains("hot water") ||
            low.contains("water_heater") || low.contains("water heater")
    }

    private static func isNonLivingArea(_ area: Area) -> Bool {
        if isOutdoorAreaName(area.name) || isOutdoorAreaName(area.id) { return true }
        let nameLow = area.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let idLow = area.id.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if nonRoomAreaExact.contains(nameLow) || nonRoomAreaExact.contains(idLow) { return true }
        return nonRoomAreaKeywords.contains { nameLow.contains($0) || idLow.contains($0) }
    }

    // MARK: - 1. Quick Timed Climate Overrides

    public struct OverridePlan: Equatable, Sendable {
        public var override: ClimateOverride
        public var calls: [ServiceCallSpec]
        public var summary: String

        public init(override: ClimateOverride, calls: [ServiceCallSpec], summary: String) {
            self.override = override
            self.calls = calls
            self.summary = summary
        }
    }

    public static func homeClimates(config: AppConfig, entities: [String: Entity]) -> [Entity] {
        let ec = config.entities
        let excluded = Set(ec.excludedEntities)
        return entities.values
            .filter { e in
                e.domain == "climate" &&
                    e.available &&
                    !excluded.contains(e.id) &&
                    !EntityResolver.isEvEntity(config: config, entityId: e.id) &&
                    !isWaterOrPoolClimate(e, config: config)
            }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    public static func activeOverrides(_ overrides: [ClimateOverride], nowMs: Int64) -> [ClimateOverride] {
        overrides.filter { $0.untilMs > nowMs }
    }

    public static func activeOverrideFor(_ entityId: String, in overrides: [ClimateOverride], nowMs: Int64) -> ClimateOverride? {
        overrides.first { $0.entityId == entityId && $0.untilMs > nowMs }
    }

    public static func expiredOverrides(_ overrides: [ClimateOverride], nowMs: Int64) -> [ClimateOverride] {
        overrides.filter { $0.untilMs > 0 && $0.untilMs <= nowMs }
    }

    public struct AutoOffTimerInfo: Equatable, Hashable, Sendable {
        public var timerId: String
        public var finishesAtMs: Int64?
        public var remainingSec: Int64
        public var paused: Bool

        public init(timerId: String, finishesAtMs: Int64?, remainingSec: Int64, paused: Bool = false) {
            self.timerId = timerId
            self.finishesAtMs = finishesAtMs
            self.remainingSec = remainingSec
            self.paused = paused
        }
    }

    private static func candidateTimerSlugs(climateId: String, name: String?) -> [String] {
        var seen = Set<String>()
        var out: [String] = []
        func appendUnique(_ s: String) {
            guard !s.isEmpty, !seen.contains(s) else { return }
            seen.insert(s)
            out.append(s)
        }
        func addVariants(_ raw: String) {
            let lowered = raw.lowercased()
                .replacingOccurrences(of: "'s", with: "")
                .replacingOccurrences(of: "\u{2019}s", with: "")
                .replacingOccurrences(of: "'", with: "")
            let chars = lowered.map { ch -> Character in
                (ch.isASCII && (ch.isLetter || ch.isNumber)) ? ch : "_"
            }
            let base = String(chars)
                .split(separator: "_", omittingEmptySubsequences: true)
                .joined(separator: "_")
            guard !base.isEmpty else { return }
            appendUnique(base)
            var noSuffix = base
            for suf in ["_air_conditioner", "_aircon", "_climate", "_ac"] {
                if noSuffix.hasSuffix(suf) {
                    noSuffix = String(noSuffix.dropLast(suf.count)).trimmingCharacters(in: CharacterSet(charactersIn: "_"))
                    break
                }
            }
            if !noSuffix.isEmpty { appendUnique(noSuffix) }
            var noRoom = noSuffix
            for suf in ["_bedroom", "_room"] {
                if noRoom.hasSuffix(suf) {
                    noRoom = String(noRoom.dropLast(suf.count)).trimmingCharacters(in: CharacterSet(charactersIn: "_"))
                    break
                }
            }
            if noRoom.count >= 3 { appendUnique(noRoom) }
        }
        let idSlug = climateId.hasPrefix("climate.") ? String(climateId.dropFirst("climate.".count)) : climateId
        addVariants(idSlug)
        if let name, !name.isEmpty { addVariants(name) }
        return out
    }

    /// Discovers an optional Home Assistant auto-off timer helper (`timer.<slug>_ac_auto_off`, `timer.<slug>_auto_off`, etc.).
    public static func timerFor(climateId: String, entities: [String: Entity]) -> String? {
        let slugs = candidateTimerSlugs(climateId: climateId, name: entities[climateId]?.name)
        for s in slugs {
            let candidates = [
                "timer.\(s)_ac_auto_off",
                "timer.\(s)_auto_off",
                "timer.\(s)_ac_timer",
                "timer.\(s)_climate_auto_off",
                "timer.\(s)_timer",
            ]
            if let hit = candidates.first(where: { entities[$0] != nil }) {
                return hit
            }
        }
        return nil
    }

    /// Parses Home Assistant timer `remaining` / `duration` strings (`H:MM:SS`, `MM:SS`, or seconds).
    public static func parseDurationSec(_ raw: String?) -> Int64? {
        guard let raw else { return nil }
        let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        let low = clean.lowercased()
        if clean.isEmpty || low == "none" || low == "null" { return nil }
        let parts = clean.split(separator: ":").compactMap { Int64($0.trimmingCharacters(in: .whitespaces)) }
        guard parts.count == clean.split(separator: ":").count else { return nil }
        switch parts.count {
        case 1: return max(0, parts[0])
        case 2: return max(0, parts[0] * 60 + parts[1])
        case 3: return max(0, parts[0] * 3600 + parts[1] * 60 + parts[2])
        default: return nil
        }
    }

    private static func parseIsoEpochMs(_ raw: String) -> Int64? {
        let withFrac = ISO8601DateFormatter()
        withFrac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = withFrac.date(from: raw) {
            return Int64((d.timeIntervalSince1970 * 1000.0).rounded())
        }
        let plain = ISO8601DateFormatter()
        plain.formatOptions = [.withInternetDateTime]
        if let d = plain.date(from: raw) {
            return Int64((d.timeIntervalSince1970 * 1000.0).rounded())
        }
        return nil
    }

    /// Resolves live countdown info for a Home Assistant `timer.*` entity, or `nil` when idle/expired.
    public static func autoOffTimerInfoForEntity(
        timerId: String,
        entity: Entity?,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> AutoOffTimerInfo? {
        guard let te = entity, te.available else { return nil }
        switch te.state.lowercased() {
        case "active":
            if let finishesRaw = te.str("finishes_at"), let finishes = parseIsoEpochMs(finishesRaw) {
                let leftSec = max(0, (finishes - nowMs) / 1000)
                if finishes <= nowMs && leftSec <= 0 { return nil }
                return AutoOffTimerInfo(timerId: timerId, finishesAtMs: finishes, remainingSec: leftSec, paused: false)
            }
            guard let baseSec = parseDurationSec(te.str("remaining")) ?? parseDurationSec(te.str("duration")) else {
                return nil
            }
            let elapsedSec: Int64 = te.lastChanged > 0 ? max(0, (nowMs / 1000) - Int64(te.lastChanged)) : 0
            let leftSec = max(0, baseSec - elapsedSec)
            guard leftSec > 0 else { return nil }
            return AutoOffTimerInfo(timerId: timerId, finishesAtMs: nowMs + leftSec * 1000, remainingSec: leftSec, paused: false)
        case "paused":
            guard let remSec = parseDurationSec(te.str("remaining")), remSec > 0 else { return nil }
            return AutoOffTimerInfo(timerId: timerId, finishesAtMs: nil, remainingSec: remSec, paused: true)
        default:
            return nil
        }
    }

    public static func autoOffTimerInfo(
        climateId: String,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> AutoOffTimerInfo? {
        guard let timerId = timerFor(climateId: climateId, entities: entities) else { return nil }
        return autoOffTimerInfoForEntity(timerId: timerId, entity: entities[timerId], nowMs: nowMs)
    }

    public static func formatAutoOffRemaining(_ remainingSec: Int64) -> String {
        let s = max(0, remainingSec)
        let h = s / 3600
        let m = (s % 3600) / 60
        let sec = s % 60
        if h > 0 && m > 0 { return "\(h)h \(m)m" }
        if h > 0 { return "\(h)h" }
        if m > 0 { return String(format: "%dm %02ds", m, sec) }
        return "\(sec)s"
    }

    public static func formatRemaining(untilMs: Int64, nowMs: Int64) -> String {
        let remMs = max(0, untilMs - nowMs)
        if remMs <= 0 { return "0m" }
        let totalMin = max(1, Int(ceil(Double(remMs) / 60_000.0)))
        if totalMin < 60 { return "\(totalMin)m" }
        let h = totalMin / 60
        let m = totalMin % 60
        return m == 0 ? "\(h)h" : "\(h)h \(m)m"
    }

    public static func formatClockHm(epochMs: Int64, timeZone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let d = Date(timeIntervalSince1970: Double(epochMs) / 1000.0)
        let comps = cal.dateComponents([.hour, .minute], from: d)
        return String(format: "%02d:%02d", comps.hour ?? 0, comps.minute ?? 0)
    }

    public static func supportsMode(_ entity: Entity, mode: String) -> Bool {
        let modes = entity.strings("hvac_modes")
        if modes.isEmpty {
            return ["off", "cool", "heat"].contains(mode.lowercased())
        }
        return modes.contains { $0.caseInsensitiveCompare(mode) == .orderedSame }
    }

    public static func climateEntityIsFahrenheit(_ entity: Entity, haDefaultIsF: Bool = false) -> Bool {
        if let u = entity.str("temperature_unit") ?? entity.str("unit_of_measurement"),
           !u.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return HouseUnits.isFahrenheitUnit(u, defaultIsF: haDefaultIsF)
        }
        if let lo = entity.double("min_temp"), lo > 40.0 { return true }
        if let hi = entity.double("max_temp"), hi > 45.0 { return true }
        if let cur = entity.double("current_temperature"), cur > 45.0 { return true }
        if let tgt = entity.double("temperature"), tgt > 45.0 { return true }
        return haDefaultIsF
    }

    private static func roundHalf(_ v: Double) -> Double {
        (v * 2.0).rounded() / 2.0
    }

    private static func clampTemp(_ entity: Entity, _ v: Double, haDefaultIsF: Bool = false) -> Double {
        let range = HouseUnits.climateMinMaxStep(entity, haDefaultIsF: haDefaultIsF)
        let isF = climateEntityIsFahrenheit(entity, haDefaultIsF: haDefaultIsF)
        let rounded = isF ? v.rounded() : roundHalf(v)
        return min(max(rounded, range.min), range.max)
    }

    private static func formatTemp(_ v: Double) -> String {
        if abs(v - v.rounded()) < 0.05 {
            return "\(Int(v.rounded()))°"
        }
        return String(format: "%.1f°", v)
    }

    public static func buildOverridePlan(
        entity: Entity,
        outsideTempC: Double?,
        kind: String,
        durationMinutes: Int,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        existingOverride: ClimateOverride? = nil,
        explicitMode: String? = nil,
        explicitTargetTemp: Double? = nil,
        explicitLabel: String? = nil,
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> OverridePlan? {
        guard entity.domain == "climate", entity.available else { return nil }
        let mins = min(max(durationMinutes, 5), 12 * 60)
        let untilMs = nowMs + Int64(mins) * 60_000
        let isF = climateEntityIsFahrenheit(entity, haDefaultIsF: haIsFahrenheit)
        let eUnit = isF ? "°F" : "°C"
        let curState = entity.state.lowercased().isEmpty ? "off" : entity.state.lowercased()
        let curTarget = entity.double("temperature")
        let curRoomTemp = entity.double("current_temperature")
        let curTargetC = curTarget.map { HouseUnits.tempToC($0, entityUnit: eUnit, haDefaultIsF: isF) }
        let curRoomTempC = curRoomTemp.map { HouseUnits.tempToC($0, entityUnit: eUnit, haDefaultIsF: isF) }
        let modes = entity.strings("hvac_modes").map { $0.lowercased() }
        let hasCool = supportsMode(entity, mode: "cool")
        let hasHeat = supportsMode(entity, mode: "heat")
        let hasDry = supportsMode(entity, mode: "dry")

        let baseRestoreMode: String = {
            if let existing = existingOverride, !existing.restoreMode.isEmpty {
                return existing.restoreMode
            }
            return curState
        }()
        let baseRestoreTemp: Double? = existingOverride != nil ? existingOverride?.restoreTemp : curTarget

        func pickComfortMode() -> String {
            let refTemp = curRoomTempC ?? outsideTempC ?? 23.0
            if hasCool && !hasHeat { return "cool" }
            if hasHeat && !hasCool { return "heat" }
            if hasCool && hasHeat { return refTemp >= 22.5 ? "cool" : "heat" }
            if modes.contains("heat_cool") { return "heat_cool" }
            if modes.contains("auto") { return "auto" }
            return modes.first { $0 != "off" } ?? "cool"
        }

        let targetMode: String
        let targetTemp: Double?
        let restoreMode: String
        let restoreTemp: Double?
        let label: String

        switch kind {
        case kindBoost:
            let chosenMode: String = {
                if let m = explicitMode?.lowercased(), !m.isEmpty { return m }
                return (curState == "cool" || curState == "heat") ? curState : pickComfortMode()
            }()
            if !modes.isEmpty && !modes.contains(chosenMode) { return nil }
            targetMode = chosenMode
            if let explicit = explicitTargetTemp {
                targetTemp = clampTemp(entity, explicit, haDefaultIsF: isF)
            } else if chosenMode == "cool" {
                let baseC = curTargetC ?? curRoomTempC ?? 23.0
                let wantedC = curState == "cool" ? baseC - 2.0 : min(baseC - 2.0, 21.0)
                let clampedC = min(max(wantedC, 18.0), 22.0)
                targetTemp = clampTemp(entity, HouseUnits.cToEntityUnit(clampedC, entityUnit: eUnit, haDefaultIsF: isF), haDefaultIsF: isF)
            } else if chosenMode == "heat" {
                let baseC = curTargetC ?? curRoomTempC ?? 20.0
                let wantedC = curState == "heat" ? baseC + 2.0 : max(baseC + 2.0, 23.0)
                let clampedC = min(max(wantedC, 21.0), 25.0)
                targetTemp = clampTemp(entity, HouseUnits.cToEntityUnit(clampedC, entityUnit: eUnit, haDefaultIsF: isF), haDefaultIsF: isF)
            } else {
                let fallback = curTarget ?? HouseUnits.cToEntityUnit(22.0, entityUnit: eUnit, haDefaultIsF: isF)
                targetTemp = clampTemp(entity, fallback, haDefaultIsF: isF)
            }
            restoreMode = baseRestoreMode
            restoreTemp = baseRestoreTemp
            label = explicitLabel ?? (chosenMode == "cool" ? "Cool Boost" : chosenMode == "heat" ? "Heat Boost" : "Boost")

        case kindAutoOff:
            let activeNow = activeClimateModes.contains(curState)
            if let m = explicitMode?.lowercased(), !m.isEmpty {
                targetMode = m
            } else {
                targetMode = activeNow ? curState : pickComfortMode()
            }
            if let explicit = explicitTargetTemp {
                targetTemp = clampTemp(entity, explicit, haDefaultIsF: isF)
            } else if activeNow {
                targetTemp = curTarget
            } else {
                let fallbackC = targetMode == "cool" ? 22.0 : 21.5
                targetTemp = clampTemp(entity, HouseUnits.cToEntityUnit(fallbackC, entityUnit: eUnit, haDefaultIsF: isF), haDefaultIsF: isF)
            }
            restoreMode = "off"
            restoreTemp = curTarget
            label = explicitLabel ?? "Auto-Off"

        case kindEco:
            let chosenMode: String = {
                if let m = explicitMode?.lowercased(), !m.isEmpty { return m }
                return (curState == "cool" || curState == "heat") ? curState : pickComfortMode()
            }()
            if !modes.isEmpty && !modes.contains(chosenMode) { return nil }
            targetMode = chosenMode
            if let explicit = explicitTargetTemp {
                targetTemp = clampTemp(entity, explicit, haDefaultIsF: isF)
            } else if chosenMode == "cool" {
                let baseC = curTargetC ?? 23.0
                let wantedC = min(max(baseC + 2.0, 25.0), 27.0)
                targetTemp = clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit: eUnit, haDefaultIsF: isF), haDefaultIsF: isF)
            } else if chosenMode == "heat" {
                let baseC = curTargetC ?? 21.0
                let wantedC = max(min(baseC - 2.0, 18.5), 16.5)
                targetTemp = clampTemp(entity, HouseUnits.cToEntityUnit(wantedC, entityUnit: eUnit, haDefaultIsF: isF), haDefaultIsF: isF)
            } else {
                let fallback = curTarget ?? HouseUnits.cToEntityUnit(22.0, entityUnit: eUnit, haDefaultIsF: isF)
                targetTemp = clampTemp(entity, fallback, haDefaultIsF: isF)
            }
            restoreMode = baseRestoreMode
            restoreTemp = baseRestoreTemp
            label = explicitLabel ?? "Eco"

        case kindDry:
            guard hasDry else { return nil }
            targetMode = "dry"
            targetTemp = explicitTargetTemp.map { clampTemp(entity, $0, haDefaultIsF: isF) }
            restoreMode = baseRestoreMode
            restoreTemp = baseRestoreTemp
            label = explicitLabel ?? "Dry"

        case kindPeakShift, kindPrecondition:
            guard let chosenMode = explicitMode?.lowercased(), !chosenMode.isEmpty else { return nil }
            if !modes.isEmpty && !modes.contains(chosenMode) { return nil }
            targetMode = chosenMode
            targetTemp = explicitTargetTemp.map { clampTemp(entity, $0, haDefaultIsF: isF) }
            restoreMode = baseRestoreMode
            restoreTemp = baseRestoreTemp
            label = explicitLabel ?? (kind == kindPeakShift ? "Peak Shift" : "Pre-Condition")

        default:
            return nil
        }

        let calls = buildApplyCalls(
            entityId: entity.id,
            targetMode: targetMode,
            targetTemp: targetTemp,
            currentState: curState,
            currentTemp: curTarget
        )

        let ov = ClimateOverride(
            entityId: entity.id,
            zoneName: entity.name,
            kind: kind,
            label: label,
            targetTemp: targetTemp,
            targetMode: targetMode,
            restoreMode: restoreMode,
            restoreTemp: restoreTemp,
            startedAtMs: nowMs,
            untilMs: untilMs
        )
        let tempStr = targetTemp.map {
            " " + HouseUnits.formatEntityTemp($0, entityUnit: eUnit, prefs: unitPrefs, decimals: unitPrefs.isFahrenheit ? 0 : 1, includeUnit: false)
        } ?? ""
        let durStr = formatRemaining(untilMs: untilMs, nowMs: nowMs)
        return OverridePlan(override: ov, calls: calls, summary: "\(entity.name): \(label)\(tempStr) for \(durStr)")
    }

    public static func buildApplyCalls(
        entityId: String,
        targetMode: String,
        targetTemp: Double?,
        currentState: String,
        currentTemp: Double?
    ) -> [ServiceCallSpec] {
        var out: [ServiceCallSpec] = []
        let modeLow = targetMode.lowercased()
        let curLow = currentState.lowercased()
        if modeLow == "off" {
            out.append(ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: entityId, data: ["hvac_mode": .string("off")]))
            return out
        }
        let modeChanged = !modeLow.isEmpty && modeLow != curLow
        if modeChanged {
            out.append(ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: entityId, data: ["hvac_mode": .string(modeLow)]))
        }
        let tempChanged = targetTemp != nil && (currentTemp == nil || abs((targetTemp ?? 0) - (currentTemp ?? 0)) >= 0.25)
        if let temp = targetTemp, modeLow != "dry", modeLow != "fan_only", (tempChanged || modeChanged) {
            out.append(ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: entityId, data: ["temperature": .double(temp)]))
        }
        return out
    }

    public static func buildRestoreCalls(_ override: ClimateOverride) -> [ServiceCallSpec] {
        var out: [ServiceCallSpec] = []
        let mode = override.restoreMode.lowercased().isEmpty ? "off" : override.restoreMode.lowercased()
        out.append(ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: override.entityId, data: ["hvac_mode": .string(mode)]))
        if mode != "off", mode != "dry", mode != "fan_only", let temp = override.restoreTemp {
            out.append(ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: override.entityId, data: ["temperature": .double(temp)]))
        }
        return out
    }

    // MARK: - 2. Mould & Condensation Risk Detector

    public enum MouldSeverity: String, Equatable, Hashable, Sendable {
        case high
        case watch
    }

    public struct RoomMouldRisk: Equatable, Hashable, Identifiable, Sendable {
        public var id: String { areaId }
        public var areaId: String
        public var areaName: String
        public var tempC: Double
        public var humidityPct: Double
        public var dewPointC: Double
        public var dewSpreadC: Double
        public var severity: MouldSeverity
        public var reason: String
        public var dryClimateId: String?
        public var dryClimateName: String?
        public var exhaustEntityId: String?
        public var exhaustEntityName: String?
        public var exhaustIsOn: Bool
        public var alreadyMitigating: Bool
        public var outsideTempC: Double?
        public var humiditySourceName: String
        public var tempSourceName: String

        public init(
            areaId: String,
            areaName: String,
            tempC: Double,
            humidityPct: Double,
            dewPointC: Double,
            dewSpreadC: Double,
            severity: MouldSeverity,
            reason: String,
            dryClimateId: String? = nil,
            dryClimateName: String? = nil,
            exhaustEntityId: String? = nil,
            exhaustEntityName: String? = nil,
            exhaustIsOn: Bool = false,
            alreadyMitigating: Bool = false,
            outsideTempC: Double? = nil,
            humiditySourceName: String = "",
            tempSourceName: String = ""
        ) {
            self.areaId = areaId
            self.areaName = areaName
            self.tempC = tempC
            self.humidityPct = humidityPct
            self.dewPointC = dewPointC
            self.dewSpreadC = dewSpreadC
            self.severity = severity
            self.reason = reason
            self.dryClimateId = dryClimateId
            self.dryClimateName = dryClimateName
            self.exhaustEntityId = exhaustEntityId
            self.exhaustEntityName = exhaustEntityName
            self.exhaustIsOn = exhaustIsOn
            self.alreadyMitigating = alreadyMitigating
            self.outsideTempC = outsideTempC
            self.humiditySourceName = humiditySourceName
            self.tempSourceName = tempSourceName
        }

        public var canMitigate: Bool {
            !alreadyMitigating && (exhaustEntityId != nil || dryClimateId != nil)
        }

        public var primaryActionLabel: String? {
            if alreadyMitigating { return nil }
            if exhaustEntityId != nil && !exhaustIsOn { return "Exhaust On" }
            if dryClimateId != nil { return "Dry 1h" }
            return nil
        }

        public var guidanceText: String {
            if alreadyMitigating { return "Dehumidification or exhaust is already running in \(areaName)." }
            if exhaustEntityId != nil && !exhaustIsOn { return "Turn on \(exhaustEntityName ?? "exhaust fan") or open a window to clear damp air." }
            if dryClimateId != nil { return "Run \(dryClimateName ?? "AC") in Dry mode for 1h or ventilate \(areaName)." }
            return "Open a window, turn on an exhaust fan, or check \(areaName) for damp surfaces."
        }
    }

    /// Magnus-Tetens dew point formula in °C (`a = 17.625`, `b = 243.04`).
    public static func dewPointC(tempC: Double, rhPct: Double) -> Double {
        let rh = min(max(rhPct, 1.0), 100.0)
        let a = 17.625
        let b = 243.04
        let gamma = log(rh / 100.0) + (a * tempC) / (b + tempC)
        return (b * gamma) / (a - gamma)
    }

    public static func isOutdoorAreaName(_ name: String) -> Bool {
        let low = name.lowercased()
        return outdoorAreaKeywords.contains { low.contains($0) }
    }

    public static func assessRoomMouldRisks(
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> [RoomMouldRisk] {
        let outsideTempC = EntityResolver.currentWeatherTempC(config: config, entities: entities, haIsFahrenheit: haIsFahrenheit)
        let excluded = Set(config.entities.excludedEntities)
        let mouldWord = unitPrefs.isUsEnglish ? "mold" : "mould"

        var byArea: [String: [Entity]] = [:]
        for e in entities.values {
            guard e.available, !excluded.contains(e.id), !EntityResolver.isEvEntity(config: config, entityId: e.id) else { continue }
            guard let aid = areaOf[e.id] else { continue }
            byArea[aid, default: []].append(e)
        }

        let indoorClimates = homeClimates(config: config, entities: entities)
        let climateTemps = indoorClimates.compactMap { c -> Double? in
            guard let raw = c.double("current_temperature") else { return nil }
            let unit = c.str("temperature_unit") ?? c.str("unit_of_measurement")
            return HouseUnits.tempToC(raw, entityUnit: unit, haDefaultIsF: climateEntityIsFahrenheit(c, haDefaultIsF: haIsFahrenheit))
        }.filter { $0 >= 8.0 && $0 <= 42.0 }
        let avgIndoorTemp = climateTemps.isEmpty ? 21.0 : (climateTemps.reduce(0, +) / Double(climateTemps.count))

        var risks: [RoomMouldRisk] = []
        for area in areas {
            if isNonLivingArea(area) { continue }
            guard let roomEntities = byArea[area.id], !roomEntities.isEmpty else { continue }
            let roomClimates = roomEntities.filter { $0.domain == "climate" && !isWaterOrPoolClimate($0, config: config) }

            let bestHumSensor: (String, Double)? = roomEntities.compactMap { e -> (String, Double)? in
                guard e.domain == "sensor" else { return nil }
                let idLow = e.id.lowercased()
                let nameLow = e.name.lowercased()
                if nonRoomHumidityKeywords.contains(where: { idLow.contains($0) || nameLow.contains($0) }) { return nil }
                let dc = e.str("device_class")?.lowercased()
                let unit = e.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines)
                let isHum = dc == "humidity" || ((idLow.hasSuffix("_humidity") || nameLow.contains("humidity")) && unit == "%")
                guard isHum, let v = Double(e.state), v >= 5.0 && v <= 100.0 else { return nil }
                return (e.name, v)
            }.max(by: { $0.1 < $1.1 })

            let bestClimateHum: (String, Double)? = roomClimates
                .compactMap { c -> (String, Double)? in
                    guard let v = c.double("current_humidity"), v >= 5.0 && v <= 100.0 else { return nil }
                    return (c.name, v)
                }
                .max(by: { $0.1 < $1.1 })

            guard let (humSource, rh) = bestHumSensor ?? bestClimateHum else { continue }

            let tempSensorMatches: [(String, Double)] = roomEntities.compactMap { e -> (String, Double)? in
                guard e.domain == "sensor" else { return nil }
                let idLow = e.id.lowercased()
                let nameLow = e.name.lowercased()
                if nonRoomTempKeywords.contains(where: { idLow.contains($0) || nameLow.contains($0) }) { return nil }
                let dc = e.str("device_class")?.lowercased()
                let isTemp = dc == "temperature" || idLow.hasSuffix("_temperature") || idLow.hasSuffix("_temp")
                guard isTemp, let raw = Double(e.state) else { return nil }
                let cVal = HouseUnits.tempToC(raw, entityUnit: e.str("unit_of_measurement"), haDefaultIsF: haIsFahrenheit)
                guard cVal >= 8.0 && cVal <= 42.0 else { return nil }
                return (e.name, cVal)
            }
            let tempSensorVal = tempSensorMatches.isEmpty ? nil : (tempSensorMatches.reduce(0.0) { $0 + $1.1 } / Double(tempSensorMatches.count))

            let climateTempMatches = roomClimates
                .compactMap { c -> (String, Double)? in
                    guard let raw = c.double("current_temperature") else { return nil }
                    let unit = c.str("temperature_unit") ?? c.str("unit_of_measurement")
                    let cVal = HouseUnits.tempToC(raw, entityUnit: unit, haDefaultIsF: climateEntityIsFahrenheit(c, haDefaultIsF: haIsFahrenheit))
                    guard cVal >= 8.0 && cVal <= 42.0 else { return nil }
                    return (c.name, cVal)
                }
            let climateTempVal = climateTempMatches.isEmpty ? nil : (climateTempMatches.reduce(0.0) { $0 + $1.1 } / Double(climateTempMatches.count))

            let tempSource: String
            let tempC: Double
            if let t = tempSensorVal {
                tempC = t
                tempSource = tempSensorMatches.first?.0 ?? ""
            } else if let t = climateTempVal {
                tempC = t
                tempSource = climateTempMatches.first?.0 ?? ""
            } else if rh >= 70.0 {
                tempC = avgIndoorTemp
                tempSource = "Indoor average"
            } else {
                continue
            }

            let dp = dewPointC(tempC: tempC, rhPct: rh)
            let spread = max(0.0, tempC - dp)

            let coldWallCondensation: Bool = {
                guard let out = outsideTempC, out < 14.0, rh >= 65.0 else { return false }
                return dp >= (tempC - (tempC - out) * 0.25) - 1.0
            }()

            let dpDisp = HouseUnits.formatCanonicalTempC(dp, prefs: unitPrefs, decimals: 1, includeUnit: false)
            let spreadDisp = HouseUnits.formatDisplayTemp(HouseUnits.cDeltaToDisplay(spread, isFahrenheit: unitPrefs.isFahrenheit), decimals: 1, includeUnit: false, isFahrenheit: unitPrefs.isFahrenheit)
            let severity: MouldSeverity
            let reason: String
            if rh >= 75.0 {
                severity = .high
                reason = "\(Int(rh.rounded()))% RH · dew point \(dpDisp) (\(mouldWord) growth zone)"
            } else if spread <= 2.5 {
                severity = .high
                reason = "\(Int(rh.rounded()))% RH · within \(spreadDisp) of dew point"
            } else if coldWallCondensation, let out = outsideTempC {
                severity = .high
                let outDisp = HouseUnits.formatCanonicalTempC(out, prefs: unitPrefs, decimals: 0, includeUnit: false)
                reason = "\(Int(rh.rounded()))% RH with \(outDisp) outside · window condensation risk"
            } else if rh >= 65.0 {
                severity = .watch
                reason = "\(Int(rh.rounded()))% RH · dew point \(dpDisp) (elevated moisture)"
            } else if spread <= 4.5 {
                severity = .watch
                reason = "\(Int(rh.rounded()))% RH · \(spreadDisp) above dew point"
            } else {
                continue
            }

            let dryClimate = roomClimates.first { supportsMode($0, mode: "dry") }
            let exhaustEntity = roomEntities
                .filter { e in
                    guard e.domain == "fan" || e.domain == "switch" else { return false }
                    let hay = "\(e.slug) \(e.name)".lowercased()
                    return exhaustFanKeywords.contains { hay.contains($0) }
                }
                .sorted { lhs, rhs in
                    let lf = lhs.domain == "fan" ? 0 : 1
                    let rf = rhs.domain == "fan" ? 0 : 1
                    if lf != rf { return lf < rf }
                    return lhs.id < rhs.id
                }
                .first

            let dehumidifierOn = roomEntities.contains { e in
                e.domain == "humidifier" && e.isOn && (e.str("device_class")?.caseInsensitiveCompare("dehumidifier") == .orderedSame)
            }
            let alreadyMitigating = roomClimates.contains { $0.state.caseInsensitiveCompare("dry") == .orderedSame } ||
                (exhaustEntity?.isOn == true) ||
                dehumidifierOn

            risks.append(RoomMouldRisk(
                areaId: area.id,
                areaName: area.name,
                tempC: tempC,
                humidityPct: rh,
                dewPointC: dp,
                dewSpreadC: spread,
                severity: severity,
                reason: reason,
                dryClimateId: dryClimate?.id,
                dryClimateName: dryClimate?.name,
                exhaustEntityId: exhaustEntity?.id,
                exhaustEntityName: exhaustEntity?.name,
                exhaustIsOn: exhaustEntity?.isOn == true,
                alreadyMitigating: alreadyMitigating,
                outsideTempC: outsideTempC,
                humiditySourceName: humSource,
                tempSourceName: tempSource
            ))
        }

        return risks.sorted { lhs, rhs in
            let ls = lhs.severity == .high ? 0 : 1
            let rs = rhs.severity == .high ? 0 : 1
            if ls != rs { return ls < rs }
            let lm = lhs.alreadyMitigating ? 1 : 0
            let rm = rhs.alreadyMitigating ? 1 : 0
            if lm != rm { return lm < rm }
            if lhs.humidityPct != rhs.humidityPct { return lhs.humidityPct > rhs.humidityPct }
            return lhs.areaName.lowercased() < rhs.areaName.lowercased()
        }
    }

    public static func buildDryOverrideForRisk(
        _ risk: RoomMouldRisk,
        entities: [String: Entity],
        activeOverrides: [ClimateOverride],
        durationMinutes: Int = 60,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> OverridePlan? {
        guard let cid = risk.dryClimateId, let climate = entities[cid] else { return nil }
        let existing = activeOverrideFor(cid, in: activeOverrides, nowMs: nowMs)
        return buildOverridePlan(
            entity: climate,
            outsideTempC: risk.outsideTempC,
            kind: kindDry,
            durationMinutes: durationMinutes,
            nowMs: nowMs,
            existingOverride: existing,
            explicitLabel: "Dry (\(risk.areaName))",
            haIsFahrenheit: haIsFahrenheit,
            unitPrefs: unitPrefs
        )
    }

    public static func buildExhaustOnCall(_ risk: RoomMouldRisk) -> ServiceCallSpec? {
        guard let eid = risk.exhaustEntityId else { return nil }
        let domain = eid.split(separator: ".", maxSplits: 1).first.map(String.init) ?? ""
        guard domain == "fan" || domain == "switch" else { return nil }
        return ServiceCallSpec(domain: domain, service: "turn_on", entityId: eid)
    }

    // MARK: - 3. Tariff- & Solar-Aware Peak Shift & Pre-Conditioning Advisor

    public enum TariffClimateKind: String, Equatable, Hashable, Sendable {
        case peakShift
        case solarPrecool
        case freePrecool
        case solarPreheat
        case freePreheat
    }

    public struct TariffClimateAdvice: Equatable, Sendable {
        public var kind: TariffClimateKind
        public var windowKey: String
        public var badge: String
        public var title: String
        public var detail: String
        public var actionLabel: String
        public var durationMinutes: Int
        public var plans: [OverridePlan]
        public var alreadyApplied: Bool
        public var revertAtClock: String

        public init(
            kind: TariffClimateKind,
            windowKey: String,
            badge: String,
            title: String,
            detail: String,
            actionLabel: String,
            durationMinutes: Int,
            plans: [OverridePlan],
            alreadyApplied: Bool,
            revertAtClock: String
        ) {
            self.kind = kind
            self.windowKey = windowKey
            self.badge = badge
            self.title = title
            self.detail = detail
            self.actionLabel = actionLabel
            self.durationMinutes = durationMinutes
            self.plans = plans
            self.alreadyApplied = alreadyApplied
            self.revertAtClock = revertAtClock
        }

        public var isPeakShift: Bool { kind == .peakShift }
        public var isPrecondition: Bool { !isPeakShift }
    }

    private static func readPowerKw(_ entity: Entity?) -> Double? {
        guard let entity, entity.available, let raw = Double(entity.state) else { return nil }
        let unit = entity.str("unit_of_measurement")?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        switch unit {
        case "w": return raw / 1000.0
        case "kw": return raw
        case "mw": return raw * 1000.0
        default: return abs(raw) > 50.0 ? raw / 1000.0 : raw
        }
    }

    public static func minutesUntilTariffCondition(
        tariff: TariffConfig,
        hourOfDay: Int,
        minuteOfHour: Int,
        targetMatch: Bool,
        predicate: (TariffPeriod) -> Bool
    ) -> Int? {
        let h0 = ((hourOfDay % 24) + 24) % 24
        let m0 = min(max(minuteOfHour, 0), 59)
        for offset in 1...24 {
            let h = (h0 + offset) % 24
            if predicate(TariffCalculator.currentPeriod(tariff, hourOfDay: h)) == targetMatch {
                return (offset - 1) * 60 + (60 - m0)
            }
        }
        return nil
    }

    public static func evaluateTariffClimateAdvice(
        config: AppConfig,
        entities: [String: Entity],
        overrides: [ClimateOverride],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        timeZone: TimeZone = .current,
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> TariffClimateAdvice? {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let d = Date(timeIntervalSince1970: Double(nowMs) / 1000.0)
        let c = cal.dateComponents([.year, .month, .day, .hour, .minute], from: d)
        let dateKey = String(format: "%04d-%02d-%02d", c.year ?? 2026, c.month ?? 1, c.day ?? 1)
        return evaluateTariffClimateAdviceAt(
            config: config,
            entities: entities,
            overrides: overrides,
            nowMs: nowMs,
            hourOfDay: c.hour ?? 12,
            minuteOfHour: c.minute ?? 0,
            dateKey: dateKey,
            timeZone: timeZone,
            haIsFahrenheit: haIsFahrenheit,
            unitPrefs: unitPrefs
        )
    }

    public static func evaluateTariffClimateAdviceAt(
        config: AppConfig,
        entities: [String: Entity],
        overrides: [ClimateOverride],
        nowMs: Int64,
        hourOfDay: Int,
        minuteOfHour: Int,
        dateKey: String,
        timeZone: TimeZone = .current,
        haIsFahrenheit: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> TariffClimateAdvice? {
        let ec = config.entities
        let tariff = ec.tariff
        let tc = ec.tariffClimate
        let climates = homeClimates(config: config, entities: entities)
        guard !climates.isEmpty else { return nil }

        let activeOvs = activeOverrides(overrides, nowMs: nowMs)
        let period = TariffCalculator.currentPeriod(tariff, hourOfDay: hourOfDay)
        let pvKw = readPowerKw(ec.pvPower.nilIfBlank.flatMap { entities[$0] })
        let loadKw = readPowerKw(ec.loadPower.nilIfBlank.flatMap { entities[$0] })
        let exportKw = readPowerKw(ec.gridExportPower.nilIfBlank.flatMap { entities[$0] })
        let batterySoc = ec.batterySoc.nilIfBlank.flatMap { entities[$0] }.flatMap { Double($0.state) }
        let outsideTempC = EntityResolver.currentWeatherTempC(config: config, entities: entities, haIsFahrenheit: haIsFahrenheit)

        let surplusKw: Double = {
            if let exp = exportKw, exp > 0.1 { return exp }
            if let pv = pvKw, let ld = loadKw { return max(0.0, pv - ld) }
            return 0.0
        }()
        let hasSolarSurplus = surplusKw >= 1.2 || ((batterySoc ?? 0.0) >= 85.0 && (pvKw ?? 0.0) >= 1.5)
        let isCheapGrid = tariff.enabled && (period.isOffPeak || period.ratePerKwh <= 0.05)

        // A) Peak Tariff Setpoint Shift
        if tariff.enabled && period.isPeak && surplusKw < 1.2 {
            let minsLeft = min(max(minutesUntilTariffCondition(tariff: tariff, hourOfDay: hourOfDay, minuteOfHour: minuteOfHour, targetMatch: false) { $0.isPeak } ?? 120, 15), 10 * 60)
            let endClock = HouseUnits.formatClockHm(epochMs: nowMs + Int64(minsLeft) * 60_000, timeZone: timeZone, use12Hour: unitPrefs.use12HourClock)
            let runningCoolOrHeat = climates.filter { $0.state.lowercased() == "cool" || $0.state.lowercased() == "heat" }
            let activePeakOvs = activeOvs.filter { $0.kind == kindPeakShift }

            if !activePeakOvs.isEmpty && runningCoolOrHeat.allSatisfy({ c in activePeakOvs.contains { $0.entityId == c.id } }) {
                let untilMax = activePeakOvs.map(\.untilMs).max() ?? (nowMs + Int64(minsLeft) * 60_000)
                let revClock = HouseUnits.formatClockHm(epochMs: untilMax, timeZone: timeZone, use12Hour: unitPrefs.use12HourClock)
                let rateStr = TariffCalculator.formatCents(period.ratePerKwh, symbol: tariff.currencySymbol)
                return TariffClimateAdvice(
                    kind: .peakShift,
                    windowKey: "\(dateKey):PEAK_SHIFT:\(hourOfDay)",
                    badge: "PEAK SHIFT ACTIVE",
                    title: "Shifted \(activePeakOvs.count) \(activePeakOvs.count == 1 ? "zone" : "zones") for Peak (\(rateStr)/kWh)",
                    detail: "Auto-reverts to your original setpoints at \(revClock) (\(formatRemaining(untilMs: untilMax, nowMs: nowMs)) left).",
                    actionLabel: "Revert Now",
                    durationMinutes: minsLeft,
                    plans: [],
                    alreadyApplied: true,
                    revertAtClock: revClock
                )
            }

            if !runningCoolOrHeat.isEmpty {
                let deltaC = min(max(tc.peakShiftDeltaC, 0.5), 4.0)
                let plans: [OverridePlan] = runningCoolOrHeat.compactMap { c -> OverridePlan? in
                    let existing = activeOverrideFor(c.id, in: activeOvs, nowMs: nowMs)
                    if existing?.kind == kindPeakShift { return nil }
                    let mode = c.state.lowercased()
                    let isF = climateEntityIsFahrenheit(c, haDefaultIsF: haIsFahrenheit)
                    let eUnit = isF ? "°F" : "°C"
                    let baseTargetRaw = c.double("temperature") ?? c.double("current_temperature")
                    let baseTargetC = baseTargetRaw.map { HouseUnits.tempToC($0, entityUnit: eUnit, haDefaultIsF: isF) } ?? 22.0
                    let shiftedC = mode == "cool" ? min(baseTargetC + deltaC, 27.0) : max(baseTargetC - deltaC, 17.0)
                    guard abs(shiftedC - baseTargetC) >= 0.4 else { return nil }
                    let shiftedNative = HouseUnits.cToEntityUnit(shiftedC, entityUnit: eUnit, haDefaultIsF: isF)
                    return buildOverridePlan(
                        entity: c,
                        outsideTempC: outsideTempC,
                        kind: kindPeakShift,
                        durationMinutes: minsLeft,
                        nowMs: nowMs,
                        existingOverride: existing,
                        explicitMode: mode,
                        explicitTargetTemp: shiftedNative,
                        explicitLabel: "Peak Shift",
                        haIsFahrenheit: haIsFahrenheit,
                        unitPrefs: unitPrefs
                    )
                }
                if !plans.isEmpty {
                    let allCool = plans.allSatisfy { $0.override.targetMode == "cool" }
                    let allHeat = plans.allSatisfy { $0.override.targetMode == "heat" }
                    let deltaDisp = HouseUnits.cDeltaToDisplay(deltaC, isFahrenheit: unitPrefs.isFahrenheit)
                    let deltaValStr = unitPrefs.isFahrenheit ? "\(Int(deltaDisp.rounded()))°" : String(format: "%.1f°", deltaDisp)
                    let deltaTxt = allCool ? "+\(deltaValStr)" : allHeat ? "−\(deltaValStr)" : "±\(deltaValStr)"
                    let rateStr = "\(TariffCalculator.formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))/kWh"
                    let n = plans.count
                    return TariffClimateAdvice(
                        kind: .peakShift,
                        windowKey: "\(dateKey):PEAK_SHIFT:\(endClock)",
                        badge: "PEAK · \(rateStr)",
                        title: "Shift \(n) running \(n == 1 ? "zone" : "zones") \(deltaTxt) until \(endClock)",
                        detail: "Cuts peak HVAC draw by ~15% and auto-reverts when Peak ends (\(formatRemaining(untilMs: nowMs + Int64(minsLeft) * 60_000, nowMs: nowMs))).",
                        actionLabel: "Shift \(deltaTxt)",
                        durationMinutes: minsLeft,
                        plans: plans,
                        alreadyApplied: false,
                        revertAtClock: endClock
                    )
                }
            }
        }

        // B) Solar Surplus or Cheap-Grid Pre-Cool / Pre-Heat
        if !period.isPeak && (hasSolarSurplus || isCheapGrid) {
            let minsToPeak = tariff.enabled
                ? minutesUntilTariffCondition(tariff: tariff, hourOfDay: hourOfDay, minuteOfHour: minuteOfHour, targetMatch: true) { $0.isPeak }
                : nil
            let peakSoon = minsToPeak.map { $0 >= 20 && $0 <= 180 } ?? false
            let strongSolar = surplusKw >= 1.8 || ((batterySoc ?? 0.0) >= 90.0 && (pvKw ?? 0.0) >= 1.8)
            guard peakSoon || strongSolar else { return nil }

            let targetClimates: [Entity] = ec.preconditionClimates.isEmpty
                ? climates
                : ec.preconditionClimates.compactMap { entities[$0] }.filter { $0.domain == "climate" && $0.available }
            guard !targetClimates.isEmpty else { return nil }

            let indoorTempsC = targetClimates.compactMap { c -> Double? in
                guard let raw = c.double("current_temperature") else { return nil }
                return HouseUnits.tempToC(raw, entityUnit: c.str("temperature_unit") ?? c.str("unit_of_measurement"), haDefaultIsF: climateEntityIsFahrenheit(c, haDefaultIsF: haIsFahrenheit))
            }
            let avgIndoorC = indoorTempsC.isEmpty ? nil : (indoorTempsC.reduce(0, +) / Double(indoorTempsC.count))

            let shouldPreCool = (outsideTempC.map { $0 >= tc.preCoolOutsideThresholdC } ?? false) ||
                (avgIndoorC.map { $0 >= tc.preCoolTargetC + 1.8 } ?? false && (outsideTempC ?? 25.0) >= 22.0)
            let shouldPreHeat = !shouldPreCool && (
                (outsideTempC.map { $0 <= tc.preHeatOutsideThresholdC } ?? false) ||
                    (avgIndoorC.map { $0 <= tc.preHeatTargetC - 1.8 } ?? false && (outsideTempC ?? 15.0) <= 18.0)
            )
            guard shouldPreCool || shouldPreHeat else { return nil }

            let wantMode = shouldPreCool ? "cool" : "heat"
            let wantTempC = shouldPreCool ? tc.preCoolTargetC : tc.preHeatTargetC
            let wantTempDisp = HouseUnits.formatCanonicalTempC(wantTempC, prefs: unitPrefs, decimals: unitPrefs.isFahrenheit ? 0 : 1, includeUnit: false)
            let durationMin = min(max(minsToPeak ?? 90, 30), 180)
            let endClock = HouseUnits.formatClockHm(epochMs: nowMs + Int64(durationMin) * 60_000, timeZone: timeZone, use12Hour: unitPrefs.use12HourClock)

            let eligible = targetClimates.filter { c in
                supportsMode(c, mode: wantMode) && !(shouldPreCool && c.id.lowercased().contains("underfloor"))
            }
            guard !eligible.isEmpty else { return nil }

            let activePreOvs = activeOvs.filter { $0.kind == kindPrecondition }
            let kind: TariffClimateKind = {
                if shouldPreCool { return hasSolarSurplus ? .solarPrecool : .freePrecool }
                return hasSolarSurplus ? .solarPreheat : .freePreheat
            }()
            let verb = shouldPreCool ? "Pre-Cool" : "Pre-Heat"
            let sourceBadge: String = {
                if surplusKw >= 1.2 { return String(format: "SOLAR · %.1f kW SURPLUS", surplusKw) }
                if hasSolarSurplus { return "SOLAR & FULL BATTERY" }
                if period.ratePerKwh <= 0.05 { return "FREE GRID WINDOW" }
                return "OFF-PEAK · \(TariffCalculator.formatCents(period.ratePerKwh, symbol: tariff.currencySymbol))/kWh"
            }()

            if !activePreOvs.isEmpty && eligible.allSatisfy({ c in activePreOvs.contains { $0.entityId == c.id } }) {
                let untilMax = activePreOvs.map(\.untilMs).max() ?? (nowMs + Int64(durationMin) * 60_000)
                let revClock = HouseUnits.formatClockHm(epochMs: untilMax, timeZone: timeZone, use12Hour: unitPrefs.use12HourClock)
                return TariffClimateAdvice(
                    kind: kind,
                    windowKey: "\(dateKey):\(kind.rawValue):\(revClock)",
                    badge: "\(verb.uppercased()) ACTIVE",
                    title: "\(verb)ing \(activePreOvs.count) \(activePreOvs.count == 1 ? "zone" : "zones") to \(wantTempDisp)",
                    detail: "Auto-reverts at \(revClock) (\(formatRemaining(untilMs: untilMax, nowMs: nowMs)) left).",
                    actionLabel: "Stop & Revert",
                    durationMinutes: durationMin,
                    plans: [],
                    alreadyApplied: true,
                    revertAtClock: revClock
                )
            }

            let plans: [OverridePlan] = eligible.compactMap { c -> OverridePlan? in
                let existing = activeOverrideFor(c.id, in: activeOvs, nowMs: nowMs)
                if existing?.kind == kindPrecondition { return nil }
                let isF = climateEntityIsFahrenheit(c, haDefaultIsF: haIsFahrenheit)
                let eUnit = isF ? "°F" : "°C"
                let curTargetC = c.double("temperature").map { HouseUnits.tempToC($0, entityUnit: eUnit, haDefaultIsF: isF) }
                let alreadyComfortable: Bool = {
                    guard c.state.caseInsensitiveCompare(wantMode) == .orderedSame,
                          let tC = curTargetC else { return false }
                    return shouldPreCool ? tC <= wantTempC + 0.5 : tC >= wantTempC - 0.5
                }()
                if alreadyComfortable { return nil }
                let wantNative = HouseUnits.cToEntityUnit(wantTempC, entityUnit: eUnit, haDefaultIsF: isF)
                return buildOverridePlan(
                    entity: c,
                    outsideTempC: outsideTempC,
                    kind: kindPrecondition,
                    durationMinutes: durationMin,
                    nowMs: nowMs,
                    existingOverride: existing,
                    explicitMode: wantMode,
                    explicitTargetTemp: wantNative,
                    explicitLabel: verb,
                    haIsFahrenheit: haIsFahrenheit,
                    unitPrefs: unitPrefs
                )
            }
            guard !plans.isEmpty else { return nil }

            let outsideNote = outsideTempC.map { "\(HouseUnits.formatCanonicalTempC($0, prefs: unitPrefs, decimals: 0, includeUnit: false)) outside · " } ?? ""
            let peakNote = peakSoon ? "before Peak at \(endClock)" : "until \(endClock)"
            return TariffClimateAdvice(
                kind: kind,
                windowKey: "\(dateKey):\(kind.rawValue):\(endClock)",
                badge: sourceBadge,
                title: "\(verb) \(plans.count) \(plans.count == 1 ? "zone" : "zones") to \(wantTempDisp) \(peakNote)",
                detail: "\(outsideNote)Use cheap clean power now and coast through Peak. Auto-reverts at \(endClock).",
                actionLabel: "\(verb) \(wantTempDisp)",
                durationMinutes: durationMin,
                plans: plans,
                alreadyApplied: false,
                revertAtClock: endClock
            )
        }

        return nil
    }
}

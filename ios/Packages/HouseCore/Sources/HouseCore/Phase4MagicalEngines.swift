import Foundation

// MARK: - 1. Habit-Observation Ghost Automations

public enum GhostAutomationEngine {
    public struct GhostSuggestion: Equatable, Identifiable, Sendable {
        public var id: String
        public var title: String
        public var subtitle: String
        public var draftFlow: HouseFlow

        public init(id: String, title: String, subtitle: String, draftFlow: HouseFlow) {
            self.id = id
            self.title = title
            self.subtitle = subtitle
            self.draftFlow = draftFlow
        }
    }

    public static func suggestGhosts(
        habitSuggestions: [HabitSuggestion],
        entities: [String: Entity],
        existingFlows: [HouseFlow],
        dismissedIds: Set<String> = [],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [GhostSuggestion] {
        let activeSigs = Set(
            existingFlows
                .filter { $0.enabled && ($0.expiresAtMs == 0 || $0.expiresAtMs > nowMs) }
                .map { "\($0.actionKind)|\($0.actionEntityId)" }
        )

        var out: [GhostSuggestion] = []
        for s in habitSuggestions where s.count >= 2 {
            guard let ent = entities[s.entityId] else { continue }
            let actionKind: String
            switch s.service {
            case "turn_off": actionKind = "turn_off"
            case "open_cover": actionKind = "open_cover"
            case "close_cover": actionKind = "close_cover"
            default: actionKind = "turn_on"
            }
            if activeSigs.contains("\(actionKind)|\(s.entityId)") { continue }
            let ghostId = "ghost_\(s.entityId)_\(s.service)"
            if dismissedIds.contains(ghostId) { continue }

            let verb: String
            switch actionKind {
            case "turn_off": verb = "Turn off"
            case "open_cover": verb = "Open"
            case "close_cover": verb = "Close"
            default: verb = "Turn on"
            }
            let title = "\(verb) \(ent.name) automatically"
            let draft = HouseFlow(
                id: "flow_\(ghostId)",
                name: title,
                enabled: true,
                triggerKind: "anyone_home",
                conditionKind: "none",
                actionKind: actionKind,
                actionEntityId: s.entityId
            )
            out.append(GhostSuggestion(
                id: ghostId,
                title: title,
                subtitle: "Frequent routine noticed (\(s.count) actions around this time)",
                draftFlow: draft
            ))
        }
        return Array(out.prefix(4))
    }

    public static func buildTrialFlow(
        _ suggestion: GhostSuggestion,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000),
        trialDays: Int = 3
    ) -> HouseFlow {
        var copy = suggestion.draftFlow
        copy.id = "trial_\(suggestion.id)_\(nowMs)"
        copy.name = "\(suggestion.title) (3-day trial)"
        copy.expiresAtMs = nowMs + Int64(min(max(trialDays, 1), 14)) * 86_400_000
        return copy
    }

    public static func buildPermanentFlow(_ suggestion: GhostSuggestion) -> HouseFlow {
        var copy = suggestion.draftFlow
        copy.id = "perm_\(suggestion.id)"
        copy.expiresAtMs = 0
        return copy
    }
}

// MARK: - 2. Morning Whisper Daily Brief

public enum MorningWhisperEngine {
    public struct MorningBrief: Equatable, Sendable {
        public var headline: String
        public var bullets: [String]
        public var spokenSummary: String

        public init(headline: String, bullets: [String], spokenSummary: String) {
            self.headline = headline
            self.bullets = bullets
            self.spokenSummary = spokenSummary
        }
    }

    public static func evaluate(
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String],
        calendarSummaries: [String] = [],
        now: Date = Date(),
        calendar: Calendar = .current,
        ignoreWindowForPreview: Bool = false,
        unitPrefs: ResolvedUnitPrefs = .metric
    ) -> MorningBrief? {
        let comps = calendar.dateComponents([.hour, .minute], from: now)
        let minuteOfDay = (comps.hour ?? 0) * 60 + (comps.minute ?? 0)
        if !ignoreWindowForPreview && !(330...630).contains(minuteOfDay) { return nil }

        let energy = EnergySnapshot.from(config: config, entities: entities)
        var bullets: [String] = []

        if let soc = energy.soc {
            let fc = energy.forecastToday.map { String(format: " · %.1f kWh solar forecast", $0) } ?? ""
            bullets.append("Battery at \(Int(soc.rounded()))%\(fc)")
        }
        let tempC = EntityResolver.currentWeatherTempC(config: config, entities: entities, haIsFahrenheit: unitPrefs.haIsFahrenheit)
        let cond = EntityResolver.formatWeatherCondition(EntityResolver.currentWeatherCondition(config: config, entities: entities))
        if tempC != nil || (cond != nil && !(cond ?? "").isBlank) {
            let tStr = tempC.map { HouseUnits.formatCanonicalTempC($0, prefs: unitPrefs, decimals: 0, includeUnit: false) }
            let parts = [tStr, cond].compactMap { $0 }.filter { !$0.isBlank }
            if !parts.isEmpty {
                bullets.append("Outside \(parts.joined(separator: " · "))")
            }
        }
        let bedHints = ["bed", "master", "suite", "kids", "nursery"]
        let bedMap = Dictionary(uniqueKeysWithValues: areas.filter { a in
            let low = a.name.lowercased()
            return bedHints.contains { low.contains($0) }
        }.map { ($0.id, $0.name) })
        if let warmest = entities.values
            .compactMap({ e -> (String, Double)? in
                guard let aid = areaOf[e.id], let roomName = bedMap[aid], e.available else { return nil }
                let raw: Double? = e.domain == "sensor" && e.str("device_class") == "temperature" ? Double(e.state) : (e.domain == "climate" ? e.double("current_temperature") : nil)
                guard let raw else { return nil }
                let u = e.str("temperature_unit") ?? e.str("unit_of_measurement")
                let cVal = HouseUnits.tempToC(raw, entityUnit: u, haDefaultIsF: unitPrefs.haIsFahrenheit)
                return (roomName, cVal)
            })
            .max(by: { $0.1 < $1.1 }), warmest.1 >= 23.0 {
            let wStr = HouseUnits.formatCanonicalTempC(warmest.1, prefs: unitPrefs, decimals: unitPrefs.isFahrenheit ? 0 : 1, includeUnit: false)
            bullets.append("\(warmest.0) is warm (\(wStr))")
        }
        if !calendarSummaries.isEmpty {
            bullets.append(calendarSummaries.prefix(2).joined(separator: ", "))
        }
        if let ev = energy.vehicles.first {
            let pct = ev.battery.map { "\(Int($0.rounded()))%" }
            let rng = ev.range.map { raw in
                let km = HouseUnits.distanceToKm(raw, unit: ev.rangeUnit, haDefaultIsMiles: unitPrefs.isImperialDistance)
                return HouseUnits.formatDistanceKm(km, imperial: unitPrefs.isImperialDistance)
            }
            let joined = [pct, rng].compactMap { $0 }.joined(separator: " · ")
            if !joined.isEmpty {
                bullets.append("\(ev.name): \(joined)")
            }
        }
        guard !bullets.isEmpty else { return nil }
        let home = EntityResolver.homeName(config: config, entities: entities)
        let headline = "Good morning · \(home)"
        return MorningBrief(
            headline: headline,
            bullets: Array(bullets.prefix(5)),
            spokenSummary: "\(headline). \(bullets.prefix(3).joined(separator: ". "))."
        )
    }
}

// MARK: - 3. 24h Energy Autopilot & Silent Appliance Watchdog

public enum EnergyAutopilotEngine {
    public struct AutopilotSlot: Equatable, Identifiable, Sendable {
        public var id: String { "\(actionBadge)_\(title)" }
        public var windowLabel: String
        public var title: String
        public var detail: String
        public var estSavings: Double
        public var actionBadge: String
        public var calls: [ServiceCallSpec]
    }

    public struct AutopilotPlan: Equatable, Sendable {
        public var headline: String
        public var currencySymbol: String
        public var projectedSessionSavings: Double
        public var slots: [AutopilotSlot]
        public var applyCalls: [ServiceCallSpec]
    }

    public static func buildNightPlan(
        config: AppConfig,
        entities: [String: Entity],
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> AutopilotPlan {
        let ec = config.entities
        let tariff = ec.tariff
        let cur = tariff.currencySymbol.isBlank ? "$" : tariff.currencySymbol
        let snap = EnergySnapshot.from(config: config, entities: entities)
        let peakRate = tariff.importWindows.map(\.ratePerKwh).max() ?? tariff.peakRate
        let offPeakRate = tariff.importWindows.map(\.ratePerKwh).min() ?? tariff.offPeakRate
        let spread = max(0.08, peakRate - offPeakRate)
        let hour = calendar.component(.hour, from: now)
        let period = TariffCalculator.currentPeriod(tariff, hourOfDay: hour)

        var slots: [AutopilotSlot] = []
        var applyCalls: [ServiceCallSpec] = []

        let activeClimates = entities.values.filter {
            $0.domain == "climate" && $0.available &&
                !EntityResolver.isEvEntity(config: config, entityId: $0.id) &&
                !ClimateIntelligence.isWaterOrPoolClimate($0, config: config) &&
                !$0.id.lowercased().contains("underfloor") &&
                !$0.name.lowercased().contains("underfloor") &&
                !$0.id.lowercased().contains("slab") &&
                $0.state.caseInsensitiveCompare("off") != .orderedSame
        }
        if !activeClimates.isEmpty {
            let calls = activeClimates.map { c in
                let curT = c.double("temperature") ?? 22.0
                let adj = c.state.caseInsensitiveCompare("heat") == .orderedSame ? curT - 1.5 : curT + 1.5
                return ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: c.id, data: ["temperature": .double((adj * 2).rounded() / 2.0)])
            }
            let sav = Double(activeClimates.count) * 1.15 * max(0.15, spread)
            slots.append(AutopilotSlot(
                windowLabel: period.isPeak ? "Active now · Peak trim" : String(format: "Apply tonight %02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24),
                title: "Shift \(activeClimates.count) HVAC zone\(activeClimates.count == 1 ? "" : "s") by 1.5°",
                detail: "Saves ~1.2 kWh per zone during high-tariff peak hours",
                estSavings: sav,
                actionBadge: "CLIMATE",
                calls: calls
            ))
            applyCalls += calls
        }

        if let soc = snap.soc {
            let cap = snap.capacity ?? 13.5
            let usable = (soc / 100.0) * cap * 0.75
            let estAvoided = usable * spread
            slots.append(AutopilotSlot(
                windowLabel: String(format: "%02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24),
                title: "Battery reserve at \(Int(soc.rounded()))% for evening peak",
                detail: String(format: "Covers ~%.1f kWh (~%@%.2f peak offset)", usable, cur, estAvoided),
                estSavings: 0.0,
                actionBadge: "BATTERY",
                calls: []
            ))
        }

        if let evCfg = ec.resolvedEvs().first, let evLive = snap.vehicles.first, evLive.atHome {
            let isPluggedIn = (evLive.cable ?? "").caseInsensitiveCompare("on") == .orderedSame ||
                (evLive.charging ?? "").caseInsensitiveCompare("charging") == .orderedSame
            if isPluggedIn {
                let bat = Int((evLive.battery ?? 60).rounded())
                if bat < 85 && period.isPeak && evCfg.charging.hasPrefix("switch.") && entities[evCfg.charging]?.isOn == true {
                    let c = ServiceCallSpec(domain: "switch", service: "turn_off", entityId: evCfg.charging)
                    slots.append(AutopilotSlot(
                        windowLabel: "Until \(TariffCalculator.currentPeriod(tariff, hourOfDay: tariff.offPeakStartHour).label)",
                        title: "Pause \(evLive.name) during Peak tariff",
                        detail: String(format: "Avoid %@%.2f/kWh charging until %d:00", cur, peakRate, tariff.offPeakStartHour),
                        estSavings: 7.0 * spread,
                        actionBadge: "EV SHIFT",
                        calls: [c]
                    ))
                    applyCalls.append(c)
                } else if bat < 85 {
                    slots.append(AutopilotSlot(
                        windowLabel: "\(tariff.offPeakStartHour):00–06:00",
                        title: "\(evLive.name) plugged in (\(bat)%) for off-peak",
                        detail: String(format: "Ready to charge at %@%.2f/kWh overnight", cur, offPeakRate),
                        estSavings: 0.0,
                        actionBadge: "EV READY",
                        calls: []
                    ))
                }
            }
        }

        let total = slots.filter { !$0.calls.isEmpty }.reduce(0.0) { $0 + $1.estSavings }
        let headline: String
        if slots.isEmpty {
            headline = "Add solar, battery, EV, or climate zones to view evening tariff tips"
        } else if total > 0.01 {
            headline = String(format: "Save ~%@%.2f with %d quick action%@", cur, total, applyCalls.count, applyCalls.count == 1 ? "" : "s")
        } else {
            headline = String(format: "Evening energy readiness · Peak %02d:00–%02d:00", tariff.peakStartHour, tariff.peakEndHour % 24)
        }
        return AutopilotPlan(
            headline: headline,
            currencySymbol: cur,
            projectedSessionSavings: total,
            slots: slots,
            applyCalls: applyCalls
        )
    }
}

public enum ApplianceAnomalyEngine {
    public struct HealthAnomaly: Equatable, Identifiable, Sendable {
        public var id: String
        public var entityId: String
        public var title: String
        public var detail: String
        public var severity: String
        public var category: String
    }

    private static let continuousOk = ["fridge", "freezer", "server", "nas", "router", "modem", "rack", "aquarium", "fish", "ups"]
    private static let infraTokens: Set<String> = [
        "solar", "pv", "pv1", "pv2", "inverter", "string", "array", "battery", "grid",
        "export", "import", "ev", "charger", "poe", "circuit", "phase", "mains",
        "sigen", "sigenergy", "plant", "ess", "bms", "pcs", "hybrid", "mppt",
        "enphase", "fronius", "solaredge", "sungrow", "goodwe", "huawei", "powerwall", "byd",
        "growatt", "foxess", "victron", "rated", "max", "maximum", "min", "minimum",
        "nominal", "limit", "capacity", "apparent", "reactive", "backup", "gateway", "ct",
    ]
    private static let infraPhrases = [
        "house_load", "house load", "home_load", "home load", "total_load",
        "wall_connector", "room_power", "room power",
        "active power", "active_power", "charging power", "discharging power",
        "rated power", "maximum power", "max power", "power factor",
    ]
    private static let highDrawApplianceHints = [
        "heater", "oven", "cooktop", "induction", "dryer", "pool", "spa", "water_heater", "kiln", "sauna",
    ]
    private static let roomAggregateNames: Set<String> = [
        "living", "living_room", "kitchen", "study", "office", "bedroom", "main_bedroom", "master_bedroom",
        "kids_room", "nursery", "patio", "garage", "dining", "hallway", "lounge", "bathroom", "ensuite", "laundry"
    ]

    private static func isNonAppliancePower(config: AppConfig, entity e: Entity) -> Bool {
        let ec = config.entities
        var infraIds = Set([ec.pvPower, ec.pv1Power, ec.pv2Power, ec.loadPower, ec.batteryPower, ec.gridImportPower, ec.gridExportPower, ec.evPower])
        for ev in ec.resolvedEvs() { infraIds.insert(ev.power) }
        if infraIds.contains(e.id) { return true }
        let hay = "\(e.id) \(e.name)".lowercased()
        if continuousOk.contains(where: { hay.contains($0) }) || infraPhrases.contains(where: { hay.contains($0) }) {
            return true
        }
        let lowEid = e.id.lowercased()
        if lowEid.hasPrefix("sensor.") && lowEid.hasSuffix("_power") {
            let core = String(lowEid.dropFirst("sensor.".count).dropLast("_power".count))
            let trimmed = core.hasSuffix("_room") ? String(core.dropLast("_room".count)) : core
            if roomAggregateNames.contains(core) || roomAggregateNames.contains(trimmed) { return true }
        }
        let tokens = hay.split { !$0.isLetter && !$0.isNumber }.map(String.init)
        return tokens.contains { infraTokens.contains($0) }
    }

    public static func detect(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [HealthAnomaly] {
        var out: [HealthAnomaly] = []
        let nowSec = Double(nowMs) / 1000.0

        for e in entities.values where e.available {
            if e.domain == "climate",
               !EntityResolver.isEvEntity(config: config, entityId: e.id),
               e.id != config.entities.poolHeater,
               let cur = e.double("current_temperature"),
               let tgt = e.double("temperature") {
                let action = (e.str("hvac_action") ?? "").lowercased()
                let runtime = e.lastChanged > 1_000_000 ? max(0, nowSec - e.lastChanged) : 0
                let coolingSlow = action == "cooling" && (cur - tgt) >= 2.2 && runtime >= 5400
                let heatingSlow = action == "heating" && (tgt - cur) >= 2.2 && runtime >= 5400
                if coolingSlow || heatingSlow {
                    out.append(HealthAnomaly(
                        id: "anom_hvac_\(e.id)",
                        entityId: e.id,
                        title: "\(e.name) \(coolingSlow ? "cooling slowly" : "heating slowly")",
                        detail: String(format: "%.1f° vs %.1f° target after %dm — check filters or open doors", cur, tgt, Int((runtime / 60).rounded())),
                        severity: "warn",
                        category: "hvac"
                    ))
                }
            } else if e.domain == "sensor" {
                let dc = (e.str("device_class") ?? "").lowercased()
                let unit = (e.str("unit_of_measurement") ?? "").lowercased()
                if dc == "power" || unit == "w" {
                    if !isNonAppliancePower(config: config, entity: e), let rawVal = Double(e.state) {
                        let watts = unit == "kw" ? rawVal * 1000.0 : rawVal
                        let lowHay = "\(e.id) \(e.name)".lowercased()
                        let runSec = e.lastChanged > 1_000_000 ? max(0, nowSec - e.lastChanged) : 0
                        if watts >= 120 && !(watts > 9500 && !highDrawApplianceHints.contains(where: { lowHay.contains($0) })) && runSec >= 4 * 3600 {
                            out.append(HealthAnomaly(
                                id: "anom_plug_\(e.id)",
                                entityId: e.id,
                                title: "\(e.name) drawing \(Int(watts.rounded()))W continuously",
                                detail: "Active for \(Int((runSec / 3600).rounded()))h — verify appliance isn't stuck on",
                                severity: "warn",
                                category: "appliance"
                            ))
                        }
                    }
                }
            }
        }
        return Array(out.prefix(5))
    }
}

// MARK: - 4. House Tuck-In & Guest Pass Engines

public enum CircadianTuckInEngine {
    public struct TuckInPlan: Equatable, Sendable {
        public var summary: String
        public var steps: [String]
        public var calls: [ServiceCallSpec]
    }

    private static let bedroomHints = ["bed", "master", "suite", "kids", "nursery", "guest", "sleep"]

    public static func buildTuckInPlan(
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String]
    ) -> TuckInPlan {
        let areaNames = Dictionary(uniqueKeysWithValues: areas.map { ($0.id, $0.name) })
        var calls: [ServiceCallSpec] = []
        var steps: [String] = []

        let openCovers = entities.values.filter {
            $0.domain == "cover" && $0.available && !EntityResolver.isEvEntity(config: config, entityId: $0.id) &&
                ($0.state == "open" || $0.state == "opening")
        }
        if !openCovers.isEmpty {
            openCovers.forEach { calls.append(ServiceCallSpec(domain: "cover", service: "close_cover", entityId: $0.id)) }
            steps.append("Close \(openCovers.count) blind\(openCovers.count == 1 ? "" : "s")")
        }

        let lit = entities.values.filter { $0.domain == "light" && $0.available && $0.isOn && $0.attrs["entity_id"] == nil }
        let bedLights = lit.filter { l in
            let rn = areaOf[l.id].flatMap { areaNames[$0] } ?? ""
            let hay = "\(l.name) \(l.id) \(rn)".lowercased()
            return bedroomHints.contains { hay.contains($0) }
        }
        let commonLights = lit.filter { l in !bedLights.contains(where: { $0.id == l.id }) }
        if !bedLights.isEmpty {
            for l in bedLights {
                calls.append(ServiceCallSpec(
                    domain: "light",
                    service: "turn_on",
                    entityId: l.id,
                    data: ["brightness_pct": .int(20), "color_temp_kelvin": .int(2200)]
                ))
            }
            steps.append("Soften \(bedLights.count) bedroom light\(bedLights.count == 1 ? "" : "s") to 2200K")
        }
        if !commonLights.isEmpty {
            commonLights.forEach { calls.append(ServiceCallSpec(domain: "light", service: "turn_off", entityId: $0.id)) }
            steps.append("Turn off \(commonLights.count) living light\(commonLights.count == 1 ? "" : "s")")
        }

        let unlocked = entities.values.filter {
            $0.domain == "lock" && $0.available && !EntityResolver.isEvEntity(config: config, entityId: $0.id) && $0.state != "locked"
        }
        if !unlocked.isEmpty {
            unlocked.forEach { calls.append(ServiceCallSpec(domain: "lock", service: "lock", entityId: $0.id)) }
            steps.append("Lock \(unlocked.map(\.name).joined(separator: ", "))")
        }

        return TuckInPlan(
            summary: steps.isEmpty ? "Everything is already tucked in" : steps.joined(separator: " → "),
            steps: steps,
            calls: calls
        )
    }
}

public enum GuestPassEngine {
    private static let sensitiveDomains: Set<String> = ["lock", "alarm_control_panel", "siren", "camera"]

    public static func createScopedGuestPolicy(
        userId: String = "",
        displayName: String,
        allowedAreaIds: [String],
        entities: [String: Entity],
        areaOf: [String: String],
        allowLights: Bool = true,
        allowClimate: Bool = true,
        allowCovers: Bool = false,
        durationHours: Int = 24,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> UserAccessPolicy {
        var allowedDomains: Set<String> = ["media_player"]
        if allowLights { allowedDomains.insert("light") }
        if allowClimate { allowedDomains.insert("climate"); allowedDomains.insert("fan") }
        if allowCovers { allowedDomains.insert("cover") }

        var allowMap: [String: [String]] = [:]
        for aid in allowedAreaIds {
            allowMap[aid] = entities.values
                .filter { areaOf[$0.id] == aid && allowedDomains.contains($0.domain) && !sensitiveDomains.contains($0.domain) }
                .map(\.id)
        }
        var tabs = ["Areas"]
        if allowLights { tabs.append("Lights") }
        if allowClimate { tabs.append("Climate") }
        let hrs = min(max(durationHours, 1), 336)
        return UserAccessPolicy(
            userId: userId.isBlank ? "guest_\(UUID().uuidString.prefix(8).lowercased())" : userId,
            displayName: displayName.isBlank ? "Guest Pass" : displayName,
            enabled: true,
            allowedTabs: tabs,
            allowedAreaIds: Array(Set(allowedAreaIds)).sorted(),
            allowedEntitiesByArea: allowMap,
            uiMode: AppConfig.uiModeSimple,
            hideExactGps: true,
            expiresAtMs: nowMs + Int64(hrs) * 3_600_000
        )
    }

    public static func buildPassQrPayload(homeName: String, haUrl: String, policy: UserAccessPolicy, pin: String) -> String {
        let h = homeName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Home"
        let u = haUrl.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        let n = policy.displayName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "Guest"
        let a = policy.allowedAreaIds.joined(separator: ",").addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
        let exp = policy.expiresAtMs / 1000
        return "HOUSEPASS://guest?home=\(h)&url=\(u)&name=\(n)&areas=\(a)&pin=\(pin)&exp=\(exp)"
    }
}

import Foundation

// MARK: - Home Health Scanner

public struct HomeHealthIssue: Equatable, Identifiable, Sendable {
    public enum Kind: String, Equatable, Sendable {
        case lowBattery
        case offlineDevice
        case pendingUpdate
    }

    public var id: String
    public var kind: Kind
    public var entityId: String
    public var title: String
    public var detail: String
    public var severity: Int // 1 = info, 2 = warning, 3 = critical

    public init(id: String, kind: Kind, entityId: String, title: String, detail: String, severity: Int) {
        self.id = id
        self.kind = kind
        self.entityId = entityId
        self.title = title
        self.detail = detail
        self.severity = severity
    }
}

public struct HomeHealthReport: Equatable, Sendable {
    public var score: Int
    public var lowBatteries: [HomeHealthIssue]
    public var offlineDevices: [HomeHealthIssue]
    public var pendingUpdates: [HomeHealthIssue]

    public var totalIssues: Int {
        lowBatteries.count + offlineDevices.count + pendingUpdates.count
    }

    public init(
        score: Int,
        lowBatteries: [HomeHealthIssue],
        offlineDevices: [HomeHealthIssue],
        pendingUpdates: [HomeHealthIssue]
    ) {
        self.score = score
        self.lowBatteries = lowBatteries
        self.offlineDevices = offlineDevices
        self.pendingUpdates = pendingUpdates
    }
}

public enum HomeHealthScanner {
    private static let monitoredDomains: Set<String> = ["light", "climate", "cover", "lock", "switch", "fan", "vacuum", "camera"]

    public static func scan(config: AppConfig, entities: [String: Entity]) -> HomeHealthReport {
        var lowBatteries: [HomeHealthIssue] = []
        var offlineDevices: [HomeHealthIssue] = []
        var pendingUpdates: [HomeHealthIssue] = []

        for e in entities.values {
            if EntityResolver.isEvEntity(config: config, entityId: e.id) { continue }

            // Low battery sensors (<= 20%)
            if e.domain == "sensor", e.available, e.str("device_class")?.lowercased() == "battery",
               let pct = Double(e.state), pct >= 0, pct <= 20.0 {
                lowBatteries.append(HomeHealthIssue(
                    id: "bat_\(e.id)",
                    kind: .lowBattery,
                    entityId: e.id,
                    title: e.name,
                    detail: "\(Int(pct.rounded()))% remaining",
                    severity: pct <= 10.0 ? 3 : 2
                ))
            }

            // Offline controllable devices
            if monitoredDomains.contains(e.domain), e.state == "unavailable" {
                offlineDevices.append(HomeHealthIssue(
                    id: "off_\(e.id)",
                    kind: .offlineDevice,
                    entityId: e.id,
                    title: e.name,
                    detail: "Unavailable (\(e.domain.replacingOccurrences(of: "_", with: " ")))",
                    severity: e.domain == "lock" || e.domain == "camera" ? 3 : 2
                ))
            }

            // Pending firmware / HA updates
            if e.domain == "update", e.isOn {
                let latest = e.str("latest_version") ?? "available"
                pendingUpdates.append(HomeHealthIssue(
                    id: "upd_\(e.id)",
                    kind: .pendingUpdate,
                    entityId: e.id,
                    title: e.name,
                    detail: "Update \(latest)",
                    severity: 1
                ))
            }
        }

        lowBatteries.sort { $0.severity > $1.severity || ($0.severity == $1.severity && $0.title < $1.title) }
        offlineDevices.sort { $0.severity > $1.severity || ($0.severity == $1.severity && $0.title < $1.title) }
        pendingUpdates.sort { $0.title < $1.title }

        let penalty = lowBatteries.count * 6 + offlineDevices.count * 5 + min(pendingUpdates.count, 5) * 2
        let score = max(0, min(100, 100 - penalty))
        return HomeHealthReport(
            score: score,
            lowBatteries: lowBatteries,
            offlineDevices: offlineDevices,
            pendingUpdates: pendingUpdates
        )
    }
}

// MARK: - Day Planner

public struct PlanStep: Equatable, Identifiable, Sendable {
    public var id: String
    public var timeMinute: Int
    public var title: String
    public var note: String
    public var symbol: String
    public var calls: [ServiceCallSpec]
    public var savingDollars: Double
    public var reminderOnly: Bool

    public var timeLabel: String {
        let h = (timeMinute / 60) % 24
        let m = timeMinute % 60
        let h12 = h % 12 == 0 ? 12 : h % 12
        let suffix = h < 12 ? "am" : "pm"
        return m == 0 ? "\(h12) \(suffix)" : String(format: "%d:%02d %@", h12, m, suffix)
    }

    public init(
        id: String,
        timeMinute: Int,
        title: String,
        note: String,
        symbol: String,
        calls: [ServiceCallSpec] = [],
        savingDollars: Double = 0.0,
        reminderOnly: Bool = false
    ) {
        self.id = id
        self.timeMinute = timeMinute
        self.title = title
        self.note = note
        self.symbol = symbol
        self.calls = calls
        self.savingDollars = savingDollars
        self.reminderOnly = reminderOnly
    }
}

public struct DayPlan: Equatable, Sendable {
    public var dateIso: String
    public var headline: String
    public var steps: [PlanStep]

    public init(dateIso: String, headline: String, steps: [PlanStep]) {
        self.dateIso = dateIso
        self.headline = headline
        self.steps = steps
    }
}

public enum DayPlanner {
    private static let entryKeywords = ["porch", "entry", "front", "hall", "path", "driveway", "foyer"]

    public static func mainClimate(entities: [String: Entity], config: AppConfig) -> Entity? {
        let ec = config.entities
        let candidates = entities.values.filter {
            $0.domain == "climate" && $0.available &&
                !EntityResolver.isEvEntity(config: config, entityId: $0.id) &&
                $0.id != ec.poolHeater
        }.sorted { $0.id < $1.id }
        for id in ec.preconditionClimates {
            if let hit = candidates.first(where: { $0.id == id }) { return hit }
        }
        let mainKeywords = ["living", "lounge", "family", "main", "kitchen", "downstairs"]
        if let hit = candidates.first(where: { c in
            let low = "\(c.id.lowercased()) \(c.name.lowercased())"
            return mainKeywords.contains { low.contains($0) }
        }) {
            return hit
        }
        return candidates.first
    }

    public static func build(
        now: Date = Date(),
        calendar: Calendar = .current,
        entities: [String: Entity],
        config: AppConfig,
        todayMaxTemp: Double? = nil,
        todayMinTemp: Double? = nil
    ) -> DayPlan? {
        guard !entities.isEmpty else { return nil }
        guard !EntityResolver.isVacationActive(config: config, entities: entities) else { return nil }
        let ec = config.entities
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: "en_US_POSIX")
        fmt.calendar = calendar
        fmt.timeZone = calendar.timeZone
        fmt.dateFormat = "yyyy-MM-dd"
        let dateIso = fmt.string(from: now)

        let solarForecast = entities[ec.forecastToday.nilIfBlank ?? "sensor.energy_production_today"]
            .flatMap { Double($0.state) }
        let strongSolar = (solarForecast ?? 0.0) >= 12.0
        let tariff = ec.tariff
        let peakRate = TariffCalculator.currentPeriod(tariff, hourOfDay: 18).ratePerKwh
        let climate = mainClimate(entities: entities, config: config)
        let outTemp = EntityResolver.currentWeatherTemp(config: config, entities: entities)
        let maxT = todayMaxTemp ?? entities["sensor.bom_weather_max_today"].flatMap { Double($0.state) } ?? outTemp
        let minT = todayMinTemp ?? entities["sensor.bom_weather_min_today"].flatMap { Double($0.state) }

        var steps: [PlanStep] = []

        // 1. Hot day pre-cool
        let hotThreshold = min(max(ec.preCoolHotTempC, 22.0), 45.0)
        if let maxT, maxT >= hotThreshold, let climate {
            let atMin = strongSolar ? 11 * 60 : 13 * 60
            let midRate = strongSolar ? 0.0 : TariffCalculator.currentPeriod(tariff, hourOfDay: atMin / 60).ratePerKwh
            let saving = max(0.0, ((peakRate - midRate) * 2.5 * 10.0).rounded() / 10.0)
            steps.append(PlanStep(
                id: "precool",
                timeMinute: atMin,
                title: "Pre-cool \(climate.name)",
                note: strongSolar
                    ? "On free solar · ready before the \(Int(maxT.rounded()))° peak"
                    : "Ahead of the \(Int(maxT.rounded()))° peak & evening tariff",
                symbol: "snowflake",
                calls: [
                    ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: climate.id, data: ["hvac_mode": .string("cool")]),
                    ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: climate.id, data: ["temperature": .double(22.0)]),
                ],
                savingDollars: saving
            ))
        }

        // 2. Cold day pre-heat
        if let maxT, maxT <= 15.0, let climate {
            steps.append(PlanStep(
                id: "preheat",
                timeMinute: 16 * 60 + 30,
                title: "Warm \(climate.name)",
                note: "Cool day (\(Int(maxT.rounded()))° max) · cosy before evening",
                symbol: "flame.fill",
                calls: [
                    ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: climate.id, data: ["hvac_mode": .string("heat")]),
                    ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: climate.id, data: ["temperature": .double(22.0)]),
                ]
            ))
        } else if let minT, minT <= 10.0, let climate, steps.isEmpty {
            steps.append(PlanStep(
                id: "morning_warm",
                timeMinute: 7 * 60,
                title: "Take the chill off \(climate.name)",
                note: "Overnight low \(Int(minT.rounded()))°",
                symbol: "flame.fill",
                calls: [
                    ServiceCallSpec(domain: "climate", service: "set_hvac_mode", entityId: climate.id, data: ["hvac_mode": .string("heat")]),
                    ServiceCallSpec(domain: "climate", service: "set_temperature", entityId: climate.id, data: ["temperature": .double(21.0)]),
                ]
            ))
        }

        // 3. Sunset entry/porch lighting
        let entryLight = EntityResolver.doorbellLight(config: config, entities: entities) ?? entities.values.first(where: { e in
            guard e.domain == "light", e.available else { return false }
            let low = "\(e.id.lowercased()) \(e.name.lowercased())"
            return entryKeywords.contains { low.contains($0) }
        })
        if let entryLight {
            let sunsetMin: Int = {
                if let iso = entities["sun.sun"]?.str("next_setting"),
                   let ms = WeatherMath.parseISO8601Ms(iso) {
                    let dt = Date(timeIntervalSince1970: Double(ms) / 1000.0)
                    let comps = calendar.dateComponents([.hour, .minute], from: dt)
                    return (comps.hour ?? 18) * 60 + (comps.minute ?? 0)
                }
                return 18 * 60
            }()
            steps.append(PlanStep(
                id: "sunset_entry",
                timeMinute: sunsetMin,
                title: "Sunset welcome light",
                note: "Turn on \(entryLight.name) at dusk",
                symbol: "sunset.fill",
                calls: [ServiceCallSpec(domain: "light", service: "turn_on", entityId: entryLight.id, data: ["brightness_pct": .int(70)])]
            ))
        }

        // 4. Due maintenance tasks
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        for task in ec.maintenanceTasks where task.isDue(nowMs: nowMs) {
            steps.append(PlanStep(
                id: "maint_\(task.id)",
                timeMinute: 10 * 60,
                title: task.title,
                note: "Maintenance due · every \(task.intervalDays) days",
                symbol: "wrench.and.screwdriver.fill",
                reminderOnly: true
            ))
        }

        // 5. Bedtime security & lights sweep
        var bedtimeCalls: [ServiceCallSpec] = []
        if let lock = EntityResolver.primaryLock(config: config, entities: entities) {
            bedtimeCalls.append(ServiceCallSpec(domain: "lock", service: "lock", entityId: lock.id))
        }
        steps.append(PlanStep(
            id: "bedtime_sweep",
            timeMinute: 22 * 60 + 30,
            title: "Bedtime sweep",
            note: bedtimeCalls.isEmpty ? "Switch off leftover lights for the night" : "Lock front door and switch off leftover lights",
            symbol: "moon.stars.fill",
            calls: bedtimeCalls
        ))

        steps.sort { $0.timeMinute < $1.timeMinute }
        let totalSavings = steps.reduce(0.0) { $0 + $1.savingDollars }
        let headline: String
        if totalSavings >= 0.5 {
            headline = "\(steps.count) steps planned · est. \(TariffCalculator.formatMoney(totalSavings, symbol: tariff.currencySymbol)) saved"
        } else {
            headline = "\(steps.count) steps planned for today"
        }
        return DayPlan(dateIso: dateIso, headline: headline, steps: steps)
    }
}

// MARK: - Natural-Language Flow Parser

public enum NaturalFlowParser {
    public static func parse(
        prompt: String,
        entities: [String: Entity],
        areas: [Area] = [],
        config: AppConfig = AppConfig()
    ) -> HouseFlow? {
        let raw = prompt.trimmingCharacters(in: .whitespacesAndNewlines)
        guard raw.count >= 6 else { return nil }
        let low = raw.lowercased()

        // Action clause (before "when" or "if")
        let actionPart: String = {
            if let r = low.range(of: "\\b(?:when|if)\\b", options: .regularExpression) {
                return String(low[..<r.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            }
            return low
        }()

        let actionKind: String
        if actionPart.matchesRegex("\\b(?:notify|alert|tell me|ping|message)\\b") {
            actionKind = "notify"
        } else if actionPart.matchesRegex("\\b(?:close|shut|lower)\\b") {
            actionKind = "close_cover"
        } else if actionPart.matchesRegex("\\b(?:open|raise)\\b") {
            actionKind = "open_cover"
        } else if actionPart.matchesRegex("\\b(?:turn off|switch off|shut off|off)\\b") {
            actionKind = "turn_off"
        } else {
            actionKind = "turn_on"
        }

        let wantedDomains: Set<String>
        switch actionKind {
        case "close_cover", "open_cover": wantedDomains = ["cover"]
        case "notify": wantedDomains = []
        default: wantedDomains = ["light", "switch", "fan", "climate", "media_player", "cover", "scene"]
        }

        let actionEntity = wantedDomains.isEmpty
            ? nil
            : findBestEntity(in: actionPart, entities: entities, areas: areas, domains: wantedDomains, config: config)

        // Trigger kind & value
        var triggerKind = "entity_state"
        var triggerValue = "on"

        if low.contains("sunset") || low.contains("dusk") {
            triggerKind = "sunset"
            triggerValue = ""
        } else if low.contains("sunrise") || low.contains("dawn") {
            triggerKind = "sunrise"
            triggerValue = ""
        } else if let time = extractTime(from: low) {
            triggerKind = "time"
            triggerValue = time
        } else if let tempAbove = extractFirstNumber(matching: "(?:over|above|>=?|reaches|exceeds)\\s*(\\d{2})", in: low) {
            triggerKind = "temp_above"
            triggerValue = tempAbove
        } else if let tempBelow = extractFirstNumber(matching: "(?:under|below|<=?|drops below)\\s*(\\d{2})", in: low) {
            triggerKind = "temp_below"
            triggerValue = tempBelow
        } else if low.matchesRegex("\\b(?:everyone leaves|nobody is home|everyone is away)\\b") {
            triggerKind = "everyone_away"
            triggerValue = ""
        } else if low.matchesRegex("\\b(?:anyone arrives|someone arrives|someone gets home|i get home)\\b") {
            triggerKind = "anyone_home"
            triggerValue = ""
        }

        let conditionKind: String
        if low.matchesRegex("\\bif\\s+(?:nobody is home|everyone is away|no one is home)\\b") {
            conditionKind = "everyone_away"
        } else if low.matchesRegex("\\bif\\s+(?:someone is home|anyone is home)\\b") {
            conditionKind = "anyone_home"
        } else if low.contains("after sunset") || low.contains("at night") {
            conditionKind = "sun_down"
        } else {
            conditionKind = "none"
        }

        let title = String(raw.prefix(48)).capitalizingFirstLetter()
        return HouseFlow(
            id: "flow_\(Int64(Date().timeIntervalSince1970 * 1000))",
            name: title,
            enabled: true,
            triggerKind: triggerKind,
            triggerEntityId: "",
            triggerValue: triggerValue,
            conditionKind: conditionKind,
            actionKind: actionKind,
            actionEntityId: actionEntity?.id ?? "",
            actionValue: actionKind == "notify" ? raw : ""
        )
    }

    private static func findBestEntity(
        in phrase: String,
        entities: [String: Entity],
        areas: [Area],
        domains: Set<String>,
        config: AppConfig
    ) -> Entity? {
        let stopWords: Set<String> = ["the", "a", "an", "turn", "switch", "on", "off", "close", "open", "at", "when", "if", "all", "my", "to"]
        let tokens = phrase
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { $0.count >= 2 && !stopWords.contains($0) }
        guard !tokens.isEmpty else { return nil }

        var best: (Entity, Int)?
        for e in entities.values where domains.contains(e.domain) && !EntityResolver.isEvEntity(config: config, entityId: e.id) {
            let hay = "\(e.id.replacingOccurrences(of: "_", with: " ").lowercased()) \(e.name.lowercased())"
            var score = 0
            for tok in tokens where hay.contains(tok) {
                score += tok.count >= 4 ? 3 : 2
            }
            if score > 0, (best == nil || score > best!.1) {
                best = (e, score)
            }
        }
        return best?.0
    }

    private static func extractTime(from text: String) -> String? {
        guard let re = try? NSRegularExpression(pattern: "\\bat\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b", options: .caseInsensitive) else {
            return nil
        }
        let ns = text as NSString
        guard let m = re.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)) else { return nil }
        guard m.range(at: 1).location != NSNotFound,
              let hRaw = Int(ns.substring(with: m.range(at: 1))) else { return nil }
        let minVal = m.range(at: 2).location != NSNotFound ? (Int(ns.substring(with: m.range(at: 2))) ?? 0) : 0
        let ampm = m.range(at: 3).location != NSNotFound ? ns.substring(with: m.range(at: 3)).lowercased() : ""
        let h24: Int
        if ampm == "pm" && (1...11).contains(hRaw) { h24 = hRaw + 12 }
        else if ampm == "am" && hRaw == 12 { h24 = 0 }
        else { h24 = min(max(hRaw, 0), 23) }
        return String(format: "%02d:%02d", h24, min(max(minVal, 0), 59))
    }

    private static func extractFirstNumber(matching pattern: String, in text: String) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive) else { return nil }
        let ns = text as NSString
        guard let m = re.firstMatch(in: text, range: NSRange(location: 0, length: ns.length)),
              m.range(at: 1).location != NSNotFound else { return nil }
        return ns.substring(with: m.range(at: 1))
    }
}

// MARK: - Alarm Evaluator, Timers & Ambient Helpers

public enum AlarmEvaluator {
    public static func fireKey(for date: Date, calendar: Calendar = .current) -> String {
        let comps = calendar.dateComponents([.year, .month, .day, .hour, .minute], from: date)
        return String(
            format: "%04d-%02d-%02dT%02d:%02d",
            comps.year ?? 2026,
            comps.month ?? 1,
            comps.day ?? 1,
            comps.hour ?? 0,
            comps.minute ?? 0
        )
    }

    /// ISO weekday (1=Mon..7=Sun) matching Android `DayOfWeek.value`.
    public static func isoWeekday(for date: Date, calendar: Calendar = .current) -> Int {
        let sun1 = calendar.component(.weekday, from: date) // 1=Sun, 2=Mon..7=Sat
        return sun1 == 1 ? 7 : sun1 - 1
    }

    public static func nextTriggerDate(alarm: LocalAlarm, now: Date, calendar: Calendar = .current) -> Date? {
        guard alarm.enabled else { return nil }
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        if alarm.snoozedUntilMs > nowMs {
            return Date(timeIntervalSince1970: Double(alarm.snoozedUntilMs) / 1000.0)
        }
        let startOfToday = calendar.startOfDay(for: now)
        for dayOffset in 0...7 {
            guard let day = calendar.date(byAdding: .day, value: dayOffset, to: startOfToday) else { continue }
            let dow = isoWeekday(for: day, calendar: calendar)
            if !alarm.weekdays.isEmpty && !alarm.weekdays.contains(dow) { continue }
            guard let cand = calendar.date(
                bySettingHour: min(max(alarm.hour, 0), 23),
                minute: min(max(alarm.minute, 0), 59),
                second: 0,
                of: day
            ) else { continue }
            let candMs = Int64(cand.timeIntervalSince1970 * 1000)
            if candMs >= nowMs - 59_000 && fireKey(for: cand, calendar: calendar) != alarm.lastFiredKey {
                return cand
            }
        }
        return nil
    }

    public static func sunriseProgress(alarms: [LocalAlarm], now: Date, calendar: Calendar = .current) -> Double {
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        var best = 0.0
        for a in alarms where a.enabled && a.sunriseMinutes > 0 {
            guard let target = nextTriggerDate(alarm: a, now: now, calendar: calendar) else { continue }
            let diffMs = Int64(target.timeIntervalSince1970 * 1000) - nowMs
            let windowMs = Int64(a.sunriseMinutes) * 60_000
            if diffMs >= 0 && diffMs <= windowMs && windowMs > 0 {
                let p = min(max(1.0 - Double(diffMs) / Double(windowMs), 0.0), 1.0)
                if p > best { best = p }
            }
        }
        return best
    }

    public static func activeRingingAlarm(alarms: [LocalAlarm], now: Date, calendar: Calendar = .current) -> LocalAlarm? {
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let key = fireKey(for: now, calendar: calendar)
        let comps = calendar.dateComponents([.hour, .minute], from: now)
        let dow = isoWeekday(for: now, calendar: calendar)

        for a in alarms where a.enabled {
            if a.snoozedUntilMs > 0 && a.snoozedUntilMs <= nowMs { return a }
            if !a.weekdays.isEmpty && !a.weekdays.contains(dow) { continue }
            if comps.hour == a.hour && comps.minute == a.minute && a.lastFiredKey != key {
                return a
            }
        }
        return nil
    }
}

public extension MaintenanceTask {
    func daysUntilDue(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Int {
        guard intervalDays > 0 else { return 999 }
        guard lastDoneMs > 0 else { return 0 }
        let dueMs = lastDoneMs + Int64(intervalDays) * 86_400_000
        return Int((dueMs - nowMs) / 86_400_000)
    }

    func isDue(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Bool {
        daysUntilDue(nowMs: nowMs) <= 0
    }
}

public enum TimerMath {
    public static func remainingSeconds(for timer: SharedTimer, nowMs: Int64) -> Int64 {
        Int64(timer.remainingSec(nowMs: nowMs))
    }

    public static func isFinished(_ timer: SharedTimer, nowMs: Int64) -> Bool {
        timer.isRinging(nowMs: nowMs)
    }

    public static func formatCountdown(seconds: Int64) -> String {
        let s = max(0, seconds)
        let h = s / 3600
        let m = (s % 3600) / 60
        let r = s % 60
        if h > 0 {
            return String(format: "%d:%02d:%02d", h, m, r)
        }
        return String(format: "%02d:%02d", m, r)
    }
}

public enum AmbientHelpers {
    /// Selects up to `maxEvents` upcoming calendar events for Night Ambient display.
    public static func selectUpcomingEvents(
        events: [CalendarEventItem],
        now: Date,
        maxEvents: Int = 3,
        maxGapMinutes: Int = 120
    ) -> [CalendarEventItem] {
        let upcomingTimed = events
            .filter { !$0.allDay && $0.endDate > now }
            .sorted { $0.startDate < $1.startDate }

        if let first = upcomingTimed.first {
            var picked = [first]
            var lastStart = first.startDate
            for ev in upcomingTimed.dropFirst() where picked.count < maxEvents {
                let gapMin = Int(ev.startDate.timeIntervalSince(lastStart) / 60.0)
                if gapMin <= maxGapMinutes {
                    picked.append(ev)
                    lastStart = ev.startDate
                }
            }
            return picked
        }

        let cal = Calendar.current
        return Array(
            events
                .filter { $0.allDay && cal.isDate($0.startDate, inSameDayAs: now) }
                .prefix(maxEvents)
        )
    }

    /// Subtle smooth OLED burn-in prevention pixel shift (±18pt x, ±12pt y).
    public static func pixelShiftOffset(minuteIndex: Int) -> (dx: Double, dy: Double) {
        let angle = Double(minuteIndex % 60) * (.pi / 30.0)
        return (sin(angle) * 18.0, cos(angle * 0.5) * 12.0)
    }
}

// MARK: - Lightweight Local Habit Tracker

public struct HabitSuggestion: Equatable, Identifiable, Sendable {
    public var id: String { "\(entityId):\(service)" }
    public var entityId: String
    public var domain: String
    public var service: String
    public var count: Int

    public init(entityId: String, domain: String, service: String, count: Int) {
        self.entityId = entityId
        self.domain = domain
        self.service = service
        self.count = count
    }
}

public final class HabitTracker: @unchecked Sendable {
    private static let storeKey = "house_console.habits.v1.json"

    private struct Record: Codable {
        var entityId: String
        var domain: String
        var service: String
        var hour: Int
        var weekend: Bool
        var count: Int
    }

    private let lock = NSLock()
    private let store: KeyValueStore
    private var records: [String: Record] = [:]

    public init(store: KeyValueStore = UserDefaultsKeyValueStore()) {
        self.store = store
        if let raw = store.string(forKey: Self.storeKey),
           let data = raw.data(using: .utf8),
           let decoded = try? JSONDecoder().decode([String: Record].self, from: data) {
            self.records = decoded
        }
    }

    public func record(event: ServiceCallEvent, date: Date = Date(), calendar: Calendar = .current) {
        let hour = calendar.component(.hour, from: date)
        let dow = AlarmEvaluator.isoWeekday(for: date, calendar: calendar)
        let weekend = dow >= 6
        lock.withLock {
            for entityId in event.entityIds where !entityId.isBlank {
                let key = "\(entityId)|\(event.service)|\(hour)|\(weekend ? 1 : 0)"
                var rec = records[key] ?? Record(
                    entityId: entityId,
                    domain: event.domain,
                    service: event.service,
                    hour: hour,
                    weekend: weekend,
                    count: 0
                )
                rec.count += 1
                records[key] = rec
            }
            if let data = try? JSONEncoder().encode(records),
               let str = String(data: data, encoding: .utf8) {
                store.set(str, forKey: Self.storeKey)
            }
        }
    }

    public func suggestions(
        for date: Date = Date(),
        calendar: Calendar = .current,
        limit: Int = 5
    ) -> [HabitSuggestion] {
        let hour = calendar.component(.hour, from: date)
        let dow = AlarmEvaluator.isoWeekday(for: date, calendar: calendar)
        let weekend = dow >= 6
        let nearbyHours = Set([(hour + 23) % 24, hour, (hour + 1) % 24])

        return lock.withLock {
            var aggregated: [String: HabitSuggestion] = [:]
            for rec in records.values where rec.weekend == weekend && nearbyHours.contains(rec.hour) {
                let key = "\(rec.entityId):\(rec.service)"
                let weight = rec.hour == hour ? rec.count * 2 : rec.count
                if var existing = aggregated[key] {
                    existing.count += weight
                    aggregated[key] = existing
                } else {
                    aggregated[key] = HabitSuggestion(
                        entityId: rec.entityId,
                        domain: rec.domain,
                        service: rec.service,
                        count: weight
                    )
                }
            }
            return Array(
                aggregated.values
                    .filter { $0.count >= 2 }
                    .sorted { $0.count > $1.count || ($0.count == $1.count && $0.entityId < $1.entityId) }
                    .prefix(limit)
            )
        }
    }
}

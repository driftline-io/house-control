import Foundation

// MARK: - Security Classifier (Matches Android `SecurityAndHealthUi.kt`)

public enum SecurityClassifier {
    private static let ignorePattern = "\\b(?:hob|stove|oven|cooktop|microwave|fridge|freezer|dishwasher|washer|washing|dryer|vacuum|carpet|carbon|faceplate|joinery|cupboard|wardrobe|closet|cabinet|pantry|drawer|battery|tamper|linkquality|rssi|lqi|signal|update|firmware)\\b"
    private static let personPattern = "\\b(?:person|human|pedestrian|face\\s*detect\\w*|face\\s*recogn\\w*|known\\s*face)\\b"
    private static let vehiclePattern = "\\b(?:vehicle|license\\s*plate|number\\s*plate|recognized\\s*plate|lpr|car\\s*detect\\w*|car\\s*motion)\\b"
    private static let plateSensorPattern = "\\b(?:license\\s*plate|number\\s*plate|recognized\\s*plate|lpr)\\b"
    private static let packagePattern = "\\b(?:package|parcel|delivery)\\b"
    private static let animalPattern = "\\b(?:animal|wildlife|pet\\s*detect\\w*|dog\\s*detect\\w*|cat\\s*detect\\w*)\\b"
    private static let doorbellPattern = "\\b(?:doorbell|door\\s*bell|door\\s*chime|visitor|ring\\s*button)\\b"
    private static let perimeterClasses: Set<String> = ["door", "window", "garage_door", "opening"]
    private static let motionClasses: Set<String> = ["motion", "occupancy", "presence", "vibration", "sound"]

    public static func hasSecurityLabel(entityId: String, labelsOf: [String: Set<String>]) -> Bool {
        labelsOf[entityId]?.contains("security") == true
    }

    public static func classifyEventTag(
        entity: Entity,
        config: AppConfig = AppConfig(),
        explicitlyLabeled: Bool = false
    ) -> String? {
        if EntityResolver.isEvEntity(config: config, entityId: entity.id) { return nil }
        if entity.domain == "lock" { return "Locks" }

        let low = "\(entity.slug.replacingOccurrences(of: "_", with: " ").lowercased()) \(entity.name.lowercased())"
        if !explicitlyLabeled && low.matchesRegex(ignorePattern) { return nil }

        if entity.domain == "sensor" {
            return low.matchesRegex(plateSensorPattern) ? "Vehicle" : nil
        }
        if entity.domain == "cover" && explicitlyLabeled { return "Doors" }
        guard entity.domain == "binary_sensor" || entity.domain == "event" else { return nil }

        let dc = entity.str("device_class")?.lowercased() ?? ""
        if low.matchesRegex(personPattern) { return "Person" }
        if low.matchesRegex(vehiclePattern) { return "Vehicle" }
        if low.matchesRegex(packagePattern) { return "Package" }
        if low.matchesRegex(animalPattern) { return "Animal" }
        if low.matchesRegex(doorbellPattern) { return "Doorbell" }
        if explicitlyLabeled && perimeterClasses.contains(dc) { return "Doors" }
        if explicitlyLabeled && motionClasses.contains(dc) { return "Motion" }
        return nil
    }

    public static func selectPerimeterSensors(
        entities: [String: Entity],
        labelsOf: [String: Set<String>],
        config: AppConfig = AppConfig()
    ) -> (sensors: [Entity], usingExplicitLabel: Bool) {
        let hasAnySecurityTag = labelsOf.values.contains { $0.contains("security") }
        let candidates = entities.values.filter { e in
            guard e.available, !EntityResolver.isEvEntity(config: config, entityId: e.id) else { return false }
            let dc = e.str("device_class")?.lowercased() ?? ""
            if e.domain == "binary_sensor" && perimeterClasses.contains(dc) { return true }
            if e.domain == "cover" && hasSecurityLabel(entityId: e.id, labelsOf: labelsOf) { return true }
            return false
        }
        if hasAnySecurityTag {
            let tagged = candidates
                .filter { hasSecurityLabel(entityId: $0.id, labelsOf: labelsOf) }
                .sorted { $0.name.lowercased() < $1.name.lowercased() }
            return (tagged, true)
        }
        let fallback = candidates
            .filter { e in
                let low = "\(e.slug.replacingOccurrences(of: "_", with: " ").lowercased()) \(e.name.lowercased())"
                return !low.matchesRegex(ignorePattern)
            }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
        return (fallback, false)
    }
}

// MARK: - Calendar Discovery, Parsing & Deduplication (Matches Android `Calendar.kt`)

public struct CalendarInfo: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var label: String
    public var colorIndex: Int

    public init(id: String, label: String, colorIndex: Int) {
        self.id = id
        self.label = label
        self.colorIndex = colorIndex
    }
}

public struct CalendarEventItem: Equatable, Identifiable, Sendable {
    public var id: String
    public var calendar: CalendarInfo
    public var summary: String
    public var allDay: Bool
    public var startDate: Date
    public var endDate: Date
    public var location: String
    public var description: String
    public var sharedCalendars: [CalendarInfo]

    public init(
        id: String,
        calendar: CalendarInfo,
        summary: String,
        allDay: Bool,
        startDate: Date,
        endDate: Date,
        location: String = "",
        description: String = "",
        sharedCalendars: [CalendarInfo]? = nil
    ) {
        self.id = id
        self.calendar = calendar
        self.summary = summary
        self.allDay = allDay
        self.startDate = startDate
        self.endDate = endDate
        self.location = location
        self.description = description
        self.sharedCalendars = sharedCalendars ?? [calendar]
    }
}

public enum CalendarHelpers {
    public static func shortLabel(raw: String, peopleNames: [String]) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return "Calendar" }
        if let at = trimmed.firstIndex(of: "@") {
            let local = String(trimmed[..<at]).lowercased()
            if let matched = peopleNames.first(where: { p in
                let first = p.split(separator: " ").first.map(String.init)?.lowercased() ?? ""
                return first.count >= 2 && local.hasPrefix(first)
            }) {
                return matched.split(separator: " ").first.map(String.init) ?? matched
            }
            let token = local
                .split(whereSeparator: { [".", "_", "-", " "].contains($0) })
                .first
                .map(String.init) ?? local
            return token.capitalizingFirstLetter()
        }
        return trimmed
    }

    public static func discoveredCalendars(entities: [String: Entity]) -> [CalendarInfo] {
        let peopleNames = EntityResolver.people(entities: entities).map(\.name)
        return EntityResolver.calendars(entities: entities).enumerated().map { idx, e in
            CalendarInfo(id: e.id, label: shortLabel(raw: e.name, peopleNames: peopleNames), colorIndex: idx)
        }
    }

    public static func parseEvents(
        calendar: CalendarInfo,
        json: JSONValue,
        timeZone: TimeZone = .current
    ) -> [CalendarEventItem] {
        guard let arr = json.arrayValue else { return [] }
        let dayFmt = DateFormatter()
        dayFmt.locale = Locale(identifier: "en_US_POSIX")
        dayFmt.timeZone = timeZone
        dayFmt.dateFormat = "yyyy-MM-dd"

        let isoFrac = ISO8601DateFormatter()
        isoFrac.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let isoStd = ISO8601DateFormatter()
        isoStd.formatOptions = [.withInternetDateTime]

        func parseIso(_ s: String) -> Date? {
            isoFrac.date(from: s) ?? isoStd.date(from: s)
        }

        var out: [CalendarEventItem] = []
        for (idx, item) in arr.enumerated() {
            guard let o = item.objectValue, let startObj = o.obj("start") else { continue }
            let endObj = o.obj("end")
            let allDay = startObj.str("dateTime") == nil
            let startDate: Date?
            let endDate: Date?
            if allDay {
                startDate = startObj.str("date").flatMap { dayFmt.date(from: $0) }
                endDate = endObj?.str("date").flatMap { dayFmt.date(from: $0) }
                    ?? startDate.map { $0.addingTimeInterval(86_400) }
            } else {
                startDate = startObj.str("dateTime").flatMap(parseIso)
                endDate = endObj?.str("dateTime").flatMap(parseIso) ?? startDate
            }
            guard let s = startDate, let e = endDate else { continue }
            let summary = o.str("summary")?.nilIfBlank ?? "Untitled"
            let loc = o.str("location") ?? ""
            let desc = o.str("description") ?? ""
            let stableId = "\(calendar.id)_\(Int64(s.timeIntervalSince1970))_\(idx)_\(summary.hashValue)"
            out.append(CalendarEventItem(
                id: stableId,
                calendar: calendar,
                summary: summary,
                allDay: allDay,
                startDate: s,
                endDate: e,
                location: loc,
                description: desc
            ))
        }
        return out
    }

    /// Merges identical events shared across multiple family calendars into one item
    /// with combined `sharedCalendars` (matching Android `deduplicateSharedEvents`).
    public static func deduplicateSharedEvents(_ events: [CalendarEventItem]) -> [CalendarEventItem] {
        guard events.count > 1 else { return events }
        var order: [String] = []
        var grouped: [String: [CalendarEventItem]] = [:]
        for ev in events {
            let key = "\(ev.summary.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())|\(ev.allDay)|\(Int64(ev.startDate.timeIntervalSince1970))|\(Int64(ev.endDate.timeIntervalSince1970))"
            if grouped[key] == nil { order.append(key) }
            grouped[key, default: []].append(ev)
        }
        return order.compactMap { key in
            guard let list = grouped[key], let primary = list.first else { return nil }
            var seenCals = Set<String>()
            var combined: [CalendarInfo] = []
            for item in list {
                for cal in item.sharedCalendars where seenCals.insert(cal.id).inserted {
                    combined.append(cal)
                }
            }
            let bestLoc = list.first(where: { !$0.location.isBlank })?.location ?? primary.location
            let bestDesc = list.first(where: { !$0.description.isBlank })?.description ?? primary.description
            var copy = primary
            copy.location = bestLoc
            copy.description = bestDesc
            copy.sharedCalendars = combined
            return copy
        }.sorted { lhs, rhs in
            if lhs.startDate != rhs.startDate { return lhs.startDate < rhs.startDate }
            if lhs.allDay != rhs.allDay { return lhs.allDay }
            return lhs.summary.lowercased() < rhs.summary.lowercased()
        }
    }
}

// MARK: - Media Device Deduplication (Matches Android `Media.kt`)

public enum MediaDeviceKind: String, Equatable, Sendable {
    case speaker
    case tv
    case other
}

public struct MediaDeviceItem: Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var kind: MediaDeviceKind

    public init(id: String, name: String, kind: MediaDeviceKind) {
        self.id = id
        self.name = name
        self.kind = kind
    }
}

public enum MediaHelpers {
    private static let stateScores: [String: Int] = [
        "playing": 50,
        "paused": 45,
        "buffering": 45,
        "on": 40,
        "idle": 30,
        "standby": 20,
        "off": 10,
    ]

    public static func discoverMediaDevices(
        config: AppConfig,
        entities: [String: Entity],
        deviceOf: [String: HaDevice]
    ) -> [MediaDeviceItem] {
        func normKey(_ raw: String) -> String {
            raw.lowercased()
                .replacingRegex("\\[[^\\]]*\\]", with: " ")
                .replacingRegex("\\.[a-z0-9]{5,}$", with: "")
                .replacingRegex("^lge?\\s+", with: "")
                .replacingRegex("[’']", with: "")
                .replacingRegex("\\s+", with: " ")
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .replacingRegex("^lge?\\s+", with: "")
        }

        struct Candidate {
            var id: String
            var name: String
            var score: Int
            var kind: MediaDeviceKind
        }

        var byKey: [String: Candidate] = [:]
        for e in entities.values {
            guard e.domain == "media_player", !EntityResolver.isEvEntity(config: config, entityId: e.id) else { continue }
            let dev = deviceOf[e.id]
            if let dev {
                let modelLow = (dev.model ?? "").lowercased()
                if modelLow.contains("group") || modelLow.contains("dashboard display") { continue }
                if dev.manufacturer?.caseInsensitiveCompare("Music Assistant") == .orderedSame { continue }
            }
            let rawName = dev?.name.nilIfBlank ?? e.name
            let k = normKey(rawName)
            guard !k.isEmpty else { continue }
            let score = (e.state == "unavailable" || e.state == "unknown") ? -1 : ((stateScores[e.state] ?? 25) + 1)
            let text = "\((dev?.model ?? "")) \((dev?.name ?? "")) \(e.name)".lowercased()
            let dc = e.str("device_class")?.lowercased()
            let kind: MediaDeviceKind
            if dc == "tv" || text.matchesRegex("\\btv\\b|chromecast|streamer|oled|webos|apple tv|shield") {
                kind = .tv
            } else if text.matchesRegex("tablet|hub|display|mac|laptop|phone") {
                kind = .other
            } else {
                kind = .speaker
            }

            let cleanName = rawName
                .replacingRegex("\\[[^\\]]*\\]\\s*", with: "")
                .replacingRegex("\\.[A-Z0-9]{5,}$", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)

            if var cur = byKey[k] {
                if score > cur.score {
                    cur = Candidate(
                        id: e.id,
                        name: cleanName.isEmpty ? e.name : cleanName,
                        score: score,
                        kind: (cur.kind == .tv || kind == .tv) ? .tv : kind
                    )
                } else if kind == .tv {
                    cur.kind = .tv
                }
                byKey[k] = cur
            } else {
                byKey[k] = Candidate(
                    id: e.id,
                    name: cleanName.isEmpty ? e.name : cleanName,
                    score: score,
                    kind: kind
                )
            }
        }

        return byKey.values
            .filter { $0.score >= 0 }
            .map { MediaDeviceItem(id: $0.id, name: $0.name, kind: $0.kind) }
            .sorted { lhs, rhs in
                let ls = stateScores[entities[lhs.id]?.state ?? ""] ?? 0
                let rs = stateScores[entities[rhs.id]?.state ?? ""] ?? 0
                if ls != rs { return ls > rs }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }
}

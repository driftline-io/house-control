import Foundation

// MARK: - Family Locator Domain & Resolution Engine (Parity with Android `FamilyLocatorCore.kt`)

public enum FamilyMotionState: String, Equatable, Sendable {
    case stationary = "STATIONARY"
    case walking = "WALKING"
    case driving = "DRIVING"
    case noSignal = "NO_SIGNAL"
    case phoneDead = "PHONE_DEAD"
    case paused = "PAUSED"
}

public struct ResolvedPlace: Equatable, Identifiable, Sendable {
    public let id: String
    public let name: String
    public let lat: Double
    public let lon: Double
    public let radiusMeters: Double
    public let icon: String
    public let isHaZone: Bool

    public init(id: String, name: String, lat: Double, lon: Double, radiusMeters: Double, icon: String, isHaZone: Bool) {
        self.id = id
        self.name = name
        self.lat = lat
        self.lon = lon
        self.radiusMeters = radiusMeters
        self.icon = icon
        self.isHaZone = isHaZone
    }
}

public struct FamilyMemberStatus: Equatable, Identifiable, Sendable {
    public var id: String { personId }
    public let personId: String
    public let trackerId: String?
    public let name: String
    public let initials: String
    public let accentHex: String
    public let picturePath: String?
    public let lat: Double?
    public let lon: Double?
    public let accuracyM: Double?
    public let placeName: String?
    public let inHomeZone: Bool
    public let motionState: FamilyMotionState
    public let speedKmh: Double?
    public let bearingDeg: Double?
    public let batteryPct: Int?
    public let isCharging: Bool
    public let lastUpdatedSec: Double
    public let straightDistanceHomeKm: Double?
    public let healthIssue: String?
    public let pausedUntilMs: Int64

    public var isPaused: Bool { pausedUntilMs > 0 }
}

public struct TrackedTagStatus: Equatable, Identifiable, Sendable {
    public let id: String
    public let entityId: String
    public let name: String
    public let icon: String
    public let lat: Double?
    public let lon: Double?
    public let stateLabel: String
    public let batteryPct: Int?
    public let lastUpdatedSec: Double
}

public enum FamilyLocatorEngine {
    public static let drivingLiveKmh = 15.0
    public static let walkingLiveKmh = 2.5
    public static let quietPhoneMinSec = 25.0 * 60.0
    public static let deadBatteryPct = 10
    private static let earthRadiusM = 6_371_000.0

    private static let palette = [
        "#38BDF8", "#10B981", "#A78BFA", "#F59E0B",
        "#EC4899", "#14B8A6", "#FB7185", "#60A5FA",
    ]

    public static func accentHex(for seed: String) -> String {
        var h: Int = 0
        for scalar in seed.unicodeScalars {
            h = (h &* 31) &+ Int(scalar.value)
        }
        return palette[abs(h) % palette.count]
    }

    public static func haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let r = Double.pi / 180.0
        let dLat = (lat2 - lat1) * r
        let dLon = (lon2 - lon1) * r
        let a = sin(dLat / 2) * sin(dLat / 2)
            + cos(lat1 * r) * cos(lat2 * r) * sin(dLon / 2) * sin(dLon / 2)
        return 2.0 * earthRadiusM * asin(sqrt(min(1.0, max(0.0, a))))
    }

    public static func bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let r = Double.pi / 180.0
        let p1 = lat1 * r
        let p2 = lat2 * r
        let dLon = (lon2 - lon1) * r
        let y = sin(dLon) * cos(p2)
        let x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dLon)
        return (atan2(y, x) * 180.0 / .pi + 360.0).truncatingRemainder(dividingBy: 360.0)
    }

    public static func collectPlaces(entities: [String: Entity], config: FamilyLocatorConfig) -> [ResolvedPlace] {
        let haZones: [ResolvedPlace] = entities.values.compactMap { z in
            guard z.domain == "zone",
                  let lat = z.double("latitude"),
                  let lon = z.double("longitude") else { return nil }
            let radius = max(z.double("radius") ?? 100.0, 25.0)
            let icon = z.str("icon")?.replacingOccurrences(of: "mdi:", with: "")
                ?? (z.id == "zone.home" ? "home" : "map-marker")
            return ResolvedPlace(id: z.id, name: z.name, lat: lat, lon: lon, radiusMeters: radius, icon: icon, isHaZone: true)
        }
        let custom: [ResolvedPlace] = config.places.map { p in
            ResolvedPlace(
                id: p.id,
                name: p.name,
                lat: p.lat,
                lon: p.lon,
                radiusMeters: max(p.radiusMeters, 25.0),
                icon: p.icon.isEmpty ? "map-marker" : p.icon,
                isHaZone: false
            )
        }
        return (haZones + custom).sorted { lhs, rhs in
            if (lhs.id == "zone.home") != (rhs.id == "zone.home") {
                return lhs.id == "zone.home"
            }
            return lhs.name.lowercased() < rhs.name.lowercased()
        }
    }

    public static func resolvePlaceName(lat: Double, lon: Double, places: [ResolvedPlace]) -> ResolvedPlace? {
        places
            .filter { haversineMeters(lat1: lat, lon1: lon, lat2: $0.lat, lon2: $0.lon) <= $0.radiusMeters }
            .min(by: { $0.radiusMeters < $1.radiusMeters })
    }

    public static func extractLiveSpeedKmh(_ entity: Entity?) -> Double? {
        guard let entity else { return nil }
        if let v = entity.double("velocity"), v >= 0 { return v }
        if let v = entity.double("vel"), v >= 0 { return v }
        guard let raw = entity.double("speed"), raw >= 0 else { return nil }
        let unit = entity.str("speed_unit")?.lowercased() ?? ""
        switch unit {
        case "km/h", "kmh", "kph": return raw
        case "mph": return raw / 0.621371
        default: return raw * 3.6
        }
    }

    public static func classifyMotionAndHealth(
        lastUpdatedSec: Double,
        nowSec: Double,
        batteryPct: Int?,
        isCharging: Bool,
        accuracyM: Double?,
        speedKmh: Double?,
        inHomeZone: Bool
    ) -> (FamilyMotionState, String?) {
        let silentSec = lastUpdatedSec > 0 ? max(0, nowSec - lastUpdatedSec) : 0
        if lastUpdatedSec > 0 && silentSec >= quietPhoneMinSec && !inHomeZone {
            let mins = Int((silentSec / 60.0).rounded())
            let ageStr = mins >= 60 ? "\(mins / 60)h \(mins % 60)m" : "\(mins)m"
            if let pct = batteryPct, pct <= deadBatteryPct, !isCharging {
                return (.phoneDead, "Phone likely dead (last battery \(pct)%, \(ageStr) ago)")
            }
            return (.noSignal, "No signal (\(ageStr) since last fix)")
        }
        let motion: FamilyMotionState = {
            if let spd = speedKmh, spd >= drivingLiveKmh { return .driving }
            if let spd = speedKmh, spd >= walkingLiveKmh { return .walking }
            return .stationary
        }()
        var issue: String? = nil
        if let pct = batteryPct, pct <= 15, !isCharging {
            issue = "Low battery (\(pct)%)"
        } else if let acc = accuracyM, acc >= 150 {
            issue = "Low GPS accuracy (\(Int(acc.rounded())) m)"
        }
        return (motion, issue)
    }

    public static func buildFamilyMembers(
        config: AppConfig,
        entities: [String: Entity],
        nowSec: Double = Date().timeIntervalSince1970,
        includeHidden: Bool = false,
        requireTracker: Bool = true
    ) -> [FamilyMemberStatus] {
        let fl = config.entities.familyLocator
        let hidden = Set(fl.hiddenPersonIds)
        let places = collectPlaces(entities: entities, config: fl)
        let home = places.first(where: { $0.id == "zone.home" })

        var sensorPauseByKey: [String: Int64] = [:]
        let nowMsAll = Int64(nowSec * 1000)
        var allNativeSensors: [Entity] = []
        var allNativeTrackers: [Entity] = []
        for e in entities.values {
            if e.domain == "sensor" && e.id.hasPrefix("sensor.house_console_") && e.id.hasSuffix("_location") {
                let pu = e.double("paused_until_ms").map { Int64($0) } ?? 0
                let isPaused = pu > nowMsAll
                if isPaused {
                    let sSlug = String(e.id.dropFirst("sensor.house_console_".count).dropLast("_location".count))
                    sensorPauseByKey[e.id] = max(sensorPauseByKey[e.id] ?? 0, pu)
                    sensorPauseByKey["device_tracker.house_console_\(sSlug)"] = max(sensorPauseByKey["device_tracker.house_console_\(sSlug)"] ?? 0, pu)
                    if let pid = e.str("person_id")?.nilIfBlank {
                        sensorPauseByKey[pid] = max(sensorPauseByKey[pid] ?? 0, pu)
                    }
                }
                if isPaused || (e.double("latitude") != nil && e.double("longitude") != nil) {
                    allNativeSensors.append(e)
                }
            } else if e.domain == "device_tracker" && e.id.hasPrefix("device_tracker.house_console_"),
                      e.double("latitude") != nil && e.double("longitude") != nil {
                allNativeTrackers.append(e)
            }
        }
        allNativeSensors.sort { $0.name.lowercased() < $1.name.lowercased() }
        allNativeTrackers.sort { $0.name.lowercased() < $1.name.lowercased() }

        let allPersons = entities.values
            .filter { $0.domain == "person" && !$0.name.isEmpty }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
        let trackedPersons = if requireTracker {
            allPersons.filter { p in
                let src = p.str("source")?.nilIfBlank
                let trackers = p.strings("device_trackers")
                let hasCoords = p.double("latitude") != nil && p.double("longitude") != nil
                let hasNative = allNativeSensors.contains { ($0.str("person_id") ?? "").caseInsensitiveCompare(p.id) == .orderedSame }
                return src != nil || !trackers.isEmpty || hasCoords || hasNative
            }
        } else {
            allPersons
        }
        let people = trackedPersons.filter { includeHidden || !hidden.contains($0.id) }

        func makeInitials(_ name: String) -> String {
            let parts = name.trimmingCharacters(in: .whitespacesAndNewlines)
                .split(whereSeparator: \.isWhitespace)
                .prefix(2)
            let chars = parts.compactMap { $0.first.map { String($0).uppercased() } }.joined()
            return chars.isEmpty ? "?" : chars
        }

        func cleanHcSlug(_ id: String, prefix: String, suffix: String = "") -> String {
            var s = id.lowercased()
            if s.hasPrefix(prefix) { s = String(s.dropFirst(prefix.count)) }
            if !suffix.isEmpty, s.hasSuffix(suffix) { s = String(s.dropLast(suffix.count)) }
            return s.hasPrefix("house_console_") ? String(s.dropFirst("house_console_".count)) : s
        }
        func entityTs(_ e: Entity?) -> Double {
            guard let e else { return 0 }
            return max(e.double("updated_epoch") ?? 0, e.lastChanged)
        }

        var claimedTrackers: Set<String> = []
        var claimedSensors: Set<String> = []
        var out: [FamilyMemberStatus] = []

        for person in people {
            var personTrackers: [String] = []
            if let s = person.str("source")?.nilIfBlank { personTrackers.append(s) }
            for dt in person.strings("device_trackers") where !personTrackers.contains(dt) {
                personTrackers.append(dt)
            }
            for t in personTrackers { claimedTrackers.insert(t) }
            let srcId = person.str("source")?.nilIfBlank
                ?? person.strings("device_trackers").first(where: { entities[$0]?.available == true })
                ?? person.strings("device_trackers").first
            let tracker = srcId.flatMap { entities[$0] }
            let personSlug = person.slug.lowercased()

            let nativeCompanion = allNativeSensors.first(where: {
                !claimedSensors.contains($0.id) && ($0.str("person_id") ?? "").caseInsensitiveCompare(person.id) == .orderedSame
            }) ?? allNativeSensors.first(where: {
                let slug = cleanHcSlug($0.id, prefix: "sensor.house_console_", suffix: "_location")
                return !claimedSensors.contains($0.id) && ($0.str("person_id")?.nilIfBlank == nil) && personSlug.count >= 2 && (slug == personSlug || slug.hasPrefix("\(personSlug)_"))
            })
            let companionSlug = nativeCompanion.map { cleanHcSlug($0.id, prefix: "sensor.house_console_", suffix: "_location") }
            if let nativeCompanion, let companionSlug {
                claimedSensors.insert(nativeCompanion.id)
                claimedTrackers.insert("device_tracker.house_console_\(companionSlug)")
            }

            let nativeTracker = allNativeTrackers.first(where: { nt in
                guard let companionSlug else { return false }
                return cleanHcSlug(nt.id, prefix: "device_tracker.house_console_") == companionSlug
            }) ?? allNativeTrackers.first(where: { nt in
                let slug = cleanHcSlug(nt.id, prefix: "device_tracker.house_console_")
                return !claimedTrackers.contains(nt.id) && personSlug.count >= 2 && (slug == personSlug || slug.hasPrefix("\(personSlug)_"))
            })
            if let nativeTracker {
                claimedTrackers.insert(nativeTracker.id)
            }

            let bestNative = [nativeCompanion, nativeTracker]
                .compactMap { $0 }
                .filter { $0.double("latitude") != nil && $0.double("longitude") != nil }
                .max(by: { entityTs($0) < entityTs($1) }) ?? nativeCompanion ?? nativeTracker
            let nativeTs = entityTs(bestNative)
            let trackerTs = max(tracker?.lastChanged ?? 0, person.lastChanged)
            let preferNative = bestNative != nil && bestNative?.double("latitude") != nil && bestNative?.double("longitude") != nil && (tracker?.double("latitude") == nil || nativeTs >= trackerTs)

            let trackerId = tracker?.id ?? nativeCompanion?.id ?? nativeTracker?.id
            let pauseUntil = [
                fl.pausedMembers[person.id],
                trackerId.flatMap { fl.pausedMembers[$0] },
                sensorPauseByKey[person.id],
                trackerId.flatMap { sensorPauseByKey[$0] },
                nativeCompanion.flatMap { sensorPauseByKey[$0.id] },
            ].compactMap { $0 }.max() ?? 0

            let rawState = person.state
            let lat = preferNative ? bestNative?.double("latitude") : (tracker?.double("latitude") ?? person.double("latitude") ?? bestNative?.double("latitude"))
            let lon = preferNative ? bestNative?.double("longitude") : (tracker?.double("longitude") ?? person.double("longitude") ?? bestNative?.double("longitude"))
            let acc = preferNative ? bestNative?.double("gps_accuracy") : (tracker?.double("gps_accuracy") ?? person.double("gps_accuracy") ?? bestNative?.double("gps_accuracy"))
            let speedKmh = preferNative
                ? (extractLiveSpeedKmh(bestNative) ?? extractLiveSpeedKmh(tracker ?? person))
                : (extractLiveSpeedKmh(tracker ?? person) ?? extractLiveSpeedKmh(bestNative))
            let nativeBearing: Double? = bestNative?.double("course") ?? bestNative?.double("bearing")
            let trackerBearing: Double? = tracker?.double("course") ?? tracker?.double("bearing")
            let bearing: Double? = preferNative ? (nativeBearing ?? trackerBearing) : (trackerBearing ?? nativeBearing)
            let lastUpd = max(nativeTs, trackerTs)
            let battResolved = resolveBatteryPct(person: person, tracker: tracker ?? bestNative, entities: entities)
            let nativeBatt = bestNative?.int("battery_level") ?? bestNative?.int("battery")
            let batt = preferNative ? (nativeBatt ?? battResolved) : (battResolved ?? nativeBatt)
            let isCharging = resolveIsCharging(person: person, tracker: tracker, native: bestNative, entities: entities)

            if pauseUntil > nowMsAll {
                out.append(FamilyMemberStatus(
                    personId: person.id,
                    trackerId: trackerId,
                    name: person.name,
                    initials: makeInitials(person.name),
                    accentHex: accentHex(for: person.id),
                    picturePath: person.str("entity_picture"),
                    lat: nil,
                    lon: nil,
                    accuracyM: nil,
                    placeName: nil,
                    inHomeZone: false,
                    motionState: .paused,
                    speedKmh: nil,
                    bearingDeg: nil,
                    batteryPct: batt,
                    isCharging: isCharging,
                    lastUpdatedSec: lastUpd,
                    straightDistanceHomeKm: nil,
                    healthIssue: nil,
                    pausedUntilMs: pauseUntil
                ))
                continue
            }

            let matchedPlace: ResolvedPlace? = (lat != nil && lon != nil) ? resolvePlaceName(lat: lat!, lon: lon!, places: places) : nil
            let inHome = rawState.caseInsensitiveCompare("home") == .orderedSame || matchedPlace?.id == "zone.home"
            let (motion, issue) = classifyMotionAndHealth(
                lastUpdatedSec: lastUpd,
                nowSec: nowSec,
                batteryPct: batt,
                isCharging: isCharging,
                accuracyM: acc,
                speedKmh: speedKmh,
                inHomeZone: inHome
            )
            let placeLabel: String? = {
                if inHome { return "Home" }
                if let matchedPlace { return matchedPlace.name }
                let low = rawState.lowercased()
                if !["not_home", "unknown", "unavailable", "stationary", "walking", "driving", ""].contains(low) {
                    return rawState.replacingOccurrences(of: "_", with: " ").capitalized
                }
                return nil
            }()
            let straightKm: Double? = (lat != nil && lon != nil && home != nil)
                ? haversineMeters(lat1: lat!, lon1: lon!, lat2: home!.lat, lon2: home!.lon) / 1000.0
                : nil

            out.append(FamilyMemberStatus(
                personId: person.id,
                trackerId: trackerId,
                name: person.name,
                initials: makeInitials(person.name),
                accentHex: accentHex(for: person.id),
                picturePath: person.str("entity_picture"),
                lat: lat,
                lon: lon,
                accuracyM: acc,
                placeName: placeLabel,
                inHomeZone: inHome,
                motionState: motion,
                speedKmh: speedKmh,
                bearingDeg: bearing,
                batteryPct: batt,
                isCharging: isCharging,
                lastUpdatedSec: lastUpd,
                straightDistanceHomeKm: straightKm,
                healthIssue: issue,
                pausedUntilMs: 0
            ))
        }

        return out.sorted { lhs, rhs in
            if (lhs.motionState == .driving) != (rhs.motionState == .driving) {
                return lhs.motionState == .driving
            }
            let lAway = !lhs.inHomeZone && lhs.lat != nil
            let rAway = !rhs.inHomeZone && rhs.lat != nil
            if lAway != rAway { return lAway }
            return lhs.name.lowercased() < rhs.name.lowercased()
        }
    }

    public static func resolveTags(config: AppConfig, entities: [String: Entity]) -> [TrackedTagStatus] {
        let fl = config.entities.familyLocator
        let places = collectPlaces(entities: entities, config: fl)
        return fl.tags.compactMap { t -> TrackedTagStatus? in
            guard let ent = entities[t.entityId] else { return nil }
            let lat = ent.double("latitude")
            let lon = ent.double("longitude")
            let place = (lat != nil && lon != nil) ? resolvePlaceName(lat: lat!, lon: lon!, places: places) : nil
            let stateLabel = place?.name ?? (ent.state.caseInsensitiveCompare("home") == .orderedSame ? "Home" : (ent.state.caseInsensitiveCompare("not_home") == .orderedSame ? "Away" : ent.state))
            return TrackedTagStatus(
                id: t.id,
                entityId: t.entityId,
                name: t.name.nilIfBlank ?? ent.name,
                icon: t.icon,
                lat: lat,
                lon: lon,
                stateLabel: stateLabel,
                batteryPct: ent.int("battery_level") ?? ent.int("battery"),
                lastUpdatedSec: ent.lastChanged
            )
        }
    }

    public static func resolveSelfMemberId(haUserId: String?, haUserName: String?, entities: [String: Entity]) -> String? {
        let uid = (haUserId ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !uid.isEmpty,
           let match = entities.values.first(where: { $0.domain == "person" && ($0.str("user_id") ?? "").caseInsensitiveCompare(uid) == .orderedSame }) {
            return match.id
        }
        let uname = (haUserName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !uname.isEmpty {
            let first = uname.split(separator: " ").first.map(String.init) ?? uname
            if let match = entities.values.first(where: {
                $0.domain == "person" && (
                    $0.name.caseInsensitiveCompare(uname) == .orderedSame ||
                    ($0.name.split(separator: " ").first.map(String.init) ?? "").caseInsensitiveCompare(first) == .orderedSame
                )
            }) {
                return match.id
            }
        }
        return nil
    }

    private static func resolveIsCharging(person: Entity, tracker: Entity?, native: Entity?, entities: [String: Entity]) -> Bool {
        if native?.attrs["is_charging"]?.boolValue == true || tracker?.attrs["is_charging"]?.boolValue == true { return true }
        let bs = (native?.str("battery_state") ?? tracker?.str("battery_state") ?? "").lowercased()
        if bs == "charging" || bs == "full" { return true }
        let slug = tracker?.slug.lowercased() ?? person.slug.lowercased()
        return entities.values.contains { e in
            guard e.domain == "sensor", e.available else { return false }
            let idLow = e.id.lowercased()
            guard idLow.contains("battery_state"), !idLow.contains("_ev_"), !idLow.contains("tesla"), !idLow.contains("vacuum") else { return false }
            guard !slug.isEmpty && idLow.contains(slug) else { return false }
            let st = e.state.lowercased()
            return st == "charging" || st == "full"
        }
    }

    private static func resolveBatteryPct(person: Entity, tracker: Entity?, entities: [String: Entity]) -> Int? {
        if let pct = tracker?.int("battery_level") ?? tracker?.int("battery") { return pct }
        let slug = tracker?.slug.lowercased() ?? person.slug.lowercased()
        let first = person.name.split(separator: " ").first.map { $0.lowercased() } ?? ""
        let excluded = ["_ev_", "tesla", "rivian", "polestar", "vacuum", "robot", "mower", "tablet", "ipad", "watch", "car"]
        let phoneHint = ["phone", "pixel", "iphone", "galaxy", "mobile", "battery_level"]
        return entities.values.first(where: { e in
            guard e.domain == "sensor", e.available,
                  e.str("device_class") == "battery" || e.id.lowercased().contains("battery_level") else {
                return false
            }
            let idLow = e.id.lowercased()
            guard !excluded.contains(where: { idLow.contains($0) }) else { return false }
            if !slug.isEmpty && idLow.contains(slug) { return true }
            return first.count >= 3 && idLow.contains(first) && phoneHint.contains(where: { idLow.contains($0) })
        }).flatMap { Double($0.state) }.map { min(max(Int($0.rounded()), 0), 100) }
    }
}

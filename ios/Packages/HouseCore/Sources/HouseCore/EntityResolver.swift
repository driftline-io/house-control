import Foundation

/// Centralizes Home Assistant auto-discovery with optional `EntityConfig` overrides.
public enum EntityResolver {
    public static let evHomeRadiusMeters: Double = 100.0
    public static let evDrivingSpeedKmh: Double = 2.0

    public static let defaultDoorbellReplies: [String] = [
        "Be right there!",
        "Leave it at the door, thanks",
        "Just a minute",
        "No thanks, we're busy",
    ]

    private static let nonTtsPlayerPlatforms: Set<String> = [
        "androidtv_remote", "webostv", "samsungtv", "sony_bravia_tv",
    ]
    private static let nativeTtsPlatforms: Set<String> = [
        "cast", "sonos", "esphome", "homepod", "apple_tv", "bose", "heos",
        "squeezebox", "dlna_dmr", "linkplay", "bluesound",
    ]

    public static func homeName(config: AppConfig, entities: [String: Entity]) -> String {
        if !config.homeName.isBlank { return config.homeName }
        if let zn = entities["zone.home"]?.name, !zn.isBlank, zn.caseInsensitiveCompare("Home") != .orderedSame {
            return zn
        }
        return "Home Console"
    }

    public static func weatherId(config: AppConfig, entities: [String: Entity]) -> String? {
        let explicit = config.entities.weatherEntity.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty, entities[explicit] != nil { return explicit }
        if entities["weather.forecast_home"] != nil { return "weather.forecast_home" }
        return entities.keys.sorted().first { $0.hasPrefix("weather.") }
    }

    public static func weather(config: AppConfig, entities: [String: Entity]) -> Entity? {
        weatherId(config: config, entities: entities).flatMap { entities[$0] }
    }

    public static func currentWeatherCondition(config: AppConfig, entities: [String: Entity]) -> String? {
        let bad: Set<String> = ["unknown", "unavailable", "None", ""]
        if let bom = entities["sensor.bom_weather_condition"]?.state, !bad.contains(bom) {
            return bom
        }
        return weather(config: config, entities: entities)?.state
    }

    public static func formatWeatherCondition(_ raw: String?) -> String? {
        let clean = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        switch clean.lowercased() {
        case "lightning-rainy": return "Storms"
        case "lightning": return "Thunderstorm"
        case "partlycloudy", "partlycloudy-night": return "Partly cloudy"
        case "clear-night": return "Clear"
        case "windy-variant": return "Windy"
        case "exceptional": return "Severe weather"
        case "", "unknown", "unavailable", "none": return nil
        default:
            let spaced = clean.replacingOccurrences(of: "-", with: " ").replacingOccurrences(of: "_", with: " ")
            return spaced.prefix(1).uppercased() + spaced.dropFirst()
        }
    }

    public static func currentWeatherTemp(config: AppConfig, entities: [String: Entity]) -> Double? {
        if let bom = entities["sensor.bom_weather_temperature"], bom.available, let v = Double(bom.state) {
            return v
        }
        if let wx = weather(config: config, entities: entities), wx.available, let t = wx.double("temperature") {
            return t
        }
        for fallbackId in ["sensor.openweathermap_temperature", "sensor.pirateweather_temperature", "sensor.tempest_temperature"] {
            if let s = entities[fallbackId], s.available, let v = Double(s.state) {
                return v
            }
        }
        return weather(config: config, entities: entities)?.double("temperature")
    }

    public static func currentWeatherTempUnit(config: AppConfig, entities: [String: Entity]) -> String? {
        if let bom = entities["sensor.bom_weather_temperature"], bom.available, Double(bom.state) != nil {
            return bom.str("unit_of_measurement")
        }
        if let wx = weather(config: config, entities: entities), wx.double("temperature") != nil {
            return wx.str("temperature_unit") ?? wx.str("unit_of_measurement")
        }
        for fallbackId in ["sensor.openweathermap_temperature", "sensor.pirateweather_temperature", "sensor.tempest_temperature"] {
            if let s = entities[fallbackId], s.available, Double(s.state) != nil {
                return s.str("unit_of_measurement")
            }
        }
        return nil
    }

    public static func currentWeatherTempC(config: AppConfig, entities: [String: Entity], haIsFahrenheit: Bool = false) -> Double? {
        guard let raw = currentWeatherTemp(config: config, entities: entities) else { return nil }
        return HouseUnits.tempToC(raw, entityUnit: currentWeatherTempUnit(config: config, entities: entities), haDefaultIsF: haIsFahrenheit)
    }

    public static func people(entities: [String: Entity]) -> [Entity] {
        entities.values
            .filter { p in
                guard p.domain == "person", p.available, !p.state.isBlank else { return false }
                let src = p.str("source")?.nilIfBlank
                let trackers = p.strings("device_trackers")
                if src == nil && trackers.isEmpty { return false }
                if let src, let srcEntity = entities[src], !srcEntity.available { return false }
                return true
            }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    public static func calendars(entities: [String: Entity]) -> [Entity] {
        entities.values
            .filter { $0.domain == "calendar" }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    public static func isEvEntity(config: AppConfig, entityId: String) -> Bool {
        let slug = entityId.split(separator: ".", maxSplits: 1).last.map(String.init)?.lowercased() ?? entityId.lowercased()
        for ev in config.entities.resolvedEvs() {
            if entityId == ev.climate || entityId == ev.lock || entityId == ev.batteryLevel || entityId == ev.range ||
                entityId == ev.charging || entityId == ev.power || entityId == ev.cable || entityId == ev.location || entityId == ev.insideTemp {
                return true
            }
            let prefix = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if !prefix.isEmpty && slug.hasPrefix(prefix) { return true }
        }
        return false
    }

    private static func haversineMeters(_ lat1: Double, _ lon1: Double, _ lat2: Double, _ lon2: Double) -> Double {
        let r = 6_371_000.0
        let dLat = (lat2 - lat1) * .pi / 180.0
        let dLon = (lon2 - lon1) * .pi / 180.0
        let a = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1 * .pi / 180.0) * cos(lat2 * .pi / 180.0) * sin(dLon / 2) * sin(dLon / 2)
        return 2.0 * r * atan2(sqrt(a), sqrt(1.0 - a))
    }

    private static func evPrefixes(_ ev: EvConfig, tracker: Entity?) -> [String] {
        var out: [String] = []
        var seen = Set<String>()
        func add(_ s: String) {
            if !s.isEmpty && seen.insert(s).inserted { out.append(s) }
        }
        let pref = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if !pref.isEmpty {
            add(pref.hasSuffix("_") ? pref : "\(pref)_")
            add(pref)
        }
        let cleanName = ev.name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            .replacingRegex("[^a-z0-9]+", with: "_")
            .trimmingCharacters(in: CharacterSet(charactersIn: "_"))
        if cleanName.count >= 2 {
            add("\(cleanName)_")
        }
        let refs = [tracker?.id, ev.location, ev.batteryLevel, ev.charging, ev.range].compactMap { $0 }
        let suffixes = ["_location_tracker", "_location", "_tracker", "_gps", "_battery_level", "_battery", "_charging", "_range"]
        for id in refs {
            let slug = id.split(separator: ".", maxSplits: 1).last.map(String.init)?.lowercased() ?? id.lowercased()
            for suffix in suffixes where slug.hasSuffix(suffix) && slug.count > suffix.count + 1 {
                add(String(slug.dropLast(suffix.count)) + "_")
            }
        }
        return out
    }

    private static func speedToKmh(_ raw: Double, unit: String?) -> Double {
        switch unit?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "mph", "mi/h": return raw * 1.60934
        case "m/s": return raw * 3.6
        default: return raw
        }
    }

    public static func evSpeedKmh(_ ev: EvConfig, entities: [String: Entity]) -> Double? {
        let locId = ev.location.trimmingCharacters(in: .whitespacesAndNewlines)
        let tracker = locId.isEmpty ? nil : entities[locId]
        let prefixes = evPrefixes(ev, tracker: tracker)
        for e in entities.values where e.available && e.domain == "sensor" {
            let slug = e.slug.lowercased()
            if !prefixes.contains(where: { slug.hasPrefix($0) }) { continue }
            if !slug.contains("speed") || slug.contains("limit") || slug.contains("charge") || slug.contains("fan") { continue }
            guard let raw = Double(e.state) else { continue }
            return speedToKmh(raw, unit: e.str("unit_of_measurement"))
        }
        if let attrSpeed = tracker?.double("speed") {
            return speedToKmh(attrSpeed, unit: tracker?.str("unit_of_measurement"))
        }
        return nil
    }

    public static func isEvDriving(_ ev: EvConfig, entities: [String: Entity]) -> Bool {
        (evSpeedKmh(ev, entities: entities) ?? 0.0) > evDrivingSpeedKmh
    }

    public static func isEvMoving(_ ev: EvConfig, tracker: Entity?, entities: [String: Entity]) -> Bool {
        if let kmh = evSpeedKmh(ev, entities: entities), kmh > evDrivingSpeedKmh { return true }
        let prefixes = evPrefixes(ev, tracker: tracker)
        guard !prefixes.isEmpty else { return false }
        let activeShifts: Set<String> = ["d", "drive", "r", "reverse", "n", "neutral"]
        for e in entities.values where e.available {
            let slug = e.slug.lowercased()
            if !prefixes.contains(where: { slug.hasPrefix($0) }) { continue }
            let st = e.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if e.domain == "sensor" && (slug.contains("shift_state") || slug.hasSuffix("_shift") || slug.hasSuffix("_gear")) {
                if activeShifts.contains(st) { return true }
            } else if e.domain == "binary_sensor" && (slug.contains("driving") || slug.contains("moving") || slug.contains("in_motion")) {
                if e.isOn { return true }
            } else if e.domain == "binary_sensor" && slug.hasSuffix("_parked") {
                if !e.isOn && st == "off" { return true }
            }
        }
        return false
    }

    public static func isEvAtHome(_ ev: EvConfig, entities: [String: Entity]) -> Bool {
        let locId = ev.location.trimmingCharacters(in: .whitespacesAndNewlines)
        var tracker = locId.isEmpty ? nil : entities[locId]
        if tracker == nil {
            let prefix = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            if !prefix.isEmpty {
                tracker = entities.values.first { $0.domain == "device_tracker" && $0.slug.lowercased().hasPrefix(prefix) }
            }
        }
        guard let tracker, tracker.available else { return true }
        let moving = isEvMoving(ev, tracker: tracker, entities: entities)
        if tracker.state.caseInsensitiveCompare("home") == .orderedSame { return !moving }
        if moving { return false }
        guard let home = homeLatLon(entities: entities),
              let carLat = tracker.double("latitude"),
              let carLon = tracker.double("longitude") else {
            return false
        }
        return haversineMeters(home.0, home.1, carLat, carLon) <= evHomeRadiusMeters
    }

    public static func isEvEntityAway(config: AppConfig, entityId: String, entities: [String: Entity]) -> Bool {
        let slug = entityId.split(separator: ".", maxSplits: 1).last.map(String.init)?.lowercased() ?? entityId.lowercased()
        for ev in config.entities.resolvedEvs() {
            let pref = ev.prefix.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let matches = entityId == ev.climate || entityId == ev.lock || entityId == ev.batteryLevel || entityId == ev.range ||
                entityId == ev.charging || entityId == ev.power || entityId == ev.cable || entityId == ev.location || entityId == ev.insideTemp ||
                (!pref.isEmpty && slug.hasPrefix(pref))
            if matches { return !isEvAtHome(ev, entities: entities) }
        }
        return false
    }

    public static func primaryLock(config: AppConfig, entities: [String: Entity]) -> Entity? {
        entities.values
            .filter { $0.domain == "lock" && !isEvEntity(config: config, entityId: $0.id) }
            .sorted { lhs, rhs in
                let lf = lhs.id.lowercased().contains("front") ? 0 : 1
                let rf = rhs.id.lowercased().contains("front") ? 0 : 1
                if lf != rf { return lf < rf }
                return lhs.id < rhs.id
            }
            .first
    }

    public static func primaryAlarm(entities: [String: Entity]) -> Entity? {
        entities.values.filter { $0.domain == "alarm_control_panel" }.sorted { $0.id < $1.id }.first
    }

    public static func cameras(entities: [String: Entity]) -> [Entity] {
        func rank(_ e: Entity) -> Int {
            let id = e.id.lowercased()
            if id.contains("doorbell") || id.contains("front_door") { return 0 }
            if id.contains("front") { return 1 }
            return 2
        }
        return entities.values
            .filter { $0.domain == "camera" }
            .sorted { lhs, rhs in
                let lr = rank(lhs), rr = rank(rhs)
                if lr != rr { return lr < rr }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    public static func doorbellCamera(config: AppConfig, entities: [String: Entity]) -> Entity? {
        let explicit = config.entities.doorbellCamera.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty, let e = entities[explicit] { return e }
        return entities.values.first {
            $0.domain == "camera" && ($0.id.lowercased().contains("doorbell") || $0.id.lowercased().contains("front_door"))
        }
    }

    private static let doorbellTriggerExclude = [
        "motion", "person", "package", "vehicle", "animal", "battery", "connectivity", "tamper", "update", "mute", "night",
    ]

    public static func doorbellTriggerCandidates(entities: [String: Entity]) -> [Entity] {
        let matchTokens = ["doorbell", "chime", "ding", "visitor", "ring_button", "door_bell"]
        return entities.values
            .filter { e in
                guard e.domain == "event" || e.domain == "binary_sensor" else { return false }
                let low = "\(e.id.lowercased()) \(e.name.lowercased())"
                let dc = (e.str("device_class") ?? "").lowercased()
                if dc == "doorbell" { return true }
                return matchTokens.contains { low.contains($0) } && !doorbellTriggerExclude.contains { low.contains($0) }
            }
            .sorted { lhs, rhs in
                let lr = lhs.domain == "event" ? 0 : 1
                let rr = rhs.domain == "event" ? 0 : 1
                if lr != rr { return lr < rr }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    public static func doorbellChimeState(entities: [String: Entity]) -> String? {
        doorbellChimeState(config: AppConfig(), entities: entities)
    }

    public static func doorbellChimeState(config: AppConfig, entities: [String: Entity]) -> String? {
        let explicit = config.entities.doorbellTrigger.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty {
            guard let e = entities[explicit], !e.state.isBlank, e.state != "unknown", e.state != "unavailable" else {
                return nil
            }
            if e.domain == "binary_sensor" {
                return e.state == "on" ? "\(e.id)|on|\(e.lastChanged)" : nil
            }
            return "\(e.id)|\(e.state)|\(e.lastChanged)"
        }
        if let ev = entities.values
            .filter({
                $0.domain == "event" &&
                    ($0.id.lowercased().contains("doorbell") || $0.id.lowercased().contains("chime")) &&
                    !$0.state.isBlank && $0.state != "unknown" && $0.state != "unavailable"
            })
            .max(by: { $0.lastChanged < $1.lastChanged })
        {
            return "\(ev.id)|\(ev.state)|\(ev.lastChanged)"
        }
        if let bin = doorbellTriggerCandidates(entities: entities)
            .filter({ $0.domain == "binary_sensor" && $0.state == "on" })
            .max(by: { $0.lastChanged < $1.lastChanged })
        {
            return "\(bin.id)|on|\(bin.lastChanged)"
        }
        return nil
    }

    public static func shouldShowDoorbellPopup(
        config: AppConfig,
        isTabletMode: Bool,
        hasDoorbellCamera: Bool,
        isRestricted: Bool
    ) -> Bool {
        guard hasDoorbellCamera, !isRestricted, config.entities.doorbellPopupEnabled else { return false }
        if !isTabletMode && !config.entities.doorbellPopupOnPhones { return false }
        return true
    }

    public static func broadcastScript(config: AppConfig, entities: [String: Entity]) -> String? {
        let explicit = config.entities.broadcastScript.trimmingCharacters(in: .whitespacesAndNewlines)
        let id = explicit.isEmpty ? "script.broadcast_message" : explicit
        return entities[id] != nil ? id : nil
    }

    public static func doorbellReplyScript(config: AppConfig, entities: [String: Entity]) -> String? {
        let id = config.entities.doorbellReplyScript.trimmingCharacters(in: .whitespacesAndNewlines)
        return (!id.isEmpty && entities[id] != nil) ? id : nil
    }

    public static func doorbellSpeaker(config: AppConfig, entities: [String: Entity]) -> Entity? {
        let explicit = config.entities.doorbellSpeaker.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty { return entities[explicit]?.available == true ? entities[explicit] : nil }
        let keywords = ["doorbell", "porch", "front_door", "front door", "entry"]
        return entities.values.first { e in
            guard e.domain == "media_player", e.available, !isEvEntity(config: config, entityId: e.id) else { return false }
            let low = "\(e.id.lowercased()) \(e.name.lowercased())"
            return keywords.contains { low.contains($0) }
        }
    }

    public static func doorbellLight(config: AppConfig, entities: [String: Entity]) -> Entity? {
        let explicit = config.entities.doorbellLight.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty { return entities[explicit]?.available == true ? entities[explicit] : nil }
        let keywords = ["porch", "front_door", "front door", "front_porch", "entry", "verandah", "veranda", "front_light", "front light"]
        return entities.values.first { e in
            guard e.domain == "light", e.available else { return false }
            let low = "\(e.id.lowercased()) \(e.name.lowercased())"
            return keywords.contains { low.contains($0) }
        }
    }

    public static func doorbellQuickReplies(config: AppConfig) -> [String] {
        let cleaned = config.entities.doorbellQuickReplies
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        return cleaned.isEmpty ? defaultDoorbellReplies : cleaned
    }

    private static func normalizeSpeakerKey(_ raw: String) -> String {
        raw.lowercased()
            .replacingRegex("\\[[^\\]]*\\]", with: " ")
            .replacingRegex("\\s*\\((cast|airplay|dlna|sendspin)\\)\\s*$", with: "")
            .replacingRegex("[’'`]", with: "")
            .replacingRegex("\\s+", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public static func intercomSpeakers(
        config: AppConfig,
        entities: [String: Entity],
        platformOf: [String: String] = [:],
        deviceOf: [String: HaDevice] = [:],
        areaOf: [String: String] = [:],
        includeGroups: Bool = true
    ) -> [Entity] {
        func isMusicAssistant(_ e: Entity, _ plat: String?, _ dev: HaDevice?) -> Bool {
            plat?.caseInsensitiveCompare("music_assistant") == .orderedSame ||
                e.attrs["mass_player_type"] != nil ||
                dev?.manufacturer?.caseInsensitiveCompare("Music Assistant") == .orderedSame
        }
        func isGroup(_ e: Entity, _ dev: HaDevice?) -> Bool {
            let model = (dev?.model ?? "").lowercased()
            let low = "\(e.id.lowercased()) \(e.name.lowercased())"
            return model.contains("group") || e.id.lowercased().contains("all_speakers") || e.id.lowercased().contains("_group") || low.hasSuffix(" group")
        }
        func isTv(_ e: Entity, _ dev: HaDevice?) -> Bool {
            let dc = e.str("device_class")?.lowercased()
            let text = "\(e.id.lowercased()) \(e.name.lowercased()) \((dev?.model ?? "").lowercased())"
            return dc == "tv" || ["tv", "shield", "apple_tv", "roku", "streamer", "oled", "webos", "chromecast"].contains { text.contains($0) }
        }
        func candidateScore(_ e: Entity, _ plat: String?, _ dev: HaDevice?) -> Int {
            var s = isMusicAssistant(e, plat, dev) ? -200 : 1000
            if let plat, nativeTtsPlatforms.contains(plat.lowercased()) { s += 120 }
            if areaOf[e.id] != nil { s += 40 }
            if !e.id.matchesRegex("_\\d+$") { s += 20 }
            let dc = e.str("device_class")?.lowercased()
            let model = (dev?.model ?? "").lowercased()
            if dc == "speaker" || ["nest mini", "home mini", "google home", "nest hub", "nest audio", "home max", "sonos"].contains(where: { model.contains($0) }) {
                s += 15
            }
            if isTv(e, dev) { s -= 25 }
            return s
        }

        var bestByName: [String: (Entity, Int)] = [:]
        for e in entities.values {
            guard e.domain == "media_player", e.available, !isEvEntity(config: config, entityId: e.id) else { continue }
            let plat = platformOf[e.id]?.lowercased()
            let dev = deviceOf[e.id]
            let model = (dev?.model ?? "").lowercased()
            let idLow = e.id.lowercased()
            let nameLow = e.name.lowercased()
            if idLow.contains("browser") || model.contains("dashboard display") { continue }
            if let plat, nonTtsPlayerPlatforms.contains(plat) { continue }
            if ["macbook", "imac", "laptop", "desktop"].contains(where: { nameLow.contains($0) || idLow.contains($0) }) { continue }
            if normalizeSpeakerKey(e.name) == "all speakers" || idLow == "media_player.all_speakers" || idLow.hasPrefix("media_player.all_speakers_") { continue }
            if !includeGroups && isGroup(e, dev) { continue }

            let rawKey = e.name.isBlank ? (dev?.name ?? "") : e.name
            let norm = normalizeSpeakerKey(rawKey)
            let key = norm.isEmpty ? e.id : norm
            let score = candidateScore(e, plat, dev)
            if let prev = bestByName[key] {
                if score > prev.1 || (score == prev.1 && e.id < prev.0.id) {
                    bestByName[key] = (e, score)
                }
            } else {
                bestByName[key] = (e, score)
            }
        }

        func sortBucket(_ e: Entity) -> Int {
            let dev = deviceOf[e.id]
            let dc = e.str("device_class")?.lowercased()
            let model = (dev?.model ?? "").lowercased()
            if isTv(e, dev) { return 3 }
            if isGroup(e, dev) { return 2 }
            if model.contains("tablet") || e.name.lowercased().contains("tablet") { return 1 }
            if dc == "speaker" || ["mini", "home", "hub", "speaker", "audio", "sonos"].contains(where: { model.contains($0) || e.name.lowercased().contains($0) }) {
                return 0
            }
            return 1
        }

        return bestByName.values
            .map(\.0)
            .sorted { lhs, rhs in
                let lb = sortBucket(lhs), rb = sortBucket(rhs)
                if lb != rb { return lb < rb }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
    }

    public static func primaryTtsEntity(entities: [String: Entity]) -> Entity? {
        func tier(_ e: Entity) -> Int {
            let low = e.id.lowercased()
            if low.contains("google_ai") || low.contains("gemini") || low.contains("openai") || low.contains("elevenlabs") { return 0 }
            if low.contains("cloud") || low.contains("nabu") { return 1 }
            if low.contains("piper") { return 2 }
            if low.contains("google") { return 3 }
            if low.contains("demo") { return 9 }
            return 5
        }
        return entities.values
            .filter { $0.domain == "tts" && $0.state != "unavailable" }
            .sorted { lhs, rhs in
                let lt = tier(lhs), rt = tier(rhs)
                if lt != rt { return lt < rt }
                let lu = lhs.state == "unknown" ? 1 : 0
                let ru = rhs.state == "unknown" ? 1 : 0
                if lu != ru { return lu < ru }
                return lhs.id.lowercased() < rhs.id.lowercased()
            }
            .first
    }

    public static func parkingWatchId(config: AppConfig, entities: [String: Entity]) -> String? {
        let explicit = config.entities.parkingWatch.trimmingCharacters(in: .whitespacesAndNewlines)
        let id = explicit.isEmpty ? "input_boolean.parking_watch" : explicit
        return entities[id] != nil ? id : nil
    }

    public static func greetingText(config: AppConfig, entities: [String: Entity]) -> String? {
        let explicit = config.entities.greetingSensor.trimmingCharacters(in: .whitespacesAndNewlines)
        let id = explicit.isEmpty ? "sensor.family_greeting" : explicit
        if let all = entities[id]?.str("All"), !all.isBlank { return all }
        if let st = entities[id]?.state, !st.isBlank, st != "unknown", st != "unavailable" { return st }
        return nil
    }

    public static func activeVehicles(config: AppConfig, entities: [String: Entity]) -> [EvConfig] {
        config.entities.resolvedEvs().filter { ev in
            let bat = ev.batteryLevel.nilIfBlank.flatMap { entities[$0] }.flatMap { Double($0.state) }
            let rng = ev.range.nilIfBlank.flatMap { entities[$0] }.flatMap { Double($0.state) }
            let pref = ev.prefix.lowercased()
            let hasFuel = !pref.isEmpty && entities.values.contains { $0.domain == "sensor" && $0.id.lowercased().contains(".\(pref)") && ($0.id.lowercased().hasSuffix("_fuel_level") || $0.id.lowercased().hasSuffix("_fuel_range")) }
            return bat != nil || rng != nil || ev.garage?.manualOnly == true || hasFuel
        }
    }
    public static func hasVehicle(config: AppConfig, entities: [String: Entity]) -> Bool { !activeVehicles(config: config, entities: entities).isEmpty }
    public static func hasPool(config: AppConfig, entities: [String: Entity]) -> Bool {
        let p = config.entities
        return [p.poolHeater, p.poolWaterTemp, p.poolPump, p.poolLights, p.poolJets, p.poolBubbles, p.poolPh, p.poolOrp, p.poolChlorinator, p.poolVacuum].contains { !$0.isBlank && entities[$0] != nil }
    }

    public static func homeLatLon(entities: [String: Entity]) -> (Double, Double)? {
        guard let home = entities["zone.home"],
              let lat = home.double("latitude"),
              let lon = home.double("longitude") else { return nil }
        return (lat, lon)
    }

    public static func resolveSensor(
        configuredId: String,
        entities: [String: Entity],
        fallback: (() -> Entity?)? = nil
    ) -> Entity? {
        let clean = configuredId.trimmingCharacters(in: .whitespacesAndNewlines)
        if !clean.isEmpty { return entities[clean] }
        return fallback?()
    }

    private static let vacationExactIds: [String] = [
        "input_boolean.vacation_mode",
        "input_boolean.holiday_mode",
        "input_boolean.vacation",
        "input_boolean.holiday",
        "binary_sensor.vacation_mode",
        "binary_sensor.holiday_mode",
        "binary_sensor.vacation",
        "binary_sensor.holiday",
    ]

    private static let vacationExcludeTokens: [String] = [
        "underfloor", "thermostat", "heater", "boiler", "climate", "hvac",
        "hot_water", "water_heater", "pool", "sprinkler", "irrigation",
        "schedule", "calendar", "public_holiday", "public holiday",
        "school_holiday", "school holiday", "bank_holiday", "bank holiday", "workday",
    ]

    private static let vacationSelectStates: Set<String> = [
        "vacation", "holiday", "on vacation", "on holiday", "on_vacation", "on_holiday",
        "vacation mode", "holiday mode", "extended away", "extended_away",
    ]

    private static let homeModeSelectTokens: [String] = [
        "house_mode", "home_mode", "house mode", "home mode", "occupancy_mode", "presence_mode",
    ]

    public static func vacationModeEntity(config: AppConfig, entities: [String: Entity]) -> Entity? {
        let explicit = config.entities.vacationModeEntity.trimmingCharacters(in: .whitespacesAndNewlines)
        if !explicit.isEmpty { return entities[explicit] }
        for id in vacationExactIds {
            if let e = entities[id] { return e }
        }
        let toggleCandidate = entities.values
            .filter { e in
                guard e.domain == "input_boolean" || e.domain == "binary_sensor" else { return false }
                let slug = e.slug.lowercased()
                let name = e.name.lowercased()
                if vacationExcludeTokens.contains(where: { slug.contains($0) || name.contains($0) }) { return false }
                return slug.contains("vacation") || slug.contains("holiday") || name.contains("vacation") || name.contains("holiday")
            }
            .sorted { lhs, rhs in
                let ld = lhs.domain == "input_boolean" ? 0 : 1
                let rd = rhs.domain == "input_boolean" ? 0 : 1
                if ld != rd { return ld < rd }
                let lm = (lhs.id.lowercased().contains("mode") || lhs.name.lowercased().contains("mode")) ? 0 : 1
                let rm = (rhs.id.lowercased().contains("mode") || rhs.name.lowercased().contains("mode")) ? 0 : 1
                if lm != rm { return lm < rm }
                return lhs.id.lowercased() < rhs.id.lowercased()
            }
            .first
        if let toggleCandidate { return toggleCandidate }

        return entities.values
            .filter { e in
                guard e.domain == "input_select" || e.domain == "select" else { return false }
                let slug = e.slug.lowercased()
                let name = e.name.lowercased()
                return homeModeSelectTokens.contains { slug.contains($0) || name.contains($0) }
            }
            .sorted { $0.id.lowercased() < $1.id.lowercased() }
            .first
    }

    public static func isVacationModeEntityActive(_ entity: Entity) -> Bool {
        guard entity.available else { return false }
        switch entity.domain {
        case "input_boolean", "binary_sensor", "switch":
            return entity.isOn
        case "input_select", "select":
            return vacationSelectStates.contains(entity.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
        default:
            return false
        }
    }

    public static func isVacationActive(
        config: AppConfig,
        entities: [String: Entity],
        simulatorActive: Bool = false
    ) -> Bool {
        let entityActive = vacationModeEntity(config: config, entities: entities)
            .map(isVacationModeEntityActive) ?? false
        let alarmVacation = entities.values.contains {
            $0.domain == "alarm_control_panel" && $0.state.caseInsensitiveCompare("armed_vacation") == .orderedSame
        }
        let anyoneHome = people(entities: entities).contains {
            $0.state.caseInsensitiveCompare("home") == .orderedSame
        }
        return entityActive || alarmVacation || simulatorActive || (config.entities.vacation.enabled && !anyoneHome)
    }
}

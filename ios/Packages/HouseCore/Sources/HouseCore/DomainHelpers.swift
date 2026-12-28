import Foundation

/// Per-area live summary matching Android `Areas.kt`.
public struct AreaSummary: Equatable, Identifiable, Sendable {
    public var id: String { area.id }
    public var area: Area
    public var lightsOn: Int
    public var lights: Int
    public var lightIds: [String]
    public var coversOpen: Int
    public var covers: Int
    public var climatesActive: Int
    public var temp: Double?
    public var humidity: Double?

    public init(
        area: Area,
        lightsOn: Int,
        lights: Int,
        lightIds: [String],
        coversOpen: Int,
        covers: Int,
        climatesActive: Int = 0,
        temp: Double?,
        humidity: Double? = nil
    ) {
        self.area = area
        self.lightsOn = lightsOn
        self.lights = lights
        self.lightIds = lightIds
        self.coversOpen = coversOpen
        self.covers = covers
        self.climatesActive = climatesActive
        self.temp = temp
        self.humidity = humidity
    }

    public var coverText: String {
        if covers == 0 { return "" }
        if covers == 1 { return coversOpen > 0 ? "Blind open" : "Blind closed" }
        if coversOpen == 0 { return "Blinds closed" }
        if coversOpen == covers { return "Blinds open" }
        return "\(coversOpen) of \(covers) blinds open"
    }

    public var tempText: String? {
        guard let temp else { return nil }
        if temp.truncatingRemainder(dividingBy: 1.0) == 0.0 {
            return "\(Int(temp))°"
        }
        return "\(String(format: "%.1f", temp))°"
    }
}

public struct LightRoom: Equatable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var floor: String?
    public var floorLevel: Int
    public var lights: [Entity]

    public var onCount: Int { lights.filter(\.isOn).count }

    public init(id: String, name: String, floor: String?, floorLevel: Int = 99, lights: [Entity]) {
        self.id = id
        self.name = name
        self.floor = floor
        self.floorLevel = floorLevel
        self.lights = lights
    }
}

public final class DomainFormatterCache: @unchecked Sendable {
    public static let shared = DomainFormatterCache()

    private let lock = NSLock()
    private let hm: DateFormatter
    private let dayHm: DateFormatter
    private let isoFractional: ISO8601DateFormatter
    private let isoBasic: ISO8601DateFormatter
    private var formatters: [String: DateFormatter] = [:]

    private init() {
        let hmFmt = DateFormatter()
        hmFmt.locale = Locale(identifier: "en_US_POSIX")
        hmFmt.dateFormat = "HH:mm"
        self.hm = hmFmt

        let dayFmt = DateFormatter()
        dayFmt.locale = Locale(identifier: "en_US_POSIX")
        dayFmt.dateFormat = "EEE HH:mm"
        self.dayHm = dayFmt

        let isoF = ISO8601DateFormatter()
        isoF.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        self.isoFractional = isoF

        let isoB = ISO8601DateFormatter()
        isoB.formatOptions = [.withInternetDateTime]
        self.isoBasic = isoB
    }

    private func cachedFormatter(format: String, localeId: String, timeZone: TimeZone) -> DateFormatter {
        let key = "\(format)|\(localeId)|\(timeZone.identifier)"
        if let existing = formatters[key] { return existing }
        let fmt = DateFormatter()
        fmt.locale = Locale(identifier: localeId)
        fmt.timeZone = timeZone
        fmt.dateFormat = format
        formatters[key] = fmt
        return fmt
    }

    public func formatHm(_ date: Date, timeZone: TimeZone) -> String {
        lock.withLock {
            if hm.timeZone != timeZone { hm.timeZone = timeZone }
            return hm.string(from: date)
        }
    }

    public func formatDayHm(_ date: Date, timeZone: TimeZone) -> String {
        lock.withLock {
            if dayHm.timeZone != timeZone { dayHm.timeZone = timeZone }
            return dayHm.string(from: date)
        }
    }

    public func parseISO8601(_ raw: String) -> Date? {
        lock.withLock {
            isoFractional.date(from: raw) ?? isoBasic.date(from: raw)
        }
    }

    public func formatISO8601(_ date: Date, fractional: Bool = true) -> String {
        lock.withLock {
            (fractional ? isoFractional : isoBasic).string(from: date)
        }
    }

    public func parseDate(_ raw: String, format: String, timeZone: TimeZone = TimeZone(secondsFromGMT: 0) ?? .current) -> Date? {
        lock.withLock {
            cachedFormatter(format: format, localeId: "en_US_POSIX", timeZone: timeZone).date(from: raw)
        }
    }

    public func formatDate(_ date: Date, format: String, locale: Locale = Locale(identifier: "en_US_POSIX"), timeZone: TimeZone = .current) -> String {
        lock.withLock {
            cachedFormatter(format: format, localeId: locale.identifier, timeZone: timeZone).string(from: date)
        }
    }
}

public enum DomainHelpers {
    public static func visibleEntities(
        _ entities: [String: Entity],
        hiddenIds: Set<String>,
        excludedIds: Set<String> = []
    ) -> [String: Entity] {
        entities.filter { id, entity in
            if excludedIds.contains(id) { return false }
            if hiddenIds.contains(id) && HaSocket.hiddenDisplayDomains.contains(entity.domain) {
                return false
            }
            return true
        }
    }

    public static func areaSummaries(
        config: AppConfig,
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String]
    ) -> [AreaSummary] {
        var byArea: [String: [String]] = [:]
        for (eid, aid) in areaOf {
            byArea[aid, default: []].append(eid)
        }
        return areas.map { area in
            let ids = byArea[area.id] ?? []
            var lightsOn = 0
            var lightsCount = 0
            var lightIds: [String] = []
            var coversOpen = 0
            var coversCount = 0
            var climatesActive = 0
            var climateTempSum = 0.0
            var climateTempCount = 0
            var sensorTempSum = 0.0
            var sensorTempCount = 0
            var humSum = 0.0
            var humCount = 0

            for eid in ids {
                guard let e = entities[eid] else { continue }
                switch e.domain {
                case "light":
                    if e.state != "unavailable" && e.attrs["entity_id"] == nil {
                        lightsCount += 1
                        lightIds.append(eid)
                        if e.isOn { lightsOn += 1 }
                    }
                case "cover":
                    if e.state != "unavailable" && !EntityResolver.isEvEntity(config: config, entityId: eid) {
                        coversCount += 1
                        if e.state == "open" || e.state == "opening" { coversOpen += 1 }
                    }
                case "climate":
                    if e.available && !EntityResolver.isEvEntity(config: config, entityId: eid) {
                        if e.state != "off" { climatesActive += 1 }
                        if let t = e.double("current_temperature") {
                            climateTempSum += t
                            climateTempCount += 1
                        }
                    }
                case "sensor":
                    if e.available, let val = Double(e.state) {
                        let dc = e.str("device_class")
                        if dc == "temperature" {
                            sensorTempSum += val
                            sensorTempCount += 1
                        } else if dc == "humidity" {
                            humSum += val
                            humCount += 1
                        }
                    }
                default:
                    break
                }
            }

            let avgTemp: Double?
            if climateTempCount > 0 {
                avgTemp = ((climateTempSum / Double(climateTempCount)) * 10.0).rounded() / 10.0
            } else if sensorTempCount > 0 {
                avgTemp = ((sensorTempSum / Double(sensorTempCount)) * 10.0).rounded() / 10.0
            } else {
                avgTemp = nil
            }
            let avgHum: Double? = humCount > 0 ? (humSum / Double(humCount)).rounded() : nil

            return AreaSummary(
                area: area,
                lightsOn: lightsOn,
                lights: lightsCount,
                lightIds: lightIds,
                coversOpen: coversOpen,
                covers: coversCount,
                climatesActive: climatesActive,
                temp: avgTemp,
                humidity: avgHum
            )
        }
    }

    public static func lightRooms(
        entities: [String: Entity],
        areas: [Area],
        areaOf: [String: String]
    ) -> [LightRoom] {
        let lights = entities.values.filter {
            $0.domain == "light" && $0.attrs["entity_id"] == nil && $0.state != "unavailable"
        }
        var byArea: [String: [Entity]] = [:]
        for l in lights {
            byArea[areaOf[l.id] ?? "", default: []].append(l)
        }
        let known = Dictionary(uniqueKeysWithValues: areas.map { ($0.id, $0) })
        return byArea.map { areaId, ls in
            let area = areaId.isEmpty ? nil : known[areaId]
            return LightRoom(
                id: areaId,
                name: area?.name ?? "Other",
                floor: area?.floor,
                floorLevel: area?.floorLevel ?? 99,
                lights: ls.sorted { $0.name.lowercased() < $1.name.lowercased() }
            )
        }.sorted { lhs, rhs in
            if lhs.id.isEmpty != rhs.id.isEmpty { return !lhs.id.isEmpty }
            if lhs.floorLevel != rhs.floorLevel { return lhs.floorLevel < rhs.floorLevel }
            if (lhs.floor ?? "~") != (rhs.floor ?? "~") { return (lhs.floor ?? "~") < (rhs.floor ?? "~") }
            return lhs.name.lowercased() < rhs.name.lowercased()
        }
    }

    public static func coverStatus(_ e: Entity) -> String {
        switch e.state {
        case "opening": return "Opening"
        case "closing": return "Closing"
        case "unavailable": return "Unavailable"
        default:
            if let p = e.int("current_position") {
                if p == 0 { return "Closed" }
                if p == 100 { return "Open" }
                return "\(p)% open"
            }
            return e.state == "open" ? "Open" : "Closed"
        }
    }

    public static func lightBrightnessPct(_ e: Entity) -> Int {
        guard e.isOn else { return 0 }
        let raw = e.double("brightness") ?? 255.0
        return Int((min(max(raw, 0.0), 255.0) / 255.0 * 100.0).rounded())
    }

    public static func lightSupportsBrightness(_ e: Entity) -> Bool {
        let modes = Set(e.strings("supported_color_modes").map { $0.lowercased() })
        if !modes.isEmpty {
            return !modes.subtracting(["onoff", "unknown"]).isEmpty
        }
        return e.attrs["brightness"] != nil
    }

    public static func lightSupportsColorTemp(_ e: Entity) -> Bool {
        let modes = Set(e.strings("supported_color_modes").map { $0.lowercased() })
        if !modes.isEmpty {
            return modes.contains("color_temp")
        }
        return e.attrs["color_temp_kelvin"] != nil || e.attrs["min_color_temp_kelvin"] != nil
    }

    public static func lightSupportsRGB(_ e: Entity) -> Bool {
        let modes = Set(e.strings("supported_color_modes").map { $0.lowercased() })
        return !modes.intersection(["rgb", "rgbw", "rgbww", "hs", "xy"]).isEmpty
    }

    public struct LightScenePresetSpec: Identifiable, Hashable, Sendable {
        public let id: String
        public let label: String
        public let brightnessPct: Int
        public let kelvin: Int
        public let rgb: [Int]
        public let gradientHexes: [UInt32]
        public let dotHex: UInt32

        public init(
            id: String,
            label: String,
            brightnessPct: Int,
            kelvin: Int,
            rgb: [Int],
            gradientHexes: [UInt32],
            dotHex: UInt32
        ) {
            self.id = id
            self.label = label
            self.brightnessPct = brightnessPct
            self.kelvin = kelvin
            self.rgb = rgb
            self.gradientHexes = gradientHexes
            self.dotHex = dotHex
        }
    }

    public static let lightScenePresets: [LightScenePresetSpec] = [
        LightScenePresetSpec(
            id: "morning", label: "Morning", brightnessPct: 80, kelvin: 4200,
            rgb: [245, 232, 198], gradientHexes: [0xF6E7BD, 0xDDC18C, 0xA0B6C0], dotHex: 0xE2C384
        ),
        LightScenePresetSpec(
            id: "dinner", label: "Dinner", brightnessPct: 60, kelvin: 2700,
            rgb: [236, 180, 110], gradientHexes: [0xE0AF6E, 0xBA834B, 0x8C5B35], dotHex: 0xD69F5E
        ),
        LightScenePresetSpec(
            id: "evening", label: "Evening", brightnessPct: 45, kelvin: 2500,
            rgb: [226, 154, 108], gradientHexes: [0xD89F76, 0xAC7168, 0x885B6B], dotHex: 0xC98B74
        ),
        LightScenePresetSpec(
            id: "movie", label: "Movie", brightnessPct: 20, kelvin: 2300,
            rgb: [196, 130, 128], gradientHexes: [0x3E3856, 0x6B566C, 0xA07C84], dotHex: 0x9F7E8B
        ),
        LightScenePresetSpec(
            id: "late", label: "Late", brightnessPct: 30, kelvin: 2400,
            rgb: [214, 140, 118], gradientHexes: [0xBE8275, 0x8C6371, 0x5D4D64], dotHex: 0xC49279
        ),
        LightScenePresetSpec(
            id: "night", label: "Night", brightnessPct: 10, kelvin: 2200,
            rgb: [182, 116, 80], gradientHexes: [0x344460, 0x5C637B, 0x8E7466], dotHex: 0x8795B0
        ),
    ]

    public static func lightAverageBrightnessPct(_ lights: [Entity]) -> Int {
        let onLights = lights.filter(\.isOn)
        guard !onLights.isEmpty else { return 0 }
        let dimmableOn = onLights.filter { lightSupportsBrightness($0) }
        guard !dimmableOn.isEmpty else { return 100 }
        let avg = Double(dimmableOn.map { lightBrightnessPct($0) }.reduce(0, +)) / Double(dimmableOn.count)
        return min(max(Int(avg.rounded()), 1), 100)
    }

    public static func formatLightSince(
        _ lights: [Entity],
        now: Date = Date(),
        timeZone: TimeZone = .current
    ) -> String? {
        let latest = lights
            .filter { $0.isOn && $0.lastChanged > 1_000_000_000.0 }
            .map(\.lastChanged)
            .max()
        guard let latest else { return nil }
        let changedDate = Date(timeIntervalSince1970: latest)
        var cal = Calendar.current
        cal.timeZone = timeZone

        let ageHours = max(0.0, now.timeIntervalSince(changedDate) / 3600.0)
        if cal.isDate(changedDate, inSameDayAs: now) || ageHours < 18.0 {
            return "since \(DomainFormatterCache.shared.formatHm(changedDate, timeZone: timeZone))"
        }
        if let yesterday = cal.date(byAdding: .day, value: -1, to: now),
           cal.isDate(changedDate, inSameDayAs: yesterday) {
            return "since yesterday \(DomainFormatterCache.shared.formatHm(changedDate, timeZone: timeZone))"
        }
        return "since \(DomainFormatterCache.shared.formatDayHm(changedDate, timeZone: timeZone))"
    }

    public static func lightRGB(_ e: Entity) -> [Int]? {
        guard case .array(let arr) = e.attrs["rgb_color"], arr.count >= 3,
              let r = arr[0].intValue, let g = arr[1].intValue, let b = arr[2].intValue else {
            return nil
        }
        return [min(max(r, 0), 255), min(max(g, 0), 255), min(max(b, 0), 255)]
    }

    public static func lightGroupBrightnessTargets(_ lights: [Entity]) -> [Entity] {
        let avail = lights.filter(\.available)
        let onDim = avail.filter { $0.isOn && lightSupportsBrightness($0) }
        if !onDim.isEmpty { return onDim }
        let allDim = avail.filter { lightSupportsBrightness($0) }
        if !allDim.isEmpty { return allDim }
        let onAny = avail.filter(\.isOn)
        return onAny.isEmpty ? avail : onAny
    }

    public static func lightGroupPresetTargets(_ lights: [Entity], preferLitOnly: Bool) -> [Entity] {
        let avail = lights.filter(\.available)
        if preferLitOnly {
            let lit = avail.filter(\.isOn)
            if !lit.isEmpty { return lit }
        }
        return avail
    }

    public static func matchLightScenePreset(
        _ lights: [Entity],
        presets: [LightScenePresetSpec] = lightScenePresets
    ) -> String? {
        let onLights = lights.filter(\.isOn)
        guard !onLights.isEmpty else { return nil }
        let dimOn = onLights.filter { lightSupportsBrightness($0) }
        guard !dimOn.isEmpty else { return nil }
        let avgBri = Double(dimOn.map { lightBrightnessPct($0) }.reduce(0, +)) / Double(dimOn.count)
        let kVals = onLights.compactMap { $0.int("color_temp_kelvin") }
        let avgK: Double? = kVals.isEmpty ? nil : Double(kVals.reduce(0, +)) / Double(kVals.count)

        var bestId: String?
        var bestScore = Double.greatestFiniteMagnitude
        for p in presets {
            let briDiff = abs(avgBri - Double(p.brightnessPct))
            if briDiff > 12.0 { continue }
            let kDiff = avgK.map { abs($0 - Double(p.kelvin)) }
            if let kDiff, kDiff > 750.0 { continue }
            let score = briDiff + (kDiff ?? 0.0) / 180.0
            if score < bestScore {
                bestScore = score
                bestId = p.id
            }
        }
        return bestId
    }

    public static func lightPresetPayload(for light: Entity, preset: LightScenePresetSpec) -> JSONObject? {
        guard light.available else { return nil }
        let hasK = lightSupportsColorTemp(light)
        let hasC = lightSupportsRGB(light)
        let dim = lightSupportsBrightness(light)
        if !dim && !hasK && !hasC {
            return preset.brightnessPct >= 50 ? [:] : nil
        }
        var payload: JSONObject = ["brightness_pct": .int(Int64(preset.brightnessPct))]
        if hasK {
            let minK = light.int("min_color_temp_kelvin") ?? 2200
            let maxK = max(light.int("max_color_temp_kelvin") ?? 6500, minK)
            payload["color_temp_kelvin"] = .int(Int64(min(max(preset.kelvin, minK), maxK)))
        } else if hasC {
            payload["rgb_color"] = .array(preset.rgb.map { .int(Int64($0)) })
        }
        return payload
    }

    public static func greetingForHour(_ hour: Int) -> String {
        switch hour {
        case 5..<12: return "Good morning"
        case 12..<17: return "Good afternoon"
        case 17..<22: return "Good evening"
        default: return "Good night"
        }
    }

    public static func weatherLabel(_ state: String) -> String {
        switch state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "", "unknown", "unavailable", "none", "null": return "—"
        case "clear-night": return "Clear"
        case "cloudy": return "Cloudy"
        case "fog": return "Foggy"
        case "hail": return "Hail"
        case "lightning": return "Thunderstorm"
        case "lightning-rainy": return "Thunderstorms"
        case "partlycloudy": return "Partly Cloudy"
        case "pouring": return "Pouring Rain"
        case "rainy": return "Rainy"
        case "snowy": return "Snowy"
        case "snowy-rainy": return "Snow & Rain"
        case "sunny": return "Sunny"
        case "windy", "windy-variant": return "Windy"
        case "exceptional": return "Severe Weather"
        default: return state.replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()
        }
    }

    public static func weatherSymbol(_ state: String?) -> String {
        switch (state ?? "").lowercased() {
        case "sunny": return "sun.max.fill"
        case "clear-night": return "moon.stars.fill"
        case "partlycloudy": return "cloud.sun.fill"
        case "cloudy": return "cloud.fill"
        case "fog": return "cloud.fog.fill"
        case "rainy": return "cloud.rain.fill"
        case "pouring": return "cloud.heavyrain.fill"
        case "lightning": return "cloud.bolt.fill"
        case "lightning-rainy": return "cloud.bolt.rain.fill"
        case "snowy", "snowy-rainy": return "cloud.snow.fill"
        case "hail": return "cloud.hail.fill"
        case "windy", "windy-variant": return "wind"
        case "exceptional": return "exclamationmark.triangle.fill"
        default: return "cloud.sun.fill"
        }
    }

    public struct ApplianceCycle: Equatable, Identifiable, Sendable {
        public var id: String
        public var symbol: String
        public var name: String
        public var status: String
        public var isWarmAccent: Bool

        public init(id: String, symbol: String, name: String, status: String, isWarmAccent: Bool = false) {
            self.id = id
            self.symbol = symbol
            self.name = name
            self.status = status
            self.isWarmAccent = isWarmAccent
        }
    }

    private static let idleAppliancePhases: Set<String> = [
        "", "unknown", "unavailable", "not_running", "not running", "no_program", "no program",
        "off", "idle", "ready", "inactive", "finished", "done", "complete", "completed",
    ]

    public static func formatRemainingMinutes(_ mins: Int64) -> String {
        if mins <= 0 { return "Almost done" }
        if mins < 60 { return "\(mins)m left" }
        return "\(mins / 60)h \(mins % 60)m"
    }

    public static func coverRequiresHoldToOpen(_ cover: Entity) -> Bool {
        let dc = cover.str("device_class")?.lowercased() ?? ""
        if ["garage", "gate", "door"].contains(dc) { return true }
        let text = "\(cover.id.lowercased()) \(cover.name.lowercased())"
        return ["garage", "gate", "door", "entry", "driveway", "roller"].contains { text.contains($0) }
    }

    public static func activeApplianceCycles(
        config: AppConfig,
        entities: [String: Entity],
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) -> [ApplianceCycle] {
        let ec = config.entities
        func ent(_ id: String) -> Entity? { id.nilIfBlank.flatMap { entities[$0] } }
        var out: [ApplianceCycle] = []

        // Washing machine
        let wPower = ent(ec.washerSwitch)?.isOn == true
        let wWatts = ent(ec.washerPower).flatMap { Double($0.state) } ?? 0.0
        let wPhaseRaw = ent(ec.washerPhase)?.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let wPhase = idleAppliancePhases.contains(wPhaseRaw) ? nil : wPhaseRaw.replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()
        let wRem = ent(ec.washerRemaining).flatMap { Double($0.state) }.map { Int64($0) }
        if (wPower && (wPhase != nil || (wRem ?? 0) > 0)) || wWatts >= 15.0 {
            let status: String
            if let wRem, wRem > 0 { status = formatRemainingMinutes(wRem) }
            else if let wPhase { status = wPhase }
            else if wWatts >= 15.0 { status = "\(Int(wWatts.rounded())) W" }
            else { status = "Running" }
            out.append(ApplianceCycle(id: "appliance_washer", symbol: "washer.fill", name: "WASHER", status: status))
        }

        // Dryer
        let dBool = ent(ec.dryerRunning)?.isOn == true
        let dWatts = ent(ec.dryerPower).flatMap { Double($0.state) } ?? 0.0
        if dBool || dWatts >= 15.0 {
            let status = dWatts >= 15.0 ? "\(Int(dWatts.rounded())) W" : "Running"
            out.append(ApplianceCycle(id: "appliance_dryer", symbol: "dryer.fill", name: "DRYER", status: status, isWarmAccent: true))
        }

        // Dishwasher
        let dwOp = ent(ec.dishwasherState)?.state.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        let dwWatts = ent(ec.dishwasherPower).flatMap { Double($0.state) } ?? 0.0
        let dwRem: String? = {
            guard let raw = ent(ec.dishwasherFinishTime)?.state.nilIfBlank,
                  raw != "unknown", raw != "unavailable",
                  let date = DomainFormatterCache.shared.parseISO8601(raw) else { return nil }
            let diffMs = Int64(date.timeIntervalSince1970 * 1000) - nowMs
            return formatRemainingMinutes(max(0, diffMs / 60_000))
        }()
        if ["run", "running", "delayed_start", "pause", "paused"].contains(dwOp) || dwWatts >= 15.0 {
            let status: String
            if dwOp == "paused" || dwOp == "pause" { status = "Paused" }
            else if let dwRem { status = dwRem }
            else if dwWatts >= 15.0 { status = "\(Int(dwWatts.rounded())) W" }
            else { status = "Running" }
            out.append(ApplianceCycle(id: "appliance_dishwasher", symbol: "dishwasher.fill", name: "DISHWASHER", status: status))
        }

        return out
    }
}

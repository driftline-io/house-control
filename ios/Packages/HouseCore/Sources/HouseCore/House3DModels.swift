import Foundation
#if canImport(CryptoKit)
import CryptoKit
#endif

// MARK: - Optional Model Manifest

public struct ModelCamera: Codable, Equatable, Hashable, Sendable {
    public var azimuth: Double
    public var elevation: Double

    public init(azimuth: Double = 0.0, elevation: Double = 35.0) {
        self.azimuth = azimuth
        self.elevation = elevation
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        azimuth = try c.decodeIfPresent(Double.self, forKey: .azimuth) ?? 0.0
        elevation = try c.decodeIfPresent(Double.self, forKey: .elevation) ?? 35.0
    }
}

public struct ModelBounds: Codable, Equatable, Hashable, Sendable {
    public var minX: Double
    public var minZ: Double
    public var maxX: Double
    public var maxZ: Double

    public var centerX: Double { (minX + maxX) * 0.5 }
    public var centerZ: Double { (minZ + maxZ) * 0.5 }
    public var width: Double { max(0.5, maxX - minX) }
    public var depth: Double { max(0.5, maxZ - minZ) }
    public var diagonal: Double { hypot(width, depth) }

    public init(minX: Double = 0.0, minZ: Double = 0.0, maxX: Double = 10.0, maxZ: Double = 10.0) {
        self.minX = minX
        self.minZ = minZ
        self.maxX = maxX
        self.maxZ = maxZ
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        minX = try c.decodeIfPresent(Double.self, forKey: .minX) ?? 0.0
        minZ = try c.decodeIfPresent(Double.self, forKey: .minZ) ?? 0.0
        maxX = try c.decodeIfPresent(Double.self, forKey: .maxX) ?? 10.0
        maxZ = try c.decodeIfPresent(Double.self, forKey: .maxZ) ?? 10.0
    }
}

public struct ModelLevel: Codable, Equatable, Hashable, Identifiable, Sendable {
    public var index: Int
    public var id: String
    public var height: Double
    public var camera: ModelCamera
    public var bounds: ModelBounds

    public var displayName: String {
        id.replacingOccurrences(of: "_", with: " ").capitalizingFirstLetter()
    }

    public init(
        index: Int,
        id: String,
        height: Double = 3.0,
        camera: ModelCamera = ModelCamera(),
        bounds: ModelBounds = ModelBounds()
    ) {
        self.index = index
        self.id = id
        self.height = height
        self.camera = camera
        self.bounds = bounds
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        index = try c.decode(Int.self, forKey: .index)
        id = try c.decode(String.self, forKey: .id)
        height = try c.decodeIfPresent(Double.self, forKey: .height) ?? 3.0
        camera = try c.decodeIfPresent(ModelCamera.self, forKey: .camera) ?? ModelCamera()
        bounds = try c.decodeIfPresent(ModelBounds.self, forKey: .bounds) ?? ModelBounds()
    }
}

public struct ModelFileRef: Codable, Equatable, Hashable, Sendable {
    public var name: String
    public var sha256: String
    public var bytes: Int64

    public init(name: String, sha256: String, bytes: Int64) {
        self.name = name
        self.sha256 = sha256
        self.bytes = bytes
    }
}

public struct ModelManifest: Codable, Equatable, Sendable {
    public var rev: String
    public var at: String
    public var levels: [ModelLevel]
    public var files: [ModelFileRef]

    public init(rev: String, at: String = "", levels: [ModelLevel] = [], files: [ModelFileRef] = []) {
        self.rev = rev
        self.at = at
        self.levels = levels
        self.files = files
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        rev = try c.decode(String.self, forKey: .rev)
        at = try c.decodeIfPresent(String.self, forKey: .at) ?? ""
        levels = try c.decodeIfPresent([ModelLevel].self, forKey: .levels) ?? []
        files = try c.decodeIfPresent([ModelFileRef].self, forKey: .files) ?? []
    }
}

// MARK: - Home Plan (house-control `/api/boot`)

public struct PlanRect: Equatable, Hashable, Sendable {
    public var x: Double
    public var z: Double
    public var width: Double
    public var depth: Double

    public var centerX: Double { x + width * 0.5 }
    public var centerZ: Double { z + depth * 0.5 }

    public init(x: Double, z: Double, width: Double, depth: Double) {
        self.x = x
        self.z = z
        self.width = width
        self.depth = depth
    }

    public func contains(x px: Double, z pz: Double) -> Bool {
        px >= x && px <= x + width && pz >= z && pz <= z + depth
    }
}

public struct PlanRoom: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var outdoor: Bool
    public var rect: PlanRect?
    public var level: String?

    public init(id: String, name: String, outdoor: Bool = false, rect: PlanRect? = nil, level: String? = nil) {
        self.id = id
        self.name = name
        self.outdoor = outdoor
        self.rect = rect
        self.level = level
    }
}

public struct PlanLamp: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var room: String
    public var entity: String?
    public var kelvin: Double?
    public var wled: String?

    public init(id: String, name: String, room: String, entity: String?, kelvin: Double? = nil, wled: String? = nil) {
        self.id = id
        self.name = name
        self.room = room
        self.entity = entity
        self.kelvin = kelvin
        self.wled = wled
    }
}

public struct PlanDevice: Equatable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var room: String
    public var entity: String?

    public init(id: String, name: String, room: String, entity: String?) {
        self.id = id
        self.name = name
        self.room = room
        self.entity = entity
    }
}

public struct HousePlace: Equatable, Hashable, Sendable {
    public var lat: Double
    public var lon: Double
    public var north: Double

    public init(lat: Double, lon: Double, north: Double = 0.0) {
        self.lat = lat
        self.lon = lon
        self.north = north
    }
}

public struct HomePlan: Equatable, Sendable {
    public var name: String
    public var rooms: [PlanRoom]
    public var lamps: [PlanLamp]
    public var acs: [PlanDevice]
    public var covers: [PlanDevice]
    public var appliances: [PlanDevice]
    public var doors: [PlanDevice]
    public var place: HousePlace?
    public var roomOrder: [String]

    public init(
        name: String,
        rooms: [PlanRoom] = [],
        lamps: [PlanLamp] = [],
        acs: [PlanDevice] = [],
        covers: [PlanDevice] = [],
        appliances: [PlanDevice] = [],
        doors: [PlanDevice] = [],
        place: HousePlace? = nil,
        roomOrder: [String] = []
    ) {
        self.name = name
        self.rooms = rooms
        self.lamps = lamps
        self.acs = acs
        self.covers = covers
        self.appliances = appliances
        self.doors = doors
        self.place = place
        self.roomOrder = roomOrder
    }

    public func room(id: String) -> PlanRoom? {
        rooms.first { $0.id == id }
    }

    /// Maps every linked Home Assistant entity_id in the plan to its PlanRoom id.
    public func entityRoomMap() -> [String: String] {
        var map: [String: String] = [:]
        for l in lamps where !l.room.isEmpty {
            if let e = l.entity, !e.isEmpty { map[e] = l.room }
            if let w = l.wled, !w.isEmpty { map[w] = l.room }
        }
        for d in acs + covers + appliances + doors where !d.room.isEmpty {
            if let e = d.entity, !e.isEmpty { map[e] = d.room }
        }
        return map
    }

    public func roomAt(x: Double, z: Double, levelId: String?) -> PlanRoom? {
        let onLevel = rooms.filter { $0.rect != nil && (levelId == nil || $0.level == levelId) }
        let candidates = onLevel.isEmpty ? rooms.filter { $0.rect != nil } : onLevel
        return candidates.first { $0.rect?.contains(x: x, z: z) == true }
    }

    public static func parse(bootJSON: String) throws -> HomePlan {
        guard let boot = try JSONValue.parse(bootJSON).objectValue,
              let raw = boot.obj("raw") else {
            throw NSError(domain: "HomePlan", code: 1, userInfo: [NSLocalizedDescriptionKey: "Invalid /api/boot payload"])
        }

        let rooms: [PlanRoom] = (raw.arr("rooms") ?? []).compactMap { el in
            guard let o = el.objectValue, let id = o.str("id") else { return nil }
            let rect: PlanRect? = {
                guard let arr = o.arr("rect"), arr.count == 4 else { return nil }
                let vals = arr.compactMap(\.doubleValue)
                guard vals.count == 4 else { return nil }
                return PlanRect(x: vals[0], z: vals[1], width: vals[2], depth: vals[3])
            }()
            let outdoor = o["outdoor"]?.boolValue ?? (o.str("outdoor") == "true")
            return PlanRoom(
                id: id,
                name: o.str("name") ?? id,
                outdoor: outdoor,
                rect: rect,
                level: o.str("level")
            )
        }

        func findNearestRoom(x: Double, z: Double, level: String?) -> String {
            let scoped = rooms.filter { $0.rect != nil && (level == nil || $0.level == level) }
            let pool = scoped.isEmpty ? rooms.filter { $0.rect != nil } : scoped
            if let exact = pool.first(where: { $0.rect?.contains(x: x, z: z) == true }) {
                return exact.id
            }
            return pool.min { lhs, rhs in
                guard let lr = lhs.rect, let rr = rhs.rect else { return false }
                let ld = pow(x - lr.centerX, 2) + pow(z - lr.centerZ, 2)
                let rd = pow(x - rr.centerX, 2) + pow(z - rr.centerZ, 2)
                return ld < rd
            }?.id ?? ""
        }

        let lamps: [PlanLamp] = (raw.arr("lights") ?? []).compactMap { el in
            guard let o = el.objectValue, let id = o.str("id") else { return nil }
            let link = o.obj("link")
            let wled = o.obj("wled")
            let linkId = (link?.str("service") == "homeassistant") ? link?.str("id") : nil
            let wledId = (wled?.str("service") == "homeassistant") ? wled?.str("id") : nil
            return PlanLamp(
                id: id,
                name: o.str("name") ?? "",
                room: o.str("room") ?? "",
                entity: linkId ?? wledId,
                kelvin: o.double("kelvin"),
                wled: wledId
            )
        }

        func parseDevices(key: String) -> [PlanDevice] {
            (raw.arr(key) ?? []).compactMap { el in
                guard let o = el.objectValue else { return nil }
                let link = o.obj("link")
                let ent = o.str("entity") ?? ((link?.str("service") == "homeassistant") ? link?.str("id") : nil)
                return PlanDevice(
                    id: o.str("id") ?? "",
                    name: o.str("name") ?? "",
                    room: o.str("room") ?? "",
                    entity: ent
                )
            }
        }

        let appliances: [PlanDevice] = (raw.arr("furniture") ?? []).compactMap { el in
            guard let o = el.objectValue else { return nil }
            let link = o.obj("link")
            guard let ent = o.str("entity") ?? ((link?.str("service") == "homeassistant") ? link?.str("id") : nil) else {
                return nil
            }
            let pos = o.arr("pos")?.compactMap(\.doubleValue) ?? []
            let rm = o.str("room")?.nilIfBlank ?? (pos.count >= 2 ? findNearestRoom(x: pos[0], z: pos[1], level: o.str("level")) : "")
            return PlanDevice(id: o.str("id") ?? "", name: o.str("name") ?? "", room: rm, entity: ent)
        }

        let doors: [PlanDevice] = (raw.arr("openings") ?? []).compactMap { el in
            guard let o = el.objectValue else { return nil }
            let link = o.obj("link")
            guard let ent = o.str("entity") ?? o.str("sensor") ?? ((link?.str("service") == "homeassistant") ? link?.str("id") : nil) else {
                return nil
            }
            let from = o.arr("from")?.compactMap(\.doubleValue) ?? []
            let to = o.arr("to")?.compactMap(\.doubleValue) ?? []
            let rm = o.str("room")?.nilIfBlank ?? (from.count >= 2 && to.count >= 2
                ? findNearestRoom(x: (from[0] + to[0]) * 0.5, z: (from[1] + to[1]) * 0.5, level: o.str("level"))
                : "")
            return PlanDevice(id: o.str("id") ?? "", name: o.str("name") ?? "", room: rm, entity: ent)
        }

        let place: HousePlace? = raw.obj("location").flatMap { loc in
            guard let lat = loc.double("lat"), let lon = loc.double("lon") else { return nil }
            return HousePlace(lat: lat, lon: lon, north: loc.double("north") ?? 0.0)
        }

        let roomOrder = boot.arr("roomOrder")?.compactMap(\.stringValue) ?? []
        return HomePlan(
            name: raw.str("name") ?? "Home",
            rooms: rooms,
            lamps: lamps,
            acs: parseDevices(key: "acs"),
            covers: parseDevices(key: "covers"),
            appliances: appliances,
            doors: doors,
            place: place,
            roomOrder: roomOrder
        )
    }
}

// MARK: - Floorplan View Modes & Lenses

public enum HouseViewMode: String, CaseIterable, Identifiable, Sendable {
    case cut = "Cut"
    case solid = "Solid"
    case roof = "Roof"

    public var id: String { rawValue }
}

public enum HouseLens: String, CaseIterable, Identifiable, Sendable {
    case lights = "Lights"
    case comfort = "Comfort"
    case activity = "Activity"
    case energy = "Energy"

    public var id: String { rawValue }
}

// MARK: - 3D Outdoor Weather Look (Matches house-control `weather.ts` + Android `HouseWeather.kt`)

public struct WeatherLook: Equatable, Hashable, Sendable {
    public var cloud: Double
    public var rain: Double
    public var snow: Double
    public var fog: Double
    public var storm: Bool
    public var windKmh: Double
    public var condition: String
    public var label: String
    public var symbolName: String

    public var isPrecipitating: Bool { rain > 0.02 || snow > 0.02 || storm }

    public init(
        cloud: Double = 0.0,
        rain: Double = 0.0,
        snow: Double = 0.0,
        fog: Double = 0.0,
        storm: Bool = false,
        windKmh: Double = 0.0,
        condition: String = "sunny",
        label: String = "Clear",
        symbolName: String = "sun.max.fill"
    ) {
        self.cloud = cloud
        self.rain = rain
        self.snow = snow
        self.fog = fog
        self.storm = storm
        self.windKmh = windKmh
        self.condition = condition
        self.label = label
        self.symbolName = symbolName
    }

    public static let clear = WeatherLook()

    public static let presets: [(key: String, label: String)] = [
        ("sunny", "Clear"),
        ("cloudy", "Cloudy"),
        ("rainy", "Rain"),
        ("pouring", "Heavy"),
        ("lightning-rainy", "Storm"),
        ("fog", "Fog"),
    ]

    public static func look(for condition: String?, cloudCoveragePct: Double? = nil, windKmh: Double? = nil) -> WeatherLook {
        let norm = (condition ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .replacingOccurrences(of: " ", with: "_")
            .replacingOccurrences(of: "-", with: "_")

        var base: WeatherLook
        if norm.isEmpty || norm == "unknown" || norm == "unavailable" {
            base = .clear
        } else if norm == "clear_night" || norm == "clear" {
            base = WeatherLook(cloud: 0, condition: "clear-night", label: "Clear", symbolName: "moon.stars.fill")
        } else if norm == "sunny" || norm == "mostly_sunny" {
            base = WeatherLook(cloud: norm == "mostly_sunny" ? 0.2 : 0, condition: "sunny", label: "Sunny", symbolName: "sun.max.fill")
        } else if norm == "partlycloudy" || norm == "partly_cloudy" {
            base = WeatherLook(cloud: 0.42, condition: "partlycloudy", label: "Partly cloudy", symbolName: "cloud.sun.fill")
        } else if norm == "cloudy" || norm == "mostly_cloudy" || norm == "overcast" {
            base = WeatherLook(cloud: norm == "overcast" ? 0.92 : 0.78, condition: "cloudy", label: "Cloudy", symbolName: "cloud.fill")
        } else if norm == "fog" || norm == "mist" || norm == "haze" || norm == "foggy" {
            base = WeatherLook(cloud: 0.80, fog: 1.0, condition: "fog", label: "Fog", symbolName: "cloud.fog.fill")
        } else if norm == "windy" || norm == "wind" || norm == "windy_variant" {
            base = WeatherLook(cloud: norm == "windy_variant" ? 0.6 : 0.3, windKmh: 28, condition: "windy", label: "Windy", symbolName: "wind")
        } else if norm == "lightning_rainy" || norm.contains("thunder") || norm.contains("storm") {
            base = WeatherLook(cloud: 1.0, rain: 1.0, storm: true, windKmh: 26, condition: "lightning-rainy", label: "Storm", symbolName: "cloud.bolt.rain.fill")
        } else if norm == "lightning" {
            base = WeatherLook(cloud: 0.95, storm: true, condition: "lightning", label: "Lightning", symbolName: "cloud.bolt.fill")
        } else if norm == "pouring" || norm.contains("heavy_rain") || norm.contains("heavy_shower") || norm.contains("downpour") {
            base = WeatherLook(cloud: 1.0, rain: 1.0, windKmh: 18, condition: "pouring", label: "Heavy rain", symbolName: "cloud.heavyrain.fill")
        } else if norm.contains("hail") {
            base = WeatherLook(cloud: 0.95, rain: 0.85, storm: true, condition: "hail", label: "Hail", symbolName: "cloud.hail.fill")
        } else if norm == "snowy_rainy" || norm.contains("sleet") {
            base = WeatherLook(cloud: 0.90, rain: 0.45, snow: 0.60, condition: "snowy-rainy", label: "Sleet", symbolName: "cloud.sleet.fill")
        } else if norm == "snowy" || norm.contains("snow") {
            base = WeatherLook(cloud: 0.85, snow: 1.0, condition: "snowy", label: "Snow", symbolName: "cloud.snow.fill")
        } else if norm == "rainy" || norm.contains("rain") || norm.contains("shower") || norm.contains("drizzle") {
            let light = norm.contains("light") || norm.contains("drizzle")
            base = WeatherLook(
                cloud: 0.85,
                rain: light ? 0.42 : 0.68,
                windKmh: 10,
                condition: "rainy",
                label: light ? "Light rain" : "Rain",
                symbolName: light ? "cloud.drizzle.fill" : "cloud.rain.fill"
            )
        } else {
            base = .clear
        }

        if let cloudCoveragePct {
            let measured = min(max(cloudCoveragePct / 100.0, 0.0), 1.0)
            if base.rain > 0 || base.snow > 0 || base.fog > 0 || base.storm {
                base.cloud = max(base.cloud, measured)
            } else {
                base.cloud = measured
            }
        }
        if let windKmh {
            base.windKmh = min(max(windKmh, 0.0), 120.0)
        }
        return base
    }

    public static func resolve(config: AppConfig, entities: [String: Entity]) -> WeatherLook {
        let weatherEnt = EntityResolver.weather(config: config, entities: entities)
        let cond = EntityResolver.currentWeatherCondition(config: config, entities: entities)
        let cloudPct = weatherEnt?.double("cloud_coverage")
            ?? entities["sensor.bom_weather_cloud_cover"].flatMap { $0.available ? Double($0.state) : nil }
        let rawWind = weatherEnt?.double("wind_speed")
            ?? entities["sensor.bom_weather_wind_speed_kilometre"].flatMap { $0.available ? Double($0.state) : nil }
            ?? entities["sensor.bom_weather_wind_speed"].flatMap { $0.available ? Double($0.state) : nil }
        let unit = (weatherEnt?.str("wind_speed_unit") ?? "").lowercased()
        let windKmh: Double? = rawWind.map { w in
            switch unit {
            case "m/s": return w * 3.6
            case "mph": return w * 1.60934
            case "kn", "kt": return w * 1.852
            default: return w
            }
        }

        var res = look(for: cond, cloudCoveragePct: cloudPct, windKmh: windKmh)
        if isOutdoorRainSensorActive(entities: entities), res.rain < 0.60 {
            res.cloud = max(res.cloud, 0.85)
            res.rain = max(res.rain, 0.65)
            res.condition = res.storm ? "lightning-rainy" : "rainy"
            res.label = res.storm ? "Storm" : "Rain"
            res.symbolName = res.storm ? "cloud.bolt.rain.fill" : "cloud.rain.fill"
        }
        return res
    }

    private static func isOutdoorRainSensorActive(entities: [String: Entity]) -> Bool {
        if let bom = entities["binary_sensor.bom_weather_raining"], bom.available, bom.isOn {
            return true
        }
        return entities.values.contains { e in
            guard e.domain == "binary_sensor", e.available, e.isOn else { return false }
            let tokens = tokenize("\(e.id) \(e.name)")
            let hasRain = tokens.contains("raining")
                || (tokens.contains("rain") && (tokens.contains("weather") || tokens.contains("bom") || tokens.contains("outdoor") || tokens.contains("sensor")))
            return hasRain && !tokens.contains("drain")
        }
    }

    private static func tokenize(_ text: String) -> Set<String> {
        var out: Set<String> = []
        var cur = ""
        for scalar in text.lowercased().unicodeScalars {
            if CharacterSet.alphanumerics.contains(scalar) {
                cur.unicodeScalars.append(scalar)
            } else if !cur.isEmpty {
                out.insert(cur)
                cur.removeAll(keepingCapacity: true)
            }
        }
        if !cur.isEmpty { out.insert(cur) }
        return out
    }
}

// MARK: - NOAA Solar Math (Matches Android `Sun.kt`)

public struct SunPosition: Equatable, Sendable {
    public var azimuth: Double
    public var elevation: Double

    public init(azimuth: Double, elevation: Double) {
        self.azimuth = azimuth
        self.elevation = elevation
    }
}

public enum SunMath {
    private static let rad = Double.pi / 180.0

    public static func position(epochMs: Int64, lat: Double, lon: Double) -> SunPosition {
        let julian = Double(epochMs) / 86_400_000.0 + 2_440_587.5
        let t = (julian - 2_451_545.0) / 36_525.0
        let meanLong = (280.46646 + t * (36000.76983 + t * 0.0003032)).truncatingRemainder(dividingBy: 360.0)
        let meanAnomaly = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        let ecc = 0.016708634 - t * (0.000042037 + 0.0000001267 * t)
        let centre = sin(meanAnomaly * rad) * (1.914602 - t * (0.004817 + 0.000014 * t))
            + sin(2.0 * meanAnomaly * rad) * (0.019993 - 0.000101 * t)
            + sin(3.0 * meanAnomaly * rad) * 0.000289
        let omega = 125.04 - 1934.136 * t
        let apparent = meanLong + centre - 0.00569 - 0.00478 * sin(omega * rad)
        let obliquity = 23.0 + (26.0 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60.0) / 60.0 + 0.00256 * cos(omega * rad)
        let decl = asin(sin(obliquity * rad) * sin(apparent * rad))
        let yHalf = tan(obliquity * rad / 2.0)
        let y = yHalf * yHalf
        let eot = (4.0 / rad) * (
            y * sin(2.0 * meanLong * rad)
            - 2.0 * ecc * sin(meanAnomaly * rad)
            + 4.0 * ecc * y * sin(meanAnomaly * rad) * cos(2.0 * meanLong * rad)
            - 0.5 * y * y * sin(4.0 * meanLong * rad)
            - 1.25 * ecc * ecc * sin(2.0 * meanAnomaly * rad)
        )
        let utcMin = ((Double(epochMs) / 60_000.0).truncatingRemainder(dividingBy: 1440.0) + 1440.0).truncatingRemainder(dividingBy: 1440.0)
        let solar = ((utcMin + eot + 4.0 * lon).truncatingRemainder(dividingBy: 1440.0) + 1440.0).truncatingRemainder(dividingBy: 1440.0)
        let hourAngle = solar / 4.0 - 180.0
        let la = lat * rad
        let cosZ = min(max(sin(la) * sin(decl) + cos(la) * cos(decl) * cos(hourAngle * rad), -1.0), 1.0)
        let zenith = acos(cosZ)
        let elevation = 90.0 - zenith / rad
        var az = 0.0
        if sin(zenith) > 1e-6 && cos(la) > 1e-6 {
            let num = (sin(la) * cosZ - sin(decl)) / (cos(la) * sin(zenith))
            let off = acos(min(max(num, -1.0), 1.0)) / rad
            az = hourAngle > 0
                ? (off + 180.0).truncatingRemainder(dividingBy: 360.0)
                : (540.0 - off).truncatingRemainder(dividingBy: 360.0)
        }
        return SunPosition(azimuth: az, elevation: elevation)
    }

    public static func vector(pos: SunPosition, north: Double) -> (x: Double, y: Double, z: Double) {
        let n = north * rad
        let az = pos.azimuth * rad
        let el = pos.elevation * rad
        let flat = cos(el)
        return (
            x: (sin(n) * cos(az) + cos(n) * sin(az)) * flat,
            y: sin(el),
            z: (-cos(n) * cos(az) + sin(n) * sin(az)) * flat
        )
    }

    public static func smoothstep(_ a: Double, _ b: Double, _ x: Double) -> Double {
        let t = min(max((x - a) / (b - a), 0.0), 1.0)
        return t * t * (3.0 - 2.0 * t)
    }
}

// MARK: - Lamp Color & WLED Effect Math (Matches Android `Lamps.kt`)

public struct LinearRGB: Equatable, Sendable {
    public var r: Float
    public var g: Float
    public var b: Float

    public init(_ r: Float, _ g: Float, _ b: Float) {
        self.r = r
        self.g = g
        self.b = b
    }

    public static let warmWhite = LinearRGB(1.0, 0.45, 0.14)
}

public enum LampColorMath {
    private static let stops: [(Double, LinearRGB)] = [
        (2200.0, LinearRGB(1.000, 0.296, 0.040)),
        (3000.0, LinearRGB(1.000, 0.509, 0.195)),
        (4200.0, LinearRGB(1.000, 0.761, 0.539)),
        (6500.0, LinearRGB(0.738, 0.815, 1.000)),
    ]

    public static func color(for entity: Entity, fallbackKelvin: Double? = nil) -> LinearRGB? {
        let mode = entity.str("color_mode")
        if mode != "color_temp" {
            if let arr = entity.attrs["rgb_color"]?.arrayValue {
                let c = arr.compactMap(\.doubleValue)
                if c.count == 3 {
                    return LinearRGB(lin(c[0] / 255.0), lin(c[1] / 255.0), lin(c[2] / 255.0))
                }
            }
            if let arr = entity.attrs["rgbw_color"]?.arrayValue {
                let c = arr.compactMap(\.doubleValue)
                if c.count >= 4 {
                    let w = c[3] / 255.0
                    return LinearRGB(
                        lin(min(c[0] / 255.0 + w * 0.85, 1.0)),
                        lin(min(c[1] / 255.0 + w * 0.85, 1.0)),
                        lin(min(c[2] / 255.0 + w * 0.85, 1.0))
                    )
                }
            }
            if let arr = entity.attrs["hs_color"]?.arrayValue {
                let hs = arr.compactMap(\.doubleValue)
                if hs.count == 2 {
                    return hslToLinear(
                        h: Float((hs[0] / 360.0).truncatingRemainder(dividingBy: 1.0)),
                        s: Float(min(max(hs[1] / 100.0, 0.0), 1.0)),
                        l: 0.5
                    )
                }
            }
        }
        if let k = entity.double("color_temp_kelvin") {
            return kelvin(k)
        }
        if let mired = entity.double("color_temp"), mired > 0.0 {
            return kelvin(1_000_000.0 / mired)
        }
        if let fallbackKelvin {
            return kelvin(fallbackKelvin)
        }
        return nil
    }

    public static func kelvin(_ k: Double) -> LinearRGB {
        let clamped = min(max(k, 2200.0), 6500.0)
        for i in 0..<(stops.count - 1) {
            let (k0, c0) = stops[i]
            let (k1, c1) = stops[i + 1]
            if clamped <= k1 {
                let t = Float((clamped - k0) / (k1 - k0))
                return LinearRGB(
                    c0.r + (c1.r - c0.r) * t,
                    c0.g + (c1.g - c0.g) * t,
                    c0.b + (c1.b - c0.b) * t
                )
            }
        }
        return stops.last!.1
    }

    public static func effectKind(_ name: String?) -> String? {
        guard let raw = name?.lowercased().trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty, raw != "solid", raw != "none" else { return nil }
        if raw.matchesRegex("police|siren") { return "police" }
        if raw.matchesRegex("aurora|northern") { return "aurora" }
        if raw.matchesRegex("ocean|pacifica|lake|water|ripple") { return "ocean" }
        if raw.matchesRegex("rainbow|colorloop|palette|gradient|spectrum|pride|flow|juggle|colorwaves|blend") { return "rainbow" }
        if raw.matchesRegex("fire|flame|candle|lava|ember") { return "fire" }
        if raw.matchesRegex("blink|strobe|flash|lightning") { return "blink" }
        if raw.matchesRegex("twinkle|sparkle|glitter|firework|pop|confetti|stars|fairy") { return "twinkle" }
        if raw.matchesRegex("chase|running|scan|comet|meteor|runner|dash|sweep|wipe|larson|sinelon|theater|marque|bpm|bounce") { return "chase" }
        return "breathe"
    }

    public static func evalEffect(kind: String, base: LinearRGB, time: Float, phase: Float) -> (rgb: LinearRGB, gain: Float) {
        switch kind {
        case "rainbow":
            let h = ((time * 0.14 + phase * 0.55).truncatingRemainder(dividingBy: 1.0) + 1.0).truncatingRemainder(dividingBy: 1.0)
            return (hslToLinear(h: h, s: 1.0, l: 0.5), 1.0)
        case "fire":
            let h = min(max(0.02 + 0.045 * sin(time * 5.0 + phase * 9.0), 0.0), 0.12)
            let gain = min(max(0.62 + 0.38 * sin(time * 11.0 + phase * 17.0) * sin(time * 7.3 + phase * 5.0), 0.15), 1.0)
            return (hslToLinear(h: h, s: 1.0, l: 0.5), gain)
        case "police":
            let isRed = (Int(floor(Double(time) * 5.0 + Double(phase) * 2.0)) & 1) == 0
            return (isRed ? LinearRGB(1.0, 0.02, 0.01) : LinearRGB(0.02, 0.12, 1.0), 1.0)
        case "aurora":
            let h = 0.38 + 0.24 * (0.5 + 0.5 * sin(time * 0.6 + phase * 4.5))
            let gain = 0.72 + 0.28 * sin(time * 1.4 + phase * 6.0)
            return (hslToLinear(h: h, s: 0.95, l: 0.48), gain)
        case "ocean":
            let h = 0.52 + 0.11 * sin(time * 0.7 + phase * 5.0)
            let gain = 0.75 + 0.25 * sin(time * 1.8 + phase * 7.0)
            return (hslToLinear(h: h, s: 0.95, l: 0.48), gain)
        case "blink":
            return (base, Int(floor(time * 2.5)) % 2 != 0 ? 1.0 : 0.08)
        case "twinkle":
            let v = abs(sin(time * 6.0 + phase * 41.0) * sin(time * 3.7 + phase * 13.0))
            return (base, 0.15 + 0.85 * pow(v, 1.5))
        case "chase":
            return (base, 0.15 + 0.85 * max(0.0, sin(Float(2.0 * Double.pi) * (time * 0.75 - phase))))
        default:
            return (base, 0.28 + 0.72 * (0.5 + 0.5 * sin(Float(2.0 * Double.pi) * time / 3.4)))
        }
    }

    private static func hslToLinear(h: Float, s: Float, l: Float) -> LinearRGB {
        let c = (1.0 - abs(2.0 * l - 1.0)) * s
        let hp = ((h.truncatingRemainder(dividingBy: 1.0) + 1.0).truncatingRemainder(dividingBy: 1.0)) * 6.0
        let x = c * (1.0 - abs(hp.truncatingRemainder(dividingBy: 2.0) - 1.0))
        let m = l - c / 2.0
        let (r, g, b): (Float, Float, Float)
        if hp < 1 { (r, g, b) = (c, x, 0) }
        else if hp < 2 { (r, g, b) = (x, c, 0) }
        else if hp < 3 { (r, g, b) = (0, c, x) }
        else if hp < 4 { (r, g, b) = (0, x, c) }
        else if hp < 5 { (r, g, b) = (x, 0, c) }
        else { (r, g, b) = (c, 0, x) }
        return LinearRGB(lin(Double(r + m)), lin(Double(g + m)), lin(Double(b + m)))
    }

    private static func lin(_ c: Double) -> Float {
        Float(c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4))
    }
}

// MARK: - Inertial Orbit Rig (Matches Android `OrbitRig.kt`)

public struct OrbitRigState: Equatable, Sendable {
    public static let fovDegrees: Double = 24.0
    public static let idleSweepDelaySec: Double = 30.0
    private static let sweepAzSpeed: Double = 0.045
    private static let sweepZoomPeriod: Double = 75.0
    private static let sweepPitchPeriod: Double = 53.0

    public var az: Double = 0.87
    public var el: Double = 0.78
    public var dist: Double = 46.0
    public var targetX: Double = 0.0
    public var targetY: Double = 1.5
    public var targetZ: Double = 0.0

    public var goalAz: Double = 0.87
    public var goalEl: Double = 0.78
    public var goalDist: Double = 46.0
    public var goalTargetX: Double = 0.0
    public var goalTargetY: Double = 1.5
    public var goalTargetZ: Double = 0.0

    public var minDist: Double = 5.0
    public var maxDist: Double = 180.0
    public var minEl: Double = 0.44
    public var panCenterX: Double = 0.0
    public var panCenterZ: Double = 0.0
    public var panRadius: Double = 45.0
    public var homeDist: Double = 46.0
    public var homeTargetY: Double = 1.5

    public var vAz: Double = 0.0
    public var vEl: Double = 0.0
    public var vTx: Double = 0.0
    public var vTz: Double = 0.0
    public var isTouching: Bool = false
    public var driftEnabled: Bool = false
    public var idleSeconds: Double = 0.0
    private var sweepTime: Double = 0.0

    public init() {}

    public func effectiveMinEl(dist d: Double? = nil) -> Double {
        let ref = d ?? goalDist
        if minEl < 0.25 { return minEl }
        let t = min(max((ref / max(homeDist, 1.0) - 0.8) / 1.2, 0.0), 1.0)
        return minEl + (0.62 - minEl) * t
    }

    public func eyePosition() -> (x: Double, y: Double, z: Double) {
        (
            x: targetX + sin(az) * cos(el) * dist,
            y: targetY + sin(el) * dist,
            z: targetZ + cos(az) * cos(el) * dist
        )
    }

    public mutating func set(az: Double, el: Double, dist: Double, tx: Double, ty: Double, tz: Double) {
        self.az = az; self.el = el; self.dist = dist
        self.targetX = tx; self.targetY = ty; self.targetZ = tz
        self.goalAz = az; self.goalEl = el; self.goalDist = dist
        self.goalTargetX = tx; self.goalTargetY = ty; self.goalTargetZ = tz
        self.vAz = 0; self.vEl = 0; self.vTx = 0; self.vTz = 0
        self.idleSeconds = 0
        self.sweepTime = 0
    }

    public mutating func frame(bounds: ModelBounds, camera: ModelCamera, levelY: Double) {
        let azRad = camera.azimuth * .pi / 180.0
        let elRad = min(max(camera.elevation * .pi / 180.0, 0.44), 1.35)
        let diag = max(bounds.diagonal, 12.0)
        let idealDist = diag / (2.0 * tan((Self.fovDegrees * .pi / 180.0) * 0.5)) * 1.15
        self.panCenterX = bounds.centerX
        self.panCenterZ = bounds.centerZ
        self.panRadius = max(diag * 1.3, 35.0)
        self.homeDist = idealDist
        self.homeTargetY = levelY + 1.2
        self.minDist = max(4.0, diag * 0.14)
        self.maxDist = max(140.0, idealDist * 3.0)
        self.minEl = 0.44
        set(az: azRad, el: elRad, dist: idealDist, tx: bounds.centerX, ty: levelY + 1.2, tz: bounds.centerZ)
    }

    public mutating func focus(rect: PlanRect, levelY: Double) {
        let diag = max(hypot(rect.width, rect.depth), 3.0)
        let targetDist = min(max(diag * 2.4, minDist), homeDist * 0.65)
        goalTargetX = rect.centerX
        goalTargetY = levelY + 1.0
        goalTargetZ = rect.centerZ
        goalDist = targetDist
        goalEl = min(max(goalEl, 0.55), 1.15)
        vAz = 0; vEl = 0; vTx = 0; vTz = 0
        idleSeconds = 0
    }

    public mutating func applyOrbitDrag(dx: Double, dy: Double, minViewportSide: Double, dt: Double) {
        idleSeconds = 0
        sweepTime = 0
        let scale = max(minViewportSide, 1.0)
        let dAz = -dx / scale * .pi * 0.95
        let dEl = dy / scale * .pi * 0.72
        goalAz += dAz
        goalEl = min(max(goalEl + dEl, effectiveMinEl(dist: goalDist)), 1.50)
        let safeDt = min(max(dt, 0.006), 0.06)
        let instAz = min(max(dAz / safeDt, -4.2), 4.2)
        let instEl = min(max(dEl / safeDt, -2.8), 2.8)
        vAz = vAz * 0.65 + instAz * 0.35
        vEl = vEl * 0.65 + instEl * 0.35
    }

    public mutating func applyPinch(scaleDelta: Double) {
        guard scaleDelta > 0.05 else { return }
        idleSeconds = 0
        sweepTime = 0
        let ratio = min(max(1.0 / scaleDelta, 0.75), 1.35)
        goalDist = min(max(goalDist * ratio, minDist), maxDist)
        let floorEl = effectiveMinEl(dist: goalDist)
        if goalEl < floorEl { goalEl = floorEl }
    }

    public mutating func applyGroundPan(dx: Double, dy: Double, viewportHeight: Double, dt: Double) {
        idleSeconds = 0
        sweepTime = 0
        let h = max(viewportHeight, 1.0)
        let k = goalDist * 2.0 * tan((Self.fovDegrees * .pi / 180.0) * 0.5) / h
        let sinEl = max(sin(el), 0.45)
        let rx = cos(az); let rz = -sin(az)
        let fx = -sin(az); let fz = -cos(az)
        let prevX = goalTargetX; let prevZ = goalTargetZ
        goalTargetX += (-dx * rx + (dy / sinEl) * fx) * k
        goalTargetZ += (-dx * rz + (dy / sinEl) * fz) * k
        clampTargetToPanRadius()
        let safeDt = min(max(dt, 0.006), 0.06)
        vTx = vTx * 0.65 + min(max((goalTargetX - prevX) / safeDt, -60.0), 60.0) * 0.35
        vTz = vTz * 0.65 + min(max((goalTargetZ - prevZ) / safeDt, -60.0), 60.0) * 0.35
    }

    public mutating func zoomStepTo(worldX: Double, worldZ: Double, factor: Double = 0.55) {
        idleSeconds = 0
        sweepTime = 0
        vAz = 0; vEl = 0; vTx = 0; vTz = 0
        let oldDist = max(goalDist, minDist)
        let newDist = min(max(oldDist * factor, minDist), maxDist)
        let frac = min(max(1.0 - newDist / oldDist, 0.0), 0.85)
        goalDist = newDist
        goalTargetX += (worldX - goalTargetX) * frac
        goalTargetZ += (worldZ - goalTargetZ) * frac
        clampTargetToPanRadius()
    }

    @discardableResult
    public mutating func step(dt: Double) -> Bool {
        let clampedDt = min(max(dt, 0.001), 0.1)
        if !isTouching {
            idleSeconds += clampedDt
            if abs(vAz) >= 2e-3 || abs(vEl) >= 2e-3 {
                goalAz += vAz * clampedDt
                goalEl = min(max(goalEl + vEl * clampedDt, effectiveMinEl(dist: goalDist)), 1.50)
                let decay = exp(-clampedDt * 5.2)
                vAz *= decay; vEl *= decay
            } else {
                vAz = 0; vEl = 0
            }
            if abs(vTx) >= 2e-2 || abs(vTz) >= 2e-2 {
                goalTargetX += vTx * clampedDt
                goalTargetZ += vTz * clampedDt
                clampTargetToPanRadius()
                let decay = exp(-clampedDt * 5.8)
                vTx *= decay; vTz *= decay
            } else {
                vTx = 0; vTz = 0
            }
        } else {
            idleSeconds = 0
        }

        let floorEl = effectiveMinEl(dist: goalDist)
        if goalEl < floorEl { goalEl = floorEl }

        let follow = 1.0 - exp(-clampedDt * (isTouching ? 38.0 : 16.0))
        let dAz = goalAz - az
        let dEl = goalEl - el
        let dDist = goalDist - dist
        let dTx = goalTargetX - targetX
        let dTy = goalTargetY - targetY
        let dTz = goalTargetZ - targetZ
        let settling = abs(dAz) > 1e-4 || abs(dEl) > 1e-4 || abs(dDist) > 1e-3 || abs(dTx) > 1e-3 || abs(dTy) > 1e-3 || abs(dTz) > 1e-3
        if settling {
            az += dAz * follow
            el = min(max(el + dEl * follow, effectiveMinEl(dist: dist)), 1.50)
            dist = min(max(dist + dDist * follow, minDist), maxDist)
            targetX += dTx * follow
            targetY += dTy * follow
            targetZ += dTz * follow
            return true
        }

        if driftEnabled && !isTouching && idleSeconds >= Self.idleSweepDelaySec {
            sweepTime += clampedDt
            az += Self.sweepAzSpeed * clampedDt
            goalAz = az
            let rIn = min(max(homeDist * 0.72, minDist), maxDist)
            let rOut = min(max(homeDist * 1.40, rIn), maxDist)
            let w = (1.0 - cos(2.0 * .pi * sweepTime / Self.sweepZoomPeriod)) * 0.5
            dist = min(max(rIn * pow(rOut / max(rIn, 0.1), w), minDist), maxDist)
            goalDist = dist
            let elLow = max(effectiveMinEl(dist: dist), 0.48)
            let elHigh = 1.02
            el = (elLow + elHigh) * 0.5 + (elHigh - elLow) * 0.5 * sin(2.0 * .pi * sweepTime / Self.sweepPitchPeriod)
            goalEl = el
            return true
        }
        return false
    }

    private mutating func clampTargetToPanRadius() {
        let ox = goalTargetX - panCenterX
        let oz = goalTargetZ - panCenterZ
        let r = hypot(ox, oz)
        if r > panRadius && r > 1e-6 {
            goalTargetX = panCenterX + ox / r * panRadius
            goalTargetZ = panCenterZ + oz / r * panRadius
        }
    }
}

// MARK: - Plan Repository (Disk-Cached)

public actor PlanRepo {
    private let fileURL: URL
    private let http: HAHTTPTransport
    private let auth: HaAuth
    private let endpoints: Endpoints

    public init(
        fileURL: URL,
        http: HAHTTPTransport = URLSessionHTTPTransport(),
        auth: HaAuth,
        endpoints: Endpoints
    ) {
        self.fileURL = fileURL
        self.http = http
        self.auth = auth
        self.endpoints = endpoints
        try? FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
    }

    public func localPlan() -> HomePlan? {
        guard let str = try? String(contentsOf: fileURL, encoding: .utf8) else { return nil }
        return try? HomePlan.parse(bootJSON: str)
    }

    public func refresh() async throws -> HomePlan? {
        guard let base = await endpoints.house() else { return nil }
        let fullUrl = "\(base)/api/boot"
        guard let url = URL(string: fullUrl) else {
            throw HaSocketError.invalidURL(base)
        }
        var headers: [String: String] = [:]
        if await endpoints.isTrustedCompanionOrigin(fullUrl), let tok = try? await auth.token() {
            headers["Authorization"] = "Bearer \(tok)"
        }
        let res = try await http.send(HAHTTPRequest(url: url, method: "GET", headers: headers, timeout: 20))
        guard res.isSuccessful else {
            throw HaSocketError.httpError(res.statusCode, "Failed to load /api/boot")
        }
        guard let text = String(data: res.data, encoding: .utf8) else { return nil }
        let parsed = try HomePlan.parse(bootJSON: text)
        try? text.write(to: fileURL, atomically: true, encoding: .utf8)
        return parsed
    }
}

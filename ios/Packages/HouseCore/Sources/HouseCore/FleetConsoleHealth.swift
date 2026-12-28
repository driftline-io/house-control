import Foundation

public struct FleetConsoleNode: Identifiable, Equatable, Sendable {
    public let slug: String
    public let name: String
    public let screenOn: Bool?
    public let motionOn: Bool?
    public let faceOn: Bool?
    public let batteryPct: Int?
    public let charging: Bool?
    public let batteryTempC: Double?
    public let lux: Int?
    public let available: Bool
    public let primaryEntityId: String

    public var id: String { slug }
}

public enum FleetConsoleHealth {
    private static let trackerSuffixes = [
        "_battery_temperature",
        "_battery",
        "_lux",
        "_screen",
        "_motion",
        "_face",
        "_location",
    ]
    private static let nameSuffixes = [
        " Battery Temperature",
        " Battery",
        " Light Level",
        " Screen",
        " Motion",
        " Face Presence",
        " Location",
    ]

    public static func collectNodes(entities: [String: Entity]) -> [FleetConsoleNode] {
        struct Accum {
            var name: String = ""
            var screenOn: Bool?
            var motionOn: Bool?
            var faceOn: Bool?
            var batteryPct: Int?
            var charging: Bool?
            var batteryTempC: Double?
            var lux: Int?
            var available: Bool = false
            var primaryId: String = ""
        }

        var map: [String: Accum] = [:]
        for e in entities.values {
            guard e.id.hasPrefix("sensor.house_console_") || e.id.hasPrefix("binary_sensor.house_console_") else {
                continue
            }
            let obj = e.id.split(separator: ".", maxSplits: 1).dropFirst().first.map(String.init) ?? ""
            let rawBody = obj.replacingOccurrences(of: "house_console_", with: "")
            guard let matchedSuffix = trackerSuffixes.first(where: { rawBody.hasSuffix($0) }) else { continue }
            let slug = String(rawBody.dropLast(matchedSuffix.count))
            guard !slug.isEmpty else { continue }

            var acc = map[slug] ?? Accum()
            if acc.primaryId.isEmpty || matchedSuffix == "_battery" {
                acc.primaryId = e.id
            }
            if acc.name.isEmpty {
                var cleanName = e.name
                for ns in nameSuffixes where cleanName.hasSuffix(ns) {
                    cleanName = String(cleanName.dropLast(ns.count))
                    break
                }
                acc.name = cleanName.trimmingCharacters(in: .whitespacesAndNewlines)
            }
            if e.available { acc.available = true }

            switch matchedSuffix {
            case "_battery":
                if let pct = Double(e.state) {
                    acc.batteryPct = max(0, min(100, Int(pct.rounded())))
                }
                if let ch = e.attrs.bool("charging") {
                    acc.charging = ch
                }
            case "_battery_temperature":
                acc.batteryTempC = Double(e.state)
            case "_lux":
                if let l = Double(e.state) { acc.lux = Int(l.rounded()) }
            case "_screen":
                acc.screenOn = e.isOn
            case "_motion":
                acc.motionOn = e.isOn
            case "_face":
                acc.faceOn = e.isOn
            default:
                break
            }
            map[slug] = acc
        }

        return map.map { slug, acc in
            let fallbackName = slug.replacingOccurrences(of: "_", with: " ").capitalized
            return FleetConsoleNode(
                slug: slug,
                name: acc.name.isEmpty ? fallbackName : acc.name,
                screenOn: acc.screenOn,
                motionOn: acc.motionOn,
                faceOn: acc.faceOn,
                batteryPct: acc.batteryPct,
                charging: acc.charging,
                batteryTempC: acc.batteryTempC,
                lux: acc.lux,
                available: acc.available,
                primaryEntityId: acc.primaryId
            )
        }
        .sorted { a, b in
            if a.available != b.available { return a.available && !b.available }
            return a.name.localizedCaseInsensitiveCompare(b.name) == .orderedAscending
        }
    }
}

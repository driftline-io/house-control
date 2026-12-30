import Foundation

/// Pure Swift 6 helpers for iOS v0.28/v0.29 parity views:
/// Alert Calls, QR Device Pairing, Magic Pass, House Memory friendly names,
/// Home Dossier sanitization, and Ambient display switcher ordering.
public enum HouseV28ParityModels {
    public static let ambientModeOrder: [String: Int] = [
        "auto": 0,
        "clock": 1,
        "weather": 2,
        "photos": 3,
        "energy": 4,
    ]

    public static func ambientSlideDirection(from currentMode: String, to nextMode: String) -> Double {
        let cur = ambientModeOrder[currentMode] ?? 0
        let nxt = ambientModeOrder[nextMode] ?? 0
        return nxt >= cur ? 1.0 : -1.0
    }

    public static func friendlyEntityTitle(entityId: String, knownName: String?, fallback: String = "Event") -> String {
        if let name = knownName?.trimmingCharacters(in: .whitespacesAndNewlines), !name.isEmpty {
            return name
        }
        let clean = entityId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return fallback }
        let slug = clean.split(separator: ".", maxSplits: 1).last.map(String.init) ?? clean
        let words = slug.replacingOccurrences(of: "_", with: " ").trimmingCharacters(in: .whitespaces)
        guard !words.isEmpty else { return fallback }
        return words.prefix(1).uppercased() + words.dropFirst()
    }

    private static let sensitiveKeys = ["password", "passcode", "pin", "secret", "token", "alarm_code", "credential"]
    private static let sensitiveValueMarkers = ["password:", "password=", "pin code", "secret:", "secret=", "token:", "token=", "hc1.", "hcsec_", "bearer "]

    public static func sanitizeDossierFields(_ raw: [String: String]) -> [String: String] {
        var out: [String: String] = [:]
        for (k, v) in raw {
            let lk = k.lowercased()
            let lv = v.lowercased()
            if sensitiveKeys.contains(where: { lk.contains($0) }) { continue }
            if sensitiveValueMarkers.contains(where: { lv.contains($0) }) { continue }
            out[String(k.prefix(64))] = String(v.prefix(2048))
        }
        return out
    }

    public static func clampMagicPassTempRange(minC: Double, maxC: Double) -> (minC: Double, maxC: Double) {
        let lo = max(16.0, min(27.0, minC))
        let hi = max(lo + 1.0, min(28.0, maxC))
        return (lo, hi)
    }

    public static func parsePairingUri(_ raw: String) -> AlertCallsAndPairing.ParsedPairingURI? {
        AlertCallsAndPairing.parsePairingURI(raw)
    }

    public struct AlertCallRuleSummary: Codable, Equatable, Sendable, Identifiable {
        public let id: String
        public let title: String
        public let singleScreen: Bool
        public let broadcast: Bool
        public let audioOutput: String

        public init(id: String, title: String, singleScreen: Bool, broadcast: Bool, audioOutput: String) {
            self.id = id
            self.title = title
            self.singleScreen = singleScreen
            self.broadcast = broadcast
            self.audioOutput = audioOutput
        }
    }

    public static func alertRuleSummaries() -> [AlertCallRuleSummary] {
        AlertCallsAndPairing.presets.map { p in
            AlertCallRuleSummary(
                id: p.id,
                title: p.title,
                singleScreen: p.singleScreen,
                broadcast: p.broadcast,
                audioOutput: p.audioOutput.rawValue
            )
        }
    }

    public struct MemoryStoryItem: Equatable, Sendable, Identifiable {
        public let id: String
        public let tsMs: Int64
        public let category: String
        public let title: String
        public let detail: String
        public let entityId: String?

        public init(tsMs: Int64, category: String, title: String, detail: String, entityId: String?) {
            self.id = "\(tsMs)_\(entityId ?? category)_\(title)"
            self.tsMs = tsMs
            self.category = category
            self.title = title
            self.detail = detail
            self.entityId = entityId
        }
    }

    public struct MagicPassDraft: Equatable, Sendable {
        public var label: String
        public var role: String
        public var durationHours: Int
        public var tempMinC: Double
        public var tempMaxC: Double
        public var areaIds: [String]

        public init(label: String = "Weekend Guest", role: String = "guest", durationHours: Int = 24, tempMinC: Double = 18.0, tempMaxC: Double = 25.0, areaIds: [String] = []) {
            self.label = label
            self.role = role
            self.durationHours = durationHours
            let clamped = clampMagicPassTempRange(minC: tempMinC, maxC: tempMaxC)
            self.tempMinC = clamped.minC
            self.tempMaxC = clamped.maxC
            self.areaIds = areaIds
        }
    }
}

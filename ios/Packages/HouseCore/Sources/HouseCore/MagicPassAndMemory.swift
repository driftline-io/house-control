import Foundation

// MARK: - Tap-to-Enter Magic Pass Engine (Cross-Platform)

public enum MagicPassEngine {
    public static let cmdIssue = "house_control/issue_magic_pass"
    public static let cmdRevoke = "house_control/revoke_magic_pass"
    public static let cmdList = "house_control/list_magic_passes"

    public enum MagicPassRole: String, CaseIterable, Sendable {
        case guest
        case sitter
        case str

        public var label: String {
            switch self {
            case .guest: return "Guest"
            case .sitter: return "Babysitter"
            case .str: return "Short-Term Stay"
            }
        }
    }

    public struct MagicPassSummary: Equatable, Sendable, Identifiable {
        public var id: String { passId }
        public var passId: String
        public var label: String
        public var role: String
        public var areaIds: [String]
        public var expiresAtMs: Int64
        public var tempMinC: Double
        public var tempMaxC: Double
        public var asleepMarkedAtMs: Int64
        public var checkedOut: Bool
        public var revoked: Bool

        public init(
            passId: String,
            label: String,
            role: String,
            areaIds: [String],
            expiresAtMs: Int64,
            tempMinC: Double,
            tempMaxC: Double,
            asleepMarkedAtMs: Int64 = 0,
            checkedOut: Bool = false,
            revoked: Bool = false
        ) {
            self.passId = passId
            self.label = label
            self.role = role
            self.areaIds = areaIds
            self.expiresAtMs = expiresAtMs
            self.tempMinC = tempMinC
            self.tempMaxC = tempMaxC
            self.asleepMarkedAtMs = asleepMarkedAtMs
            self.checkedOut = checkedOut
            self.revoked = revoked
        }
    }

    public static func buildPassUrl(haBaseUrl: String, token: String) -> String {
        let base = haBaseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/+$", with: "", options: .regularExpression)
        let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
        let enc = token.trimmingCharacters(in: .whitespacesAndNewlines)
            .addingPercentEncoding(withAllowedCharacters: allowed) ?? token
        return "\(base)/api/house_control/pass/\(enc)"
    }

    public static func buildNfcNdefUriRecordBytes(url: String) -> Data {
        let trimmed = url.trimmingCharacters(in: .whitespacesAndNewlines)
        let lower = trimmed.lowercased()
        let code: UInt8
        let rest: String
        if lower.hasPrefix("https://") {
            code = 0x04
            rest = String(trimmed.dropFirst(8))
        } else if lower.hasPrefix("http://") {
            code = 0x03
            rest = String(trimmed.dropFirst(7))
        } else {
            code = 0x00
            rest = trimmed
        }
        var data = Data([code])
        data.append(Data(rest.utf8))
        return data
    }

    private static func escapeWifi(_ raw: String) -> String {
        raw.replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: ";", with: "\\;")
            .replacingOccurrences(of: ",", with: "\\,")
            .replacingOccurrences(of: ":", with: "\\:")
    }

    public static func buildWifiQrString(ssid: String, password: String) -> String {
        let clean = ssid.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return "" }
        let s = escapeWifi(clean)
        if password.isEmpty {
            return "WIFI:T:nopass;S:\(s);;"
        }
        return "WIFI:T:WPA;S:\(s);P:\(escapeWifi(password));;"
    }
}

// MARK: - House Memory Engine (Cross-Platform)

public enum HouseMemoryEngine {
    public struct CausalChainNode: Equatable, Sendable {
        public var id: Int64
        public var tsMs: Int64
        public var kind: String
        public var actor: String
        public var entityId: String
        public var status: String
        public var contextId: String
        public var parentId: String

        public init(id: Int64, tsMs: Int64, kind: String, actor: String, entityId: String, status: String, contextId: String = "", parentId: String = "") {
            self.id = id; self.tsMs = tsMs; self.kind = kind; self.actor = actor
            self.entityId = entityId; self.status = status; self.contextId = contextId; self.parentId = parentId
        }
    }

    public struct StorylineItem: Equatable, Sendable {
        public var tsMs: Int64
        public var category: String
        public var title: String
        public var detail: String
        public var entityId: String?

        public init(tsMs: Int64, category: String, title: String, detail: String, entityId: String? = nil) {
            self.tsMs = tsMs; self.category = category; self.title = title; self.detail = detail; self.entityId = entityId
        }
    }

    public struct DriftForecast: Equatable, Sendable {
        public var entityId: String
        public var label: String
        public var baselineAvg: Double
        public var recentAvg: Double
        public var driftPct: Int
        public var severity: String
        public var advice: String
    }

    public static func formatCausalChain(_ nodes: [CausalChainNode]) -> String {
        guard !nodes.isEmpty else { return "No recorded cause chain yet." }
        return nodes.map { n in
            let who = n.actor.isEmpty ? n.kind : n.actor
            let target = n.entityId.isEmpty ? n.kind : n.entityId
            return "\(who) (\(target): \(n.status))"
        }.joined(separator: " → ")
    }

    public static func groupWhileYouWereOut(_ items: [StorylineItem]) -> [String: [StorylineItem]] {
        let sorted = items.sorted { $0.tsMs > $1.tsMs }
        return Dictionary(grouping: sorted) { item in
            let c = item.category.trimmingCharacters(in: .whitespacesAndNewlines)
            return c.isEmpty ? "Activity" : c
        }
    }

    public static func detectSlowEquipmentDrift(
        entityId: String,
        label: String,
        baselineSamples: [Double],
        recentSamples: [Double],
        higherIsBetter: Bool = true
    ) -> DriftForecast? {
        let base = baselineSamples.filter { $0.isFinite && $0 > 0 }
        let recent = recentSamples.filter { $0.isFinite && $0 > 0 }
        guard base.count >= 4, recent.count >= 3 else { return nil }
        let baseAvg = base.reduce(0, +) / Double(base.count)
        let recentAvg = recent.reduce(0, +) / Double(recent.count)
        guard baseAvg > 1e-6 else { return nil }
        let pct = ((recentAvg - baseAvg) / baseAvg) * 100.0
        if higherIsBetter {
            guard pct <= -22.0 else { return nil }
            let drop = Int(abs(pct).rounded())
            return DriftForecast(
                entityId: entityId, label: label, baselineAvg: baseAvg, recentAvg: recentAvg,
                driftPct: drop, severity: drop >= 35 ? "high" : "watch",
                advice: "\(label) output dropped ~\(drop)% vs baseline — consider checking filters, coils, or vents."
            )
        } else {
            guard pct >= 28.0 else { return nil }
            let rise = Int(pct.rounded())
            return DriftForecast(
                entityId: entityId, label: label, baselineAvg: baseAvg, recentAvg: recentAvg,
                driftPct: rise, severity: rise >= 45 ? "high" : "watch",
                advice: "\(label) usage climbed ~\(rise)% vs baseline — inspect seals, filters, or bearing wear."
            )
        }
    }
}

import Foundation

/// Swift 6 parity contracts for coordinated full-screen alert calls,
/// one-time admin QR device pairing, and NTP-anchored latency diagnostics.
public enum AlertCallsAndPairing {
    public static let alertCapabilities: Set<String> = [
        "alert_calls",
        "qr_device_pairing",
        "alert_latency_trace",
    ]

    public enum AlertCallState: String, Equatable, Sendable, CaseIterable {
        case ringing
        case answered
        case declined
        case missed
        case cancelled
        case ended

        public var isActive: Bool { self == .ringing || self == .answered }

        public static func fromWire(_ raw: String?) -> AlertCallState {
            guard let key = raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return .ended }
            return AlertCallState(rawValue: key) ?? .ended
        }
    }

    public enum AudioOutputRoute: String, Equatable, Sendable {
        case speaker
        case earpiece

        public static func fromWire(_ raw: String?) -> AudioOutputRoute {
            raw?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "earpiece" ? .earpiece : .speaker
        }
    }

    public struct AlertCallPreset: Equatable, Sendable {
        public let id: String
        public let title: String
        public let singleScreen: Bool
        public let broadcast: Bool
        public let audioOutput: AudioOutputRoute
        public let defaultBody: String

        public init(id: String, title: String, singleScreen: Bool, broadcast: Bool, audioOutput: AudioOutputRoute, defaultBody: String) {
            self.id = id
            self.title = title
            self.singleScreen = singleScreen
            self.broadcast = broadcast
            self.audioOutput = audioOutput
            self.defaultBody = defaultBody
        }
    }

    public static let presets: [AlertCallPreset] = [
        AlertCallPreset(id: "doorbell", title: "Doorbell", singleScreen: false, broadcast: false, audioOutput: .speaker, defaultBody: "Someone is at the front door"),
        AlertCallPreset(id: "gate", title: "Gate Entry", singleScreen: false, broadcast: false, audioOutput: .speaker, defaultBody: "Visitor waiting at the gate"),
        AlertCallPreset(id: "intrusion", title: "Intrusion Alert", singleScreen: false, broadcast: true, audioOutput: .speaker, defaultBody: "Perimeter sensor triggered"),
        AlertCallPreset(id: "water_leak", title: "Water Leak", singleScreen: true, broadcast: true, audioOutput: .speaker, defaultBody: "Moisture detected — shut off valve if needed"),
        AlertCallPreset(id: "fire_gas", title: "Fire / Gas Hazard", singleScreen: true, broadcast: true, audioOutput: .speaker, defaultBody: "Immediate safety check required"),
        AlertCallPreset(id: "parcel", title: "Delivery", singleScreen: true, broadcast: false, audioOutput: .speaker, defaultBody: "Package detected at the entry"),
    ]

    public static func preset(id: String?) -> AlertCallPreset {
        let key = id?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
        return presets.first(where: { $0.id == key }) ?? presets[0]
    }

    public static func formatAnsweredElsewhereNotice(state: AlertCallState, answeredByName: String?) -> String {
        switch state {
        case .answered:
            let clean = answeredByName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return clean.isEmpty ? "Answered on another device" : "Answered by \(clean)"
        case .declined: return "Declined on all devices"
        case .missed: return "Missed alert"
        case .cancelled: return "Alert cancelled"
        case .ended: return "Alert ended"
        case .ringing: return "Ringing"
        }
    }

    public struct ParsedPairingURI: Equatable, Sendable {
        public let baseURL: String
        public let code: String
    }

    public static func isAllowedPairingBaseURL(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !trimmed.isEmpty, trimmed.count <= 512, let comps = URLComponents(string: trimmed),
              let scheme = comps.scheme?.lowercased(), let host = comps.host, !host.isEmpty,
              comps.user == nil, comps.password == nil else {
            return false
        }
        if scheme == "https" { return true }
        guard scheme == "http" else { return false }
        let lower = host.lowercased()
        if lower == "localhost" || lower.hasSuffix(".local") || lower.hasSuffix(".lan") { return true }
        let parts = lower.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4 else { return false }
        var octets: [Int] = []
        for p in parts {
            guard !p.isEmpty, p.count <= 3, !(p.count > 1 && p.hasPrefix("0")), let v = Int(p), (0...255).contains(v) else {
                return false
            }
            octets.append(v)
        }
        if octets[0] == 10 { return true }
        if octets[0] == 172, (16...31).contains(octets[1]) { return true }
        if octets[0] == 192, octets[1] == 168 { return true }
        return false
    }

    public static func parsePairingURI(_ raw: String) -> ParsedPairingURI? {
        guard let comps = URLComponents(string: raw.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = comps.scheme?.lowercased(),
              scheme == "housecontrol" || scheme == "housecontrol-debug",
              comps.host?.lowercased() == "pair",
              let items = comps.queryItems else {
            return nil
        }
        let dict = Dictionary(items.compactMap { item -> (String, String)? in
            guard let v = item.value else { return nil }
            return (item.name, v)
        }, uniquingKeysWith: { _, last in last })
        let url = (dict["url"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let code = (dict["code"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let validCode = (16...128).contains(code.count) && code.allSatisfy { ch in
            ch.isASCII && (ch.isLetter || ch.isNumber || ch == "_" || ch == "-")
        }
        guard validCode, isAllowedPairingBaseURL(url) else { return nil }
        return ParsedPairingURI(baseURL: url, code: code)
    }

    public struct ClockSync: Equatable, Sendable {
        public let offsetMs: Double
        public let syncErrorMs: Double
    }

    public struct HopSummary: Equatable, Sendable {
        public let totalMs: Int64?
        public let haMs: Int64?
        public let pushMs: Int64?
        public let deliveryMs: Int64?
        public let phoneMs: Int64?
        public let openMs: Int64?
        public let loadMs: Int64?
        public let syncErrorMs: Int64
    }

    public static func computeClockOffset(sentMonoMs: Int64, receivedMonoMs: Int64, serverTimeMs: Int64) -> ClockSync {
        let safeRecv = max(receivedMonoMs, sentMonoMs)
        let midpoint = Double(sentMonoMs + safeRecv) / 2.0
        let err = Double(safeRecv - sentMonoMs) / 2.0
        return ClockSync(offsetMs: Double(serverTimeMs) - midpoint, syncErrorMs: err)
    }

    public static func summarizeHops(
        triggerAtMs: Int64,
        pushSentAtMs: Int64?,
        pushDoneAtMs: Int64?,
        marksMonoMs: [String: Int64],
        sync: ClockSync
    ) -> HopSummary {
        func span(_ a: Double?, _ b: Double?) -> Int64? {
            guard let a, let b else { return nil }
            return Int64((b - a).rounded())
        }
        let anchored = marksMonoMs.mapValues { Double($0) + sync.offsetMs }
        let t0 = Double(triggerAtMs)
        let sent = pushSentAtMs.map(Double.init)
        let done = pushDoneAtMs.map(Double.init)
        return HopSummary(
            totalMs: span(t0, anchored["notified"]),
            haMs: span(t0, sent),
            pushMs: span(sent, done),
            deliveryMs: span(done, anchored["received"]),
            phoneMs: span(anchored["received"], anchored["notified"]),
            openMs: span(anchored["notified"], anchored["screen"]),
            loadMs: span(anchored["screen"], anchored["loaded"]),
            syncErrorMs: Int64(sync.syncErrorMs.rounded())
        )
    }
}

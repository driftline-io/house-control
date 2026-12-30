import Foundation

/// Swift 6 parity contracts for coordinated full-screen alert calls,
/// one-time admin QR device pairing, and NTP-anchored latency diagnostics.
public enum AlertCallsAndPairing {
    public static let alertCapabilities: Set<String> = [
        "alert_calls",
        "qr_device_pairing",
        "alert_latency_trace",
    ]
    public static let cmdAlertAnswer = "house_control/alert_answer"
    public static let cmdAlertDecline = "house_control/alert_decline"
    public static let cmdAlertHangup = "house_control/alert_hangup"
    public static let cmdAlertRunAction = "house_control/alert_run_action"

    public enum AlertCallState: String, Codable, Equatable, Sendable, CaseIterable {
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

    public enum AudioOutputRoute: String, Codable, Equatable, Sendable {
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

    public struct AlertCallAction: Codable, Equatable, Sendable, Identifiable {
        public let id: String
        public let label: String
        public let kind: String
        public let icon: String
        public let requiresUnlock: Bool
        public let requiresCode: Bool
        public let closeAfter: Bool
        public let target: String

        public init(id: String, label: String, kind: String, icon: String = "check", requiresUnlock: Bool = false, requiresCode: Bool = false, closeAfter: Bool = false, target: String = "") {
            self.id = id; self.label = label; self.kind = kind; self.icon = icon
            self.requiresUnlock = requiresUnlock; self.requiresCode = requiresCode; self.closeAfter = closeAfter; self.target = target
        }
    }

    public struct AlertCallSnapshot: Codable, Equatable, Sendable, Identifiable {
        public let callId: String
        public let preset: String
        public let state: AlertCallState
        public let title: String
        public let body: String
        public let cameraEntity: String
        public let snapshotUrl: String
        public let answeredBy: String
        public let answeredByName: String
        public let actions: [AlertCallAction]
        public let startedAtMs: Int64
        public var id: String { callId }

        public init(callId: String, preset: String, state: AlertCallState, title: String, body: String, cameraEntity: String = "", snapshotUrl: String = "", answeredBy: String = "", answeredByName: String = "", actions: [AlertCallAction] = [], startedAtMs: Int64 = 0) {
            self.callId = callId; self.preset = preset; self.state = state; self.title = title; self.body = body
            self.cameraEntity = cameraEntity; self.snapshotUrl = snapshotUrl; self.answeredBy = answeredBy; self.answeredByName = answeredByName
            self.actions = actions; self.startedAtMs = startedAtMs
        }
    }

    public struct AlertCallsStateSnapshot: Codable, Equatable, Sendable {
        public var active: [AlertCallSnapshot]
        public var recent: [AlertCallSnapshot]
        public var updatedAtMs: Int64

        public init(active: [AlertCallSnapshot] = [], recent: [AlertCallSnapshot] = [], updatedAtMs: Int64 = 0) {
            self.active = active; self.recent = recent; self.updatedAtMs = updatedAtMs
        }
    }

    public static func isSensitiveAlertAction(_ action: AlertCallAction) -> Bool {
        let k = action.kind.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let aid = action.id.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return action.requiresUnlock || action.requiresCode ||
            ["unlock", "disarm", "open_cover", "open_garage", "garage", "lock.unlock", "alarm_control_panel.alarm_disarm", "cover.open_cover"].contains(k) ||
            ["unlock", "disarm", "open_gate", "open_garage"].contains(aid)
    }

    public static func parseAlertCallSnapshot(_ obj: JSONObject) -> AlertCallSnapshot? {
        let callId = (obj.str("call_id") ?? obj.str("id") ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !callId.isEmpty else { return nil }
        let p = preset(id: obj.str("preset"))
        let actions: [AlertCallAction] = (obj.arr("actions") ?? []).compactMap { val in
            guard let o = val.objectValue, let aid = o.str("id"), let lbl = o.str("label"), let kind = o.str("kind"), !aid.isEmpty, !lbl.isEmpty, !kind.isEmpty else { return nil }
            return AlertCallAction(id: aid, label: lbl, kind: kind.lowercased(), icon: o.str("icon") ?? "check", requiresUnlock: o.bool("requires_unlock") ?? false, requiresCode: o.bool("requires_code") ?? false, closeAfter: o.bool("close_after") ?? false, target: o.str("target") ?? "")
        }
        return AlertCallSnapshot(
            callId: callId, preset: p.id, state: AlertCallState.fromWire(obj.str("state") ?? "ringing"),
            title: obj.str("title").flatMap { $0.isEmpty ? nil : $0 } ?? p.title,
            body: obj.str("body").flatMap { $0.isEmpty ? nil : $0 } ?? p.defaultBody,
            cameraEntity: obj.str("camera_entity") ?? "", snapshotUrl: obj.str("snapshot_url") ?? "",
            answeredBy: obj.str("answered_by") ?? "", answeredByName: obj.str("answered_by_name") ?? "",
            actions: actions, startedAtMs: obj.int64("started_at_ms") ?? 0
        )
    }

    public static func parseAlertCallsState(_ obj: JSONObject?) -> AlertCallsStateSnapshot {
        guard let obj else { return AlertCallsStateSnapshot() }
        let active = (obj.arr("active") ?? []).compactMap { $0.objectValue.flatMap(parseAlertCallSnapshot) }
        let recent = (obj.arr("recent") ?? []).compactMap { $0.objectValue.flatMap(parseAlertCallSnapshot) }
        return AlertCallsStateSnapshot(active: active, recent: recent, updatedAtMs: obj.int64("updated_at_ms") ?? 0)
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

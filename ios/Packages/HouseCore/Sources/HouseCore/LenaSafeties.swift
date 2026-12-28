import Foundation

/// Clean-room safety escalation, acoustic pause gating, prompt firewall, automation respect,
/// and ephemeral voice/tone parity helpers for Apple platforms (HouseCore).
public enum EmergencyHazardKind: String, Codable, Sendable {
    case fire, co, gas, leak, alarm, safety
}

public enum AckOrigin: String, Sendable {
    case homeConsole = "home_console"
    case phoneAtHome = "phone_at_home"
    case phoneAway = "phone_away"
}

public struct EmergencyAckOutcome: Equatable, Sendable {
    public let silenceThisDevice: Bool
    public let silenceHomeRooms: Bool
    public let silenceOtherPhones: Bool
    public let offerQuietRoomsButton: Bool
    public let statusNote: String
}

public struct LatchedHazardSensor: Codable, Equatable, Sendable {
    public let entityId: String
    public let name: String
    public let kindName: String
    public let latchedSinceMs: Int64
    public let sensorOfflineNow: Bool
}

public struct HazardSensorReading: Sendable {
    public let entityId: String
    public let name: String
    public let kind: EmergencyHazardKind
    public let available: Bool
    public let active: Bool

    public init(entityId: String, name: String, kind: EmergencyHazardKind, available: Bool, active: Bool) {
        self.entityId = entityId; self.name = name; self.kind = kind; self.available = available; self.active = active
    }
}

public enum EmergencyEscalationPolicy {
    public static let reNagScheduleMs: [Int64] = [30_000, 120_000, 300_000, 900_000]
    public static let rehearsalValveTimeoutMs: Int64 = 45_000

    public static func isSparkSafeHazard(_ kind: EmergencyHazardKind) -> Bool { kind == .gas }

    public static func preservesSprinklerWater(_ kind: EmergencyHazardKind) -> Bool {
        kind == .fire || kind == .co || kind == .gas
    }

    public static func nextRenagDelayMs(nagCount: Int) -> Int64 {
        let idx = min(max(nagCount, 0), reNagScheduleMs.count - 1)
        return reNagScheduleMs[idx]
    }

    public static func resolveAckOutcome(origin: AckOrigin, forceQuietRooms: Bool = false) -> EmergencyAckOutcome {
        if origin == .phoneAway && !forceQuietRooms {
            return EmergencyAckOutcome(
                silenceThisDevice: true,
                silenceHomeRooms: false,
                silenceOtherPhones: false,
                offerQuietRoomsButton: true,
                statusNote: "Phone silenced — home rooms stay loud until quieted."
            )
        }
        return EmergencyAckOutcome(
            silenceThisDevice: true,
            silenceHomeRooms: true,
            silenceOtherPhones: true,
            offerQuietRoomsButton: false,
            statusNote: "Acknowledged across phones & rooms."
        )
    }

    public static func updateLatchedHazards(
        previous: [String: LatchedHazardSensor],
        readings: [HazardSensorReading],
        nowMs: Int64
    ) -> [String: LatchedHazardSensor] {
        var next: [String: LatchedHazardSensor] = [:]
        let lifeSafety: Set<EmergencyHazardKind> = [.fire, .co, .gas, .safety]
        for r in readings where lifeSafety.contains(r.kind) {
            let prev = previous[r.entityId]
            if r.available && r.active {
                next[r.entityId] = LatchedHazardSensor(
                    entityId: r.entityId,
                    name: r.name,
                    kindName: r.kind.rawValue,
                    latchedSinceMs: prev?.latchedSinceMs ?? nowMs,
                    sensorOfflineNow: false
                )
            } else if !r.available, let prev {
                next[r.entityId] = LatchedHazardSensor(
                    entityId: prev.entityId,
                    name: prev.name,
                    kindName: prev.kindName,
                    latchedSinceMs: prev.latchedSinceMs,
                    sensorOfflineNow: true
                )
            }
        }
        return next
    }
}

public enum RingPauseCadence {
    public static let ringMs: Int64 = 2_000
    public static let pauseMs: Int64 = 2_000
    public static let periodMs: Int64 = 4_000
    public static let tailGuardMs: Int64 = 120

    public static func shouldOpenBargeInMic(elapsedMs: Int64) -> Bool {
        let pos = ((elapsedMs % periodMs) + periodMs) % periodMs
        guard pos >= ringMs else { return false }
        let pausePos = pos - ringMs
        return pausePos >= tailGuardMs && pausePos < (pauseMs - 50)
    }
}

public enum PromptInjectionFirewall {
    public static func isToolExecutionAllowed(mode: String) -> Bool {
        mode.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "interactive_user_query"
    }

    public static func sanitizeUntrustedHaText(_ raw: String, maxLen: Int = 160) -> String {
        var s = raw.replacingOccurrences(of: #"[\r\n\t]+"#, with: " ", options: .regularExpression)
        for pat in [
            #"(?i)ignore\s+(all\s+|previous\s+|prior\s+)*instructions?"#,
            #"(?i)</?\s*(system|tool_call|function_call|assistant|developer)[^>]*>"#,
            #"(?i)\b(call_service|homeassistant\.|shell_command|python_script|lock\.unlock)\b"#,
        ] {
            s = s.replacingOccurrences(of: pat, with: "[filtered]", options: .regularExpression)
        }
        return String(s.trimmingCharacters(in: .whitespacesAndNewlines).prefix(maxLen))
    }
}

public enum ToneHint: String, Sendable {
    case neutral, whisper, low, upset, happy
}

public enum VoiceIdentityAndTone {
    public static let toneTtlMs: Int64 = 5 * 60_000

    public static func classifyTone(rms: Float, baselineRms: Float, zeroCrossingRatio: Float) -> ToneHint {
        guard baselineRms > 1e-5 && rms > 0 else { return .neutral }
        let ratio = rms / baselineRms
        if ratio < 0.42 && zeroCrossingRatio > 0.25 { return .whisper }
        if ratio < 0.55 { return .low }
        if ratio > 1.85 { return .upset }
        if ratio >= 1.15 && ratio <= 1.55 && zeroCrossingRatio < 0.22 { return .happy }
        return .neutral
    }

    public static func replyVolumeScale(hint: ToneHint) -> Float {
        switch hint {
        case .whisper: return 0.35
        case .low: return 0.65
        case .upset: return 0.80
        case .happy, .neutral: return 1.0
        }
    }
}

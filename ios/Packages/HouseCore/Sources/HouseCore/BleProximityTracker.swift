import Foundation

/// Clean-room foreground-only BLE "Hotter / Colder" Proximity Radar tracker shared conceptually with
/// Android `CoreBleProximity.kt`. Handles OS RSSI cache deduplication, EMA smoothing, warmth zones,
/// chime cadence, and HA ESPHome/Bermuda Bluetooth-proxy room hints.
public enum BleWarmthZone: String, CaseIterable, Sendable {
    case rightHere = "Right Here"
    case hot = "Hot"
    case warm = "Warm"
    case cool = "Cool"
    case cold = "Cold"
    case stale = "Signal Paused"

    public var distanceHint: String {
        switch self {
        case .rightHere: return "< 1 m"
        case .hot: return "1 – 3 m"
        case .warm: return "3 – 7 m"
        case .cool: return "7 – 12 m"
        case .cold: return "> 12 m"
        case .stale: return "Waiting for ping"
        }
    }
}

public struct BleReadingState: Equatable, Sendable {
    public let rawRssi: Int?
    public let smoothedRssi: Double?
    public let zone: BleWarmthZone
    public let lastAcceptedMs: Int64
    public let sampleCount: Int
    public let normalizedStrength: Double

    public init(
        rawRssi: Int? = nil,
        smoothedRssi: Double? = nil,
        zone: BleWarmthZone = .stale,
        lastAcceptedMs: Int64 = 0,
        sampleCount: Int = 0,
        normalizedStrength: Double = 0.0
    ) {
        self.rawRssi = rawRssi
        self.smoothedRssi = smoothedRssi
        self.zone = zone
        self.lastAcceptedMs = lastAcceptedMs
        self.sampleCount = sampleCount
        self.normalizedStrength = normalizedStrength
    }
}

public enum BleProximityTracker {
    public static let defaultAlpha: Double = 0.35
    public static let defaultStaleMs: Int64 = 4_500
    public static let defaultDedupeMs: Int64 = 220

    public static func clampRssi(_ rssi: Int) -> Int {
        min(max(rssi, -110), -20)
    }

    public static func zone(for smoothedDbm: Double) -> BleWarmthZone {
        if smoothedDbm >= -45.0 { return .rightHere }
        if smoothedDbm >= -60.0 { return .hot }
        if smoothedDbm >= -72.0 { return .warm }
        if smoothedDbm >= -85.0 { return .cool }
        return .cold
    }

    public static func normalizeStrength(_ smoothedDbm: Double) -> Double {
        min(max((smoothedDbm + 98.0) / 60.0, 0.0), 1.0)
    }

    public static func ingestRssi(
        previous: BleReadingState,
        rawRssi: Int,
        nowMs: Int64,
        fromConnectedPeripheral: Bool = false,
        alpha: Double = defaultAlpha,
        dedupeWindowMs: Int64 = defaultDedupeMs
    ) -> BleReadingState {
        if !fromConnectedPeripheral,
           previous.rawRssi == rawRssi,
           previous.lastAcceptedMs > 0,
           nowMs >= previous.lastAcceptedMs,
           (nowMs - previous.lastAcceptedMs) < dedupeWindowMs {
            return previous
        }
        let clamped = clampRssi(rawRssi)
        let a = min(max(alpha, 0.05), 0.95)
        let smooth = previous.smoothedRssi.map { prev in
            a * Double(clamped) + (1.0 - a) * prev
        } ?? Double(clamped)

        return BleReadingState(
            rawRssi: clamped,
            smoothedRssi: smooth,
            zone: zone(for: smooth),
            lastAcceptedMs: nowMs,
            sampleCount: previous.sampleCount + 1,
            normalizedStrength: normalizeStrength(smooth)
        )
    }

    public static func evaluateFreshness(
        _ state: BleReadingState,
        nowMs: Int64,
        staleAfterMs: Int64 = defaultStaleMs
    ) -> BleReadingState {
        guard state.lastAcceptedMs > 0, (nowMs - state.lastAcceptedMs) < staleAfterMs,
              let smooth = state.smoothedRssi else {
            return BleReadingState(
                rawRssi: state.rawRssi,
                smoothedRssi: state.smoothedRssi,
                zone: .stale,
                lastAcceptedMs: state.lastAcceptedMs,
                sampleCount: state.sampleCount,
                normalizedStrength: state.normalizedStrength
            )
        }
        return BleReadingState(
            rawRssi: state.rawRssi,
            smoothedRssi: smooth,
            zone: zone(for: smooth),
            lastAcceptedMs: state.lastAcceptedMs,
            sampleCount: state.sampleCount,
            normalizedStrength: state.normalizedStrength
        )
    }

    public static func beepIntervalSeconds(zone: BleWarmthZone, smoothedRssi: Double?) -> Double? {
        guard zone != .stale, smoothedRssi != nil else { return nil }
        switch zone {
        case .rightHere: return 0.16
        case .hot: return 0.30
        case .warm: return 0.62
        case .cool: return 1.10
        case .cold: return 1.80
        case .stale: return nil
        }
    }

    public static func resolveHaBtProxyRoom(
        entities: [String: Entity],
        targetName: String,
        targetMac: String? = nil
    ) -> String? {
        let normMac = (targetMac ?? "").replacingOccurrences(of: ":", with: "").replacingOccurrences(of: "-", with: "").lowercased()
        let tokens = targetName.lowercased()
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { $0.count >= 3 }
        if normMac.isEmpty && tokens.isEmpty { return nil }

        let invalidStates: Set<String> = ["", "unknown", "unavailable", "not_home", "away", "none"]
        for e in entities.values {
            let idLow = e.id.lowercased()
            let macAttr = (e.str("mac") ?? e.str("address") ?? "").replacingOccurrences(of: ":", with: "").replacingOccurrences(of: "-", with: "").lowercased()
            let areaAttr = e.str("area_name") ?? e.str("room") ?? ""
            let isProxyHint = idLow.contains("ble") || idLow.contains("bermuda") || idLow.contains("espresense") ||
                idLow.contains("bt_") || idLow.contains("room") || idLow.contains("area") || !areaAttr.isEmpty || !macAttr.isEmpty
            guard isProxyHint else { continue }

            let macHit = !normMac.isEmpty && (macAttr == normMac || idLow.replacingOccurrences(of: "_", with: "").contains(normMac))
            let hay = "\(e.id) \(e.name)".lowercased()
            let nameHit = !tokens.isEmpty && tokens.contains { hay.contains($0) }
            guard macHit || nameHit else { continue }

            let trimmedState = e.state.trimmingCharacters(in: .whitespacesAndNewlines)
            let room: String? = {
                if !areaAttr.isBlank { return areaAttr.trimmingCharacters(in: .whitespacesAndNewlines) }
                if !invalidStates.contains(trimmedState.lowercased()), Double(trimmedState) == nil { return trimmedState }
                if let src = e.str("source"), !src.isBlank { return src }
                return nil
            }()
            if let room, !room.isEmpty {
                return "Last seen in \(room)"
            }
        }
        return nil
    }
}

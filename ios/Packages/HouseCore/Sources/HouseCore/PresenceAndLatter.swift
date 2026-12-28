import Foundation

/// Swift `HouseCore` parity for lux calibration, backup, repairs, and presence fusion capabilities:
/// 7-day lux calibration, portable backup validation, carry-priority arbitration,
/// BLE advertisement cloud filtering, scanner velocity-gated smoothing, and weighted area fusion.
public enum BleAdKind: String, Codable, Equatable, Sendable {
    case privateBleIrk = "private_ble_irk"
    case haCompanionTransmitter = "ha_companion_transmitter"
    case staticBeacon = "static_beacon"
    case filteredCloudFindmy = "filtered_cloud_findmy"
    case filteredCloudFmdn = "filtered_cloud_fmdn"

    public var accepted: Bool {
        switch self {
        case .privateBleIrk, .haCompanionTransmitter, .staticBeacon: return true
        case .filteredCloudFindmy, .filteredCloudFmdn: return false
        }
    }
}

public enum CarryDeviceKind: String, Codable, CaseIterable, Equatable, Sendable {
    case unpluggedWearable = "unplugged_wearable"
    case unpluggedPhone = "unplugged_phone"
    case unpluggedHandheld = "unplugged_handheld"
    case bleTag = "ble_tag"
    case dockedOrCharging = "docked_or_charging"

    public var basePriority: Int {
        switch self {
        case .unpluggedWearable: return 500
        case .unpluggedPhone: return 400
        case .unpluggedHandheld: return 300
        case .bleTag: return 200
        case .dockedOrCharging: return 100
        }
    }
}

public enum OccupancyFusionMode: String, Codable, Equatable, Sendable {
    case weighted
    case anyOr = "any_or"
    case bleOnly = "ble_only"
    case bleAndSensor = "ble_and_sensor"
    case sensorOnly = "sensor_only"
}

public struct LuxCalibrationResult: Equatable, Sendable {
    public let ok: Bool
    public let sampleCount: Int
    public let enterBelowLux: Double
    public let exitAboveLux: Double
    public let summary: String
}

public struct CarryDeviceCandidate: Equatable, Sendable {
    public let deviceId: String
    public let personId: String
    public let deviceKind: CarryDeviceKind
    public let isChargingOrDocked: Bool
    public let areaId: String?
    public let confidencePct: Int
    public let lastUpdatedMs: Int64

    public init(
        deviceId: String,
        personId: String,
        deviceKind: CarryDeviceKind,
        isChargingOrDocked: Bool,
        areaId: String?,
        confidencePct: Int,
        lastUpdatedMs: Int64
    ) {
        self.deviceId = deviceId
        self.personId = personId
        self.deviceKind = deviceKind
        self.isChargingOrDocked = isChargingOrDocked
        self.areaId = areaId
        self.confidencePct = confidencePct
        self.lastUpdatedMs = lastUpdatedMs
    }
}

public struct PresenceBinarySensorReading: Equatable, Sendable {
    public let entityId: String
    public let isOn: Bool
    public let deviceClass: String

    public init(entityId: String, isOn: Bool, deviceClass: String = "") {
        self.entityId = entityId
        self.isOn = isOn
        self.deviceClass = deviceClass
    }
}

public struct AreaOccupancyResult: Equatable, Sendable {
    public let areaId: String
    public let occupied: Bool
    public let mode: OccupancyFusionMode
    public let confidencePct: Int
    public let sensorCount: Int
}

public enum PresenceAndLatter {
    public static let backupSchemaV1 = "house_control.backup.v1"
    public static let maxBackupBytes = 524_288
    private static let sensitiveTokens = ["password", "token", "secret", "api_key", "apikey", "pin", "credential", "private_key", "ssh_key"]
    private static let occupancyClasses: Set<String> = ["occupancy", "presence", "motion", "moving", "door", "opening"]

    public static func classifyBleAdvertisement(
        sourceEntityId: String = "",
        irk: String? = nil,
        manufacturerId: Int? = nil,
        payloadType: Int? = nil,
        serviceUuid: String? = nil,
        frameType: Int? = nil
    ) -> BleAdKind {
        let trimmedIrk = (irk ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedIrk.isEmpty {
            return .privateBleIrk
        }
        if manufacturerId == 0x004C && payloadType == 0x12 {
            return .filteredCloudFindmy
        }
        var cleanUuid = (serviceUuid ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if cleanUuid.hasPrefix("0x") { cleanUuid = String(cleanUuid.dropFirst(2)) }
        while cleanUuid.hasPrefix("0") { cleanUuid = String(cleanUuid.dropFirst()) }
        if cleanUuid == "feaa" && frameType == 0x40 {
            return .filteredCloudFmdn
        }
        if sourceEntityId.lowercased().contains("ble_transmitter") {
            return .haCompanionTransmitter
        }
        return .staticBeacon
    }

    public static func arbitratePersonDevices(_ candidates: [CarryDeviceCandidate]) -> CarryDeviceCandidate? {
        let valid = candidates.filter { !($0.areaId ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        return valid.max { lhs, rhs in
            let lp = lhs.isChargingOrDocked ? CarryDeviceKind.dockedOrCharging.basePriority : lhs.deviceKind.basePriority
            let rp = rhs.isChargingOrDocked ? CarryDeviceKind.dockedOrCharging.basePriority : rhs.deviceKind.basePriority
            if lp != rp { return lp < rp }
            if lhs.confidencePct != rhs.confidencePct { return lhs.confidencePct < rhs.confidencePct }
            return lhs.lastUpdatedMs < rhs.lastUpdatedMs
        }
    }

    public static func evaluateAreaOccupancy(
        areaId: String,
        mode: OccupancyFusionMode = .weighted,
        thresholdPct: Int = 50,
        bleConfidencePct: Int = 0,
        binarySensors: [PresenceBinarySensorReading] = []
    ) -> AreaOccupancyResult {
        let thresh = Double(min(95, max(20, thresholdPct))) / 100.0
        let bleScore = min(1.0, max(0.0, Double(bleConfidencePct) / 100.0))
        let filtered = binarySensors.filter { s in
            let eid = s.entityId.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            guard !eid.isEmpty, !eid.hasPrefix("binary_sensor.house_control_") else { return false }
            let dc = s.deviceClass.lowercased()
            return dc.isEmpty || occupancyClasses.contains(dc)
        }
        let sensorOn = filtered.contains { $0.isOn }
        let sensorScore = sensorOn ? 1.0 : 0.0
        let fused: Double
        let occupied: Bool
        switch mode {
        case .bleOnly:
            fused = bleScore
            occupied = bleScore >= thresh
        case .sensorOnly:
            fused = sensorScore
            occupied = sensorOn
        case .anyOr:
            fused = max(bleScore, sensorScore)
            occupied = (bleScore >= thresh) || sensorOn
        case .bleAndSensor:
            fused = filtered.isEmpty ? 0.0 : min(bleScore, sensorScore)
            occupied = (bleScore >= thresh) && sensorOn
        case .weighted:
            if filtered.isEmpty {
                fused = bleScore
            } else if bleScore <= 0.0 {
                fused = sensorScore * 0.75
            } else {
                fused = min(1.0, (0.55 * bleScore) + (0.65 * sensorScore))
            }
            occupied = fused >= thresh
        }
        return AreaOccupancyResult(
            areaId: areaId,
            occupied: occupied,
            mode: mode,
            confidencePct: Int((min(1.0, max(0.0, fused)) * 100.0).rounded()),
            sensorCount: filtered.count
        )
    }

    public static func calibrateLuxThresholds(_ samples: [Double]) -> LuxCalibrationResult {
        let clean = samples.filter { $0.isFinite && $0 >= 0.0 && $0 <= 200_000.0 }.sorted()
        guard clean.count >= 6 else {
            return LuxCalibrationResult(ok: false, sampleCount: clean.count, enterBelowLux: 5.0, exitAboveLux: 10.0, summary: "Insufficient history")
        }
        func pct(_ p: Double) -> Double {
            let pos = Double(clean.count - 1) * min(1.0, max(0.0, p))
            let lo = Int(floor(pos))
            let hi = min(clean.count - 1, lo + 1)
            let frac = pos - Double(lo)
            return clean[lo] * (1.0 - frac) + clean[hi] * frac
        }
        func roundLux(_ v: Double) -> Double {
            v <= 10.0 ? (v * 2.0).rounded() / 2.0 : v.rounded()
        }
        let darkFloor = pct(0.12)
        let peak = pct(0.75)
        let rawEnter = min(80.0, max(1.5, darkFloor + max(1.5, (peak - darkFloor) * 0.14)))
        let enterLux = max(1.5, roundLux(rawEnter))
        var rawExit = max(enterLux * 2.0, enterLux + 3.0)
        if peak > enterLux + 6.0 { rawExit = min(rawExit, max(enterLux + 4.0, peak * 0.85)) }
        let exitLux = max(enterLux + 3.0, roundLux(rawExit))
        return LuxCalibrationResult(ok: true, sampleCount: clean.count, enterBelowLux: enterLux, exitAboveLux: exitLux, summary: "\(clean.count) readings")
    }

    public static func containsSensitiveKeys(_ obj: JSONValue) -> Bool {
        switch obj {
        case .object(let dict):
            for (k, v) in dict {
                let kl = k.lowercased()
                if sensitiveTokens.contains(where: { kl.contains($0) }) || containsSensitiveKeys(v) { return true }
            }
            return false
        case .array(let arr):
            return arr.contains(where: containsSensitiveKeys)
        default:
            return false
        }
    }

    public static func isValidPortableBackup(_ obj: JSONValue) -> Bool {
        guard case .object(let dict) = obj, dict["schema"]?.stringValue == backupSchemaV1 else { return false }
        return !containsSensitiveKeys(obj)
    }
}

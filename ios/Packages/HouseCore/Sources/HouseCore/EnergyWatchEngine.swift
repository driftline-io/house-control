import Foundation

/// Cross-platform dynamic pricing, per-phase headroom, gap-safe meter ledger,
/// and battery arbitrage plan helpers mirroring Kotlin `:core-ha` (`fusewatch #1–#4`).
public enum PhaseLoadLevel: String, Codable, Equatable, Sendable {
    case room = "ROOM"
    case tight = "TIGHT"
    case full = "FULL"
}

public enum BatteryPlanMode: String, Codable, Equatable, Sendable {
    case normal = "NORMAL"
    case hold = "HOLD"
    case charge = "CHARGE"
    case sell = "SELL"
    case none = "NONE"
}

public struct PhaseLoadReading: Codable, Equatable, Sendable {
    public var name: String
    public var amp: Double?
    public var watt: Double?
    public var feedingToGrid: Bool
    public var level: PhaseLoadLevel

    public init(name: String, amp: Double? = nil, watt: Double? = nil, feedingToGrid: Bool = false, level: PhaseLoadLevel = .room) {
        self.name = name
        self.amp = amp
        self.watt = watt
        self.feedingToGrid = feedingToGrid
        self.level = level
    }
}

public struct FuseHeadroomSnapshot: Codable, Equatable, Sendable {
    public var phases: [PhaseLoadReading]
    public var fuseAmps: Double
    public var limitAmps: Double?
    public var guarded: Bool
    public var stale: Bool
}

public struct SpotPriceSlot: Codable, Equatable, Sendable {
    public var startEpochSec: Int64
    public var durationSec: Int
    public var buyPerKwh: Double
    public var sellPerKwh: Double?
    public var batteryMode: BatteryPlanMode

    public init(startEpochSec: Int64, durationSec: Int = 900, buyPerKwh: Double, sellPerKwh: Double? = nil, batteryMode: BatteryPlanMode = .none) {
        self.startEpochSec = startEpochSec
        self.durationSec = durationSec
        self.buyPerKwh = buyPerKwh
        self.sellPerKwh = sellPerKwh
        self.batteryMode = batteryMode
    }
}

public struct GoodMomentEvaluation: Equatable, Sendable {
    public var isGoodNow: Bool
    public var carChargeNow: Bool
    public var available: Bool
    public var triggerRisingEdge: Bool
}

public struct MeterSeriesState: Equatable, Sendable {
    public var sensorId: String
    public var sinceSec: Int64
    public var lastTsSec: Int64
    public var lastValue: Double
    public var lastReportedSec: Int64
    public var quarters: [Int64: Double]
    public var uncertainQuarters: Set<Int64>
    public var returnedAtSec: Int64?
}

public enum EnergyWatchEngine {
    public static let quarterSec: Int64 = 900
    public static let fuseMaxAgeMs: Int64 = 5 * 60_000
    public static let elecMaxGapSec: Int64 = 930
    public static let gasMaxGapSec: Int64 = 7200

    public static func evaluateFuseHeadroom(phases: [PhaseLoadReading], fuseAmps: Double, limitAmps: Double? = nil, protectionActive: Bool = false, measuredAtMs: Int64, nowMs: Int64) -> FuseHeadroomSnapshot {
        let safeFuse = max(10.0, min(400.0, fuseAmps))
        let effLimit = max(10.0, min(safeFuse, limitAmps ?? safeFuse))
        let stale = measuredAtMs <= 0 || (nowMs - measuredAtMs) > fuseMaxAgeMs
        let out = phases.map { p in
            let ampAbs = p.amp.map(abs)
            let feeding = (p.watt ?? 0) < -1.0 || (p.amp ?? 0) < -0.05
            let ratio = ampAbs.map { $0 / effLimit } ?? 0.0
            let lvl: PhaseLoadLevel = ratio >= 0.90 ? .full : (ratio >= 0.70 ? .tight : .room)
            return PhaseLoadReading(name: p.name, amp: ampAbs, watt: p.watt, feedingToGrid: feeding, level: lvl)
        }
        return FuseHeadroomSnapshot(phases: out, fuseAmps: safeFuse, limitAmps: limitAmps, guarded: !stale && protectionActive, stale: stale)
    }

    public static func evaluateGoodMoment(slots: [SpotPriceSlot], nowSec: Int64, cheapThreshold: Double, carThreshold: Double? = nil, previousWasGood: Bool = false, previousWasAvailable: Bool = true, sensorAvailableNow: Bool = true) -> GoodMomentEvaluation {
        guard sensorAvailableNow, !slots.isEmpty else {
            return GoodMomentEvaluation(isGoodNow: false, carChargeNow: false, available: false, triggerRisingEdge: false)
        }
        let sorted = slots.sorted { $0.startEpochSec < $1.startEpochSec }
        let cur = sorted.first { nowSec >= $0.startEpochSec && nowSec < $0.startEpochSec + Int64(max(60, $0.durationSec)) }
            ?? sorted.first { $0.startEpochSec >= nowSec }
            ?? sorted.last!
        let good = cur.buyPerKwh <= cheapThreshold
        let car = cur.buyPerKwh <= (carThreshold ?? cheapThreshold)
        let rising = previousWasAvailable && !previousWasGood && good
        return GoodMomentEvaluation(isGoodNow: good, carChargeNow: car, available: true, triggerRisingEdge: rising)
    }

    public static func recordMeterReading(prior: MeterSeriesState?, sensorId: String, tsSec: Int64, value: Double, reportedSec: Int64? = nil, isGas: Bool = false) -> MeterSeriesState {
        let rep = min(reportedSec ?? tsSec, tsSec)
        guard let prev = prior else {
            return MeterSeriesState(sensorId: sensorId, sinceSec: tsSec, lastTsSec: tsSec, lastValue: value, lastReportedSec: rep, quarters: [:], uncertainQuarters: [], returnedAtSec: nil)
        }
        let gap = isGas ? gasMaxGapSec : elecMaxGapSec
        let jumpCap = isGas ? 3.0 : 0.3
        let used = value - prev.lastValue
        var startTs = prev.lastTsSec
        var returned = abs(used) > 1e-9 ? nil : (tsSec - prev.lastTsSec > elecMaxGapSec ? tsSec : prev.returnedAtSec)
        if let ret = returned, (rep - ret) <= gap {
            var copy = prev; copy.lastTsSec = tsSec; copy.returnedAtSec = ret; return copy
        }
        returned = nil
        if (tsSec - prev.lastReportedSec) > gap && used > jumpCap { startTs = min(startTs, prev.lastReportedSec) }
        let elapsed = max(0, tsSec - startTs)
        let maxJump = 5.0 + 100.0 * (Double(elapsed) / 3600.0)
        var quarters = prev.quarters
        var uncertain = prev.uncertainQuarters
        func floorQ(_ ts: Int64) -> Int64 { (ts / quarterSec) * quarterSec }
        if used < -1e-6 || used > maxJump {
            var q = floorQ(startTs)
            while q <= floorQ(tsSec) { uncertain.insert(q); q += quarterSec }
        } else if used > 0 {
            if elapsed <= 0 { quarters[floorQ(tsSec), default: 0] += used }
            else {
                var q = floorQ(startTs)
                while q < tsSec {
                    let ov = min(q + quarterSec, tsSec) - max(q, startTs)
                    if ov > 0 { quarters[q, default: 0] += used * Double(ov) / Double(elapsed) }
                    if elapsed > elecMaxGapSec { uncertain.insert(q) }
                    q += quarterSec
                }
            }
        }
        return MeterSeriesState(sensorId: sensorId, sinceSec: prev.sinceSec, lastTsSec: tsSec, lastValue: value, lastReportedSec: rep, quarters: quarters, uncertainQuarters: uncertain, returnedAtSec: nil)
    }
}

import Foundation

/// Clean-room Swift 6 parity for `CoreEnergyArbiterAndPvHealth`, `CoreEnergyProtection`,
/// `CoreReliabilityAndRules`, and `FloorplanProposalEngine`.
public enum EnergyArbiterAndReliability {
    public static let batteryPriorityId = "home_battery"
    public static let frozenBatteryMs: Int64 = 3_600_000
    public static let plausibilityConfirmMs: Int64 = 120_000
    public static let nightSolarThresholdW: Double = 50.0
    public static let defaultFreshnessMeterMs: Int64 = 120_000
    public static let defaultFreshnessSlowMs: Int64 = 600_000
    public static let maxFreshnessBudgetMs: Int64 = 1_800_000
    public static let cadenceMultiplier: Double = 2.5
    public static let maxProposalBytes = 64 * 1024

    // MARK: - 1.1 Solar Surplus Arbiter & Battery Plausibility

    public struct ArbiterLoadConfig: Codable, Equatable, Sendable {
        public let entityId: String
        public let name: String
        public let nominalWatts: Double
        public let toleratedImportW: Double
        public let minRunSec: Int
        public let minRestSec: Int
        public let enabled: Bool

        public init(
            entityId: String,
            name: String,
            nominalWatts: Double,
            toleratedImportW: Double = 0,
            minRunSec: Int = 0,
            minRestSec: Int = 0,
            enabled: Bool = true
        ) {
            self.entityId = entityId
            self.name = name
            self.nominalWatts = nominalWatts
            self.toleratedImportW = toleratedImportW
            self.minRunSec = minRunSec
            self.minRestSec = minRestSec
            self.enabled = enabled
        }
    }

    public struct ArbiterConfig: Codable, Equatable, Sendable {
        public let enabled: Bool
        public let priorityOrder: [String]
        public let loads: [ArbiterLoadConfig]
        public let engageMarginW: Double
        public let engageHoldSec: Int
        public let releaseHoldSec: Int
        public let smoothingSec: Int
        public let manualOverrideSec: Int
        public let meterStaleSec: Int

        public init(
            enabled: Bool = false,
            priorityOrder: [String] = [batteryPriorityId],
            loads: [ArbiterLoadConfig] = [],
            engageMarginW: Double = 100,
            engageHoldSec: Int = 120,
            releaseHoldSec: Int = 600,
            smoothingSec: Int = 60,
            manualOverrideSec: Int = 7200,
            meterStaleSec: Int = 300
        ) {
            self.enabled = enabled
            self.priorityOrder = priorityOrder
            self.loads = loads
            self.engageMarginW = engageMarginW
            self.engageHoldSec = engageHoldSec
            self.releaseHoldSec = releaseHoldSec
            self.smoothingSec = smoothingSec
            self.manualOverrideSec = manualOverrideSec
            self.meterStaleSec = meterStaleSec
        }
    }

    public struct BatteryPlausibilityState: Codable, Equatable, Sendable {
        public let refusedAtMs: Int64?
        public let againstSinceMs: Int64?
        public var refused: Bool { refusedAtMs != nil }

        public init(refusedAtMs: Int64? = nil, againstSinceMs: Int64? = nil) {
            self.refusedAtMs = refusedAtMs
            self.againstSinceMs = againstSinceMs
        }
    }

    public static func evaluateBatteryPlausibility(
        batteryW: Double,
        gridW: Double,
        solarW: Double?,
        maxLoadW: Double,
        unchangedMs: Int64?,
        nowMs: Int64,
        oldestReportMs: Int64,
        changedAtMs: Int64?,
        prev: BatteryPlausibilityState = BatteryPlausibilityState()
    ) -> BatteryPlausibilityState {
        let isFrozen = batteryW != 0 && (unchangedMs ?? 0) > frozenBatteryMs
        let solarSafe = max(0.0, solarW ?? 0.0)
        let supplyW = solarSafe + max(0.0, gridW) + max(0.0, -batteryW)
        let loadComponent: Double = solarSafe < nightSolarThresholdW ? max(0.0, maxLoadW) : 0.0
        let useW = max(0.0, batteryW) + loadComponent
        let impossible = (solarW != nil || isFrozen) && useW > supplyW + 200.0 + 0.05 * (supplyW + useW)
        let contradicted: Bool
        if let refusedAt = prev.refusedAtMs {
            let changedAfter = changedAtMs == nil || (changedAtMs ?? 0) > refusedAt
            contradicted = !impossible && changedAfter
        } else {
            contradicted = impossible
        }
        guard contradicted else {
            return BatteryPlausibilityState(refusedAtMs: prev.refusedAtMs, againstSinceMs: nil)
        }
        let since = prev.againstSinceMs ?? nowMs
        if oldestReportMs - since < plausibilityConfirmMs {
            return BatteryPlausibilityState(refusedAtMs: prev.refusedAtMs, againstSinceMs: since)
        }
        if impossible {
            return BatteryPlausibilityState(refusedAtMs: nowMs, againstSinceMs: nil)
        }
        return BatteryPlausibilityState(refusedAtMs: nil, againstSinceMs: nil)
    }

    public static func computeArbiterBalanceW(
        gridImportW: Double?,
        batteryChargeW: Double?,
        hasBattery: Bool,
        batteryRefused: Bool
    ) -> Double? {
        guard let g = gridImportW, g.isFinite else { return nil }
        if !hasBattery { return -g }
        guard !batteryRefused, let b = batteryChargeW, b.isFinite else { return nil }
        return b - g
    }

    // MARK: - 1.2 Clear-Sky PV Health

    public struct PvHourlySample: Codable, Equatable, Sendable {
        public let localHour: Int
        public let productionWh: Double
        public let poaIrradianceWhM2: Double
        public let directBeamFraction: Double

        public init(localHour: Int, productionWh: Double, poaIrradianceWhM2: Double, directBeamFraction: Double) {
            self.localHour = localHour
            self.productionWh = productionWh
            self.poaIrradianceWhM2 = poaIrradianceWhM2
            self.directBeamFraction = directBeamFraction
        }
    }

    public struct PvDailyRatio: Codable, Equatable, Sendable {
        public let dateIso: String
        public let ratio: Double
        public let qualifyingHours: Int
        public let totalProductionWh: Double

        public init(dateIso: String, ratio: Double, qualifyingHours: Int, totalProductionWh: Double) {
            self.dateIso = dateIso
            self.ratio = ratio
            self.qualifyingHours = qualifyingHours
            self.totalProductionWh = totalProductionWh
        }
    }

    public struct PvHealthState: Codable, Equatable, Sendable {
        public let baselineRatio: Double?
        public let frozenAlertRatio: Double?
        public let consecutiveLowDays: Int
        public let consecutiveRecoveredDays: Int
        public let alertActive: Bool
        public let alertSinceDate: String?
        public let capacityResetDate: String?
        public let qualifyingDaysCount: Int
        public let latestRatioPct: Int?
        public let summary: String

        public init(
            baselineRatio: Double? = nil,
            frozenAlertRatio: Double? = nil,
            consecutiveLowDays: Int = 0,
            consecutiveRecoveredDays: Int = 0,
            alertActive: Bool = false,
            alertSinceDate: String? = nil,
            capacityResetDate: String? = nil,
            qualifyingDaysCount: Int = 0,
            latestRatioPct: Int? = nil,
            summary: String = "Waiting for 30 clear days"
        ) {
            self.baselineRatio = baselineRatio
            self.frozenAlertRatio = frozenAlertRatio
            self.consecutiveLowDays = consecutiveLowDays
            self.consecutiveRecoveredDays = consecutiveRecoveredDays
            self.alertActive = alertActive
            self.alertSinceDate = alertSinceDate
            self.capacityResetDate = capacityResetDate
            self.qualifyingDaysCount = qualifyingDaysCount
            self.latestRatioPct = latestRatioPct
            self.summary = summary
        }
    }

    public static func computeDailyClearSkyRatio(dateIso: String, samples: [PvHourlySample]) -> PvDailyRatio? {
        let clear = samples.filter {
            (10...15).contains($0.localHour) &&
                $0.directBeamFraction > 0.75 &&
                $0.poaIrradianceWhM2 > 50.0 &&
                $0.productionWh.isFinite &&
                $0.productionWh >= 0.0
        }
        guard clear.count >= 4 else { return nil }
        let prod = clear.reduce(0.0) { $0 + $1.productionWh }
        let irr = clear.reduce(0.0) { $0 + $1.poaIrradianceWhM2 }
        guard irr > 0 else { return nil }
        return PvDailyRatio(dateIso: dateIso, ratio: prod / irr, qualifyingHours: clear.count, totalProductionWh: prod)
    }

    public static func evaluatePvHealth(
        dailyRatios: [PvDailyRatio],
        capacityResetDate: String? = nil,
        prev: PvHealthState = PvHealthState()
    ) -> PvHealthState {
        let resetKey = capacityResetDate ?? ""
        let resetChanged = !resetKey.isEmpty && resetKey != (prev.capacityResetDate ?? "")
        let filtered = dailyRatios.filter { resetKey.isEmpty || $0.dateIso >= resetKey }
        let scoped = Array(filtered.sorted { $0.dateIso < $1.dateIso }.suffix(180))
        if scoped.count < 30 {
            let msg = resetChanged
                ? "Monitoring reset (\(scoped.count)/30 clear days)"
                : "Collecting baseline (\(scoped.count)/30 clear days)"
            return PvHealthState(capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, summary: msg)
        }
        let sortedVals = scoped.map(\.ratio).sorted()
        let p80Idx = min(sortedVals.count - 1, max(0, Int(ceil(0.80 * Double(sortedVals.count))) - 1))
        let p80Ref = sortedVals[p80Idx]
        let activeBase: Double
        if prev.alertActive && !resetChanged {
            activeBase = prev.frozenAlertRatio ?? p80Ref
        } else {
            activeBase = p80Ref
        }
        let threshold = activeBase * 0.90
        let tail = Array(scoped.suffix(3))
        let lowStreak = tail.reversed().prefix { $0.ratio < threshold }.count
        let recStreak = tail.reversed().prefix { $0.ratio >= threshold }.count
        let lastRatio = scoped.last?.ratio ?? 0.0
        let latestPct = activeBase > 0 ? Int(((lastRatio / activeBase) * 100.0).rounded()) : 100
        if resetChanged {
            return PvHealthState(baselineRatio: p80Ref, capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, latestRatioPct: latestPct, summary: "Monitoring reset · \(latestPct)% of baseline")
        }
        if !prev.alertActive && lowStreak >= 3 {
            let sinceDate = tail.first?.dateIso
            return PvHealthState(baselineRatio: p80Ref, frozenAlertRatio: p80Ref, consecutiveLowDays: lowStreak, alertActive: true, alertSinceDate: sinceDate, capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, latestRatioPct: latestPct, summary: "Output down \(max(0, 100 - latestPct))% across 3 clear days")
        }
        if prev.alertActive && recStreak >= 3 {
            return PvHealthState(baselineRatio: p80Ref, frozenAlertRatio: nil, consecutiveRecoveredDays: recStreak, alertActive: false, capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, latestRatioPct: latestPct, summary: "Recovered · \(latestPct)% of baseline")
        }
        if prev.alertActive {
            return PvHealthState(baselineRatio: prev.baselineRatio, frozenAlertRatio: prev.frozenAlertRatio, consecutiveLowDays: lowStreak, consecutiveRecoveredDays: recStreak, alertActive: true, alertSinceDate: prev.alertSinceDate, capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, latestRatioPct: latestPct, summary: "Degraded (\(latestPct)% of frozen baseline)")
        }
        return PvHealthState(baselineRatio: p80Ref, consecutiveLowDays: lowStreak, consecutiveRecoveredDays: recStreak, alertActive: false, capacityResetDate: capacityResetDate, qualifyingDaysCount: scoped.count, latestRatioPct: latestPct, summary: "Healthy · \(latestPct)% of clear-sky capability")
    }

    // MARK: - 1.3 Freshness & Metered Plug Guard

    public static func resolveFreshnessBudgetMs(
        observedCadenceMs: Int64? = nil,
        declaredCadenceMs: Int64? = nil,
        isDedicatedMeter: Bool = false
    ) -> Int64 {
        let obs = observedCadenceMs.flatMap { $0 > 0 ? $0 : nil }
        let dec = declaredCadenceMs.flatMap { $0 > 0 ? $0 : nil }
        guard let base = obs ?? dec else {
            return isDedicatedMeter ? defaultFreshnessMeterMs : defaultFreshnessSlowMs
        }
        let scaled = Int64(Double(base) * cadenceMultiplier)
        return min(maxFreshnessBudgetMs, max(defaultFreshnessMeterMs, scaled))
    }

    public static func isReadingStale(lastUpdatedMs: Int64, nowMs: Int64, budgetMs: Int64) -> Bool {
        if lastUpdatedMs <= 0 { return true }
        return (nowMs - lastUpdatedMs) > max(defaultFreshnessMeterMs, budgetMs)
    }

    public static func isMeteredPowerPlug(domain: String, deviceClass: String?, hasPowerReading: Bool, name: String) -> Bool {
        guard domain.lowercased() == "switch" else { return false }
        let dc = (deviceClass ?? "").lowercased()
        let low = name.lowercased()
        return hasPowerReading || (dc == "outlet" && (low.contains("power") || low.contains("plug") || low.contains("meter")))
    }

    // MARK: - 1.5 Weather Confidence

    public enum WeatherConfidenceLevel: String, Codable, Sendable {
        case high = "High"
        case medium = "Medium"
        case low = "Low"
    }

    public struct WeatherDayConfidence: Codable, Equatable, Sendable {
        public let dateIso: String
        public let rainProbPct: Int?
        public let tempMaxSpreadC: Double?
        public let confidence: WeatherConfidenceLevel
    }

    public static func computeEnsembleConfidence(
        dateIso: String,
        deterministicMaxTemps: [Double],
        ensembleMaxTemps: [Double],
        ensemblePrecipMm: [Double],
        highThresholdC: Double = 2.0,
        lowThresholdC: Double = 5.0
    ) -> WeatherDayConfidence {
        let det = deterministicMaxTemps.filter(\.isFinite).sorted()
        let ens = ensembleMaxTemps.filter(\.isFinite).sorted()
        let prec = ensemblePrecipMm.filter(\.isFinite)
        let interModel = det.count >= 2 ? (det.last! - det.first!) : 0.0
        let ensSpread: Double
        if ens.count >= 2 {
            let p10 = ens[Int((0.10 * Double(ens.count - 1)).rounded())]
            let p90 = ens[Int((0.90 * Double(ens.count - 1)).rounded())]
            ensSpread = p90 - p10
        } else {
            ensSpread = 0.0
        }
        let hasSpread = det.count >= 2 || ens.count >= 2
        let spread: Double? = hasSpread ? max(interModel, ensSpread) : nil
        let rainProb: Int? = prec.isEmpty ? nil : Int((Double(prec.filter { $0 >= 0.5 }.count) * 100.0 / Double(prec.count)).rounded())
        let level: WeatherConfidenceLevel
        if let sp = spread {
            if sp <= highThresholdC {
                level = .high
            } else if sp <= lowThresholdC {
                level = .medium
            } else {
                level = .low
            }
        } else {
            level = .medium
        }
        return WeatherDayConfidence(dateIso: dateIso, rainProbPct: rainProb, tempMaxSpreadC: spread, confidence: level)
    }

    public static func shouldSoftenAutomation(_ confidence: WeatherDayConfidence?) -> Bool {
        confidence?.confidence == .low
    }

    // MARK: - 2.1 IR Amp Ramp Queue

    public struct IrAmpStepQueue: Sendable {
        public let maxPending: Int
        private var pending: Int = 0

        public init(maxPending: Int = 3) { self.maxPending = maxPending }

        public mutating func enqueue(dir: Int) {
            guard dir != 0 else { return }
            let s = dir > 0 ? 1 : -1
            if pending != 0 && (pending > 0) != (s > 0) { pending = 0 }
            pending = max(-maxPending, min(maxPending, pending + s))
        }

        public mutating func takeNextBatch(supportsStepsCount: Bool) -> (Int, Int)? {
            guard pending != 0 else { return nil }
            let dir = pending > 0 ? 1 : -1
            let count = supportsStepsCount ? abs(pending) : 1
            pending -= dir * count
            return (dir, count)
        }

        public mutating func letGo() { pending = 0 }
        public var pendingCount: Int { pending }

        public static func rampDelayMs(stepIndex: Int) -> Int64 {
            if stepIndex <= 0 { return 450 }
            return max(90, Int64(260.0 * pow(0.85, Double(stepIndex - 1))))
        }
    }

    // MARK: - 3.1 ExpectedStates & Cover Motion Estimator

    public struct CoverEstimate: Equatable, Sendable {
        public let positionPct: Int
        public let movingDirection: Int
        public let isEstimated: Bool
    }

    public struct CoverMotionEstimator: Sendable {
        private struct Motion: Sendable { let from: Double; let to: Int; let sinceMs: Int64 }
        private var motions: [String: Motion] = [:]
        public let msPerPercent: Int64
        public let graceMs: Int64

        public init(msPerPercent: Int64 = 250, graceMs: Int64 = 20_000) {
            self.msPerPercent = msPerPercent
            self.graceMs = graceMs
        }

        public mutating func start(entityId: String, currentPct: Int, targetPct: Int, nowMs: Int64) {
            let from = max(0, min(100, currentPct))
            let to = max(0, min(100, targetPct))
            if from == to { motions.removeValue(forKey: entityId) }
            else { motions[entityId] = Motion(from: Double(from), to: to, sinceMs: nowMs) }
        }

        public mutating func stop(entityId: String) { motions.removeValue(forKey: entityId) }

        public mutating func view(entityId: String, reportedPct: Int, reportedState: String, nowMs: Int64) -> CoverEstimate {
            let clamped = max(0, min(100, reportedPct))
            guard let m = motions[entityId] else { return CoverEstimate(positionPct: clamped, movingDirection: 0, isEstimated: false) }
            let travelMs = Int64(abs(Double(m.to) - m.from) * Double(msPerPercent))
            let low = reportedState.lowercased()
            let moving = low == "opening" || low == "closing"
            if clamped == m.to || (!moving && nowMs - m.sinceMs > travelMs + graceMs) {
                motions.removeValue(forKey: entityId)
                return CoverEstimate(positionPct: clamped, movingDirection: 0, isEstimated: false)
            }
            let done = travelMs <= 0 ? 1.0 : max(0.0, min(1.0, Double(nowMs - m.sinceMs) / Double(travelMs)))
            let est = m.from + (Double(m.to) - m.from) * done
            let up = m.to > Int(m.from)
            let rawPos = up ? max(est, Double(min(clamped, m.to))) : min(est, Double(max(clamped, m.to)))
            return CoverEstimate(positionPct: max(0, min(100, Int(rawPos.rounded()))), movingDirection: up ? 1 : -1, isEstimated: true)
        }
    }

    // MARK: - 3.2 Load-Shedding & Open-Window Holds

    public struct ShedHold: Codable, Equatable, Sendable {
        public let entityId: String
        public let reason: String
        public let previousMode: String
        public let heldSinceMs: Int64

        public init(entityId: String, reason: String, previousMode: String = "", heldSinceMs: Int64 = 0) {
            self.entityId = entityId
            self.reason = reason
            self.previousMode = previousMode
            self.heldSinceMs = heldSinceMs
        }
    }

    public struct LoadSheddingConfig: Codable, Equatable, Sendable {
        public let enabled: Bool
        public let subscribedPowerW: Double
        public let shedThresholdPct: Int
        public let restoreThresholdPct: Int
        public let priorityEntityIds: [String]

        public init(enabled: Bool = false, subscribedPowerW: Double = 12_000, shedThresholdPct: Int = 90, restoreThresholdPct: Int = 78, priorityEntityIds: [String] = []) {
            self.enabled = enabled
            self.subscribedPowerW = subscribedPowerW
            self.shedThresholdPct = shedThresholdPct
            self.restoreThresholdPct = restoreThresholdPct
            self.priorityEntityIds = priorityEntityIds
        }
    }

    // MARK: - 3.4 TLS Pinning & 3.5 Floorplan Proposal Validation

    public struct TlsCertPin: Codable, Equatable, Sendable {
        public let hostPort: String
        public let sha256Hex: String
        public init(hostPort: String, sha256Hex: String) {
            self.hostPort = hostPort.lowercased()
            self.sha256Hex = sha256Hex.lowercased()
        }
    }

    public enum TlsPinVerdict: Equatable, Sendable { case matched, unpinned, mismatch }

    public static func verifyTlsPin(hostPort: String, presentedSha256: String, pins: [String: TlsCertPin]) -> TlsPinVerdict {
        guard let pin = pins[hostPort.lowercased()] else { return .unpinned }
        let a = Array(pin.sha256Hex.lowercased().utf8)
        let b = Array(presentedSha256.lowercased().utf8)
        guard a.count == b.count else { return .mismatch }
        var diff: UInt8 = 0
        for i in 0..<a.count { diff |= a[i] ^ b[i] }
        return diff == 0 ? .matched : .mismatch
    }

    public struct FloorplanProposal: Codable, Equatable, Sendable {
        public let id: String
        public let createdAtMs: Int64
        public let summary: String
        public let roomCount: Int
    }

    public static func validateProposalSize(_ rawJson: String) -> Bool {
        rawJson.utf8.count <= maxProposalBytes && !rawJson.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
}

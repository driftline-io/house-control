import XCTest
@testable import HouseCore

final class EnergyArbiterAndReliabilityTests: XCTestCase {
    func testBatteryPlausibilityAndBalance() {
        let s0 = EnergyArbiterAndReliability.evaluateBatteryPlausibility(
            batteryW: 5000, gridW: 0, solarW: 0, maxLoadW: 500,
            unchangedMs: nil, nowMs: 1_000, oldestReportMs: 1_000, changedAtMs: 1_000
        )
        XCTAssertFalse(s0.refused)
        let s1 = EnergyArbiterAndReliability.evaluateBatteryPlausibility(
            batteryW: 5000, gridW: 0, solarW: 0, maxLoadW: 500,
            unchangedMs: nil, nowMs: 125_000, oldestReportMs: 125_000, changedAtMs: 125_000, prev: s0
        )
        XCTAssertTrue(s1.refused)
        XCTAssertNil(EnergyArbiterAndReliability.computeArbiterBalanceW(gridImportW: -2000, batteryChargeW: 5000, hasBattery: true, batteryRefused: true))
        XCTAssertEqual(EnergyArbiterAndReliability.computeArbiterBalanceW(gridImportW: -1500, batteryChargeW: nil, hasBattery: false, batteryRefused: false), 1500)
    }

    func testPvHealthP80FrozenReferenceAndReset() {
        let samples = (10...14).map { EnergyArbiterAndReliability.PvHourlySample(localHour: $0, productionWh: 800, poaIrradianceWhM2: 800, directBeamFraction: 0.9) }
        let ratio = EnergyArbiterAndReliability.computeDailyClearSkyRatio(dateIso: "2026-10-01", samples: samples)
        XCTAssertNotNil(ratio)
        XCTAssertEqual(ratio!.ratio, 1.0, accuracy: 0.001)

        let base = (1...30).map { d in EnergyArbiterAndReliability.PvDailyRatio(dateIso: String(format: "2026-09-%02d", d), ratio: 1.0, qualifyingHours: 5, totalProductionWh: 4000) }
        let healthy = EnergyArbiterAndReliability.evaluatePvHealth(dailyRatios: base)
        XCTAssertFalse(healthy.alertActive)

        let low = base + [
            EnergyArbiterAndReliability.PvDailyRatio(dateIso: "2026-10-01", ratio: 0.75, qualifyingHours: 5, totalProductionWh: 3000),
            EnergyArbiterAndReliability.PvDailyRatio(dateIso: "2026-10-02", ratio: 0.74, qualifyingHours: 5, totalProductionWh: 2960),
            EnergyArbiterAndReliability.PvDailyRatio(dateIso: "2026-10-03", ratio: 0.73, qualifyingHours: 5, totalProductionWh: 2920),
        ]
        let alert = EnergyArbiterAndReliability.evaluatePvHealth(dailyRatios: low, prev: healthy)
        XCTAssertTrue(alert.alertActive)
        XCTAssertEqual(alert.frozenAlertRatio, 1.0)

        let reset = EnergyArbiterAndReliability.evaluatePvHealth(dailyRatios: low, capacityResetDate: "2026-10-03", prev: alert)
        XCTAssertFalse(reset.alertActive)
        XCTAssertEqual(reset.qualifyingDaysCount, 1)
    }

    func testFreshnessWeatherIrCoverTlsAndProposal() {
        XCTAssertEqual(EnergyArbiterAndReliability.resolveFreshnessBudgetMs(observedCadenceMs: 10_000), 120_000)
        XCTAssertTrue(EnergyArbiterAndReliability.isReadingStale(lastUpdatedMs: 1_000, nowMs: 200_000, budgetMs: 120_000))
        XCTAssertTrue(EnergyArbiterAndReliability.isMeteredPowerPlug(domain: "switch", deviceClass: "outlet", hasPowerReading: false, name: "Dryer Plug"))

        let conf = EnergyArbiterAndReliability.computeEnsembleConfidence(
            dateIso: "2026-10-01", deterministicMaxTemps: [18, 27], ensembleMaxTemps: [17, 21, 28], ensemblePrecipMm: [0, 1, 2]
        )
        XCTAssertEqual(conf.confidence, .low)
        XCTAssertTrue(EnergyArbiterAndReliability.shouldSoftenAutomation(conf))

        var q = EnergyArbiterAndReliability.IrAmpStepQueue(maxPending: 3)
        for _ in 0..<5 { q.enqueue(dir: 1) }
        XCTAssertEqual(q.pendingCount, 3)
        q.letGo()
        XCTAssertEqual(q.pendingCount, 0)
        XCTAssertEqual(EnergyArbiterAndReliability.IrAmpStepQueue.rampDelayMs(stepIndex: 0), 450)

        var est = EnergyArbiterAndReliability.CoverMotionEstimator(msPerPercent: 250, graceMs: 20_000)
        est.start(entityId: "cover.living", currentPct: 0, targetPct: 100, nowMs: 1_000)
        let mid = est.view(entityId: "cover.living", reportedPct: 0, reportedState: "opening", nowMs: 13_500)
        XCTAssertTrue(mid.isEstimated && mid.positionPct >= 45 && mid.positionPct <= 55)

        let pins = ["ha.local:8123": EnergyArbiterAndReliability.TlsCertPin(hostPort: "ha.local:8123", sha256Hex: "deadbeef")]
        XCTAssertEqual(EnergyArbiterAndReliability.verifyTlsPin(hostPort: "ha.local:8123", presentedSha256: "DEADBEEF", pins: pins), .matched)
        XCTAssertEqual(EnergyArbiterAndReliability.verifyTlsPin(hostPort: "ha.local:8123", presentedSha256: "00000000", pins: pins), .mismatch)
        XCTAssertEqual(EnergyArbiterAndReliability.verifyTlsPin(hostPort: "other:8123", presentedSha256: "deadbeef", pins: pins), .unpinned)

        XCTAssertTrue(EnergyArbiterAndReliability.validateProposalSize("{\"id\":\"p1\"}"))
        XCTAssertFalse(EnergyArbiterAndReliability.validateProposalSize(String(repeating: "a", count: 70_000)))
    }
}

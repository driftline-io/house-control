import XCTest
@testable import HouseCore

final class LightAndEnergyWatchTests: XCTestCase {
    func testSunClampsOvernightSkipRingAndRescue() {
        let spec = ScheduleTimeSpec(kind: .sunset, sunOffsetMin: -240, notBeforeMinutes: 990)
        XCTAssertEqual(LightScheduleEngine.resolveMinuteOfDay(spec, sunriseMin: 390, sunsetMin: 1080), 990)

        let r1 = LightScheduleRule(
            id: "r1",
            name: "Porch",
            days: [6],
            start: ScheduleTimeSpec(kind: .fixed, hour: 22, minute: 0),
            autoOff: ScheduleTimeSpec(kind: .fixed, hour: 2, minute: 0),
            floorIds: ["ground"]
        )
        let r2 = LightScheduleRule(
            id: "r2",
            name: "Early",
            days: [0],
            start: ScheduleTimeSpec(kind: .fixed, hour: 1, minute: 0),
            autoOff: ScheduleTimeSpec(kind: .fixed, hour: 3, minute: 0),
            areaIds: ["foyer"]
        )
        let candidates = [
            LightCapabilityCandidate(entityId: "light.hall", areaId: "foyer", supportedFeatures: 32, minColorTempKelvin: 2200, maxColorTempKelvin: 4000),
            LightCapabilityCandidate(entityId: "light.grp", areaId: "foyer", isGroupWrapper: true),
        ]
        let conflicts = LightScheduleEngine.detectConflicts(rules: [r1, r2], candidates: candidates, floorByArea: ["foyer": "ground"])
        XCTAssertEqual(conflicts.count, 1)
        XCTAssertEqual(conflicts[0].overlapMinutes, 60)

        let steps = LightScheduleEngine.buildFadeSteps(startPct: 80, targetPct: 0, durationSec: 60)
        XCTAssertTrue(steps.last?.omitTransitionOnFinalOff == true)
        let j1 = LightScheduleEngine.applyPairedVacationJitter(startMin: 1080, endMin: 1320, maxJitterMin: 45, seedKey: "porch", dateIso: "2026-12-28")
        let j2 = LightScheduleEngine.applyPairedVacationJitter(startMin: 1080, endMin: 1320, maxJitterMin: 45, seedKey: "porch", dateIso: "2026-12-28")
        XCTAssertEqual(j1.0, j2.0)
        XCTAssertEqual(j1.1, j2.1)
    }

    func testFuseHeadroomGoodMomentDebounceAndMeterReset() {
        let stale = EnergyWatchEngine.evaluateFuseHeadroom(
            phases: [PhaseLoadReading(name: "L1", amp: 23.0, watt: 5290)],
            fuseAmps: 25,
            protectionActive: true,
            measuredAtMs: 100_000,
            nowMs: 500_000
        )
        XCTAssertTrue(stale.stale)
        XCTAssertFalse(stale.guarded)

        let gm = EnergyWatchEngine.evaluateGoodMoment(
            slots: [SpotPriceSlot(startEpochSec: 0, buyPerKwh: -0.05)],
            nowSec: 60,
            cheapThreshold: 0.10,
            previousWasGood: false,
            previousWasAvailable: false
        )
        XCTAssertTrue(gm.isGoodNow)
        XCTAssertFalse(gm.triggerRisingEdge)

        var m = EnergyWatchEngine.recordMeterReading(prior: nil, sensorId: "sensor.grid", tsSec: 0, value: 100)
        m = EnergyWatchEngine.recordMeterReading(prior: m, sensorId: "sensor.grid", tsSec: 900, value: 102)
        m = EnergyWatchEngine.recordMeterReading(prior: m, sensorId: "sensor.grid", tsSec: 1800, value: 2)
        XCTAssertFalse(m.uncertainQuarters.isEmpty)
        XCTAssertTrue("light_schedules" == HouseControlProtocol.trackedSections.first { $0 == "light_schedules" })
    }
}

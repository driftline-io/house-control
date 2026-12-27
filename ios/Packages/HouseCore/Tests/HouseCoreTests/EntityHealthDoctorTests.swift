import XCTest
@testable import HouseCore

final class EntityHealthDoctorTests: XCTestCase {
    private let nowMs: Int64 = 1_700_000_000_000

    func testBlankRefsProduceZeroAlarms() {
        let cfg = EntityConfig()
        let report = EntityDoctorAdapter.scan(config: cfg, entities: [:], areaOf: [:], nowMs: nowMs)
        XCTAssertEqual(report.scannedRefs, 0)
        XCTAssertEqual(report.totalIssues, 0)
        XCTAssertTrue(report.suggestedPatches.isEmpty)
    }

    func testMissingEntitySuggestsUniquePatchAndExplicitApplyDoesNotMutateInput() {
        let nowSec = Double(nowMs) / 1000.0
        var cfg = EntityConfig()
        cfg.pvPower = "sensor.roof_solar_power"
        cfg.dishwasherState = ""
        cfg.evs = [EvConfig(name: "Model Y", batteryLevel: "sensor.model_y_battery")]

        let entities: [String: Entity] = [
            "sensor.roof_solar_power_2": Entity(
                id: "sensor.roof_solar_power_2",
                state: "3200",
                attrs: ["friendly_name": .string("Solar " + "eyJhbGciOiJ" + "IUzI1NiJ9.payload123.sig456 https://secret.lan/?token=abc")],
                lastChanged: nowSec - 30
            ),
            "sensor.model_y_battery": Entity(
                id: "sensor.model_y_battery",
                state: "80",
                attrs: ["friendly_name": .string("Model Y Battery")],
                lastChanged: nowSec - 30
            ),
            "light.porch_unassigned": Entity(
                id: "light.porch_unassigned",
                state: "off",
                attrs: ["friendly_name": .string("Porch Light")],
                lastChanged: nowSec - 30
            ),
        ]

        let report = EntityDoctorAdapter.scan(
            config: cfg,
            entities: entities,
            areaOf: [
                "sensor.roof_solar_power_2": "utility",
                "sensor.model_y_battery": "garage",
            ],
            nowMs: nowMs
        )
        XCTAssertEqual(cfg.pvPower, "sensor.roof_solar_power")
        XCTAssertEqual(report.scannedRefs, 2)
        XCTAssertEqual(report.missingIssues.count, 1)
        XCTAssertEqual(report.unassignedAreaIssues.first?.entityId, "light.porch_unassigned")
        guard let patch = report.missingIssues.first?.patch else {
            return XCTFail("Expected unambiguous replacement patch")
        }
        XCTAssertEqual(patch.toEntityId, "sensor.roof_solar_power_2")
        XCTAssertFalse(patch.candidateName.contains("eyJhbG"))
        XCTAssertFalse(patch.candidateName.contains("secret.lan"))

        let patched = EntityDoctorAdapter.applyPatch(config: cfg, patch: patch)
        XCTAssertEqual(patched.pvPower, "sensor.roof_solar_power_2")
        XCTAssertEqual(patched.resolvedEvs().first?.batteryLevel, "sensor.model_y_battery")
        XCTAssertEqual(patched.dishwasherState, "")
    }
}

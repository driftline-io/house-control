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

    func testScanCoversPetBatonsDepartureDoorbellOpenerVacationAndSharedLiving() {
        let nowSec = Double(nowMs) / 1000.0
        var cfg = EntityConfig()
        cfg.doorbellOpenerEntity = "lock.gate_old"
        cfg.vacationModeEntity = "input_boolean.holiday_old"
        cfg.petGuardian = PetGuardianConfig(sunsetLightEntityId: "light.porch_old", petCameraId: "camera.pet")
        cfg.batons = BatonConfig(batons: [HouseholdBaton(id: "b1", title: "Meds", autoSensorEntityId: "binary_sensor.med_lid")])
        cfg.departureArrival = DepartureArrivalConfig(pathwayLightIds: ["light.path_1"], welcomeLightIds: ["light.entry_1"])
        cfg.sharedLiving = SharedLivingConfig(subMeters: [SubMeterGroup(id: "flat", name: "Flat", entityIds: ["sensor.flat_w"])])

        let entities: [String: Entity] = [
            "lock.gate_old_2": Entity(id: "lock.gate_old_2", state: "locked", attrs: [:], lastChanged: nowSec - 10),
            "input_boolean.holiday_old_2": Entity(id: "input_boolean.holiday_old_2", state: "off", attrs: [:], lastChanged: nowSec - 10),
            "light.porch_old_2": Entity(id: "light.porch_old_2", state: "off", attrs: [:], lastChanged: nowSec - 10),
            "camera.pet": Entity(id: "camera.pet", state: "idle", attrs: [:], lastChanged: nowSec - 10),
            "binary_sensor.med_lid": Entity(id: "binary_sensor.med_lid", state: "off", attrs: [:], lastChanged: nowSec - 10),
            "light.path_1": Entity(id: "light.path_1", state: "off", attrs: [:], lastChanged: nowSec - 10),
            "light.entry_1": Entity(id: "light.entry_1", state: "off", attrs: [:], lastChanged: nowSec - 10),
            "sensor.flat_w": Entity(id: "sensor.flat_w", state: "95", attrs: [:], lastChanged: nowSec - 10),
        ]
        let report = EntityDoctorAdapter.scan(config: cfg, entities: entities, areaOf: [:], nowMs: nowMs)
        XCTAssertEqual(report.scannedRefs, 8)
        XCTAssertEqual(report.missingIssues.count, 3)
        let patched = report.suggestedPatches.reduce(cfg) { acc, patch in
            EntityDoctorAdapter.applyPatch(config: acc, patch: patch)
        }
        XCTAssertEqual(patched.doorbellOpenerEntity, "lock.gate_old_2")
        XCTAssertEqual(patched.vacationModeEntity, "input_boolean.holiday_old_2")
        XCTAssertEqual(patched.petGuardian.sunsetLightEntityId, "light.porch_old_2")
    }
}

import XCTest
@testable import HouseCore

final class PresenceAndLatterTests: XCTestCase {
    func testCloudAdFilteringAndCarryArbitration() {
        XCTAssertFalse(PresenceAndLatter.classifyBleAdvertisement(manufacturerId: 0x004C, payloadType: 0x12).accepted)
        XCTAssertFalse(PresenceAndLatter.classifyBleAdvertisement(serviceUuid: "feaa", frameType: 0x40).accepted)
        XCTAssertEqual(PresenceAndLatter.classifyBleAdvertisement(irk: "00112233445566778899aabbccddeeff"), .privateBleIrk)

        let chargingPhone = CarryDeviceCandidate(deviceId: "phone", personId: "person.alex", deviceKind: .unpluggedPhone, isChargingOrDocked: true, areaId: "bedroom", confidencePct: 98, lastUpdatedMs: 2000)
        let wearable = CarryDeviceCandidate(deviceId: "watch", personId: "person.alex", deviceKind: .unpluggedWearable, isChargingOrDocked: false, areaId: "kitchen", confidencePct: 80, lastUpdatedMs: 1500)
        let won = PresenceAndLatter.arbitratePersonDevices([chargingPhone, wearable])
        XCTAssertEqual(won?.deviceId, "watch")
        XCTAssertEqual(won?.areaId, "kitchen")
    }

    func testFailClosedFusionExcludesOwnEntitiesAndCalibratesLuxAndBackup() {
        let occ = PresenceAndLatter.evaluateAreaOccupancy(
            areaId: "kitchen",
            mode: .bleAndSensor,
            thresholdPct: 50,
            bleConfidencePct: 88,
            binarySensors: [
                PresenceBinarySensorReading(entityId: "binary_sensor.house_control_kitchen_occupancy", isOn: true, deviceClass: "occupancy"),
                PresenceBinarySensorReading(entityId: "binary_sensor.kitchen_motion", isOn: false, deviceClass: "motion"),
            ]
        )
        XCTAssertFalse(occ.occupied)
        XCTAssertEqual(occ.sensorCount, 1)

        let lux = PresenceAndLatter.calibrateLuxThresholds([1.0, 1.5, 2.0, 2.5, 3.0, 12.0, 18.0, 25.0, 42.0, 65.0, 80.0, 110.0])
        XCTAssertTrue(lux.ok)
        XCTAssertGreaterThanOrEqual(lux.exitAboveLux, lux.enterBelowLux + 3.0)

        let goodBackup: JSONValue = .object(["schema": .string("house_control.backup.v1"), "shared_config": .object(["homeName": .string("Oakridge")])])
        let leakedBackup: JSONValue = .object(["schema": .string("house_control.backup.v1"), "shared_config": .object(["api_token": .string("bad")])])
        XCTAssertTrue(PresenceAndLatter.isValidPortableBackup(goodBackup))
        XCTAssertFalse(PresenceAndLatter.isValidPortableBackup(leakedBackup))
    }

    func testProtocolParsesPresenceStateDelta() {
        XCTAssertTrue(HouseControlProtocol.trackedSections.contains("presence_state"))
        XCTAssertTrue(HouseControlProtocol.expectedCapabilities.contains("portable_backup"))

        let deltaObj: JSONObject = [
            "version": .int(10),
            "updated_at_ms": .int(20_000),
            "changed": .array([.string("presence_state")]),
            "presence_state": .object([
                "updated_at_ms": .int(20_000),
                "areas": .object([
                    "kitchen": .object([
                        "area_id": .string("kitchen"),
                        "area_name": .string("Kitchen"),
                        "occupied": .bool(true),
                        "confidence_pct": .int(90),
                        "mode": .string("weighted"),
                        "occupants": .array([.string("Alex")]),
                    ])
                ]),
                "people": .object([
                    "person.alex": .object([
                        "person_id": .string("person.alex"),
                        "person_name": .string("Alex"),
                        "area_id": .string("kitchen"),
                        "area_name": .string("Kitchen"),
                        "carry_kind": .string("unplugged_wearable"),
                        "confidence_pct": .int(90),
                    ])
                ]),
            ]),
        ]
        let delta = HouseControlProtocol.parseDeltaEvent(deltaObj)
        let snap = HouseControlProtocol.applyDelta(current: HouseControlProtocol.StateSnapshot(), delta: delta)
        XCTAssertEqual(snap.presenceState.areas["kitchen"]?.occupied, true)
        XCTAssertEqual(snap.presenceState.people["person.alex"]?.areaId, "kitchen")
    }
}

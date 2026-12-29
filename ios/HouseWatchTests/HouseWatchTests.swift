import XCTest
@testable import HouseCore
@testable import HouseWatch

final class HouseWatchTests: XCTestCase {
    func testWatchRoutesAreHashableAndDistinct() {
        let routes: Set<WatchRoute> = [
            .rooms, .room("living"), .lightDimmer("light.lamp"),
            .climate, .climateDial("climate.ac"), .ev, .energy, .security, .family, .setup,
        ]
        XCTAssertEqual(routes.count, 10)
    }

    func testWatchEvAndFamilyModelsPreserveValues() {
        let ev = WatchEvCardModel(
            id: "ev_1",
            name: "Car",
            batteryPct: 82,
            rangeKm: 340,
            rangeUnit: "km",
            stateLabel: "Parked",
            speedKmh: 0,
            chargeKw: nil,
            locked: true,
            climateOn: false,
            insideTempC: 21.5,
            lockEntityId: "lock.car",
            climateEntityId: "climate.car",
            chargePortEntityId: nil,
            frunkEntityId: nil,
            trunkEntityId: nil,
            wakeEntityId: nil
        )
        XCTAssertEqual(ev.name, "Car")
        XCTAssertEqual(ev.locked, true)

        let member = WatchFamilyMember(
            id: "person.alex",
            name: "Alex",
            locationLabel: "Home",
            isHome: true,
            isPaused: false,
            batteryPct: 76
        )
        XCTAssertTrue(member.isHome)
        XCTAssertEqual(member.batteryPct, 76)
    }

    func testWatchSharedAccessAndProtocolCompatibilityAndBedtimeHelpers() {
        let expired = UserAccessPolicy(
            userId: "u_kid",
            enabled: true,
            allowedTabs: ["Areas"],
            expiresAtMs: 1_000,
            allowedSubViews: ["rooms"]
        )
        XCTAssertTrue(UserAccessControl.allowedSubViews(policy: expired, nowMs: 2_000).isEmpty)

        XCTAssertTrue(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "2.1.0", serverMinClient: "2.0.0").compatible)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "3.0.0", serverMinClient: "3.0.0").compatible)

        let plan = BedtimeQuietCheckEngine.evaluate(
            areas: [BedtimeQuietCheckEngine.SimpleArea(id: "bed", name: "Kids Bedroom")],
            lights: [BedtimeQuietCheckEngine.SimpleLight(id: "light.kid", name: "Lamp", areaId: "bed", isOn: true, brightnessPct: 90)]
        )
        XCTAssertEqual(plan.dimLightIds, ["light.kid"])
        XCTAssertEqual(HouseUnits.cToF(20.0), 68.0, accuracy: 0.01)
    }
}

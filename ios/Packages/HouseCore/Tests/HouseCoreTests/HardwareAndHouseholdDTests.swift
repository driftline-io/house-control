import XCTest
@testable import HouseCore

final class HardwareAndHouseholdDTests: XCTestCase {

    func testHardwareIdRedactorMasksMacIpAndCoordsOnlyWhenEnabled() {
        XCTAssertEqual(HardwareIdRedactor.maskMac("aa:bb:cc:dd:ee:ff", redact: false), "aa:bb:cc:dd:ee:ff")
        XCTAssertEqual(HardwareIdRedactor.maskMac("aa:bb:cc:dd:ee:ff", redact: true), "aa:bb:••:••:••:ff")
        XCTAssertEqual(HardwareIdRedactor.maskIp("192.168.1.42", redact: false), "192.168.1.42")
        XCTAssertEqual(HardwareIdRedactor.maskIp("192.168.1.42", redact: true), "192.168.•••.•••")
        XCTAssertEqual(HardwareIdRedactor.maskIp("fe80::1ff:fe23", redact: true), "fe80::••••")
        XCTAssertEqual(HardwareIdRedactor.maskCoords(lat: -33.8688, lon: 151.2093, redact: false), "-33.8688, 151.2093")
        XCTAssertEqual(HardwareIdRedactor.maskCoords(lat: -33.8688, lon: 151.2093, redact: true), "Location hidden")
        XCTAssertNil(HardwareIdRedactor.maskCoords(lat: nil, lon: 151.0, redact: true))
    }

    func testNightSkyEphemerisAndProjection() {
        let jd = NightSkyEngine.julianDate(epochSec: 1_700_000_000.0)
        let lst = NightSkyEngine.localSiderealDegrees(jd: jd, lonDeg: 151.2093)
        let moon = NightSkyEngine.moonPosition(jd: jd)
        XCTAssertFalse(moon.phaseName.isEmpty)
        XCTAssertTrue(moon.phase >= 0.0 && moon.phase < 1.0)
        let planets = NightSkyEngine.planetPositions(jd: jd)
        XCTAssertEqual(planets.count, 5)
        let sirius = NightSkyEngine.brightStars.first { $0.name == "Sirius" }!
        let hz = NightSkyEngine.equatorialToHorizontal(raHours: sirius.raHours, decDeg: sirius.decDeg, lstDeg: lst, latDeg: -33.8688)
        let pt = NightSkyEngine.projectLookingUp(altDeg: hz.altDeg, azDeg: hz.azDeg, cx: 200, cy: 200, skyR: 160)
        XCTAssertTrue(pt.x.isFinite && pt.y.isFinite)
    }

    func testHouseholdDCareLogDoubleDoseNotifyAndLowBatteryFilter() {
        let nowMs: Int64 = 1_700_000_000_000
        let medsDone = HouseholdBaton(id: "meds", title: "Daily Meds", doneAtMs: nowMs - 1_200_000, doneBy: "Alice")
        let dogDue = HouseholdBaton(id: "dog", title: "Feed Dog", doneAtMs: 0, doneBy: "")
        let warn = HouseholdDFeatures.evaluateDoubleDose(baton: medsDone, nowMs: nowMs)
        XCTAssertEqual(warn?.lastActor, "Alice")
        XCTAssertEqual(warn?.minutesAgo, 20)
        XCTAssertNil(HouseholdDFeatures.evaluateDoubleDose(baton: dogDue, nowMs: nowMs))

        let log = HouseholdDFeatures.buildCareLog(batons: [dogDue, medsDone], nowMs: nowMs)
        XCTAssertEqual(log.first?.title, "Daily Meds")
        XCTAssertFalse(log.first?.isDue ?? true)
        XCTAssertTrue(log.last?.isDue ?? false)

        let entities: [String: Entity] = [
            "person.maya": Entity(id: "person.maya", state: "home", attrs: ["friendly_name": .string("Maya"), "source": .string("device_tracker.maya_iphone")], lastChanged: Double(nowMs) / 1000.0 - 60),
            "sensor.home_battery_soc": Entity(id: "sensor.home_battery_soc", state: "15", attrs: ["friendly_name": .string("Home Battery"), "device_class": .string("battery")]),
            "sensor.front_door_lock_battery": Entity(id: "sensor.front_door_lock_battery", state: "12", attrs: ["friendly_name": .string("Front Door Battery"), "device_class": .string("battery")]),
        ]
        let svc = HouseholdDFeatures.findNotifyServiceForPerson(
            personId: "person.maya",
            personName: "Maya",
            notifyServices: ["mobile_app_luke_phone", "mobile_app_maya_iphone"],
            entities: entities
        )
        XCTAssertEqual(svc, "mobile_app_maya_iphone")

        let lowBats = HouseholdDFeatures.scanLowBatteries(entities: entities, lowThreshold: 25)
        XCTAssertEqual(lowBats.map(\.entityId), ["sensor.front_door_lock_battery"])

        var cfg = AppConfig()
        cfg.entities.familyLocator.hiddenPersonIds = []
        let moments = HouseholdDFeatures.activeWallMoments(config: cfg, entities: entities, hourOfDay: 19, nowMs: nowMs)
        XCTAssertTrue(moments.contains { $0.id == "welcome_person.maya" })
    }

    func testEntityConfigCrossPlatformWasteBinsUpkeepAndVisitsRoundTrip() throws {
        var ec = EntityConfig()
        ec.wasteBins = [WasteBin(id: "bin_1", label: "Recycling", colorHex: 0xFFFACC15, nextDateIso: "2026-12-30", entityId: "sensor.bin_recycling")]
        ec.upkeepTasks = [UpkeepTask(id: "u1", title: "HVAC Filter", category: "hvac", intervalDays: 90, lastDoneMs: 1_700_000_000_000)]
        ec.frontDoorVisits = [FrontDoorVisit(id: "v1", ts: 1_700_000_123_000, label: "Courier", classification: "delivery", cameraEntity: "camera.front_door")]
        ec.lowBatteryThresholdPct = 20

        var cfg = AppConfig(motionLevel: "still", dimScheduleEnabled: true, dimStartHour: 22, dimEndHour: 6, redactHardwareIds: true)
        cfg.entities = ec

        let data = try JSONEncoder().encode(cfg)
        let decoded = try JSONDecoder().decode(AppConfig.self, from: data)
        XCTAssertEqual(decoded.motionLevel, "still")
        XCTAssertTrue(decoded.dimScheduleEnabled)
        XCTAssertTrue(decoded.redactHardwareIds)
        XCTAssertEqual(decoded.entities.wasteBins.first?.label, "Recycling")
        XCTAssertEqual(decoded.entities.upkeepTasks.first?.title, "HVAC Filter")
        XCTAssertEqual(decoded.entities.frontDoorVisits.first?.cameraEntity, "camera.front_door")
        XCTAssertEqual(decoded.entities.lowBatteryThresholdPct, 20)
    }
}

import XCTest
@testable import HouseCore

final class HouseholdLivingAndModesTests: XCTestCase {

    private func makeEnt(
        id: String,
        state: String,
        name: String? = nil,
        attrs: JSONObject = [:],
        lastChangedSec: Double = 1_700_000_000.0
    ) -> Entity {
        var map = attrs
        map["friendly_name"] = .string(name ?? id)
        return Entity(id: id, state: state, attrs: map, lastChanged: lastChangedSec)
    }

    func testLegacyJsonDecodesWithDefaults() throws {
        let legacy = Data(#"{"homeName":"Legacy","haLocalUrl":"http://192.168.1.5:8123"}"#.utf8)
        let cfg = try JSONDecoder().decode(AppConfig.self, from: legacy)
        XCTAssertEqual(cfg.uiMode, AppConfig.uiModeStandard)
        XCTAssertTrue(cfg.savedHomes.isEmpty)
        XCTAssertFalse(cfg.entities.petGuardian.enabled)
        XCTAssertFalse(cfg.entities.guestStay.enabled)

        let pol = try JSONDecoder().decode(UserAccessPolicy.self, from: Data(#"{"userId":"u1"}"#.utf8))
        XCTAssertEqual(pol.uiMode, "")
        XCTAssertFalse(pol.hideExactGps)
    }

    func testPassTheBatonCycleToggleAndSnooze() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let dt = cal.date(from: DateComponents(year: 2026, month: 6, day: 15, hour: 19, minute: 30))!
        let nowMs = Int64(dt.timeIntervalSince1970 * 1000)

        let feed = HouseholdBaton(id: "feed_pets", title: "Feed Pets", resetSchedule: "twice_daily", resetHour: 5, secondResetHour: 17, nudgeAfterHour: 19)
        let cfg = AppConfig(entities: EntityConfig(batons: BatonConfig(batons: [feed])))

        let initial = HouseholdLivingEngine.evaluateBatons(config: cfg, entities: [:], nowMs: nowMs, timeZone: cal.timeZone)
        XCTAssertEqual(initial.count, 1)
        XCTAssertFalse(initial[0].isDone)
        XCTAssertTrue(initial[0].isOverdue)

        let toggled = HouseholdLivingEngine.toggleBaton(feed, currentlyDone: false, actorName: "Alex", nowMs: nowMs)
        let doneCfg = AppConfig(entities: EntityConfig(batons: BatonConfig(batons: [toggled])))
        let after = HouseholdLivingEngine.evaluateBatons(config: doneCfg, entities: [:], nowMs: nowMs + 60_000, timeZone: cal.timeZone)
        XCTAssertTrue(after[0].isDone)
        XCTAssertFalse(after[0].isOverdue)
    }

    func testPreFlightRespectsPetGuardianAndGuestStay() {
        let nowMs: Int64 = 1_700_000_000_000
        let entities: [String: Entity] = [
            "lock.front": makeEnt(id: "lock.front", state: "unlocked", name: "Front Door"),
            "climate.living": makeEnt(id: "climate.living", state: "cool", name: "Living AC"),
            "person.alex": makeEnt(id: "person.alex", state: "not_home", name: "Alex"),
        ]
        let base = HouseholdLivingEngine.evaluatePreFlightCheck(config: AppConfig(), entities: entities, rainSoon: true, nowMs: nowMs)
        XCTAssertFalse(base.allClear)
        XCTAssertTrue(base.items.contains { $0.id == "pf_climate" })

        let petCfg = AppConfig(entities: EntityConfig(petGuardian: PetGuardianConfig(enabled: true, manualArmed: true)))
        let withPets = HouseholdLivingEngine.evaluatePreFlightCheck(config: petCfg, entities: entities, nowMs: nowMs)
        XCTAssertFalse(withPets.items.contains { $0.id == "pf_climate" })
    }

    func testSplitArrivalMidnightWrap() {
        XCTAssertTrue(HouseholdLivingEngine.isHourInWrapWindow(23, startHour: 22, endHour: 6))
        XCTAssertTrue(HouseholdLivingEngine.isHourInWrapWindow(3, startHour: 22, endHour: 6))
        XCTAssertFalse(HouseholdLivingEngine.isHourInWrapWindow(15, startHour: 22, endHour: 6))
    }

    func testAdaptiveUiModeAndGpsPrivacyPolicy() {
        let pol = UserAccessPolicy(userId: "u1", enabled: true, uiMode: AppConfig.uiModeSenior, hideExactGps: true)
        XCTAssertEqual(UserAccessControl.effectiveUiMode(deviceMode: AppConfig.uiModeStandard, policy: pol), AppConfig.uiModeSenior)
        XCTAssertTrue(UserAccessControl.shouldHideExactGps(policy: pol))
        XCTAssertTrue(UserAccessControl.hasAnyRestriction(pol))
    }

    func testGuestWifiQrAndClimateClamp() {
        let qr = HousingModesEngine.buildWifiQrString(ssid: "Guest;Home", password: "p:a\\ss")
        XCTAssertEqual(qr, "WIFI:T:WPA;S:Guest\\;Home;P:p\\:a\\\\ss;;")

        let nowMs: Int64 = 1_700_000_000_000
        let gs = GuestStayConfig(enabled: true, checkoutAtMs: nowMs + 3_600_000, climateMinC: 19.0, climateMaxC: 25.0)
        let ac = makeEnt(id: "climate.guest", state: "cool", attrs: ["temperature": .double(16.0)])
        let res = HousingModesEngine.evaluateGuestStayGuardrails(gs, climates: [ac], nowMs: nowMs)
        XCTAssertFalse(res.isExpired)
        XCTAssertEqual(res.clampCalls.count, 1)
    }

    func testVirtualThermostatHysteresisAndSubMeterSplit() {
        let vt = VirtualThermostatConfig(
            id: "vt1",
            name: "Study Heater",
            switchEntityId: "switch.heater",
            tempSensorEntityId: "sensor.temp",
            mode: "heat",
            targetTempC: 20.0,
            hysteresisC: 0.5,
            enabled: true
        )
        let ents: [String: Entity] = [
            "switch.heater": makeEnt(id: "switch.heater", state: "off"),
            "sensor.temp": makeEnt(id: "sensor.temp", state: "18.5", attrs: ["device_class": .string("temperature")]),
            "sensor.gf_w": makeEnt(id: "sensor.gf_w", state: "1000", attrs: ["unit_of_measurement": .string("W")]),
            "sensor.gf_kwh": makeEnt(id: "sensor.gf_kwh", state: "5.0", attrs: ["unit_of_measurement": .string("kWh")]),
        ]
        let states = HousingModesEngine.evaluateVirtualThermostats([vt], entities: ents)
        XCTAssertEqual(states.first?.pendingCall?.service, "turn_on")

        let cfg = AppConfig(
            entities: EntityConfig(
                sharedLiving: SharedLivingConfig(
                    enabled: true,
                    subMeters: [SubMeterGroup(id: "gf", name: "Granny Flat", entityIds: ["sensor.gf_w", "sensor.gf_kwh"])]
                )
            )
        )
        let splits = HousingModesEngine.computeSubMeterSplits(config: cfg, entities: ents, hourOfDay: 12)
        XCTAssertEqual(splits.count, 1)
        XCTAssertEqual(splits[0].liveWatts, 1000.0, accuracy: 0.1)
    }
}

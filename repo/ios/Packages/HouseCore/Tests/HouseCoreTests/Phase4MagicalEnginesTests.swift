import XCTest
@testable import HouseCore

final class Phase4MagicalEnginesTests: XCTestCase {
    private func ent(_ id: String, _ state: String, _ name: String = "", attrs: JSONObject = [:], lastChanged: Double = 0) -> Entity {
        var merged = attrs
        if merged["friendly_name"] == nil {
            merged["friendly_name"] = .string(name.isEmpty ? id : name)
        }
        return Entity(id: id, state: state, attrs: merged, lastChanged: lastChanged)
    }

    func testExpiredGuestPassFailsClosed() {
        let nowMs: Int64 = 1_700_000_000_000
        let entities = [
            "light.guest": ent("light.guest", "on", "Guest Lamp"),
            "lock.front": ent("lock.front", "locked", "Front Lock"),
        ]
        let areaOf = ["light.guest": "guest", "lock.front": "entry"]
        let policy = GuestPassEngine.createScopedGuestPolicy(
            userId: "g1",
            displayName: "Guest",
            allowedAreaIds: ["guest", "entry"],
            entities: entities,
            areaOf: areaOf,
            allowLights: true,
            durationHours: 24,
            nowMs: nowMs
        )
        XCTAssertFalse(policy.allowedEntitiesByArea["entry"]?.contains("lock.front") ?? false)
        let active = UserAccessControl.resolveActivePolicy(userId: "g1", userName: "Guest", isAdmin: false, policies: [policy], nowMs: nowMs + 1000)
        XCTAssertFalse(UserAccessControl.isExpiredPolicy(active, nowMs: nowMs + 1000))

        let afterExp = policy.expiresAtMs + 60_000
        let expired = UserAccessControl.resolveActivePolicy(userId: "g1", userName: "Guest", isAdmin: false, policies: [policy], nowMs: afterExp)
        XCTAssertTrue(UserAccessControl.isExpiredPolicy(expired, nowMs: afterExp))
        XCTAssertTrue(UserAccessControl.filterAreas([Area(id: "guest", name: "Guest", floor: nil)], policy: expired).isEmpty)
        XCTAssertTrue(UserAccessControl.filterEntities(entities, areaOf: areaOf, policy: expired).isEmpty)
    }

    func testAutopilotAndTuckInAndFloorplanAndMorningWhisper() {
        var cfg = AppConfig()
        cfg.entities.pvPower = "sensor.solar_power"
        cfg.entities.batterySoc = "sensor.bat"
        cfg.entities.tariff.currencySymbol = "A$"
        cfg.entities.tariff.useTou = true
        cfg.entities.tariff.peakRate = 0.55
        cfg.entities.tariff.offPeakRate = 0.12

        let areas = [Area(id: "living", name: "Living Room", floor: "Ground", floorLevel: 0)]
        let entities = [
            "sensor.bat": ent("sensor.bat", "80", "Battery"),
            "sensor.solar_power": ent("sensor.solar_power", "6.8", "Solar Generation", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("kW")], lastChanged: 1_699_980_000),
            "sensor.living_room_power": ent("sensor.living_room_power", "640", "Living Room Power", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")], lastChanged: 1_699_980_000),
            "sensor.garage_heater_power": ent("sensor.garage_heater_power", "1650", "Garage Space Heater", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")], lastChanged: 1_699_980_000),
            "climate.living": ent("climate.living", "cool", "Living AC", attrs: ["temperature": .double(22), "current_temperature": .double(26.5), "hvac_action": .string("cooling")], lastChanged: 1_699_980_000),
            "light.living": ent("light.living", "on", "Living Main"),
            "cover.living": ent("cover.living", "open", "Living Blinds"),
            "lock.front": ent("lock.front", "unlocked", "Front Lock"),
        ]
        let areaOf = ["light.living": "living", "cover.living": "living"]

        let plan = EnergyAutopilotEngine.buildNightPlan(config: cfg, entities: entities)
        XCTAssertTrue(plan.projectedSessionSavings > 0)
        XCTAssertTrue(plan.applyCalls.contains { $0.entityId == "climate.living" })

        let anomalies = ApplianceAnomalyEngine.detect(config: cfg, entities: entities, nowMs: 1_700_000_000_000)
        XCTAssertTrue(anomalies.contains { $0.entityId == "climate.living" })
        XCTAssertTrue(anomalies.contains { $0.entityId == "sensor.garage_heater_power" })
        XCTAssertFalse(anomalies.contains { $0.entityId == "sensor.solar_power" })
        XCTAssertFalse(anomalies.contains { $0.entityId == "sensor.living_room_power" })

        var inverterEntities = entities
        inverterEntities["sensor.inverter_plant_ess_rated_charging_power"] = ent("sensor.inverter_plant_ess_rated_charging_power", "16800", "Inverter Plant ESS rated charging power", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")], lastChanged: 1_699_980_000)
        inverterEntities["sensor.inverter_plant_ess_rated_discharging_power"] = ent("sensor.inverter_plant_ess_rated_discharging_power", "19200", "Inverter Plant ESS rated discharging power", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")], lastChanged: 1_699_980_000)
        inverterEntities["sensor.inverter_plant_maximum_active_power"] = ent("sensor.inverter_plant_maximum_active_power", "15000", "Inverter Plant Maximum active power", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")], lastChanged: 1_699_980_000)
        let inverterFiltered = ApplianceAnomalyEngine.detect(config: cfg, entities: inverterEntities, nowMs: 1_700_000_000_000)
        XCTAssertFalse(inverterFiltered.contains { $0.entityId.hasPrefix("sensor.inverter_plant_") })

        var passiveCfg = cfg
        passiveCfg.entities.evs = [EvConfig(name: "Model Y", batteryLevel: "sensor.model_y_soc", charging: "sensor.model_y_chg", cable: "binary_sensor.model_y_plug", location: "device_tracker.model_y")]
        let passiveEntities: [String: Entity] = [
            "sensor.bat": ent("sensor.bat", "42", "Battery"),
            "climate.pool_heater": ent("climate.pool_heater", "heat", "Pool Heater", attrs: ["temperature": .double(25)]),
            "climate.bath_floor": ent("climate.bath_floor", "heat", "Bathroom Underfloor", attrs: ["temperature": .double(19)]),
            "sensor.model_y_soc": ent("sensor.model_y_soc", "39", "Model Y SOC"),
            "sensor.model_y_chg": ent("sensor.model_y_chg", "disconnected", "Model Y Chg"),
            "binary_sensor.model_y_plug": ent("binary_sensor.model_y_plug", "off", "Model Y Plug"),
            "device_tracker.model_y": ent("device_tracker.model_y", "home", "Model Y"),
        ]
        let passivePlan = EnergyAutopilotEngine.buildNightPlan(config: passiveCfg, entities: passiveEntities)
        XCTAssertTrue(passivePlan.applyCalls.isEmpty)
        XCTAssertEqual(passivePlan.projectedSessionSavings, 0, accuracy: 0.001)
        XCTAssertFalse(passivePlan.slots.contains { $0.actionBadge == "EV READY" })
        XCTAssertFalse(passivePlan.slots.contains { $0.actionBadge == "CLIMATE" })

        let tuck = CircadianTuckInEngine.buildTuckInPlan(config: cfg, entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertTrue(tuck.calls.contains { $0.service == "close_cover" })
        XCTAssertTrue(tuck.calls.contains { $0.service == "lock" })

        let cal = Calendar(identifier: .gregorian)
        let morningDate = cal.date(from: DateComponents(year: 2026, month: 12, day: 15, hour: 7, minute: 30))!
        let brief = MorningWhisperEngine.evaluate(config: cfg, entities: entities, areas: areas, areaOf: areaOf, calendarSummaries: ["Team Sync"], now: morningDate, calendar: cal)
        XCTAssertNotNil(brief)

        let summaries = [AreaSummary(area: areas[0], lightsOn: 1, lights: 1, lightIds: ["light.living"], coversOpen: 1, covers: 1, temp: 24)]
        let layouts = FloorplanLayoutEngine.buildFloorplans(summaries: summaries, config: cfg, entities: entities, areas: areas, areaOf: areaOf, overlay: .thermal, hoursAgo: 3)
        XCTAssertEqual(layouts.count, 1)
    }
}

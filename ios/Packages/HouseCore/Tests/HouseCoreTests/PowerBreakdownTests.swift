import XCTest
@testable import HouseCore

final class PowerBreakdownTests: XCTestCase {
    private func ent(_ id: String, _ state: String, attrs: JSONObject = [:]) -> Entity {
        Entity(id: id, state: state, attrs: attrs, lastChanged: 0.0)
    }

    func testCombinesMeasuredSensorsAndZeroHardwareEstimatesWithoutDoubleCounting() {
        let cfg = AppConfig(
            entities: EntityConfig(
                pvPower: "sensor.inverter_pv_power",
                loadPower: "sensor.inverter_house_load",
                evs: [EvConfig(name: "EV Charger", power: "sensor.ev_charger_power")],
                poolPump: "switch.pool_pump"
            )
        )
        let entities: [String: Entity] = [
            "sensor.inverter_pv_power": ent("sensor.inverter_pv_power", "4.5", attrs: [
                "device_class": "power", "unit_of_measurement": "kW", "friendly_name": "Solar PV",
            ]),
            "sensor.inverter_house_load": ent("sensor.inverter_house_load", "5.0", attrs: [
                "device_class": "power", "unit_of_measurement": "kW", "friendly_name": "House Load",
            ]),
            "sensor.ev_charger_power": ent("sensor.ev_charger_power", "2.2", attrs: [
                "device_class": "power", "unit_of_measurement": "kW", "friendly_name": "EV Charger Power",
            ]),
            "sensor.server_rack_power": ent("sensor.server_rack_power", "180", attrs: [
                "device_class": "power", "unit_of_measurement": "W", "friendly_name": "Server Rack Power",
            ]),
            "sensor.desk_lamp_power": ent("sensor.desk_lamp_power", "14", attrs: [
                "device_class": "power", "unit_of_measurement": "W", "friendly_name": "Desk Lamp Power",
            ]),
            "light.desk_lamp": ent("light.desk_lamp", "on", attrs: [
                "friendly_name": "Desk Lamp", "brightness": 255,
            ]),
            "climate.living_room": ent("climate.living_room", "cool", attrs: [
                "friendly_name": "Living Room AC", "hvac_action": "cooling",
            ]),
            "switch.pool_pump": ent("switch.pool_pump", "on", attrs: [
                "friendly_name": "Pool Pump",
            ]),
            "light.kitchen": ent("light.kitchen", "on", attrs: [
                "friendly_name": "Kitchen", "brightness": 255,
            ]),
            "media_player.living_tv": ent("media_player.living_tv", "playing", attrs: [
                "friendly_name": "Living Room TV",
            ]),
        ]

        let result = PowerBreakdown.compute(config: cfg, entities: entities, totalHouseWatts: 5000.0)

        XCTAssertEqual(result.measuredWatts, 2394.0, accuracy: 0.5)
        XCTAssertEqual(result.estimatedWatts, 2372.0, accuracy: 0.5)
        XCTAssertEqual(result.untrackedWatts, 234.0, accuracy: 0.5)
        XCTAssertFalse(result.consumers.contains { $0.key == "est:light.desk_lamp" })
        XCTAssertTrue(result.consumers.contains { $0.key == "ev:sensor.ev_charger_power" && $0.watts == 2200.0 })
    }

    func testGroupsMultipleActiveLightsIntoOneExpandableConsumer() {
        let entities: [String: Entity] = [
            "light.a": ent("light.a", "on", attrs: ["friendly_name": "Light A", "brightness": 255]),
            "light.b": ent("light.b", "on", attrs: ["friendly_name": "Light B", "brightness": 128]),
            "light.c": ent("light.c", "off", attrs: ["friendly_name": "Light C"]),
        ]
        let result = PowerBreakdown.compute(config: AppConfig(), entities: entities, totalHouseWatts: 500.0)
        XCTAssertEqual(result.consumers.count, 1)
        let group = result.consumers[0]
        XCTAssertEqual(group.key, "est:lights_group")
        XCTAssertEqual(group.children.count, 2)
        XCTAssertEqual(group.source, .estimated)
        XCTAssertTrue(group.watts > 15.0 && group.watts < 25.0)
    }

    func testAppliesCustomWattageOverridesAndHidesIgnoredEntities() {
        let cfg = AppConfig(
            entities: EntityConfig(
                powerOverrides: ["climate.ducted": 3200.0],
                hiddenPowerEntities: ["sensor.noisy_plug_power"]
            )
        )
        let entities: [String: Entity] = [
            "climate.ducted": ent("climate.ducted", "cool", attrs: [
                "friendly_name": "Ducted AC", "hvac_action": "cooling",
            ]),
            "sensor.noisy_plug_power": ent("sensor.noisy_plug_power", "250", attrs: [
                "device_class": "power", "unit_of_measurement": "W", "friendly_name": "Noisy Plug",
            ]),
        ]
        let result = PowerBreakdown.compute(config: cfg, entities: entities, totalHouseWatts: 4000.0)
        XCTAssertEqual(result.consumers.count, 1)
        let ac = result.consumers[0]
        XCTAssertEqual(ac.watts, 3200.0, accuracy: 0.1)
        XCTAssertTrue(ac.calibrated)
        XCTAssertEqual(result.untrackedWatts, 800.0, accuracy: 0.1)
    }

    func testTariffCalculatorResolvesTouPeriodsAndDailyNetCost() {
        let tou = TariffConfig(
            useTou: true,
            peakRate: 0.52,
            shoulderRate: 0.30,
            offPeakRate: 0.18,
            peakStartHour: 14,
            peakEndHour: 20,
            offPeakStartHour: 22,
            offPeakEndHour: 7,
            feedInRate: 0.05,
            dailySupply: 1.20
        )
        XCTAssertEqual(TariffCalculator.currentPeriod(tou, hourOfDay: 17).label, "Peak")
        XCTAssertEqual(TariffCalculator.currentPeriod(tou, hourOfDay: 23).label, "Off-Peak")
        XCTAssertEqual(TariffCalculator.currentPeriod(tou, hourOfDay: 3).label, "Off-Peak")
        XCTAssertEqual(TariffCalculator.currentPeriod(tou, hourOfDay: 10).label, "Shoulder")

        let flat = TariffConfig(flatRate: 0.34, useTou: false, feedInRate: 0.05, dailySupply: 1.15)
        XCTAssertEqual(TariffCalculator.dailyNetCost(importKwh: 10.0, exportKwh: 20.0, tariff: flat), 3.55, accuracy: 0.01)
        XCTAssertEqual(TariffCalculator.solarSavingsToday(pvKwh: 30.0, exportKwh: 20.0, tariff: flat), 4.40, accuracy: 0.01)

        let custom = TariffConfig(
            flatRate: 0.30,
            feedInRate: 0.02,
            importWindows: [
                TariffWindow(label: "Free EV", startHour: 11, endHour: 14, ratePerKwh: 0.00),
                TariffWindow(label: "Peak", startHour: 15, endHour: 21, ratePerKwh: 0.58),
                TariffWindow(label: "Night", startHour: 22, endHour: 7, ratePerKwh: 0.15),
            ],
            exportWindows: [
                TariffWindow(label: "Evening FiT", startHour: 17, endHour: 20, ratePerKwh: 0.14),
                TariffWindow(label: "Day FiT", startHour: 7, endHour: 17, ratePerKwh: 0.03),
            ]
        )
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 12).label, "Free EV")
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 12).ratePerKwh, 0.00, accuracy: 0.001)
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 18).label, "Peak")
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 18).ratePerKwh, 0.58, accuracy: 0.001)
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 2).label, "Night")
        XCTAssertEqual(TariffCalculator.currentPeriod(custom, hourOfDay: 2).ratePerKwh, 0.15, accuracy: 0.001)
        XCTAssertEqual(TariffCalculator.currentExportPeriod(custom, hourOfDay: 18).label, "Evening FiT")
        XCTAssertEqual(TariffCalculator.currentExportPeriod(custom, hourOfDay: 18).ratePerKwh, 0.14, accuracy: 0.001)
        XCTAssertEqual(TariffCalculator.currentExportPeriod(custom, hourOfDay: 10).label, "Day FiT")
        XCTAssertEqual(TariffCalculator.currentExportPeriod(custom, hourOfDay: 10).ratePerKwh, 0.03, accuracy: 0.001)

        let freeWindowPlan = TariffConfig(
            flatRate: 0.375,
            feedInRate: 0.00,
            dailySupply: 1.34,
            importWindows: [
                TariffWindow(label: "Off-Peak", startHour: 11, endHour: 14, ratePerKwh: 0.00),
                TariffWindow(label: "Peak", startHour: 15, endHour: 21, ratePerKwh: 0.60),
            ],
            exportWindows: [
                TariffWindow(label: "Evening FiT", startHour: 17, endHour: 21, ratePerKwh: 0.10),
            ]
        )
        let slices = [
            HourlyEnergySlice(hour: 12, gridInKwh: 10.0, gridOutKwh: 4.0, solarKwh: 6.0),
            HourlyEnergySlice(hour: 18, gridInKwh: 1.0, gridOutKwh: 5.0, solarKwh: 5.0),
        ]
        XCTAssertEqual(TariffCalculator.dailyNetCostHourly(hours: slices, tariff: freeWindowPlan), 1.44, accuracy: 0.01)
    }

    func testEvChargingPowerOnlyCountedWhenAtHome() {
        let evCfg = EvConfig(
            name: "EV",
            prefix: "ev_",
            charging: "sensor.ev_charging",
            power: "sensor.ev_charging_power",
            location: "device_tracker.ev_location"
        )
        let cfg = AppConfig(entities: EntityConfig(loadPower: "sensor.house_load", evs: [evCfg]))
        let base: [String: Entity] = [
            "sensor.house_load": ent("sensor.house_load", "8.0", attrs: ["unit_of_measurement": "kW"]),
            "sensor.ev_charging_power": ent("sensor.ev_charging_power", "7.0", attrs: [
                "unit_of_measurement": "kW", "device_class": "power",
            ]),
            "sensor.ev_charging": ent("sensor.ev_charging", "charging"),
        ]

        var atHomeEnts = base
        atHomeEnts["device_tracker.ev_location"] = ent("device_tracker.ev_location", "home")
        let atHome = PowerBreakdown.compute(config: cfg, entities: atHomeEnts, totalHouseWatts: 8000.0)
        XCTAssertTrue(atHome.consumers.contains { $0.category == .ev && $0.watts == 7000.0 })

        var awayEnts = base
        awayEnts["device_tracker.ev_location"] = ent("device_tracker.ev_location", "not_home")
        let away = PowerBreakdown.compute(config: cfg, entities: awayEnts, totalHouseWatts: 1000.0)
        XCTAssertFalse(away.consumers.contains { $0.category == .ev || $0.entityId == "sensor.ev_charging_power" })
    }

    func testPowerDependenciesGateEstimatedConsumersUntilRequiredEntityIsActive() {
        let cfg = AppConfig(
            entities: EntityConfig(
                poolHeater: "climate.pool_heater",
                powerDependencies: ["climate.pool_heater": "switch.pool_chlorinator"]
            )
        )
        let heaterOn = ent("climate.pool_heater", "heat", attrs: [
            "friendly_name": "Pool Heater", "hvac_action": "heating",
        ])

        let offRes = PowerBreakdown.compute(
            config: cfg,
            entities: [
                "climate.pool_heater": heaterOn,
                "switch.pool_chlorinator": ent("switch.pool_chlorinator", "off"),
            ],
            totalHouseWatts: 1000.0
        )
        XCTAssertFalse(offRes.consumers.contains { $0.entityId == "climate.pool_heater" })

        let onRes = PowerBreakdown.compute(
            config: cfg,
            entities: [
                "climate.pool_heater": heaterOn,
                "switch.pool_chlorinator": ent("switch.pool_chlorinator", "on"),
            ],
            totalHouseWatts: 3500.0
        )
        XCTAssertTrue(onRes.consumers.contains { $0.entityId == "climate.pool_heater" && $0.watts == 2400.0 })

        XCTAssertFalse(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_output", "0")))
        XCTAssertTrue(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_output", "80")))
        XCTAssertFalse(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_status", "Idle")))
        XCTAssertTrue(PowerBreakdown.isEntityActive(ent("sensor.chlorinator_status", "Running")))
    }

    func testEvConsideredHomeWhenParkedWithin100mOfHouse() {
        let ev = EvConfig(name: "EV", prefix: "ev_", location: "device_tracker.ev_location")
        let home = ent("zone.home", "0", attrs: ["latitude": -33.8688, "longitude": 151.2093])
        let nearParked: [String: Entity] = [
            "zone.home": home,
            "device_tracker.ev_location": ent("device_tracker.ev_location", "not_home", attrs: [
                "latitude": -33.8684, "longitude": 151.2093,
            ]),
            "sensor.ev_shift_state": ent("sensor.ev_shift_state", "P"),
            "sensor.ev_speed": ent("sensor.ev_speed", "0"),
        ]
        XCTAssertTrue(EntityResolver.isEvAtHome(ev, entities: nearParked))

        var nearMoving = nearParked
        nearMoving["sensor.ev_shift_state"] = ent("sensor.ev_shift_state", "D")
        XCTAssertFalse(EntityResolver.isEvAtHome(ev, entities: nearMoving))

        var nearSpeeding = nearParked
        nearSpeeding["sensor.ev_speed"] = ent("sensor.ev_speed", "25")
        XCTAssertFalse(EntityResolver.isEvAtHome(ev, entities: nearSpeeding))

        var farParked = nearParked
        farParked["device_tracker.ev_location"] = ent("device_tracker.ev_location", "not_home", attrs: [
            "latitude": -33.8710, "longitude": 151.2093,
        ])
        XCTAssertFalse(EntityResolver.isEvAtHome(ev, entities: farParked))

        var speed2 = nearParked
        speed2["sensor.ev_speed"] = ent("sensor.ev_speed", "2")
        XCTAssertFalse(EntityResolver.isEvDriving(ev, entities: speed2))

        var speed3 = nearParked
        speed3["sensor.ev_speed"] = ent("sensor.ev_speed", "3")
        XCTAssertTrue(EntityResolver.isEvDriving(ev, entities: speed3))
    }
}

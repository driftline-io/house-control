import XCTest
@testable import HouseCore

final class ClimateIntelligenceTests: XCTestCase {

    private func makeClimate(
        id: String,
        name: String,
        state: String = "cool",
        temp: Double? = 23.0,
        curTemp: Double? = 24.0,
        curHumidity: Double? = nil,
        modes: [String] = ["off", "cool", "heat", "dry", "fan_only"],
        minTemp: Double = 16.0,
        maxTemp: Double = 30.0
    ) -> Entity {
        var attrs: JSONObject = [
            "friendly_name": .string(name),
            "hvac_modes": .array(modes.map { .string($0) }),
            "min_temp": .double(minTemp),
            "max_temp": .double(maxTemp),
        ]
        if let temp { attrs["temperature"] = .double(temp) }
        if let curTemp { attrs["current_temperature"] = .double(curTemp) }
        if let curHumidity { attrs["current_humidity"] = .double(curHumidity) }
        return Entity(id: id, state: state, attrs: attrs, lastChanged: 1_700_000_000.0)
    }

    private func makeSensor(
        id: String,
        name: String,
        state: String,
        deviceClass: String? = nil,
        unit: String? = nil
    ) -> Entity {
        var attrs: JSONObject = ["friendly_name": .string(name)]
        if let deviceClass { attrs["device_class"] = .string(deviceClass) }
        if let unit { attrs["unit_of_measurement"] = .string(unit) }
        return Entity(id: id, state: state, attrs: attrs, lastChanged: 1_700_000_000.0)
    }

    private func makeWeather(tempC: Double) -> Entity {
        Entity(id: "weather.forecast_home", state: "sunny", attrs: ["temperature": .double(tempC)], lastChanged: 1_700_000_000.0)
    }

    func testBoostAndChainedOverridePreserveRestoreState() {
        let now: Int64 = 1_700_000_000_000
        let living = makeClimate(id: "climate.living", name: "Living AC", state: "off", temp: 23.0, curTemp: 26.0)

        let boost = ClimateIntelligence.buildOverridePlan(
            entity: living,
            outsideTempC: 30.0,
            kind: ClimateIntelligence.kindBoost,
            durationMinutes: 60,
            nowMs: now
        )
        XCTAssertNotNil(boost)
        XCTAssertEqual(boost?.override.targetMode, "cool")
        XCTAssertEqual(boost?.override.targetTemp ?? 0, 21.0, accuracy: 0.01)
        XCTAssertEqual(boost?.override.restoreMode, "off")

        var livingRunning = living
        livingRunning.state = "cool"
        let eco = ClimateIntelligence.buildOverridePlan(
            entity: livingRunning,
            outsideTempC: 30.0,
            kind: ClimateIntelligence.kindEco,
            durationMinutes: 120,
            nowMs: now + 600_000,
            existingOverride: boost?.override
        )
        XCTAssertEqual(eco?.override.restoreMode, "off")
        XCTAssertEqual(eco?.override.targetTemp ?? 0, 25.0, accuracy: 0.01)

        let restore = ClimateIntelligence.buildRestoreCalls(eco!.override)
        XCTAssertEqual(restore.count, 1)
        XCTAssertEqual(restore[0].service, "set_hvac_mode")
        XCTAssertEqual(restore[0].data["hvac_mode"]?.stringValue, "off")
    }

    func testAutoOffAndDryCapabilityCheck() {
        let now: Int64 = 1_700_000_000_000
        let bed = makeClimate(id: "climate.bed", name: "Bed AC", state: "cool", temp: 22.0, curTemp: 23.0)
        let plan = ClimateIntelligence.buildOverridePlan(
            entity: bed,
            outsideTempC: 25.0,
            kind: ClimateIntelligence.kindAutoOff,
            durationMinutes: 120,
            nowMs: now
        )
        XCTAssertNotNil(plan)
        XCTAssertEqual(plan?.override.restoreMode, "off")
        XCTAssertTrue(plan?.calls.isEmpty == true)
        XCTAssertEqual(ClimateIntelligence.formatRemaining(untilMs: plan!.override.untilMs, nowMs: now), "2h")

        let heaterOnly = makeClimate(id: "climate.floor", name: "Underfloor", state: "off", modes: ["off", "heat"])
        XCTAssertNil(ClimateIntelligence.buildOverridePlan(
            entity: heaterOnly,
            outsideTempC: 10.0,
            kind: ClimateIntelligence.kindDry,
            durationMinutes: 60,
            nowMs: now
        ))
    }

    func testDewPointAndMouldRiskAssessment() {
        XCTAssertEqual(ClimateIntelligence.dewPointC(tempC: 22.0, rhPct: 80.0), 18.4, accuracy: 0.15)
        XCTAssertEqual(ClimateIntelligence.dewPointC(tempC: 20.0, rhPct: 50.0), 9.3, accuracy: 0.15)

        let areas = [
            Area(id: "bath", name: "Bathroom", floor: "Ground"),
            Area(id: "garden", name: "Backyard Garden", floor: "Outside"),
        ]
        let entities: [String: Entity] = [
            "weather.forecast_home": makeWeather(tempC: 9.0),
            "sensor.bath_temp": makeSensor(id: "sensor.bath_temp", name: "Bath Temp", state: "21.0", deviceClass: "temperature", unit: "°C"),
            "sensor.bath_rh": makeSensor(id: "sensor.bath_rh", name: "Bath RH", state: "82", deviceClass: "humidity", unit: "%"),
            "fan.bath_exhaust": Entity(id: "fan.bath_exhaust", state: "off", attrs: ["friendly_name": .string("Bath Exhaust")]),
            "sensor.garden_temp": makeSensor(id: "sensor.garden_temp", name: "Garden Temp", state: "15.0", deviceClass: "temperature", unit: "°C"),
            "sensor.garden_rh": makeSensor(id: "sensor.garden_rh", name: "Garden RH", state: "95", deviceClass: "humidity", unit: "%"),
        ]
        let areaOf = [
            "sensor.bath_temp": "bath",
            "sensor.bath_rh": "bath",
            "fan.bath_exhaust": "bath",
            "sensor.garden_temp": "garden",
            "sensor.garden_rh": "garden",
        ]

        let risks = ClimateIntelligence.assessRoomMouldRisks(config: AppConfig(), entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(risks.count, 1)
        XCTAssertEqual(risks[0].areaId, "bath")
        XCTAssertEqual(risks[0].severity, .high)
        XCTAssertEqual(risks[0].humiditySourceName, "Bath RH")
        XCTAssertEqual(risks[0].tempSourceName, "Bath Temp")
        XCTAssertEqual(risks[0].primaryActionLabel, "Exhaust On")
    }

    func testTariffPeakShiftAndSolarPreCool() {
        var cfg = AppConfig()
        cfg.entities.tariff = TariffConfig(enabled: true, useTou: true, peakRate: 0.56, peakStartHour: 14, peakEndHour: 20)
        cfg.entities.pvPower = "sensor.pv_power"
        cfg.entities.loadPower = "sensor.load_power"
        cfg.entities.gridExportPower = "sensor.grid_export"

        let peakEntities: [String: Entity] = [
            "climate.living": makeClimate(id: "climate.living", name: "Living AC", state: "cool", temp: 22.0, curTemp: 22.5),
        ]
        let peakAdvice = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config: cfg,
            entities: peakEntities,
            overrides: [],
            nowMs: 1_734_363_000_000,
            hourOfDay: 17,
            minuteOfHour: 30,
            dateKey: "2026-12-16",
            timeZone: TimeZone(secondsFromGMT: 0)!
        )
        XCTAssertEqual(peakAdvice?.kind, .peakShift)
        XCTAssertEqual(peakAdvice?.durationMinutes, 150)
        XCTAssertEqual(peakAdvice?.plans.first?.override.targetTemp ?? 0, 23.5, accuracy: 0.01)

        let solarEntities: [String: Entity] = [
            "weather.forecast_home": makeWeather(tempC: 32.0),
            "sensor.pv_power": makeSensor(id: "sensor.pv_power", name: "Solar", state: "6.2", deviceClass: "power", unit: "kW"),
            "sensor.load_power": makeSensor(id: "sensor.load_power", name: "Load", state: "1.4", deviceClass: "power", unit: "kW"),
            "sensor.grid_export": makeSensor(id: "sensor.grid_export", name: "Export", state: "3.8", deviceClass: "power", unit: "kW"),
            "climate.living": makeClimate(id: "climate.living", name: "Living AC", state: "off", temp: 24.0, curTemp: 25.0),
        ]
        let solarAdvice = ClimateIntelligence.evaluateTariffClimateAdviceAt(
            config: cfg,
            entities: solarEntities,
            overrides: [],
            nowMs: 1_734_350_000_000,
            hourOfDay: 12,
            minuteOfHour: 30,
            dateKey: "2026-12-16",
            timeZone: TimeZone(secondsFromGMT: 0)!
        )
        XCTAssertEqual(solarAdvice?.kind, .solarPrecool)
        XCTAssertEqual(solarAdvice?.durationMinutes, 90)
        XCTAssertEqual(solarAdvice?.plans.first?.override.targetTemp ?? 0, 21.5, accuracy: 0.01)
    }

    func testEntityConfigBackwardsCompatibleDefaults() throws {
        let data = Data("{}".utf8)
        let decoded = try JSONDecoder().decode(EntityConfig.self, from: data)
        XCTAssertTrue(decoded.climateOverrides.isEmpty)
        XCTAssertFalse(decoded.tariffClimate.autoPeakShift)
        XCTAssertEqual(decoded.tariffClimate.peakShiftDeltaC, 1.5, accuracy: 0.001)
    }

    func testMouldIgnoresHouseCatchAllZeroTempAndPoolHeater() {
        let areas = [
            Area(id: "house", name: "House", floor: nil),
            Area(id: "garage", name: "Garage", floor: nil),
            Area(id: "ensuite", name: "Ensuite", floor: "Ground"),
        ]
        let entities: [String: Entity] = [
            "weather.forecast_home": makeWeather(tempC: 18.0),
            "sensor.bom_humidity": makeSensor(id: "sensor.bom_humidity", name: "BOM Humidity", state: "75", deviceClass: "humidity", unit: "%"),
            "sensor.zero_probe": makeSensor(id: "sensor.zero_probe", name: "Zero Probe", state: "0.0", deviceClass: "temperature", unit: "°C"),
            "climate.pool_heater": makeClimate(id: "climate.pool_heater", name: "Pool Heater", state: "heat", temp: 25.0, curTemp: 25.0),
            "sensor.garage_rh": makeSensor(id: "sensor.garage_rh", name: "Garage Humidity", state: "88", deviceClass: "humidity", unit: "%"),
            "sensor.garage_temp": makeSensor(id: "sensor.garage_temp", name: "Garage Temp", state: "15.0", deviceClass: "temperature", unit: "°C"),
            "sensor.ensuite_rh": makeSensor(id: "sensor.ensuite_rh", name: "Ensuite Humidity", state: "84", deviceClass: "humidity", unit: "%"),
            "climate.ensuite_ac": makeClimate(id: "climate.ensuite_ac", name: "Ensuite AC", state: "off", curTemp: 20.5),
        ]
        let areaOf = [
            "sensor.bom_humidity": "house",
            "sensor.zero_probe": "house",
            "climate.pool_heater": "house",
            "sensor.garage_rh": "garage",
            "sensor.garage_temp": "garage",
            "sensor.ensuite_rh": "ensuite",
            "climate.ensuite_ac": "ensuite",
        ]

        XCTAssertTrue(ClimateIntelligence.isWaterOrPoolClimate(entities["climate.pool_heater"]!))
        let risks = ClimateIntelligence.assessRoomMouldRisks(config: AppConfig(), entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(risks.map(\.areaId), ["ensuite"])
        XCTAssertEqual(risks[0].humiditySourceName, "Ensuite Humidity")
        XCTAssertFalse(risks[0].guidanceText.isEmpty)
    }
}

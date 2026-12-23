import Foundation
import XCTest
@testable import HouseCore

final class Phase3HelpersTests: XCTestCase {
    func testEnergySnapshotNormalizesWattsAndEvaluatesSolarPreCoolAdvice() {
        var cfg = AppConfig()
        cfg.entities.pvPower = "sensor.pv_power"
        cfg.entities.loadPower = "sensor.load_power"
        cfg.entities.batterySoc = "sensor.battery_soc"
        cfg.entities.batteryPower = "sensor.battery_power"
        cfg.entities.weatherEntity = "weather.home"
        cfg.entities.preCoolHotTempC = 29.0

        let entities: [String: Entity] = [
            "sun.sun": Entity(id: "sun.sun", state: "above_horizon"),
            "sensor.pv_power": Entity(id: "sensor.pv_power", state: "4200", attrs: ["unit_of_measurement": "W"]),
            "sensor.load_power": Entity(id: "sensor.load_power", state: "1.1", attrs: ["unit_of_measurement": "kW"]),
            "sensor.battery_soc": Entity(id: "sensor.battery_soc", state: "88"),
            "sensor.battery_power": Entity(id: "sensor.battery_power", state: "1500", attrs: ["unit_of_measurement": "W"]),
            "weather.home": Entity(id: "weather.home", state: "sunny", attrs: ["temperature": 31.0]),
            "climate.living_ac": Entity(
                id: "climate.living_ac",
                state: "off",
                attrs: [
                    "friendly_name": "Living AC",
                    "current_temperature": 24.5,
                    "hvac_modes": ["off", "cool", "heat"],
                ]
            ),
        ]

        let snap = EnergySnapshot.from(config: cfg, entities: entities)
        XCTAssertEqual(snap.solarKw ?? 0, 4.2, accuracy: 0.001)
        XCTAssertEqual(snap.loadKw ?? 0, 1.1, accuracy: 0.001)
        XCTAssertEqual(snap.batteryKw ?? 0, 1.5, accuracy: 0.001)
        XCTAssertEqual(snap.soc ?? 0, 88.0, accuracy: 0.001)

        let advice = ThermalAdvice.evaluate(config: cfg, entities: entities, maxTempNext8h: 33.0)
        XCTAssertNotNil(advice)
        XCTAssertEqual(advice?.mode, "cool")
        XCTAssertEqual(advice?.actionable, true)
        XCTAssertEqual(advice?.calls.count, 2)
        XCTAssertEqual(advice?.calls[0].service, "set_hvac_mode")
        XCTAssertEqual(advice?.calls[1].data["temperature"], .double(21.0))
    }

    func testWeatherMathDewPointForecastAndRainBrief() {
        let dew = WeatherMath.dewPoint(tempC: 24.0, humidityPct: 60.0)
        XCTAssertNotNil(dew)
        XCTAssertEqual(dew ?? 0, 15.8, accuracy: 0.2)
        XCTAssertEqual(WeatherMath.uvLabel(7.2), "High")
        XCTAssertEqual(WeatherMath.aqiLabel(42.0), "Good")
        XCTAssertEqual(WeatherMath.windBearing("SW") ?? -1, 225.0, accuracy: 0.1)

        let raw: [JSONObject] = [
            ["datetime": "2026-12-11T09:00:00Z", "temperature": 22.0, "condition": "cloudy", "precipitation_probability": 10.0, "precipitation": 0.0],
            ["datetime": "2026-12-11T10:00:00Z", "temperature": 21.0, "condition": "rainy", "precipitation_probability": 80.0, "precipitation": 3.0],
        ]
        let hours = WeatherMath.parseHourly(raw)
        XCTAssertEqual(hours.count, 2)
        let brief = WeatherMath.rainBrief(hourly: hours, rainingNow: false)
        XCTAssertTrue(brief.headline.contains("in about 1h"))
        XCTAssertEqual(brief.levels, [0, 2])
    }

    func testSecurityClassifierRespectsLabelsAndIgnoresApplianceFalsePositives() {
        let hobPlate = Entity(id: "sensor.hob_plate_1", state: "off", attrs: ["friendly_name": "Hob Plate 1"])
        let lpr = Entity(id: "sensor.driveway_license_plate", state: "ABC123", attrs: ["friendly_name": "Driveway License Plate"])
        let person = Entity(id: "binary_sensor.front_person_detected", state: "on", attrs: ["friendly_name": "Front Person"])
        let fridgeDoor = Entity(id: "binary_sensor.fridge_door", state: "off", attrs: ["device_class": "door", "friendly_name": "Fridge Door"])
        let frontDoor = Entity(id: "binary_sensor.front_door", state: "off", attrs: ["device_class": "door", "friendly_name": "Front Door"])

        XCTAssertNil(SecurityClassifier.classifyEventTag(entity: hobPlate))
        XCTAssertEqual(SecurityClassifier.classifyEventTag(entity: lpr), "Vehicle")
        XCTAssertEqual(SecurityClassifier.classifyEventTag(entity: person), "Person")

        let entities = [fridgeDoor.id: fridgeDoor, frontDoor.id: frontDoor]
        let fallback = SecurityClassifier.selectPerimeterSensors(entities: entities, labelsOf: [:])
        XCTAssertFalse(fallback.usingExplicitLabel)
        XCTAssertEqual(fallback.sensors.map(\.id), ["binary_sensor.front_door"])

        let labeled = SecurityClassifier.selectPerimeterSensors(
            entities: entities,
            labelsOf: ["binary_sensor.front_door": ["security"]]
        )
        XCTAssertTrue(labeled.usingExplicitLabel)
        XCTAssertEqual(labeled.sensors.map(\.id), ["binary_sensor.front_door"])
    }

    func testCalendarShortLabelsAndSharedEventDeduplication() {
        let entities: [String: Entity] = [
            "person.alex": Entity(id: "person.alex", state: "home", attrs: ["friendly_name": "Alex Mercer", "source": "device_tracker.alex"]),
            "device_tracker.alex": Entity(id: "device_tracker.alex", state: "home"),
            "calendar.alex": Entity(id: "calendar.alex", state: "off", attrs: ["friendly_name": "alex@example.com"]),
            "calendar.family": Entity(id: "calendar.family", state: "off", attrs: ["friendly_name": "Family"]),
        ]
        let cals = CalendarHelpers.discoveredCalendars(entities: entities)
        XCTAssertEqual(cals.map(\.label), ["Alex", "Family"])

        let payload: JSONValue = .array([
            .object([
                "summary": "School Pickup",
                "start": .object(["dateTime": "2026-12-11T15:00:00Z"]),
                "end": .object(["dateTime": "2026-12-11T15:30:00Z"]),
                "location": "Primary School",
            ]),
        ])
        let e1 = CalendarHelpers.parseEvents(calendar: cals[0], json: payload)
        let e2 = CalendarHelpers.parseEvents(calendar: cals[1], json: payload)
        let merged = CalendarHelpers.deduplicateSharedEvents(e1 + e2)
        XCTAssertEqual(merged.count, 1)
        XCTAssertEqual(merged[0].sharedCalendars.count, 2)
    }

    func testMediaHelpersDeduplicatesAndFiltersMusicAssistant() {
        let entities: [String: Entity] = [
            "media_player.living_cast": Entity(id: "media_player.living_cast", state: "playing", attrs: ["friendly_name": "Living Room Speaker"]),
            "media_player.living_ma": Entity(id: "media_player.living_ma", state: "idle", attrs: ["friendly_name": "Living Room Speaker"]),
            "media_player.lg_tv": Entity(id: "media_player.lg_tv", state: "on", attrs: ["friendly_name": "LG Living TV", "device_class": "tv"]),
        ]
        let devices: [String: HaDevice] = [
            "media_player.living_cast": HaDevice(name: "Living Room Speaker", model: "Nest Audio", manufacturer: "Google"),
            "media_player.living_ma": HaDevice(name: "Living Room Speaker", model: "MA", manufacturer: "Music Assistant"),
            "media_player.lg_tv": HaDevice(name: "Living TV", model: "OLED C3", manufacturer: "LG"),
        ]
        let discovered = MediaHelpers.discoverMediaDevices(config: AppConfig(), entities: entities, deviceOf: devices)
        XCTAssertEqual(discovered.count, 2)
        XCTAssertEqual(discovered[0].id, "media_player.living_cast")
        XCTAssertEqual(discovered[0].kind, .speaker)
        XCTAssertEqual(discovered[1].id, "media_player.lg_tv")
        XCTAssertEqual(discovered[1].kind, .tv)
    }
}

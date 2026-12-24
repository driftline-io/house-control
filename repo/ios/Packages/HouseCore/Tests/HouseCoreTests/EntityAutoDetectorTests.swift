import XCTest
@testable import HouseCore

final class EntityAutoDetectorTests: XCTestCase {
    private func ent(_ id: String, _ state: String, _ name: String? = nil, deviceClass: String? = nil) -> Entity {
        var map: JSONObject = ["friendly_name": .string(name ?? id)]
        if let deviceClass { map["device_class"] = .string(deviceClass) }
        return Entity(id: id, state: state, attrs: map, lastChanged: 0.0)
    }

    func testDetectsCommonEnergyEvWeatherAndHelpers() {
        let list = [
            ent("sensor.solar_pv_power", "3450", "Solar PV Power", deviceClass: "power"),
            ent("sensor.house_load_power", "1200", "House Load Power", deviceClass: "power"),
            ent("sensor.grid_import_power", "0", "Grid Import Power", deviceClass: "power"),
            ent("sensor.grid_export_power", "2250", "Grid Export Power", deviceClass: "power"),
            ent("sensor.home_battery_soc", "82", "Home Battery SoC", deviceClass: "battery"),
            ent("sensor.my_ev_battery_level", "68", "My EV Battery Level", deviceClass: "battery"),
            ent("sensor.my_ev_range", "310", "My EV Range"),
            ent("lock.my_ev_door_lock", "locked", "My EV Door Lock"),
            ent("weather.home", "sunny", "Home Weather"),
            ent("sensor.outdoor_aqi_broken", "unknown", "Outdoor AQI", deviceClass: "aqi"),
            ent("sensor.outdoor_aqi", "42", "Outdoor AQI", deviceClass: "aqi"),
            ent("camera.front_door_doorbell", "idle", "Front Doorbell"),
            ent("script.broadcast_message", "off", "Broadcast Message"),
        ]
        let entities = Dictionary(uniqueKeysWithValues: list.map { ($0.id, $0) })

        let res = EntityAutoDetector.detect(current: EntityConfig(), entities: entities)
        XCTAssertGreaterThanOrEqual(res.filledCount, 10)
        XCTAssertEqual(res.config.pvPower, "sensor.solar_pv_power")
        XCTAssertEqual(res.config.loadPower, "sensor.house_load_power")
        XCTAssertEqual(res.config.gridImportPower, "sensor.grid_import_power")
        XCTAssertEqual(res.config.gridExportPower, "sensor.grid_export_power")
        XCTAssertEqual(res.config.batterySoc, "sensor.home_battery_soc")
        XCTAssertEqual(res.config.evBatteryLevel, "sensor.my_ev_battery_level")
        XCTAssertEqual(res.config.evRange, "sensor.my_ev_range")
        XCTAssertEqual(res.config.evLock, "lock.my_ev_door_lock")
        XCTAssertEqual(res.config.weatherEntity, "weather.home")
        XCTAssertEqual(res.config.aqiEntity, "sensor.outdoor_aqi")
        XCTAssertEqual(res.config.doorbellCamera, "camera.front_door_doorbell")
        XCTAssertEqual(res.config.broadcastScript, "script.broadcast_message")
    }

    func testNeverOverwritesExistingMappings() {
        let list = [
            ent("sensor.solar_pv_power", "3000", "Solar PV Power", deviceClass: "power"),
            ent("weather.home", "sunny", "Home Weather"),
        ]
        let entities = Dictionary(uniqueKeysWithValues: list.map { ($0.id, $0) })
        let existing = EntityConfig(pvPower: "sensor.custom_pv")

        let res = EntityAutoDetector.detect(current: existing, entities: entities)
        XCTAssertEqual(res.config.pvPower, "sensor.custom_pv")
        XCTAssertEqual(res.config.weatherEntity, "weather.home")
        XCTAssertEqual(res.filledCount, 1)
    }

    func testDetectsMultipleEvsAndResolvesBoth() {
        let list = [
            ent("sensor.car_one_battery_level", "80", "Car One Battery", deviceClass: "battery"),
            ent("sensor.car_one_range", "350", "Car One Range"),
            ent("sensor.car_two_battery_level", "45", "Car Two Battery", deviceClass: "battery"),
            ent("sensor.car_two_range", "190", "Car Two Range"),
            ent("climate.car_two_climate", "off", "Car Two Climate"),
        ]
        let entities = Dictionary(uniqueKeysWithValues: list.map { ($0.id, $0) })

        let res = EntityAutoDetector.detect(current: EntityConfig(), entities: entities)
        let evs = res.config.resolvedEvs()
        XCTAssertEqual(evs.count, 2)
        XCTAssertEqual(evs[0].batteryLevel, "sensor.car_one_battery_level")
        XCTAssertEqual(evs[1].batteryLevel, "sensor.car_two_battery_level")
        XCTAssertEqual(evs[1].climate, "climate.car_two_climate")
        let appCfg = AppConfig(entities: res.config)
        XCTAssertTrue(EntityResolver.isEvEntity(config: appCfg, entityId: "climate.car_two_climate"))
        XCTAssertEqual(EntityResolver.activeVehicles(config: appCfg, entities: entities).count, 2)
    }
}

import Foundation
import XCTest
@testable import HouseCore

final class WidgetSnapshotTests: XCTestCase {

    func testSafetyAlertFilterIgnoresWeatherRainAndGardenMoistureButCatchesIndoorLeak() {
        let cfg = AppConfig()
        let bomRain = Entity(
            id: "binary_sensor.bom_weather_raining",
            state: "on",
            attrs: ["device_class": .string("moisture"), "friendly_name": .string("BOM Weather Raining")]
        )
        let soil = Entity(
            id: "binary_sensor.garden_soil_moisture",
            state: "on",
            attrs: ["device_class": .string("moisture"), "friendly_name": .string("Garden Soil Moisture")]
        )
        let drainLeak = Entity(
            id: "binary_sensor.laundry_drain_leak",
            state: "on",
            attrs: ["device_class": .string("moisture"), "friendly_name": .string("Laundry Drain Leak")]
        )
        let smoke = Entity(
            id: "binary_sensor.kitchen_smoke",
            state: "on",
            attrs: ["device_class": .string("smoke"), "friendly_name": .string("Kitchen Smoke")]
        )

        XCTAssertFalse(SafetyAlertFilter.isSafetyEmergencySensor(bomRain, config: cfg))
        XCTAssertFalse(SafetyAlertFilter.isSafetyEmergencySensor(soil, config: cfg))
        XCTAssertTrue(SafetyAlertFilter.isSafetyEmergencySensor(drainLeak, config: cfg))
        XCTAssertTrue(SafetyAlertFilter.isSafetyEmergencySensor(smoke, config: cfg))
    }

    func testWidgetSnapshotBuilderAggregatesLightsClimateLockEnergyAndIgnoresRain() {
        var cfg = AppConfig()
        cfg.homeName = "Oakridge House"
        cfg.entities.pvPower = "sensor.solar_power"
        cfg.entities.loadPower = "sensor.load_power"
        cfg.entities.batterySoc = "sensor.battery_soc"
        cfg.entities.batteryPower = "sensor.battery_power"

        let areas: [String: Area] = [
            "kitchen": Area(id: "kitchen", name: "Kitchen", floor: nil),
            "laundry": Area(id: "laundry", name: "Laundry", floor: nil),
        ]
        let areaOf: [String: String] = [
            "light.kitchen": "kitchen",
            "light.laundry": "laundry",
            "binary_sensor.laundry_leak": "laundry",
        ]

        let entities: [String: Entity] = [
            "light.kitchen": Entity(id: "light.kitchen", state: "on", attrs: ["friendly_name": .string("Kitchen")]),
            "light.laundry": Entity(id: "light.laundry", state: "off", attrs: ["friendly_name": .string("Laundry")]),
            "climate.living": Entity(id: "climate.living", state: "cool", attrs: ["current_temperature": .double(22.5)]),
            "cover.living_blind": Entity(id: "cover.living_blind", state: "open"),
            "lock.front_door": Entity(id: "lock.front_door", state: "locked", attrs: ["friendly_name": .string("Front Door")]),
            "person.alex": Entity(
                id: "person.alex",
                state: "home",
                attrs: [
                    "friendly_name": .string("Alex Mercer"),
                    "source": .string("device_tracker.alex_iphone"),
                ]
            ),
            "sensor.solar_power": Entity(id: "sensor.solar_power", state: "4200", attrs: ["unit_of_measurement": .string("W")]),
            "sensor.load_power": Entity(id: "sensor.load_power", state: "1800", attrs: ["unit_of_measurement": .string("W")]),
            "sensor.battery_soc": Entity(id: "sensor.battery_soc", state: "82"),
            "sensor.battery_power": Entity(id: "sensor.battery_power", state: "2400", attrs: ["unit_of_measurement": .string("W")]),
            "binary_sensor.bom_weather_raining": Entity(
                id: "binary_sensor.bom_weather_raining",
                state: "on",
                attrs: ["device_class": .string("moisture"), "friendly_name": .string("BOM Weather Raining")]
            ),
        ]

        let snap = WidgetSnapshotBuilder.build(
            config: cfg,
            entities: entities,
            areas: areas,
            areaOf: areaOf,
            isOnline: true,
            nowMs: 1_700_000_000_000
        )

        XCTAssertEqual(snap.homeName, "Oakridge House")
        XCTAssertEqual(snap.lightsOn, 1)
        XCTAssertEqual(snap.lightsTotal, 2)
        XCTAssertEqual(snap.litLightIds, ["light.kitchen"])
        XCTAssertEqual(snap.climatesActive, 1)
        XCTAssertEqual(snap.indoorTempC ?? 0, 22.5, accuracy: 0.01)
        XCTAssertEqual(snap.coversOpen, 1)
        XCTAssertEqual(snap.primaryLockLocked, true)
        XCTAssertEqual(snap.peopleHome, ["Alex"])
        XCTAssertEqual(snap.solarKw ?? 0, 4.2, accuracy: 0.01)
        XCTAssertEqual(snap.loadKw ?? 0, 1.8, accuracy: 0.01)
        XCTAssertEqual(snap.batterySoc ?? 0, 82.0, accuracy: 0.01)
        XCTAssertEqual(snap.batteryStateLabel, "Charging")
        XCTAssertNil(snap.activeAlertTitle)
        XCTAssertTrue(snap.spokenSummary.contains("1 light is on"))
    }

    func testWidgetSnapshotStoreRoundTripAndWidgetActionExecutorRestCalls() async throws {
        let kv = InMemoryKeyValueStore()
        let secrets = InMemorySecretStore()
        let configStore = AppConfigStore(store: kv)
        configStore.update { cfg in
            cfg.haLocalUrl = "http://192.168.1.50:8123"
            cfg.authMode = AppConfig.authToken
        }

        let http = RecordingWidgetHTTPTransport()
        let auth = HaAuth(http: http, secrets: secrets, configStore: configStore)
        await auth.saveLongLivedToken("test-token-123")
        let endpoints = Endpoints(configStore: configStore, http: http)
        let snapStore = WidgetSnapshotStore(store: kv)

        let initial = WidgetSnapshot(
            homeName: "Test Home",
            lightsOn: 2,
            lightsTotal: 5,
            litLightIds: ["light.kitchen", "light.hall"],
            coversOpen: 1,
            coversTotal: 2,
            openCoverIds: ["cover.blinds"],
            primaryLockId: "lock.front_door",
            primaryLockName: "Front Door",
            primaryLockLocked: false
        )
        snapStore.save(initial)
        XCTAssertEqual(snapStore.load(), initial)

        let executor = WidgetActionExecutor(
            http: http,
            auth: auth,
            endpoints: endpoints,
            configStore: configStore,
            snapshotStore: snapStore
        )

        let count = try await executor.turnOffAllLights()
        XCTAssertEqual(count, 2)
        XCTAssertEqual(snapStore.load()?.lightsOn, 0)

        let nowLocked = try await executor.togglePrimaryLock()
        XCTAssertTrue(nowLocked)
        XCTAssertEqual(snapStore.load()?.primaryLockLocked, true)

        let paths = await http.recordedPaths()
        XCTAssertTrue(paths.contains("/api/services/light/turn_off"))
        XCTAssertTrue(paths.contains("/api/services/lock/lock"))
    }
}

private actor RecordingWidgetHTTPTransport: HAHTTPTransport {
    private var paths: [String] = []

    func recordedPaths() -> [String] { paths }

    func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse {
        paths.append(request.url.path)
        return HAHTTPResponse(statusCode: 200, data: Data("[]".utf8), headers: [:])
    }
}

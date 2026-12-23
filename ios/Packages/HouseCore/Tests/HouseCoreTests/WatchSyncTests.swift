import Foundation
import XCTest
@testable import HouseCore

final class WatchSyncTests: XCTestCase {

    func testWatchCredentialExportImportAndSignOutWipe() async throws {
        let phoneKv = InMemoryKeyValueStore()
        let phoneSecrets = InMemorySecretStore()
        let phoneConfig = AppConfigStore(store: phoneKv)
        phoneConfig.update { cfg in
            cfg.homeName = "Oakridge House"
            cfg.haLocalUrl = "http://192.168.1.50:8123"
            cfg.haRemoteUrl = "https://home.example.com"
            cfg.setupComplete = true
        }
        let phoneAuth = HaAuth(secrets: phoneSecrets, configStore: phoneConfig)
        await phoneAuth.saveLongLivedToken("watch-sync-llat-token")

        let exported = await phoneAuth.exportForWatchSync(config: phoneConfig.current, homeName: "Oakridge House")
        XCTAssertNotNil(exported)
        XCTAssertEqual(exported?.homeName, "Oakridge House")
        XCTAssertEqual(exported?.haLocalUrl, "http://192.168.1.50:8123")
        XCTAssertEqual(exported?.haRemoteUrl, "https://home.example.com")
        XCTAssertEqual(exported?.llatToken, "watch-sync-llat-token")
        XCTAssertEqual(exported?.signedOut, false)

        // JSON round-trip over WatchConnectivity
        let data = try JSONEncoder().encode(exported!)
        let decoded = try JSONDecoder().decode(WatchCredentialPayload.self, from: data)

        // Import on Apple Watch
        let watchKv = InMemoryKeyValueStore()
        let watchSecrets = InMemorySecretStore()
        let watchConfig = AppConfigStore(store: watchKv)
        let watchAuth = HaAuth(secrets: watchSecrets, configStore: watchConfig)

        let imported = await watchAuth.importFromWatchSync(decoded, configStore: watchConfig)
        XCTAssertTrue(imported)
        let watchSignedIn = await watchAuth.signedIn
        XCTAssertTrue(watchSignedIn)
        let watchToken = try await watchAuth.token()
        XCTAssertEqual(watchToken, "watch-sync-llat-token")
        XCTAssertEqual(watchConfig.current.haRemoteUrl, "https://home.example.com")
        XCTAssertEqual(watchConfig.current.homeName, "Oakridge House")

        // Phone sign-out wipe clears watch credentials cleanly
        let wipe = WatchCredentialPayload(signedOut: true)
        let wiped = await watchAuth.importFromWatchSync(wipe, configStore: watchConfig)
        XCTAssertFalse(wiped)
        let stillSignedIn = await watchAuth.signedIn
        XCTAssertFalse(stillSignedIn)
    }

    func testWidgetSnapshotPopulatesEvAlarmAndFreePowerForWatchComplications() {
        var cfg = AppConfig()
        cfg.homeName = "Oakridge House"
        cfg.entities.pvPower = "sensor.solar_power"
        cfg.entities.loadPower = "sensor.load_power"
        cfg.entities.batterySoc = "sensor.battery_soc"
        cfg.entities.evs = [
            EvConfig(
                name: "Model Y",
                prefix: "model_y",
                batteryLevel: "sensor.model_y_battery",
                range: "sensor.model_y_range",
                charging: "binary_sensor.model_y_charging"
            ),
        ]

        let entities: [String: Entity] = [
            "sensor.solar_power": Entity(id: "sensor.solar_power", state: "5200", attrs: ["unit_of_measurement": .string("W")]),
            "sensor.load_power": Entity(id: "sensor.load_power", state: "1400", attrs: ["unit_of_measurement": .string("W")]),
            "sensor.battery_soc": Entity(id: "sensor.battery_soc", state: "90"),
            "sensor.model_y_battery": Entity(id: "sensor.model_y_battery", state: "81"),
            "sensor.model_y_range": Entity(id: "sensor.model_y_range", state: "365"),
            "binary_sensor.model_y_charging": Entity(id: "binary_sensor.model_y_charging", state: "on"),
            "alarm_control_panel.home": Entity(id: "alarm_control_panel.home", state: "armed_home"),
        ]

        let snap = WidgetSnapshotBuilder.build(
            config: cfg,
            entities: entities,
            areas: [:],
            areaOf: [:],
            isOnline: true,
            isRestricted: false
        )
        XCTAssertTrue(snap.freePower)
        XCTAssertEqual(snap.evName, "Model Y")
        XCTAssertEqual(snap.evBatteryPct ?? 0, 81.0, accuracy: 0.01)
        XCTAssertEqual(snap.evRangeKm ?? 0, 365.0, accuracy: 0.01)
        XCTAssertEqual(snap.evState, "Charging")
        XCTAssertEqual(snap.alarmState, "armed_home")

        // Restricted sessions hide whole-home energy & EV details from complications
        let restricted = WidgetSnapshotBuilder.build(
            config: cfg,
            entities: entities,
            areas: [:],
            areaOf: [:],
            isOnline: true,
            isRestricted: true
        )
        XCTAssertFalse(restricted.freePower)
        XCTAssertNil(restricted.evName)
        XCTAssertNil(restricted.solarKw)
    }
}

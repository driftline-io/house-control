import XCTest
@testable import HouseCore

final class SharedHomeConfigTests: XCTestCase {
    func testRoundTripThroughHaEventPayload() {
        let local = AppConfig(
            homeName: "Sample Home",
            haLocalUrl: "http://192.168.1.50:8123",
            haRemoteUrl: "https://ha.example.com",
            authMode: AppConfig.authOAuth,
            oauthClientId: "https://ha.example.com",
            enable3d: true,
            houseLocalUrl: "http://192.168.1.50:8080",
            houseRemoteUrl: "https://updates.example.com",
            setupComplete: true,
            entities: EntityConfig(
                pvPower: "sensor.solar_pv",
                evName: "Family EV",
                broadcastScript: "script.broadcast_message"
            )
        )

        let shared = local.toSharedHomeConfig(updatedAt: 1_733_000_000_000)
        let payload = AppConfig.buildHaConfigEventPayload(shared)
        let parsed = AppConfig.parseSharedFromHaEntity(state: "1733000000000", attrs: payload)

        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed, shared)
    }

    func testParseSharedFromStringAttributeAndStateTimestamp() {
        let attrs: JSONObject = [
            "config": .string(#"{"homeName":"Lake House","enable3d":false,"entities":{"evName":"Bolt"}}"#),
        ]
        let parsed = AppConfig.parseSharedFromHaEntity(state: "1733000005000", attrs: attrs)
        XCTAssertNotNil(parsed)
        XCTAssertEqual(parsed?.homeName, "Lake House")
        XCTAssertEqual(parsed?.entities.evName, "Bolt")
        XCTAssertEqual(parsed?.updatedAt, 1_733_000_005_000)
    }

    func testParseReturnsNilForMissingOrInvalidConfig() {
        XCTAssertNil(AppConfig.parseSharedFromHaEntity(state: "unknown", attrs: [:]))
        XCTAssertNil(AppConfig.parseSharedFromHaEntity(state: "unknown", attrs: ["config": .string("not-json")]))
    }

    func testWithSharedHomeConfigPreservesDeviceLocalFields() {
        let phone = AppConfig(
            homeName: "",
            haLocalUrl: "http://192.168.1.50:8123",
            haRemoteUrl: "https://ha.example.com",
            authMode: AppConfig.authToken,
            oauthClientId: "",
            setupComplete: true
        )
        let shared = SharedHomeConfig(
            updatedAt: 1_733_000_010_000,
            homeName: "Sample Home",
            enable3d: true,
            houseLocalUrl: "http://192.168.1.50:8080",
            entities: EntityConfig(pvPower: "sensor.solar_pv", aqiEntity: "sensor.aqi")
        )

        let merged = phone.withSharedHomeConfig(shared)
        XCTAssertEqual(merged.homeName, "Sample Home")
        XCTAssertTrue(merged.enable3d)
        XCTAssertEqual(merged.houseLocalUrl, "http://192.168.1.50:8080")
        XCTAssertEqual(merged.entities.pvPower, "sensor.solar_pv")
        XCTAssertEqual(merged.entities.aqiEntity, "sensor.aqi")
        XCTAssertEqual(merged.lastSyncedConfigAt, 1_733_000_010_000)
        XCTAssertEqual(merged.haLocalUrl, "http://192.168.1.50:8123")
        XCTAssertEqual(merged.haRemoteUrl, "https://ha.example.com")
        XCTAssertEqual(merged.authMode, AppConfig.authToken)
        XCTAssertTrue(merged.setupComplete)
    }

    func testRoundTripThroughLovelaceStorageDocumentAndMappingCheck() {
        let empty = EntityConfig(maintenanceSeeded: true)
        XCTAssertFalse(empty.hasAnyEntityMapping())

        let configured = EntityConfig(
            pvPower: "sensor.solar_pv",
            evs: [EvConfig(name: "Main EV", batteryLevel: "sensor.ev_soc")],
            doorbellCamera: "camera.front_door"
        )
        XCTAssertTrue(configured.hasAnyEntityMapping())

        let shared = SharedHomeConfig(
            updatedAt: 1_733_000_099_000,
            homeName: "Shared House",
            enable3d: true,
            houseLocalUrl: "http://192.168.1.10:7420",
            entities: configured
        )
        let doc = AppConfig.buildLovelaceConfigDoc(shared)
        let parsed = AppConfig.parseSharedFromLovelaceDoc(doc)
        XCTAssertEqual(parsed, shared)
    }

    func testDevice3dOverrideStaysLocalAcrossSharedSyncAndPreservesOta() {
        let tablet = AppConfig(
            haLocalUrl: "http://192.168.1.50:8123",
            enable3d: true,
            device3dOverride: false,
            houseLocalUrl: "http://192.168.1.50:7420",
            houseRemoteUrl: "https://updates.example.com",
            setupComplete: true
        )
        XCTAssertFalse(tablet.effectiveEnable3d)
        XCTAssertFalse(tablet.hasHouseServer)
        XCTAssertEqual(tablet.effectiveOtaUrl, "https://updates.example.com")

        let shared = SharedHomeConfig(
            updatedAt: 1_733_000_200_000,
            homeName: "Shared House",
            enable3d: true,
            houseLocalUrl: "http://192.168.1.50:7420",
            houseRemoteUrl: "https://updates.example.com"
        )
        var merged = tablet.withSharedHomeConfig(shared)
        XCTAssertTrue(merged.enable3d)
        XCTAssertEqual(merged.device3dOverride, false)
        XCTAssertFalse(merged.hasHouseServer)
        XCTAssertEqual(merged.effectiveOtaUrl, "https://updates.example.com")

        merged.device3dOverride = true
        XCTAssertTrue(merged.effectiveEnable3d)
        XCTAssertTrue(merged.hasHouseServer)
    }
}

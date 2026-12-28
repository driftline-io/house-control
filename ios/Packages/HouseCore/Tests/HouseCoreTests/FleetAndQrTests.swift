import Foundation
import XCTest
@testable import HouseCore

final class FleetAndQrTests: XCTestCase {
    func testQrOnboardingPayloadParsesUrlsCompanionJsonAndInviteLinks() {
        XCTAssertEqual(
            QrOnboardingPayload.parse("http://192.168.1.50:8123/"),
            .haUrl("http://192.168.1.50:8123")
        )
        XCTAssertEqual(
            QrOnboardingPayload.parse("https://ha.example.com"),
            .haUrl("https://ha.example.com")
        )
        XCTAssertEqual(
            QrOnboardingPayload.parse("""
            {"base_url":"http://homeassistant.local:8123","token":"abc123"}
            """),
            .companionJson(baseUrl: "http://homeassistant.local:8123", token: "abc123")
        )
        XCTAssertEqual(
            QrOnboardingPayload.parse("housepair://192.168.1.25:48211/0123456789abcdef01234567"),
            .pairingLink(
                uri: "housepair://192.168.1.25:48211/0123456789abcdef01234567",
                host: "192.168.1.25",
                port: 48211,
                salt: "0123456789abcdef01234567"
            )
        )
        if case .invalid = QrOnboardingPayload.parse("http://public-insecure.example.com:8123") {
            // Expected cleartext remote rejection
        } else {
            XCTFail("Expected non-local HTTP QR to be rejected")
        }
    }

    func testFleetConsoleHealthGroupsConsoleSensorsByDeviceSlug() {
        let entities: [String: Entity] = [
            "sensor.house_console_hall_wall_battery": Entity(
                id: "sensor.house_console_hall_wall_battery",
                state: "88",
                attrs: [
                    "friendly_name": .string("Hall Wall Battery"),
                    "charging": .bool(true),
                ]
            ),
            "sensor.house_console_hall_wall_battery_temperature": Entity(
                id: "sensor.house_console_hall_wall_battery_temperature",
                state: "31.4",
                attrs: ["friendly_name": .string("Hall Wall Battery Temperature")]
            ),
            "binary_sensor.house_console_hall_wall_screen": Entity(
                id: "binary_sensor.house_console_hall_wall_screen",
                state: "on",
                attrs: ["friendly_name": .string("Hall Wall Screen")]
            ),
            "sensor.house_console_hall_wall_lux": Entity(
                id: "sensor.house_console_hall_wall_lux",
                state: "145",
                attrs: ["friendly_name": .string("Hall Wall Light Level")]
            ),
            "binary_sensor.house_console_kitchen_screen": Entity(
                id: "binary_sensor.house_console_kitchen_screen",
                state: "unavailable",
                attrs: ["friendly_name": .string("Kitchen Screen")]
            ),
        ]
        let nodes = FleetConsoleHealth.collectNodes(entities: entities)
        XCTAssertEqual(nodes.count, 2)
        XCTAssertEqual(nodes[0].slug, "hall_wall")
        XCTAssertEqual(nodes[0].name, "Hall Wall")
        XCTAssertEqual(nodes[0].batteryPct, 88)
        XCTAssertEqual(nodes[0].charging, true)
        XCTAssertEqual(nodes[0].batteryTempC ?? 0, 31.4, accuracy: 0.05)
        XCTAssertEqual(nodes[0].screenOn, true)
        XCTAssertEqual(nodes[0].lux, 145)
        XCTAssertTrue(nodes[0].available)

        XCTAssertEqual(nodes[1].slug, "kitchen")
        XCTAssertFalse(nodes[1].available)
    }
}

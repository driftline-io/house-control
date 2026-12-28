import XCTest
@testable import HouseCore
@testable import HouseConsole

final class HouseConsoleTests: XCTestCase {
    func testAppConfigDefaults() {
        let cfg = AppConfig()
        XCTAssertEqual(cfg.authMode, AppConfig.authToken)
        XCTAssertFalse(cfg.setupComplete)
        XCTAssertFalse(cfg.hasHaUrl)
    }

    func testMotionLevelAndThemeTokensResolveWithoutCrash() {
        XCTAssertEqual(MotionLevel.resolve("still", systemReduceMotion: false), .still)
        XCTAssertEqual(MotionLevel.resolve("full", systemReduceMotion: true), .reduced)
        let dark = WcTokens.dark
        let light = WcTokens.light
        XCTAssertNotEqual(dark.canvas, light.canvas)
        let resolved = WcTokens.resolve(
            mode: .auto,
            sunEntity: nil,
            systemScheme: .dark,
            highContrast: true,
            config: AppConfig(),
            hour: 22
        )
        XCTAssertTrue(resolved.dark)
    }

    func testBleProximityTrackerAndRedactorAndFleetParity() {
        let sample = BleProximityTracker.update(
            existing: nil,
            targetId: "AA:BB:CC:11:22:33",
            rssi: -52,
            txPower: -59,
            nowMs: 1_000_000
        )
        XCTAssertEqual(sample.band, .veryNear)
        XCTAssertEqual(HardwareIdRedactor.redact("Seen FF:EE:DD:CC:BB:AA in Study"), "Seen [hidden] in Study")

        let fleet = FleetConsoleHealth.collectNodes(entities: [
            "sensor.house_console_entry_battery": Entity(
                id: "sensor.house_console_entry_battery",
                state: "95",
                attrs: ["friendly_name": .string("Entry Console Battery")]
            ),
        ])
        XCTAssertEqual(fleet.count, 1)
        XCTAssertEqual(fleet[0].name, "Entry Console")
        XCTAssertEqual(fleet[0].batteryPct, 95)
    }
}

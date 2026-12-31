import XCTest
import SwiftUI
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
        XCTAssertEqual(MotionLevel.resolve(pref: "still", osReduced: false), .still)
        XCTAssertEqual(MotionLevel.resolve(pref: "full", osReduced: true), .reduced)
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
        XCTAssertTrue(resolved.isDark)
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

    func testEndpointsRejectsLinkLocalAndSingleLabelHosts() {
        XCTAssertFalse(Endpoints.isLocalAddress("http://169.254.169.254/latest/meta-data"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://mybox:8123"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://100.64.10.2:8123"))
        XCTAssertTrue(Endpoints.isLocalAddress("http://192.168.1.40:8123"))
    }

    func testExpiredAccessPolicyBlocksSubViewsAndEntities() {
        let expired = UserAccessPolicy(
            userId: "u_guest",
            enabled: true,
            allowedTabs: ["Lights"],
            expiresAtMs: 1_000,
            allowedSubViews: ["lights"]
        )
        XCTAssertTrue(UserAccessControl.allowedSubViews(policy: expired, nowMs: 2_000).isEmpty)
        let ent = Entity(id: "light.kitchen", state: "on")
        XCTAssertTrue(UserAccessControl.filterEntities(["light.kitchen": ent], areaOf: ["light.kitchen": "kitchen"], policy: expired).isEmpty)
    }

    func testProtocolSemverAndCapabilitiesArePopulated() {
        XCTAssertEqual(HouseControlProtocol.protocolVersion, "2.1.0")
        XCTAssertEqual(HouseControlProtocol.minClientProtocol, "2.0.0")
        XCTAssertEqual(HouseControlProtocol.errVersionConflict, "version_conflict")
        XCTAssertTrue(HouseControlProtocol.expectedCapabilities.contains("tv_rooms"))
        XCTAssertTrue(HouseControlProtocol.expectedCapabilities.contains("surplus_arbiter"))
    }

    func testSpaceMigrationMapsLegacyTabsSafely() {
        XCTAssertEqual(SpaceMigration.migrateTabKey("Lights"), "Areas")
        XCTAssertEqual(SpaceMigration.migrateTabKey("Weather"), "Weather")
        XCTAssertNil(SpaceMigration.migrateTabKey("UnknownLegacyTab"))
    }

    func testUnitConversionsMatchSharedBaseline() {
        XCTAssertEqual(HouseUnits.cToF(0.0), 32.0, accuracy: 0.01)
        XCTAssertEqual(HouseUnits.cToF(20.0), 68.0, accuracy: 0.01)
        XCTAssertEqual(HouseUnits.cToF(22.5), 72.5, accuracy: 0.01)
    }

    func testLightDynamicsFadePresetsAndBounds() {
        XCTAssertEqual(LightDynamics.fadePresetsSec, [0, 1, 3, 10, 45])
        XCTAssertEqual(LightDynamics.applyBrightnessDelta(startPct: 10, dragFraction: -0.5), 1)
        XCTAssertEqual(LightDynamics.applyBrightnessDelta(startPct: 80, dragFraction: 0.5), 100)
    }

    func testSampleHomeReceiptsHandoverAndTlsPins() {
        var sample = SampleHomeCatalog.SampleHomeState()
        sample = SampleHomeCatalog.toggleLight(sample, lightId: "light.porch")
        XCTAssertTrue(sample.lights.first { $0.id == "light.porch" }!.isOn)
        let list = CommandReceiptTracker.record([], receipt: CommandReceipt(id: "r1", entityId: "light.porch", domain: "light", service: "turn_on", label: "Porch on"))
        XCTAssertEqual(list.count, 1)
        XCTAssertTrue(HandoverPacketEngine.buildMarkdown(.init(homeName: "Oakridge")).contains("Utility Shutoffs"))
        let pins = TlsPinStore(store: InMemoryKeyValueStore())
        _ = pins.savePin(hostPort: "192.168.1.10:8123", sha256Hex: "abcd")
        XCTAssertEqual(pins.verify(hostPort: "192.168.1.10:8123", presentedSha256: "ABCD"), .matched)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "3.0.0", serverMinClient: "3.0.0").compatible)
    }

    @MainActor
    func testTactileAtelierViewsAndGeneratedContractsParity() {
        let m = GeneratedSharedContracts.manifest
        XCTAssertEqual(m.protocolVersion, HouseControlProtocol.protocolVersion)
        XCTAssertEqual(m.minClientProtocol, HouseControlProtocol.minClientProtocol)
        XCTAssertEqual(m.coreContractsSha256.count, 64)
        XCTAssertEqual(m.trackedSections, HouseControlProtocol.trackedSections)
        XCTAssertTrue(m.capabilities.contains("alert_calls"))
        XCTAssertTrue(m.blockedPromiseDomains.contains("shell_command"))

        let dial = WeightedRotaryDialView(
            value: 21.0,
            min: 16.0,
            max: 30.0,
            step: 0.5,
            color: .cyan,
            label: "COOL TO",
            now: 22.5,
            formatValue: { String(format: "%.1f°", $0) },
            onSet: { _ in }
        )
        let blind = DirectPullSlattedBlindView(reportedPct: 45, isAvailable: true, onCommitPosition: { _ in })
        let deadbolt = MagneticDeadboltThrowView(name: "Front", isLocked: true, isAvailable: true, onToggleLock: {})
        let card = WcCard(padding: 16) { Text("Optics") }
            .environment(\.ambientOptics, AmbientOpticsEngine.computeSurfaceRimTint(
                sunElevationDeg: 22, sunAzimuthDeg: 240, avgRoomKelvin: 3200,
                isDark: true, enabled: true, isStill: false
            ))
        let bloom = TouchOriginWakeBloomView(origin: CGPoint(x: 120, y: 240), onFinished: {})
        XCTAssertNotNil(dial.body)
        XCTAssertNotNil(blind.body)
        XCTAssertNotNil(deadbolt.body)
        XCTAssertNotNil(card.body)
        XCTAssertNotNil(bloom.body)
    }
}

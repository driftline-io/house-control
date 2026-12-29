import XCTest
@testable import HouseCore

final class LightDynamicsAndContractsTests: XCTestCase {
    func testFadePresetsAndTransitionPayload() {
        XCTAssertEqual(LightDynamics.fadePresetsSec, [0, 1, 3, 10, 45])
        XCTAssertEqual(LightDynamics.fadeLabel(seconds: 0), "Instant")
        XCTAssertEqual(LightDynamics.fadeLabel(seconds: 3), "3s")
        let instant = LightDynamics.withTransition(["brightness_pct": .int(60)], transitionSec: 0)
        XCTAssertNil(instant["transition"])
        let faded = LightDynamics.withTransition(["brightness_pct": .int(60)], transitionSec: 3)
        XCTAssertEqual(faded["transition"], .int(3))
    }

    func testCircadianCurveAndDaylightHarvesting() {
        let noon = LightDynamics.circadianTarget(hourFloat: 13.0)
        let night = LightDynamics.circadianTarget(hourFloat: 23.0)
        XCTAssertGreaterThan(noon.kelvin, night.kelvin)
        XCTAssertGreaterThanOrEqual(noon.brightnessPct, night.brightnessPct)

        let bright = LightDynamics.circadianTarget(hourFloat: 13.0, indoorLux: 650.0)
        XCTAssertLessThan(bright.brightnessPct, noon.brightnessPct)
        XCTAssertGreaterThanOrEqual(bright.brightnessPct, 15)
        XCTAssertLessThanOrEqual(bright.daylightDimDeltaPct, 0)
        XCTAssertGreaterThanOrEqual(bright.daylightDimDeltaPct, -40)
    }

    func testDetentsAndDeltas() {
        XCTAssertEqual(LightDynamics.applyBrightnessDelta(startPct: 40, dragFraction: 0.2), 60)
        XCTAssertEqual(LightDynamics.applyBrightnessDelta(startPct: 10, dragFraction: -0.5), 1)
        XCTAssertEqual(LightDynamics.crossedDetent(prevPct: 45, nextPct: 55), 50)
        XCTAssertNil(LightDynamics.crossedDetent(prevPct: 20, nextPct: 35))
        XCTAssertEqual(LightDynamics.applyKelvinDelta(startKelvin: 3000, upwardFraction: 0.5, minK: 2200, maxK: 5000), 4400)
    }

    func testResolveIndoorLuxIgnoresOutdoorSensors() {
        let entities = [
            "sensor.outdoor_lux": Entity(id: "sensor.outdoor_lux", state: "8000", attrs: ["device_class": .string("illuminance"), "unit_of_measurement": .string("lx")]),
            "sensor.kitchen_lux": Entity(id: "sensor.kitchen_lux", state: "320", attrs: ["device_class": .string("illuminance"), "unit_of_measurement": .string("lx")]),
        ]
        let lux = LightDynamics.resolveIndoorLux(areaId: "kitchen", entities: entities, areaOf: ["sensor.kitchen_lux": "kitchen"])
        XCTAssertEqual(lux, 320.0)
    }

    func testTelemetryRedactorHandlesWebSocketsIpv6AndQuerySecrets() {
        let raw = "Error wss://ha.example.com/api/websocket?authSig=abc123&token=secret999 from [fd12:3456::1]:8123"
        let out = TelemetryRedactor.redact(raw)
        XCTAssertFalse(out.contains("ha.example.com"))
        XCTAssertFalse(out.contains("abc123"))
        XCTAssertFalse(out.contains("secret999"))
        XCTAssertFalse(out.contains("fd12:3456"))
    }

    func testSharedContractFixtures() async throws {
        // Locate shared-contracts/fixtures/core_contracts.json in repo root or Docker mount.
        let repoRelative = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent() // HouseCoreTests
            .deletingLastPathComponent() // Tests
            .deletingLastPathComponent() // HouseCore
            .deletingLastPathComponent() // Packages
            .deletingLastPathComponent() // ios
            .deletingLastPathComponent() // repo root
            .appendingPathComponent("shared-contracts/fixtures/core_contracts.json")
        let dockerWorkMount = URL(fileURLWithPath: "/work/shared-contracts/fixtures/core_contracts.json")
        let dockerSrcMount = URL(fileURLWithPath: "/src/shared-contracts/fixtures/core_contracts.json")
        guard let fileURL = [repoRelative, dockerWorkMount, dockerSrcMount].first(where: { FileManager.default.fileExists(atPath: $0.path) }) else {
            XCTFail("shared-contracts/fixtures/core_contracts.json is required and was not found")
            return
        }
        let data = try Data(contentsOf: fileURL)
        let obj = try JSONSerialization.jsonObject(with: data) as! [String: Any]

        let fade = obj["fadePresetsSeconds"] as! [Int]
        XCTAssertEqual(LightDynamics.fadePresetsSec, fade)

        let units = obj["unitConversion"] as! [[String: Double]]
        for u in units {
            let f = HouseUnits.cToF(u["valueC"]!)
            XCTAssertEqual(f, u["expectedF"]!, accuracy: 0.05)
        }

        let trusted = obj["trustedOrigins"] as! [String: Any]
        let store = AppConfigStore(store: InMemoryKeyValueStore(), secrets: InMemorySecretStore())
        store.save(AppConfig(
            haRemoteUrl: trusted["haRemoteUrl"] as! String
        ))
        let endpoints = Endpoints(configStore: store)
        for c in (trusted["cases"] as! [[String: Any]]) {
            let url = c["url"] as! String
            let want = c["trusted"] as! Bool
            let got = await endpoints.isTrustedCompanionOrigin(url)
            XCTAssertEqual(got, want, "Mismatch for \(url)")
        }

        if let mig = obj["spaceMigration"] as? [String: Any],
           let cases = mig["cases"] as? [[String: Any]] {
            for c in cases {
                let input = c["input"] as! String
                let wantSpace = c["expectedSpace"] as? String
                let wantSubs = Set(c["expectedSubViews"] as? [String] ?? [])
                XCTAssertEqual(SpaceMigration.migrateTabKey(input), wantSpace, "migrateTabKey(\(input))")
                XCTAssertEqual(SpaceMigration.resolveAllowedSubViews(allowedTabs: [input]), wantSubs, "subViews(\(input))")
            }
        }
        if let hc = obj["haBrainContract"] as? [String: Any] {
            let caps = Set(hc["capabilities"] as? [String] ?? [])
            let secs = Set(hc["trackedSections"] as? [String] ?? [])
            XCTAssertEqual(caps, HouseControlProtocol.expectedCapabilities)
            XCTAssertEqual(secs, HouseControlProtocol.trackedSections)
            XCTAssertEqual(hc["protocolVersion"] as? String, HouseControlProtocol.protocolVersion)
            XCTAssertEqual(hc["minClientProtocol"] as? String, HouseControlProtocol.minClientProtocol)
        } else {
            XCTFail("Missing haBrainContract")
        }

        XCTAssertNotNil(obj["moduleVisibility"] as? [String: Any])
        let alarms = obj["alarmCountdown"] as? [[String: Any]] ?? []
        XCTAssertFalse(alarms.isEmpty)
        let vpc = obj["virtualPowerCost"] as? [[String: Any]] ?? []
        XCTAssertFalse(vpc.isEmpty)
        let rtc = obj["rtcLocalHostChecks"] as? [[String: Any]] ?? []
        XCTAssertFalse(rtc.isEmpty)
        if let charm = obj["charmAmbilightContract"] as? [String: Any] {
            let ipCases = charm["strictPrivateIpv4Cases"] as? [[String: Any]] ?? []
            for item in ipCases {
                let ip = item["ip"] as! String
                let want = item["valid"] as! Bool
                XCTAssertEqual(TvRoomsAndLighting.isStrictPrivateIPv4(ip), want, "strictPrivateIPv4(\(ip))")
            }
        } else {
            XCTFail("Missing charmAmbilightContract")
        }
    }
}

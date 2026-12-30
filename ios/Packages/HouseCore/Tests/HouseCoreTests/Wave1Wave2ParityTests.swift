import XCTest
@testable import HouseCore

final class Wave1Wave2ParityTests: XCTestCase {
    func testAmbientModeOrderAndSlideDirection() {
        XCTAssertEqual(HouseV28ParityModels.ambientSlideDirection(from: "auto", to: "weather"), 1.0)
        XCTAssertEqual(HouseV28ParityModels.ambientSlideDirection(from: "weather", to: "photos"), 1.0)
        XCTAssertEqual(HouseV28ParityModels.ambientSlideDirection(from: "photos", to: "energy"), 1.0)
        XCTAssertEqual(HouseV28ParityModels.ambientSlideDirection(from: "energy", to: "clock"), -1.0)
    }

    func testFriendlyEntityTitleAndDossierSanitization() {
        XCTAssertEqual(
            HouseV28ParityModels.friendlyEntityTitle(entityId: "lock.front_door", knownName: "Front Door"),
            "Front Door"
        )
        XCTAssertEqual(
            HouseV28ParityModels.friendlyEntityTitle(entityId: "climate.living_room_ac", knownName: nil),
            "Living room ac"
        )
        let clean = HouseV28ParityModels.sanitizeDossierFields([
            "water_note": "Side yard shutoff",
            "alarm_pin": "1234",
            "wifi_password": "pw",
            "note": "token: hc1.xyz",
            "breaker_note": "Garage",
        ])
        XCTAssertEqual(clean, ["water_note": "Side yard shutoff", "breaker_note": "Garage"])
    }

    func testMagicPassTempRangeClamp() {
        let c1 = HouseV28ParityModels.clampMagicPassTempRange(minC: 10, maxC: 35)
        XCTAssertEqual(c1.minC, 16.0)
        XCTAssertEqual(c1.maxC, 28.0)
        let c2 = HouseV28ParityModels.clampMagicPassTempRange(minC: 24, maxC: 22)
        XCTAssertEqual(c2.minC, 24.0)
        XCTAssertEqual(c2.maxC, 25.0)
    }

    func testSecretKeyValueStoreMigratesLegacyValues() {
        let legacy = InMemoryKeyValueStore()
        legacy.set("{\"a\":1}", forKey: TlsPinStore.storageKey)
        let sec = InMemorySecretStore()
        let backed = SecretKeyValueStore(secrets: sec, legacy: legacy)
        XCTAssertEqual(backed.string(forKey: TlsPinStore.storageKey), "{\"a\":1}")
        XCTAssertNil(legacy.string(forKey: TlsPinStore.storageKey))
        XCTAssertEqual(sec.get(TlsPinStore.storageKey), "{\"a\":1}")
    }

    func testSpkiAndLegacyTlsPinEvaluation() {
        let legacyLeaf = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        let spkiHex = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        let legacyPins = ["ha.local:8123": EnergyArbiterAndReliability.TlsCertPin(hostPort: "ha.local:8123", sha256Hex: legacyLeaf)]
        let matchLegacy = TlsSpkiPinHelper.evaluatePinDecision(
            host: "ha.local", port: 8123, presentedSpkiHex: spkiHex, presentedLeafHex: legacyLeaf, pins: legacyPins
        )
        XCTAssertEqual(matchLegacy.decision, .acceptPinned)
        XCTAssertEqual(matchLegacy.shouldMigrateToSpki, "spki:\(spkiHex)")

        let spkiPins = ["ha.local:8123": EnergyArbiterAndReliability.TlsCertPin(hostPort: "ha.local:8123", sha256Hex: "spki:\(spkiHex)")]
        XCTAssertEqual(
            TlsSpkiPinHelper.evaluatePinDecision(host: "ha.local", port: 8123, presentedSpkiHex: spkiHex, presentedLeafHex: "diff", pins: spkiPins).decision,
            .acceptPinned
        )
        XCTAssertEqual(
            TlsSpkiPinHelper.evaluatePinDecision(host: "ha.local", port: 8123, presentedSpkiHex: "0000", presentedLeafHex: legacyLeaf, pins: spkiPins).decision,
            .rejectPinMismatch
        )
        XCTAssertEqual(
            TlsSpkiPinHelper.evaluatePinDecision(host: "other.local", port: 8123, presentedSpkiHex: "0000", presentedLeafHex: "0000", pins: spkiPins).decision,
            .useSystemTrust
        )
    }

    func testSignOutScopeManifestSweepsHouseholdAndKeepsDeviceUI() {
        let kv = InMemoryKeyValueStore()
        kv.set("secret-cache", forKey: "house_console.home_dossier.json")
        kv.set("pins", forKey: TlsPinStore.storageKey)
        kv.set("dark", forKey: "house_console.appearance_mode")
        SignOutScopeManifest.sweep(store: kv)
        XCTAssertNil(kv.string(forKey: "house_console.home_dossier.json"))
        XCTAssertNil(kv.string(forKey: TlsPinStore.storageKey))
        XCTAssertEqual(kv.string(forKey: "house_console.appearance_mode"), "dark")
    }
}

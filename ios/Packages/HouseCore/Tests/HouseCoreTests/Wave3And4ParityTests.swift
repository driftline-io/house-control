import XCTest
@testable import HouseCore

final class Wave3And4ParityTests: XCTestCase {

    func testMagicPassMemoryEnergyMpcShamirAndPrivacyShieldParity() {
        let url = MagicPassEngine.buildPassUrl(haBaseUrl: "https://home.example.com/", token: "hc1.a.b")
        XCTAssertEqual(url, "https://home.example.com/api/house_control/pass/hc1.a.b")
        XCTAssertEqual(MagicPassEngine.buildNfcNdefUriRecordBytes(url: url).first, 0x04)
        XCTAssertEqual(MagicPassEngine.buildWifiQrString(ssid: "Oak;Net", password: "pa:ss,1"), "WIFI:T:WPA;S:Oak\\;Net;P:pa\\:ss\\,1;;")

        let drift = HouseMemoryEngine.detectSlowEquipmentDrift(
            entityId: "climate.living", label: "Living AC",
            baselineSamples: [1.4, 1.5, 1.3, 1.4], recentSamples: [0.9, 0.85, 0.8], higherIsBetter: true
        )
        XCTAssertNotNil(drift)

        let tariff = EnergyMpcEngine.parseBillTextToTariff("Peak $0.42 | Off-peak $0.18 | Feed-in $0.07 | Supply $1.12")
        XCTAssertEqual(tariff.matchedFields, 4)

        let secret = "Oakridge-Heirloom-Recovery-Key-2026!"
        let shares = ShamirHeirloom2Of3.split2Of3(secretUtf8: secret)
        XCTAssertEqual(shares.count, 3)
        XCTAssertEqual(ShamirHeirloom2Of3.reconstructFromAny2(shares[0], shares[1]), secret)
        XCTAssertEqual(ShamirHeirloom2Of3.reconstructFromAny2(shares[0], shares[2]), secret)
        XCTAssertEqual(ShamirHeirloom2Of3.reconstructFromAny2(shares[1], shares[2]), secret)

        XCTAssertEqual(PrivacyShieldEngine.verifyCameraZeroWatt(switchState: "off", powerWatts: 0.0), .verifiedZeroWatt)
        XCTAssertEqual(PrivacyShieldEngine.verifyCameraZeroWatt(switchState: "off", powerWatts: nil), .unverified)
        XCTAssertEqual(PrivacyShieldEngine.verifyCameraZeroWatt(switchState: "on", powerWatts: 0.0), .poweredOn)

        let pp = PrivacyShieldEngine.buildPassport(
            claims: [.init(key: "local_only", value: "true"), .init(key: "locks", value: "armed")],
            generatedAtMs: 1_700_000_000_000
        )
        XCTAssertTrue(PrivacyShieldEngine.verifyPassport(pp))
        let tampered = PrivacyShieldEngine.MerklePassport(
            merkleRootHex: pp.merkleRootHex,
            leafHashes: pp.leafHashes,
            claims: [.init(key: "local_only", value: "false")],
            generatedAtMs: pp.generatedAtMs
        )
        XCTAssertFalse(PrivacyShieldEngine.verifyPassport(tampered))
    }
}

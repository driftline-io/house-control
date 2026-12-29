import XCTest
@testable import HouseCore

final class HouseholdCareAndParityTests: XCTestCase {
    func testAppConfigAndEntityConfigNewFieldsRoundTrip() throws {
        var cfg = AppConfig(
            densityMode: AppConfig.densityTuning,
            mediaDisplaySkin: "vfd",
            musicAssistantEnabled: true,
            musicAssistantUrl: "http://192.168.1.50:8095"
        )
        cfg.entities.fixtureRoles = ["light.tv_strip": "tv_bias", "light.hall": "pathway"]
        let data = try JSONEncoder().encode(cfg)
        let decoded = try JSONDecoder().decode(AppConfig.self, from: data)
        XCTAssertEqual(decoded.densityMode, AppConfig.densityTuning)
        XCTAssertEqual(decoded.mediaDisplaySkin, "vfd")
        XCTAssertTrue(decoded.musicAssistantEnabled)
        XCTAssertEqual(decoded.musicAssistantUrl, "http://192.168.1.50:8095")
        XCTAssertEqual(decoded.entities.fixtureRoles["light.tv_strip"], "tv_bias")

        // Backwards compatibility when fields are omitted
        let legacy = try JSONDecoder().decode(AppConfig.self, from: Data("{}".utf8))
        XCTAssertEqual(legacy.densityMode, AppConfig.densityGlance)
        XCTAssertEqual(legacy.mediaDisplaySkin, "modern")
        XCTAssertFalse(legacy.musicAssistantEnabled)
        XCTAssertTrue(legacy.entities.fixtureRoles.isEmpty)
    }

    func testProtocolCompatibilityAndMutatingCommandsAndBatonSnooze() {
        XCTAssertTrue(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "2.1.0", serverMinClient: "2.0.0", clientVersion: "2.1.0", clientMinServer: "2.0.0").compatible)
        XCTAssertTrue(HouseControlProtocol.checkProtocolCompatibility(serverVersion: nil, serverMinClient: nil).compatible)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "3.0.0", serverMinClient: "3.0.0", clientVersion: "2.1.0", clientMinServer: "2.0.0").compatible)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "2.5.0", serverMinClient: "2.4.0", clientVersion: "2.1.0", clientMinServer: "2.0.0").compatible)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "1.9.0", serverMinClient: "1.0.0", clientVersion: "2.1.0", clientMinServer: "2.0.0").compatible)
        XCTAssertFalse(HouseControlProtocol.checkProtocolCompatibility(serverVersion: "bad", serverMinClient: "2.0.0").compatible)
        XCTAssertFalse(HouseControlProtocol.isMutatingCommand(HouseControlProtocol.cmdPing))
        XCTAssertFalse(HouseControlProtocol.isMutatingCommand(HouseControlProtocol.cmdGetLedger))
        XCTAssertTrue(HouseControlProtocol.isMutatingCommand(HouseControlProtocol.cmdAckBaton))
        XCTAssertTrue(HouseControlProtocol.isMutatingCommand(HouseControlProtocol.cmdSetActiveComfortProfile))

        let ack = HouseControlProtocol.ackBatonPayload(batonId: "w1", title: "Window", done: true, actor: "Sam", status: "snoozed", snoozeUntilMs: 99_000)
        XCTAssertEqual(ack["status"]?.stringValue, "snoozed")
        XCTAssertEqual(ack["snooze_until_ms"]?.int64Value, 99_000)

        let snap = HouseControlProtocol.parseStateSnapshot([
            "version": .int(5),
            "batons": .object([
                "w1": .object([
                    "id": .string("w1"),
                    "title": .string("Window"),
                    "done_at_ms": .int(1000),
                    "done_by": .string("Sam"),
                    "status": .string("snoozed"),
                    "snooze_until_ms": .int(99_000),
                ])
            ])
        ])
        XCTAssertEqual(snap.batons["w1"]?.status, "snoozed")
        XCTAssertEqual(snap.batons["w1"]?.snoozeUntilMs, 99_000)
    }

    func testSampleHomeAndReceiptsAndOwnershipAndUrgentReceipts() {
        var sample = SampleHomeCatalog.SampleHomeState()
        sample = SampleHomeCatalog.toggleLight(sample, lightId: "light.porch")
        XCTAssertTrue(sample.lights.first { $0.id == "light.porch" }!.isOn)
        sample = SampleHomeCatalog.applyProfile(sample, profile: "away")
        XCTAssertTrue(sample.lights.allSatisfy { !$0.isOn })
        sample = SampleHomeCatalog.toggleFrontDoorLock(sample)
        XCTAssertFalse(sample.frontDoorLocked)
        sample = SampleHomeCatalog.runBedtimeCheck(sample)
        XCTAssertTrue(sample.frontDoorLocked)
        XCTAssertFalse(sample.bedroomTvAwake)

        var receipts: [CommandReceipt] = []
        for idx in 1...7 {
            receipts = CommandReceiptTracker.record(
                receipts,
                receipt: CommandReceipt(id: "r\(idx)", entityId: "light.l\(idx)", domain: "light", service: "turn_on", label: "Lamp \(idx)")
            )
        }
        XCTAssertEqual(receipts.count, 5)
        receipts = CommandReceiptTracker.mark(receipts, id: "r7", status: .confirmed)
        XCTAssertEqual(receipts.first?.status, .confirmed)
        receipts = CommandReceiptTracker.dismiss(receipts, id: "r7")
        XCTAssertEqual(receipts.count, 4)

        let claim = AlertOwnershipPolicy.createClaim(alertKey: "leak", actor: "Alex", nowMs: 1_000)
        XCTAssertTrue(AlertOwnershipPolicy.isSilenced(claim, nowMs: 2_000))
        let snooze = AlertOwnershipPolicy.createSnooze(alertKey: "leak", actor: "Sam", nowMs: 1_000, snoozeMs: 120_000)
        XCTAssertEqual(snooze.status, "snoozed")
        XCTAssertFalse(AlertOwnershipPolicy.isSilenced(snooze, nowMs: 200_000))

        let ack = UrgentReceiptPolicy.formatSeenAck(readerName: "Sam")
        let readers = UrgentReceiptPolicy.extractSeenReaders([ack, "On my way", "Seen (Alex)"])
        XCTAssertEqual(readers, ["Sam", "Alex"])
        XCTAssertEqual(UrgentReceiptPolicy.formatSeenSummary(readers), "Seen by Sam, Alex")
        XCTAssertTrue(UrgentReceiptPolicy.needsUnreadNudge(sentAtMs: 0, readers: [], nowMs: 400_000))
        XCTAssertFalse(UrgentReceiptPolicy.needsUnreadNudge(sentAtMs: 0, readers: ["Sam"], nowMs: 400_000))
    }

    func testBedtimeStreakHandoverScorecardBillImpactUtilityAndTlsPinStore() {
        let areas = [
            BedtimeQuietCheckEngine.SimpleArea(id: "kids", name: "Kids Bedroom"),
            BedtimeQuietCheckEngine.SimpleArea(id: "living", name: "Living Room"),
        ]
        let lights = [
            BedtimeQuietCheckEngine.SimpleLight(id: "light.k", name: "Lamp", areaId: "kids", isOn: true, brightnessPct: 80),
        ]
        let tvs = [
            BedtimeQuietCheckEngine.SimpleTvRoom(roomId: "tv_l", name: "Living TV", areaId: "living", isOn: true, streamerAwake: false),
            BedtimeQuietCheckEngine.SimpleTvRoom(roomId: "tv_k", name: "Kids TV", areaId: "kids", isOn: false, streamerAwake: true),
        ]
        let plan = BedtimeQuietCheckEngine.evaluate(areas: areas, lights: lights, tvRooms: tvs)
        XCTAssertEqual(plan.dimLightIds, ["light.k"])
        XCTAssertEqual(plan.livingTvCaps, ["tv_l"])
        XCTAssertEqual(plan.awakeSleepingStreamers, ["Kids TV"])

        let s1 = SettledStreakEngine.recordNight(prev: .init(), dateIso: "2026-12-01", allDoorsLocked: true, standbyClean: true)
        XCTAssertEqual(s1.streakNights, 1)
        XCTAssertNotNil(SettledStreakEngine.morningGreeting(s1))
        let s2 = SettledStreakEngine.recordNight(prev: s1, dateIso: "2026-12-02", allDoorsLocked: false, standbyClean: true)
        XCTAssertEqual(s2.streakNights, 0)

        let html = HandoverPacketEngine.buildPrintableHtml(
            .init(homeName: "Oakridge <Test>", guestWifiSsid: "GuestNet", waterShutoff: "Front yard")
        )
        XCTAssertTrue(html.contains("Oakridge &lt;Test&gt;"))
        XCTAssertTrue(HandoverPacketEngine.buildMarkdown(.init(homeName: "Oakridge")).contains("Utility Shutoffs"))

        let sc = ReliabilityScorecardEngine.evaluate((0..<5).map { .init(confirmed: true, failed: false, latencyMs: Int64(200 + $0 * 100)) })
        XCTAssertTrue(sc.hasEnoughData)
        XCTAssertEqual(sc.verifiedPct, 100.0)
        XCTAssertEqual(sc.medianLatencyMs, 400)

        var imp: [String: Double] = [:]; var exp: [String: Double] = [:]; var sol: [String: Double] = [:]
        for d in 1...7 {
            imp["2026-12-0\(d)"] = 10
            exp["2026-12-0\(d)"] = 4
            sol["2026-12-0\(d)"] = 12
        }
        let samples = MeasuredBillImpactEngine.buildDailySamplesFromRecorder(importByDayKwh: imp, exportByDayKwh: exp, solarByDayKwh: sol, peakRate: 0.40, offPeakRate: 0.20, exportRate: 0.08, dailySupply: 1.0)
        XCTAssertTrue(MeasuredBillImpactEngine.evaluate(samples, currencySymbol: "$").hasEnoughData)
        XCTAssertFalse(MeasuredBillImpactEngine.evaluate(Array(samples.prefix(3)), currencySymbol: "$").hasEnoughData)

        let split = UtilitySplitEngine.computeMonthlySplit(totalEnergyCost: 120, residentNames: ["Alex", "Sam"], dedicatedMeterCostsByResident: ["Alex": 20])
        XCTAssertEqual(split.count, 2)
        XCTAssertEqual(split[0].totalOwed, 70.0, accuracy: 0.01)
        XCTAssertEqual(split[1].totalOwed, 50.0, accuracy: 0.01)

        let pins = TlsPinStore(store: InMemoryKeyValueStore())
        _ = pins.savePin(hostPort: "192.168.1.10:8123", sha256Hex: "abcd1234")
        XCTAssertEqual(pins.verify(hostPort: "192.168.1.10:8123", presentedSha256: "ABCD1234"), .matched)
        XCTAssertEqual(pins.verify(hostPort: "192.168.1.10:8123", presentedSha256: "deadbeef"), .mismatch)
        _ = pins.removePin(hostPort: "192.168.1.10:8123")
        XCTAssertEqual(pins.verify(hostPort: "192.168.1.10:8123", presentedSha256: "abcd1234"), .unpinned)
    }

    func testTlsPinEvaluatorDecisions() {
        XCTAssertEqual(TlsPinEvaluator.hostPortKey(host: " HA.Local ", port: 8123), "ha.local:8123")
        XCTAssertEqual(TlsPinEvaluator.hostPortKey(host: "ha.local", port: 0), "ha.local:443")

        let pin = EnergyArbiterAndReliability.TlsCertPin(hostPort: "ha.local:8123", sha256Hex: "deadbeef0123")
        let pins = ["ha.local:8123": pin]

        XCTAssertEqual(
            TlsPinEvaluator.decide(host: "other.local", port: 443, presentedLeafSha256Hex: "0000", pins: pins),
            .useSystemTrust
        )
        XCTAssertEqual(
            TlsPinEvaluator.decide(host: "HA.LOCAL", port: 8123, presentedLeafSha256Hex: "DEADBEEF0123", pins: pins),
            .acceptPinned
        )
        XCTAssertEqual(
            TlsPinEvaluator.decide(host: "ha.local", port: 8123, presentedLeafSha256Hex: "cafebabe", pins: pins),
            .rejectPinMismatch
        )
        XCTAssertEqual(
            TlsPinEvaluator.decide(host: "ha.local", port: 8123, presentedLeafSha256Hex: nil, pins: pins),
            .rejectPinMismatch
        )
        XCTAssertEqual(
            TlsPinEvaluator.decide(host: "ha.local", port: 8123, presentedLeafSha256Hex: "   ", pins: pins),
            .rejectPinMismatch
        )
    }
}

import XCTest
@testable import HouseCore

final class VoiceProviderAndSentinelTests: XCTestCase {
    func testWanConnectivityHysteresisAndBannerCopy() {
        let s0 = CoreVoiceAndProviderPolicy.WanSnapshot()
        // First failure from unknown stays unknown; second flips offline
        let u1 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s0, probeResults: [false, false], nowMs: 500)
        XCTAssertEqual(u1.state, .unknown)
        let u2 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: u1, probeResults: [false, false], nowMs: 750)
        XCTAssertEqual(u2.state, .offline)

        let s1 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s0, probeResults: [false, true], nowMs: 1_000)
        XCTAssertEqual(s1.state, .online)

        // Single failure does not flap offline
        let s2 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s1, probeResults: [false, false], nowMs: 2_000)
        XCTAssertEqual(s2.state, .online)

        // Second consecutive failure transitions offline
        let s3 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s2, probeResults: [false, false], nowMs: 3_000)
        XCTAssertEqual(s3.state, .offline)

        let banner = CoreVoiceAndProviderPolicy.formatLinkBanner(
            haOnline: true,
            haConnecting: false,
            wanState: s3.state,
            wanMonitorEnabled: true,
            dataAsOfClock: "12:00"
        )
        XCTAssertEqual(banner?.text, "Home Assistant Local OK · Internet Offline")
        XCTAssertEqual(banner?.isWarning, false)

        // Default recoveryThreshold=1 recovers immediately on first success
        let fastRecover = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s3, probeResults: [true, false], nowMs: 4_000)
        XCTAssertEqual(fastRecover.state, .online)

        // Explicit recoveryThreshold=2 still requires two consecutive successes
        let s4 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s3, probeResults: [true, false], nowMs: 4_000, recoveryThreshold: 2)
        XCTAssertEqual(s4.state, .offline)
        let s5 = CoreVoiceAndProviderPolicy.evaluateWanProbe(prev: s4, probeResults: [true, true], nowMs: 5_000, recoveryThreshold: 2)
        XCTAssertEqual(s5.state, .online)

        // Remote HA online suppresses "Internet Offline" banner even if probes report offline
        XCTAssertNil(
            CoreVoiceAndProviderPolicy.formatLinkBanner(
                haOnline: true,
                haConnecting: false,
                wanState: .offline,
                wanMonitorEnabled: true,
                dataAsOfClock: "12:00",
                haConnectedLocally: false
            )
        )
        XCTAssertEqual(
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState: .offline,
                haOnline: true,
                haConnectedLocally: false,
                osNetworkValidated: false
            ),
            .online
        )
        XCTAssertEqual(
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState: .offline,
                haOnline: false,
                haConnectedLocally: false,
                osNetworkValidated: true
            ),
            .online
        )
        XCTAssertEqual(
            CoreVoiceAndProviderPolicy.reconcileWanState(
                probedState: .offline,
                haOnline: true,
                haConnectedLocally: true,
                osNetworkValidated: true
            ),
            .offline
        )
        let validatedUnknown = CoreVoiceAndProviderPolicy.evaluateWanProbe(
            prev: s0,
            probeResults: [false, false],
            nowMs: 6_000,
            osNetworkValidated: true
        )
        XCTAssertEqual(validatedUnknown.state, .online)
    }

    func testCameraWebRtcGuardBlocksBurstsAndEnforces429Cooldown() {
        let g = CoreCameraWebRtcGuard()
        XCTAssertTrue(g.tryAcquireOffer(entityId: "camera.a", nowMs: 1_000).allowed)
        XCTAssertEqual(g.tryAcquireOffer(entityId: "camera.a", nowMs: 1_200).reason, "offer_in_flight")
        g.recordOfferFinished(entityId: "camera.a", succeeded: false, errorMessage: "429 RESOURCE_EXHAUSTED", nowMs: 1_500)
        XCTAssertEqual(g.rateLimitRemainingMs(nowMs: 1_500), 20_000)
        let blocked = g.tryAcquireOffer(entityId: "camera.b", nowMs: 2_000)
        XCTAssertFalse(blocked.allowed)
        XCTAssertTrue(blocked.isRateLimit)
    }

    func testProviderWaterfallAndClosingPhrase() {
        let auto = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode: "auto",
            priorityOrder: ["local_gemma", "ha_assist"],
            eligibleProviders: ["ha_assist"],
            defaultOrder: ["local_gemma", "ha_assist"]
        )
        XCTAssertEqual(auto.firstChoice, "ha_assist")
        XCTAssertEqual(auto.candidates, ["ha_assist"])

        let manual = CoreVoiceAndProviderPolicy.planProviderWaterfall(
            routingMode: "local_gemma",
            priorityOrder: ["local_gemma", "ha_assist"],
            eligibleProviders: ["ha_assist"],
            defaultOrder: ["local_gemma", "ha_assist"]
        )
        XCTAssertFalse(manual.isAutoMode)
        XCTAssertEqual(manual.candidates, [])

        XCTAssertTrue(CoreVoiceAndProviderPolicy.isClosingPhrase("Thank you!"))
        XCTAssertFalse(CoreVoiceAndProviderPolicy.isClosingPhrase("Turn off the kitchen light"))
    }

    func testSentinelProtocolParsingAndDeltaMerge() {
        XCTAssertTrue(HouseControlProtocol.trackedSections.contains("sentinel_incidents"))
        XCTAssertTrue(HouseControlProtocol.expectedCapabilities.contains("sentinel"))

        let deltaObj: JSONObject = [
            "version": .int(5),
            "updated_at_ms": .int(9_000),
            "changed": .array([.string("sentinel_incidents")]),
            "sentinel_configured": .bool(true),
            "sentinel_incidents": .array([
                .object([
                    "id": .string("inc-1"),
                    "title": .string("High Container Memory"),
                    "status": .string("firing"),
                    "severity": .string("critical"),
                    "target": .string("frigate"),
                    "summary": .string("Firing · High Container Memory"),
                    "updated_at_ms": .int(9_000),
                    "acknowledged": .bool(false),
                    "rows": .array([
                        .object([
                            "label": .string("Target"),
                            "value": .string("frigate"),
                            "status": .string("verified"),
                            "source": .string("Grafana"),
                        ])
                    ]),
                ])
            ]),
        ]
        let delta = HouseControlProtocol.parseDeltaEvent(deltaObj)
        let merged = HouseControlProtocol.applyDelta(current: HouseControlProtocol.StateSnapshot(), delta: delta)
        XCTAssertTrue(merged.sentinelConfigured)
        XCTAssertEqual(merged.sentinelIncidents.count, 1)
        XCTAssertEqual(merged.sentinelIncidents.first?.rows.first?.status, "verified")
    }
}

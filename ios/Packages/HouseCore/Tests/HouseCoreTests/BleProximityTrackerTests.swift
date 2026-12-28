import XCTest
@testable import HouseCore

final class BleProximityTrackerTests: XCTestCase {

    func testDeduplicatesCachedRssiSmoothsAndEvaluatesStale() {
        var state = BleReadingState()
        state = BleProximityTracker.ingestRssi(previous: state, rawRssi: -70, nowMs: 1_000)
        XCTAssertEqual(state.sampleCount, 1)
        XCTAssertEqual(state.zone, .warm)

        let dup = BleProximityTracker.ingestRssi(previous: state, rawRssi: -70, nowMs: 1_090)
        XCTAssertEqual(dup.sampleCount, 1)

        let active = BleProximityTracker.ingestRssi(previous: dup, rawRssi: -43, nowMs: 1_400, fromConnectedPeripheral: true)
        XCTAssertEqual(active.sampleCount, 2)
        XCTAssertGreaterThan(active.smoothedRssi ?? -99, -70)

        let stale = BleProximityTracker.evaluateFreshness(active, nowMs: 7_000)
        XCTAssertEqual(stale.zone, .stale)
        XCTAssertNil(BleProximityTracker.beepIntervalSeconds(zone: stale.zone, smoothedRssi: stale.smoothedRssi))
    }

    func testResolvesHaBtProxyRoom() {
        let entities: [String: Entity] = [
            "sensor.bermuda_keys_area": Entity(
                id: "sensor.bermuda_keys_area",
                state: "Study",
                attrs: ["friendly_name": .string("House Keys BLE"), "mac": .string("11:22:33:44:55:66")]
            )
        ]
        XCTAssertEqual(
            BleProximityTracker.resolveHaBtProxyRoom(entities: entities, targetName: "Keys", targetMac: "11-22-33-44-55-66"),
            "Last seen in Study"
        )
        XCTAssertNil(BleProximityTracker.resolveHaBtProxyRoom(entities: entities, targetName: "Backpack", targetMac: nil))
    }
}

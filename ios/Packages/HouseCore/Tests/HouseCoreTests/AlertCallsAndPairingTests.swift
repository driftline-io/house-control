import XCTest
@testable import HouseCore

final class AlertCallsAndPairingTests: XCTestCase {
    func testPresetsAndNoticeParity() {
        XCTAssertEqual(AlertCallsAndPairing.presets.count, 6)
        let leak = AlertCallsAndPairing.preset(id: "water_leak")
        XCTAssertTrue(leak.singleScreen)
        XCTAssertTrue(leak.broadcast)
        XCTAssertEqual(AlertCallsAndPairing.formatAnsweredElsewhereNotice(state: .answered, answeredByName: "Alex"), "Answered by Alex")
        XCTAssertEqual(AlertCallsAndPairing.formatAnsweredElsewhereNotice(state: .cancelled, answeredByName: nil), "Alert cancelled")
    }

    func testQrPairingUriValidation() {
        let good = AlertCallsAndPairing.parsePairingURI("housecontrol://pair?url=https%3A%2F%2Fha.example.com&code=AbCdEfGhIjKlMnOpQrSt1234")
        XCTAssertEqual(good?.baseURL, "https://ha.example.com")
        XCTAssertNotNil(AlertCallsAndPairing.parsePairingURI("housecontrol-debug://pair?url=http%3A%2F%2F192.168.1.25%3A8123&code=AbCdEfGhIjKlMnOpQrSt1234"))
        XCTAssertNil(AlertCallsAndPairing.parsePairingURI("housecontrol://pair?url=http%3A%2F%2F100.64.0.1%3A8123&code=AbCdEfGhIjKlMnOpQrSt1234"))
        XCTAssertNil(AlertCallsAndPairing.parsePairingURI("housecontrol://pair?url=https%3A%2F%2Fha.example.com&code=short"))
    }

    func testNtpMidpointLatencyMath() {
        let sync = AlertCallsAndPairing.computeClockOffset(sentMonoMs: 100, receivedMonoMs: 140, serverTimeMs: 10_120)
        XCTAssertEqual(sync.offsetMs, 10_000, accuracy: 0.01)
        XCTAssertEqual(sync.syncErrorMs, 20, accuracy: 0.01)
        let sum = AlertCallsAndPairing.summarizeHops(
            triggerAtMs: 10_000,
            pushSentAtMs: 10_020,
            pushDoneAtMs: 10_050,
            marksMonoMs: ["received": 110, "notified": 145, "screen": 245, "loaded": 305],
            sync: sync
        )
        XCTAssertEqual(sum.totalMs, 145)
        XCTAssertEqual(sum.deliveryMs, 60)
        XCTAssertEqual(sum.loadMs, 60)
    }
}

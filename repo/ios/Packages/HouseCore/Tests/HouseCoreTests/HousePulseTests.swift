import XCTest
@testable import HouseCore

final class HousePulseTests: XCTestCase {
    func testPriorityAndCodes() {
        XCTAssertEqual(HousePulseEngine.evaluate(), .calm)
        XCTAssertEqual(HousePulseEngine.evaluate(hasFreeSolarSurplus: true), .surplus)
        XCTAssertEqual(HousePulseEngine.evaluate(isSomeoneArrivingSoon: true, hasFreeSolarSurplus: true), .arriving)
        XCTAssertEqual(HousePulseEngine.evaluate(hasOpenEntry: true, isSomeoneArrivingSoon: true), .openEntry)
        XCTAssertEqual(HousePulseEngine.evaluate(hasUrgentAlert: true, hasOpenEntry: true), .alert)
        XCTAssertEqual(HousePulseState.openEntry.rawValue, 3)
        XCTAssertEqual(HousePulseState.alert.hexRGB, 0xF25F58)
    }
}

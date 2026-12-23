import XCTest
@testable import HouseCore

final class HouseConsoleTests: XCTestCase {
    func testAppConfigDefaults() {
        let cfg = AppConfig()
        XCTAssertEqual(cfg.authMode, AppConfig.authToken)
        XCTAssertFalse(cfg.setupComplete)
        XCTAssertFalse(cfg.hasHaUrl)
    }
}

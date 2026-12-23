import XCTest
@testable import HouseCore

final class CompressedTests: XCTestCase {
    private func parseObj(_ s: String) throws -> JSONObject {
        try XCTUnwrap(try JSONValue.parse(s).objectValue)
    }

    func testAddsChangesAndRemoves() throws {
        var m = Compressed.apply(
            current: [:],
            event: try parseObj(#"{"a":{"light.k":{"s":"off","a":{"friendly_name":"Kitchen","brightness":null},"lc":1.5},"light.x":{"s":"on","a":{}}}}"#)
        )
        XCTAssertEqual(m["light.k"]?.state, "off")
        XCTAssertEqual(m["light.k"]?.name, "Kitchen")

        m = Compressed.apply(
            current: m,
            event: try parseObj(#"{"c":{"light.k":{"+":{"s":"on","a":{"brightness":128},"lc":2.0}}}}"#)
        )
        XCTAssertEqual(m["light.k"]?.state, "on")
        XCTAssertEqual(m["light.k"]?.int("brightness"), 128)
        XCTAssertEqual(m["light.k"]?.lastChanged ?? 0, 2.0, accuracy: 0.0001)

        m = Compressed.apply(
            current: m,
            event: try parseObj(#"{"c":{"light.k":{"-":{"a":["brightness"]}}}}"#)
        )
        XCTAssertNil(m["light.k"]?.int("brightness"))
        XCTAssertEqual(m["light.k"]?.name, "Kitchen")

        m = Compressed.apply(
            current: m,
            event: try parseObj(#"{"r":["light.x"]}"#)
        )
        XCTAssertNil(m["light.x"])
    }

    func testChangeToUnknownEntityIsIgnored() throws {
        let m = Compressed.apply(
            current: [:],
            event: try parseObj(#"{"c":{"light.nope":{"+":{"s":"on"}}}}"#)
        )
        XCTAssertTrue(m.isEmpty)
    }
}

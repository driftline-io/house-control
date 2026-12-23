import XCTest
@testable import HouseCore

final class LightsModelTests: XCTestCase {

    private func makeLight(
        id: String,
        state: String = "on",
        brightness: Int? = nil,
        kelvin: Int? = nil,
        minK: Int? = 2200,
        maxK: Int? = 6500,
        modes: [String] = ["color_temp"],
        lastChanged: Double = 0.0
    ) -> Entity {
        var attrs: JSONObject = [
            "friendly_name": .string(id),
            "supported_color_modes": .array(modes.map { .string($0) }),
        ]
        if let brightness { attrs["brightness"] = .int(Int64(brightness)) }
        if let kelvin { attrs["color_temp_kelvin"] = .int(Int64(kelvin)) }
        if let minK { attrs["min_color_temp_kelvin"] = .int(Int64(minK)) }
        if let maxK { attrs["max_color_temp_kelvin"] = .int(Int64(maxK)) }
        return Entity(id: id, state: state, attrs: attrs, lastChanged: lastChanged)
    }

    func testAverageBrightnessAndSinceFormatting() {
        let tz = TimeZone(identifier: "Australia/Sydney")!
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = tz
        let now = cal.date(from: DateComponents(year: 2026, month: 12, day: 16, hour: 19, minute: 30))!
        let at1812 = cal.date(from: DateComponents(year: 2026, month: 12, day: 16, hour: 18, minute: 12))!.timeIntervalSince1970

        let l1 = makeLight(id: "light.a", brightness: 128, lastChanged: at1812)
        let l2 = makeLight(id: "light.b", brightness: 255, lastChanged: at1812)
        let l3 = makeLight(id: "light.c", state: "off", brightness: 0)

        XCTAssertEqual(DomainHelpers.lightAverageBrightnessPct([l1, l2, l3]), 75)
        XCTAssertEqual(DomainHelpers.formatLightSince([l1, l2, l3], now: now, timeZone: tz), "since 18:12")
        XCTAssertNil(DomainHelpers.formatLightSince([l3], now: now, timeZone: tz))
    }

    func testPresetMatchingAndCapabilitySafePayloads() {
        let evening = makeLight(id: "light.living", brightness: 115, kelvin: 2500)
        XCTAssertEqual(DomainHelpers.matchLightScenePreset([evening]), "evening")

        let restrictedK = makeLight(id: "light.k", minK: 2700, maxK: 5000, modes: ["color_temp"])
        let movie = DomainHelpers.lightScenePresets.first(where: { $0.id == "movie" })!
        let payload = DomainHelpers.lightPresetPayload(for: restrictedK, preset: movie)
        XCTAssertEqual(payload?["brightness_pct"]?.intValue, 20)
        XCTAssertEqual(payload?["color_temp_kelvin"]?.intValue, 2700)

        let relay = makeLight(id: "light.relay", state: "off", modes: ["onoff"])
        XCTAssertNil(DomainHelpers.lightPresetPayload(for: relay, preset: movie))
    }
}

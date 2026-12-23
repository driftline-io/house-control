import XCTest
@testable import HouseCore

final class TabSortTests: XCTestCase {
    private func entity(_ id: String, _ name: String, state: String = "off", lastChanged: Double = 0.0) -> Entity {
        Entity(id: id, state: state, attrs: ["friendly_name": .string(name)], lastChanged: lastChanged)
    }

    func testPrefDefaultsToRecentAndRoundTrips() {
        XCTAssertEqual(TabSortMode.fromPref(nil), .recent)
        XCTAssertEqual(TabSortMode.fromPref("unknown"), .recent)
        XCTAssertEqual(TabSortMode.fromPref("recent"), .recent)
        XCTAssertEqual(TabSortMode.fromPref("alpha"), .alpha)
        XCTAssertEqual(TabSortMode.recent.next(), .alpha)
        XCTAssertEqual(TabSortMode.alpha.next(), .recent)
    }

    func testRecentSortOrdersByNewestFirstWithAlphaTieBreak() {
        let items = [
            entity("cover.z", "Zebra Blind", lastChanged: 100.0),
            entity("cover.b", "Bedroom Blind", lastChanged: 500.0),
            entity("cover.a", "Attic Blind", lastChanged: 100.0),
            entity("cover.m", "Master Blind", lastChanged: 900.0),
        ]
        let sorted = TabSort.sortByMode(items, mode: .recent, nameOf: \.name) {
            TabSort.effectiveLastUsedSec(entity: $0, localTouches: [:])
        }
        XCTAssertEqual(sorted.map(\.id), ["cover.m", "cover.b", "cover.a", "cover.z"])
    }

    func testAlphaSortOrdersCaseInsensitivelyIgnoringRecency() {
        let items = [
            entity("climate.z", "Study AC", lastChanged: 9000.0),
            entity("climate.a", "attic AC", lastChanged: 10.0),
            entity("climate.m", "Master AC", lastChanged: 5000.0),
        ]
        let sorted = TabSort.sortByMode(items, mode: .alpha, nameOf: \.name) {
            TabSort.effectiveLastUsedSec(entity: $0, localTouches: [:])
        }
        XCTAssertEqual(sorted.map(\.id), ["climate.a", "climate.m", "climate.z"])
    }

    func testLocalTouchPromotesEntityOverOlderHaLastChanged() {
        let a = entity("climate.living", "Living Room", lastChanged: 1000.0)
        let b = entity("climate.study", "Study", lastChanged: 500.0)
        let touches = ["climate.study": 2000.0]

        let sorted = TabSort.sortByMode([a, b], mode: .recent, nameOf: \.name) {
            TabSort.effectiveLastUsedSec(entity: $0, localTouches: touches)
        }
        XCTAssertEqual(sorted.map(\.id), ["climate.study", "climate.living"])
    }

    func testGroupRecencyIgnoresIdlePowerJitterButIncludesActivePower() {
        let idle: [String: Entity] = [
            "switch.washer": entity("switch.washer", "Washer", state: "off", lastChanged: 100.0),
            "sensor.washer_power": entity("sensor.washer_power", "Washer Power", state: "0.4", lastChanged: 9999.0),
        ]
        XCTAssertEqual(
            TabSort.effectiveGroupLastUsedSec(entityIds: ["switch.washer"], entities: idle, localTouches: [:], activePowerIds: ["sensor.washer_power"]),
            100.0,
            accuracy: 0.001
        )

        let active: [String: Entity] = [
            "switch.washer": entity("switch.washer", "Washer", state: "on", lastChanged: 100.0),
            "sensor.washer_power": entity("sensor.washer_power", "Washer Power", state: "420.0", lastChanged: 9999.0),
        ]
        XCTAssertEqual(
            TabSort.effectiveGroupLastUsedSec(entityIds: ["switch.washer"], entities: active, localTouches: [:], activePowerIds: ["sensor.washer_power"]),
            9999.0,
            accuracy: 0.001
        )
    }

    func testHistoryIgnoresUnavailableReconnectBurstsAndPutsRealMostRecentFirst() {
        func pt(_ state: String, _ lu: Double, attrs: JSONObject = [:]) -> JSONObject {
            var o: JSONObject = ["s": .string(state), "lu": .double(lu)]
            if !attrs.isEmpty { o["a"] = .object(attrs) }
            return o
        }

        let history: [String: [JSONObject]] = [
            "cover.office": [
                pt("closed", 1000.0),
                pt("unavailable", 9000.228),
                pt("closed", 9000.278),
            ],
            "cover.living": [
                pt("closed", 1000.0),
                pt("opening", 4980.0),
                pt("open", 5000.0),
                pt("closed", 9000.220),
                pt("unavailable", 9000.221),
                pt("open", 9000.269),
            ],
            "cover.bedroom": [
                pt("closed", 1000.0),
                pt("open", 3000.0),
                pt("unavailable", 9000.223),
                pt("open", 9000.273),
            ],
        ]
        let ids = ["cover.office", "cover.living", "cover.bedroom"]
        let realTimes = TabSort.extractRealLastUsedFromHistory(queriedIds: ids, history: history)
        XCTAssertEqual(realTimes["cover.office"] ?? -1, 0.0, accuracy: 0.001)
        XCTAssertEqual(realTimes["cover.living"] ?? -1, 5000.0, accuracy: 0.001)
        XCTAssertEqual(realTimes["cover.bedroom"] ?? -1, 3000.0, accuracy: 0.001)

        let covers = [
            entity("cover.office", "Office Blinds", state: "closed", lastChanged: 9000.278),
            entity("cover.bedroom", "Bedroom Blinds", state: "open", lastChanged: 9000.273),
            entity("cover.living", "Living Room Blinds", state: "open", lastChanged: 9000.269),
        ]
        let sorted = TabSort.sortByMode(covers, mode: .recent, nameOf: \.name) {
            TabSort.effectiveLastUsedSec(entity: $0, localTouches: [:], historyTimes: realTimes)
        }
        XCTAssertEqual(sorted.map(\.id), ["cover.living", "cover.bedroom", "cover.office"])
    }

    func testHistoryDetectsClimateTargetTempChangeEvenWhenStateStaysSame() {
        let history: [String: [JSONObject]] = [
            "climate.living": [
                ["s": "cool", "lu": 1000.0, "a": ["temperature": 22.0]],
                ["s": "cool", "lu": 4500.0, "a": ["temperature": 20.5]],
            ],
        ]
        let realTimes = TabSort.extractRealLastUsedFromHistory(queriedIds: ["climate.living"], history: history)
        XCTAssertEqual(realTimes["climate.living"] ?? -1, 4500.0, accuracy: 0.001)
    }

    func testAreaSummariesAndLightRoomsGrouping() {
        let areas = [
            Area(id: "living", name: "Living Room", floor: "Ground", floorLevel: 0),
            Area(id: "master", name: "Master Bedroom", floor: "First", floorLevel: 1),
        ]
        let entities: [String: Entity] = [
            "light.living_1": entity("light.living_1", "Living Lamp", state: "on"),
            "light.living_2": entity("light.living_2", "Living Strip", state: "off"),
            "cover.living_blind": Entity(id: "cover.living_blind", state: "open", attrs: ["current_position": 75, "friendly_name": "Living Blind"]),
            "climate.living_ac": Entity(id: "climate.living_ac", state: "cool", attrs: ["current_temperature": 22.4, "friendly_name": "Living AC"]),
            "light.master_1": entity("light.master_1", "Master Lamp", state: "off"),
        ]
        let areaOf = [
            "light.living_1": "living",
            "light.living_2": "living",
            "cover.living_blind": "living",
            "climate.living_ac": "living",
            "light.master_1": "master",
        ]
        let summaries = DomainHelpers.areaSummaries(config: AppConfig(), entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(summaries.count, 2)
        XCTAssertEqual(summaries[0].lightsOn, 1)
        XCTAssertEqual(summaries[0].lights, 2)
        XCTAssertEqual(summaries[0].coversOpen, 1)
        XCTAssertEqual(summaries[0].tempText, "22.4°")
        XCTAssertEqual(summaries[0].coverText, "Blind open")

        let rooms = DomainHelpers.lightRooms(entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(rooms.map(\.id), ["living", "master"])
        XCTAssertEqual(rooms[0].onCount, 1)
    }

    func testActiveApplianceCyclesAndWeatherHelpers() {
        var cfg = AppConfig()
        cfg.entities.washerSwitch = "switch.washer"
        cfg.entities.washerRemaining = "sensor.washer_remaining"
        cfg.entities.dryerPower = "sensor.dryer_power"
        cfg.entities.dishwasherState = "sensor.dw_state"
        cfg.entities.dishwasherPower = "sensor.dw_power"

        let entities: [String: Entity] = [
            "switch.washer": entity("switch.washer", "Washer", state: "on"),
            "sensor.washer_remaining": entity("sensor.washer_remaining", "Remaining", state: "75"),
            "sensor.dryer_power": entity("sensor.dryer_power", "Dryer Power", state: "420"),
            "sensor.dw_state": entity("sensor.dw_state", "DW", state: "idle"),
            "sensor.dw_power": entity("sensor.dw_power", "DW Power", state: "2"),
        ]
        let cycles = DomainHelpers.activeApplianceCycles(config: cfg, entities: entities)
        XCTAssertEqual(cycles.count, 2)
        XCTAssertEqual(cycles[0].name, "WASHER")
        XCTAssertEqual(cycles[0].status, "1h 15m")
        XCTAssertEqual(cycles[1].name, "DRYER")
        XCTAssertEqual(cycles[1].status, "420 W")

        XCTAssertEqual(DomainHelpers.weatherLabel("partlycloudy"), "Partly Cloudy")
        XCTAssertEqual(DomainHelpers.weatherSymbol("rainy"), "cloud.rain.fill")
    }
}

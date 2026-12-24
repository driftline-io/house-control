import XCTest
@testable import HouseCore

final class MagicalHomeEnginesTests: XCTestCase {

    private func makeEntity(
        id: String,
        state: String,
        name: String? = nil,
        attrs: JSONObject = [:]
    ) -> Entity {
        var all = attrs
        all["friendly_name"] = .string(name ?? id)
        return Entity(id: id, state: state, attrs: all)
    }

    func testOverviewLayoutNormalizationAndVisibility() {
        let reordered = OverviewCardId.normalizedOrder([OverviewCardId.lifeModes.rawValue, OverviewCardId.fridgeBoard.rawValue])
        XCTAssertEqual(reordered.first, .lifeModes)
        XCTAssertEqual(reordered[1], .fridgeBoard)
        XCTAssertEqual(reordered.count, OverviewCardId.allCases.count)

        let visible = OverviewCardId.visibleOrder(order: reordered, hidden: [.lifeModes])
        XCTAssertFalse(visible.contains(.lifeModes))
        XCTAssertEqual(visible.first, .fridgeBoard)
    }

    func testPredictiveEngineMorningCoffeeAndCooldown() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let morning = cal.date(from: DateComponents(year: 2026, month: 6, day: 15, hour: 7, minute: 30))!
        let cfg = AppConfig(entities: EntityConfig(coffeeSwitch: "switch.espresso"))
        let entities: [String: Entity] = [
            "switch.espresso": makeEntity(id: "switch.espresso", state: "off", name: "Espresso"),
            "sun.sun": makeEntity(id: "sun.sun", state: "above_horizon", attrs: ["elevation": .double(10.0)]),
        ]

        let actions = PredictiveActionEngine.evaluate(
            config: cfg,
            entities: entities,
            areas: [],
            areaOf: [:],
            now: morning,
            calendar: cal
        )
        XCTAssertTrue(actions.contains(where: { $0.id == "morning_coffee" }))

        let nowMs = Int64(morning.timeIntervalSince1970 * 1000)
        let suppressed = PredictiveActionEngine.evaluate(
            config: cfg,
            entities: entities,
            areas: [],
            areaOf: [:],
            learning: ["morning_coffee": .init(dismissCount: 1, lastDismissMs: nowMs - 600_000)],
            now: morning,
            calendar: cal
        )
        XCTAssertFalse(suppressed.contains(where: { $0.id == "morning_coffee" }))
    }

    func testLifeEventModesNapAndStormSurvival() {
        let areas = [Area(id: "nursery", name: "Nursery", floor: "Upstairs")]
        let entities: [String: Entity] = [
            "light.nursery": makeEntity(id: "light.nursery", state: "on", attrs: ["brightness": .int(200)]),
            "cover.nursery": makeEntity(id: "cover.nursery", state: "open", attrs: ["current_position": .int(90)]),
            "sensor.bat_soc": makeEntity(id: "sensor.bat_soc", state: "50", attrs: ["unit_of_measurement": .string("%")]),
            "sensor.bat_cap": makeEntity(id: "sensor.bat_cap", state: "20", attrs: ["unit_of_measurement": .string("kWh")]),
            "sensor.load": makeEntity(id: "sensor.load", state: "4000", attrs: ["unit_of_measurement": .string("W")]),
            "binary_sensor.grid_status": makeEntity(id: "binary_sensor.grid_status", state: "off"),
            "switch.ev_charger": makeEntity(id: "switch.ev_charger", state: "on", name: "EV Charger"),
        ]
        let areaOf = ["light.nursery": "nursery", "cover.nursery": "nursery"]
        let cfg = AppConfig(entities: EntityConfig(loadPower: "sensor.load", batterySoc: "sensor.bat_soc", batteryCapacity: "sensor.bat_cap"))

        let plan = LifeEventModesEngine.buildActivationPlan(
            kind: LifeEventModesEngine.kindNap,
            config: cfg,
            entities: entities,
            areas: areas,
            areaOf: areaOf,
            areaId: "nursery",
            durationMinutes: 60,
            nowMs: 1_000_000
        )
        XCTAssertEqual(plan.mode.areaId, "nursery")
        XCTAssertEqual(plan.applyCalls.count, 2)
        XCTAssertEqual(LifeEventModesEngine.buildRestoreCalls(mode: plan.mode).count, 2)

        let storm = LifeEventModesEngine.evaluateStormSurvival(config: cfg, entities: entities, nowMs: 1_000_000)
        XCTAssertTrue(storm.gridOutageDetected)
        XCTAssertEqual(storm.survivalHours ?? 0, 2.5, accuracy: 0.05)
        XCTAssertFalse(storm.loadShedCandidates.isEmpty)
    }

    func testMoodPainterAndCompoundConcierge() {
        let rgba: [UInt8] = Array(repeating: [255, 140, 60, 255], count: 16).flatMap { $0 }
        let palette = MoodPainterEngine.extractPaletteFromRgbaBytes(rgba, name: "Warm Photo")
        XCTAssertGreaterThan(palette.primaryRgb.r, 200)

        let rgbLight = makeEntity(id: "light.rgb", state: "on", attrs: ["supported_color_modes": .array([.string("rgb")])])
        let ctLight = makeEntity(id: "light.ct", state: "on", attrs: ["supported_color_modes": .array([.string("color_temp")])])
        let calls = MoodPainterEngine.buildRoomPaintCalls(palette: palette, lights: [rgbLight, ctLight])
        XCTAssertEqual(calls.count, 2)
        XCTAssertNotNil(calls.first(where: { $0.entityId == "light.rgb" })?.data["rgb_color"])
        XCTAssertNil(calls.first(where: { $0.entityId == "light.rgb" })?.data["color_temp_kelvin"])
        XCTAssertNotNil(calls.first(where: { $0.entityId == "light.ct" })?.data["color_temp_kelvin"])

        let areas = [Area(id: "living", name: "Living Room", floor: "Ground")]
        let entities: [String: Entity] = [
            "climate.living": makeEntity(id: "climate.living", state: "off", name: "Living AC"),
            "todo.shopping": makeEntity(id: "todo.shopping", state: "2", name: "Shopping List"),
        ]
        let plan = CompoundConciergeEngine.parse(
            query: "warm living room for 30 min, add bread to shopping list, and set a 10 min timer",
            config: AppConfig(),
            entities: entities,
            areas: areas,
            areaOf: ["climate.living": "living"]
        )
        XCTAssertEqual(plan.steps.count, 3)
    }

    func testSpatialLensesAndAudioHandoff() {
        let areas = [
            Area(id: "kitchen", name: "Kitchen", floor: "Ground"),
            Area(id: "patio", name: "Patio", floor: "Ground"),
        ]
        let entities: [String: Entity] = [
            "sensor.kettle_w": makeEntity(id: "sensor.kettle_w", state: "1500", name: "Kettle", attrs: ["device_class": .string("power"), "unit_of_measurement": .string("W")]),
            "media_player.kitchen": makeEntity(id: "media_player.kitchen", state: "playing", name: "Kitchen", attrs: ["group_members": .array([])]),
            "media_player.patio": makeEntity(id: "media_player.patio", state: "idle", name: "Patio", attrs: ["group_members": .array([])]),
        ]
        let areaOf = ["sensor.kettle_w": "kitchen", "media_player.kitchen": "kitchen", "media_player.patio": "patio"]

        let power = SpatialLensEngine.evaluateAreas(lens: .power, config: AppConfig(), entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(power["kitchen"]?.watts ?? 0, 1500.0, accuracy: 0.1)

        let audio = SpatialLensEngine.evaluateAreas(lens: .audio, config: AppConfig(), entities: entities, areas: areas, areaOf: areaOf)
        XCTAssertEqual(audio["patio"]?.canReceiveAudioHandoff, true)

        let handoff = ChoreographyEngine.buildAudioHandoff(source: entities["media_player.kitchen"]!, target: entities["media_player.patio"]!)
        XCTAssertEqual(handoff?.calls.count, 2)
    }

    func testNewEntityConfigFieldsRoundTripJson() throws {
        var ec = EntityConfig()
        ec.lifeEventModes.activeModes = [ActiveLifeEventMode(id: "nap_1", kind: "nap", label: "Nap", areaId: "nursery")]
        ec.choreography.movieDimEnabled = true
        ec.fridgeBoard.meals = [MealPlanEntry(dayOfWeek: 2, title: "Curry")]
        ec.whisperNightMode = false
        let data = try JSONEncoder().encode(ec)
        let decoded = try JSONDecoder().decode(EntityConfig.self, from: data)
        XCTAssertEqual(decoded.lifeEventModes.activeModes.first?.id, "nap_1")
        XCTAssertTrue(decoded.choreography.movieDimEnabled)
        XCTAssertEqual(decoded.fridgeBoard.meals.first?.title, "Curry")
        XCTAssertFalse(decoded.whisperNightMode)
    }

    func testVacationModeSuppressesDayPlanAndPredictiveSuggestions() {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(secondsFromGMT: 0)!
        let morning = cal.date(from: DateComponents(year: 2026, month: 6, day: 15, hour: 7, minute: 30))!
        let cfg = AppConfig(entities: EntityConfig(coffeeSwitch: "switch.espresso"))
        let entities: [String: Entity] = [
            "input_boolean.vacation_mode": makeEntity(id: "input_boolean.vacation_mode", state: "on", name: "Vacation Mode"),
            "switch.espresso": makeEntity(id: "switch.espresso", state: "off", name: "Espresso"),
            "climate.living": makeEntity(id: "climate.living", state: "off", name: "Living AC"),
        ]
        XCTAssertTrue(EntityResolver.isVacationActive(config: cfg, entities: entities))
        XCTAssertNil(DayPlanner.build(now: morning, calendar: cal, entities: entities, config: cfg, todayMaxTemp: 32.0))
        XCTAssertTrue(PredictiveActionEngine.evaluate(config: cfg, entities: entities, areas: [], areaOf: [:], now: morning, calendar: cal).isEmpty)
    }
}

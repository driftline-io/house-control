import Foundation
import XCTest
@testable import HouseCore

final class UiAndDoorbellStressTests: XCTestCase {
    private let long120 = "Super Extraordinarily Long Residential Smart Home Label That Exceeds Narrow Mobile And Tablet Viewport Widths Completely 12345"

    // MARK: - Empty / Nil / Long-Text Stress Tests

    func testDomainHelpersHandleEmptyUnavailableAndLongInputs() {
        XCTAssertEqual(DomainHelpers.weatherLabel(""), "—")
        XCTAssertEqual(DomainHelpers.weatherLabel("unknown"), "—")
        XCTAssertEqual(DomainHelpers.weatherLabel("unavailable"), "—")
        XCTAssertEqual(DomainHelpers.weatherLabel("partlycloudy"), "Partly Cloudy")

        XCTAssertEqual(DomainHelpers.lightAverageBrightnessPct([]), 0)
        XCTAssertNil(DomainHelpers.formatLightSince([]))
        XCTAssertNil(DomainHelpers.matchLightScenePreset([]))

        let unavail = Entity(id: "light.offline", state: "unavailable", attrs: ["friendly_name": .string(long120)])
        XCTAssertEqual(unavail.name, long120)
        XCTAssertEqual(DomainHelpers.lightAverageBrightnessPct([unavail]), 0)

        let nullAttr = Entity(id: "light.null_test", state: "on", attrs: ["friendly_name": .null, "effect": .null])
        XCTAssertNotEqual(nullAttr.name.lowercased(), "null")
        XCTAssertNil(nullAttr.str("friendly_name"))
        XCTAssertNil(nullAttr.str("effect"))
    }

    func testEnergyWeatherAndCalendarHelpersHandleEmptyAndMalformedData() {
        let emptySnap = EnergySnapshot.from(config: AppConfig(), entities: [:])
        XCTAssertNil(emptySnap.solarKw)
        XCTAssertNil(emptySnap.loadKw)
        XCTAssertNil(emptySnap.batteryKw)
        XCTAssertNil(emptySnap.soc)

        XCTAssertNil(WeatherMath.dewPoint(tempC: 20.0, humidityPct: 0.0))
        XCTAssertEqual(WeatherMath.parseHourly([]).count, 0)
        let emptyRain = WeatherMath.rainBrief(hourly: [], rainingNow: false)
        XCTAssertFalse(emptyRain.headline.isEmpty)
        XCTAssertTrue(emptyRain.levels.isEmpty)

        XCTAssertTrue(CalendarHelpers.discoveredCalendars(entities: [:]).isEmpty)
        let cal = CalendarInfo(id: "calendar.long", label: long120, colorIndex: 0)
        XCTAssertTrue(CalendarHelpers.parseEvents(calendar: cal, json: .null).isEmpty)
        XCTAssertTrue(CalendarHelpers.parseEvents(calendar: cal, json: .array([.null, .object([:])])).isEmpty)

        let validLong = CalendarHelpers.parseEvents(
            calendar: cal,
            json: .array([
                .object([
                    "summary": .string(long120),
                    "location": .string(long120),
                    "start": .object(["dateTime": .string("2026-12-18T09:00:00Z")]),
                    "end": .object(["dateTime": .string("2026-12-18T10:00:00Z")]),
                ]),
            ])
        )
        XCTAssertEqual(validLong.count, 1)
        XCTAssertEqual(validLong[0].summary, long120)
        XCTAssertEqual(validLong[0].location, long120)
    }

    // MARK: - Doorbell Ring Trigger, Popup Gating & Settings Persistence

    func testDoorbellTriggerCandidatesPrioritizeEventsAndExcludeNoise() {
        let entities: [String: Entity] = [
            "binary_sensor.front_doorbell_motion": Entity(id: "binary_sensor.front_doorbell_motion", state: "on", attrs: ["friendly_name": "Front Doorbell Motion"]),
            "binary_sensor.front_doorbell_person": Entity(id: "binary_sensor.front_doorbell_person", state: "on", attrs: ["friendly_name": "Front Doorbell Person"]),
            "binary_sensor.front_doorbell_battery": Entity(id: "binary_sensor.front_doorbell_battery", state: "off", attrs: ["friendly_name": "Front Doorbell Battery"]),
            "binary_sensor.front_doorbell_visitor": Entity(id: "binary_sensor.front_doorbell_visitor", state: "off", attrs: ["friendly_name": "Front Doorbell Visitor"]),
            "event.front_doorbell_chime": Entity(id: "event.front_doorbell_chime", state: "2026-12-17T03:00:00Z", attrs: ["friendly_name": "Front Doorbell Chime"]),
            "binary_sensor.entry_bell": Entity(id: "binary_sensor.entry_bell", state: "off", attrs: ["friendly_name": "Entry Bell", "device_class": "doorbell"]),
        ]

        let candidates = EntityResolver.doorbellTriggerCandidates(entities: entities)
        XCTAssertEqual(
            candidates.map(\.id),
            ["event.front_doorbell_chime", "binary_sensor.entry_bell", "binary_sensor.front_doorbell_visitor"]
        )
    }

    func testDoorbellChimeStateSupportsExplicitAndAutoEventOrBinarySensor() {
        let chimeEvent = Entity(id: "event.front_doorbell_chime", state: "2026-12-17T03:00:00Z", lastChanged: 100.0)
        let binOff = Entity(id: "binary_sensor.front_doorbell_visitor", state: "off", attrs: ["friendly_name": "Front Doorbell Visitor"], lastChanged: 101.0)
        let binOn = Entity(id: "binary_sensor.front_doorbell_visitor", state: "on", attrs: ["friendly_name": "Front Doorbell Visitor"], lastChanged: 102.0)

        let autoEv = EntityResolver.doorbellChimeState(
            config: AppConfig(),
            entities: [chimeEvent.id: chimeEvent, binOn.id: binOn]
        )
        XCTAssertEqual(autoEv, "event.front_doorbell_chime|2026-12-17T03:00:00Z|100.0")

        XCTAssertNil(EntityResolver.doorbellChimeState(config: AppConfig(), entities: [binOff.id: binOff]))
        XCTAssertEqual(
            EntityResolver.doorbellChimeState(config: AppConfig(), entities: [binOn.id: binOn]),
            "binary_sensor.front_doorbell_visitor|on|102.0"
        )

        var explicitCfg = AppConfig()
        explicitCfg.entities.doorbellTrigger = "binary_sensor.front_doorbell_visitor"
        XCTAssertNil(EntityResolver.doorbellChimeState(config: explicitCfg, entities: [chimeEvent.id: chimeEvent, binOff.id: binOff]))
        XCTAssertEqual(
            EntityResolver.doorbellChimeState(config: explicitCfg, entities: [chimeEvent.id: chimeEvent, binOn.id: binOn]),
            "binary_sensor.front_doorbell_visitor|on|102.0"
        )

        let unavail = Entity(id: "event.front_doorbell_chime", state: "unavailable", lastChanged: 200.0)
        XCTAssertNil(EntityResolver.doorbellChimeState(config: AppConfig(), entities: [unavail.id: unavail]))
    }

    func testShouldShowDoorbellPopupRespectsSettingsDeviceAndRestrictions() {
        let defaults = AppConfig()
        XCTAssertTrue(EntityResolver.shouldShowDoorbellPopup(config: defaults, isTabletMode: true, hasDoorbellCamera: true, isRestricted: false))
        XCTAssertTrue(EntityResolver.shouldShowDoorbellPopup(config: defaults, isTabletMode: false, hasDoorbellCamera: true, isRestricted: false))
        XCTAssertFalse(EntityResolver.shouldShowDoorbellPopup(config: defaults, isTabletMode: true, hasDoorbellCamera: false, isRestricted: false))
        XCTAssertFalse(EntityResolver.shouldShowDoorbellPopup(config: defaults, isTabletMode: true, hasDoorbellCamera: true, isRestricted: true))

        var tabletOnly = AppConfig()
        tabletOnly.entities.doorbellPopupOnPhones = false
        XCTAssertTrue(EntityResolver.shouldShowDoorbellPopup(config: tabletOnly, isTabletMode: true, hasDoorbellCamera: true, isRestricted: false))
        XCTAssertFalse(EntityResolver.shouldShowDoorbellPopup(config: tabletOnly, isTabletMode: false, hasDoorbellCamera: true, isRestricted: false))

        var disabled = AppConfig()
        disabled.entities.doorbellPopupEnabled = false
        XCTAssertFalse(EntityResolver.shouldShowDoorbellPopup(config: disabled, isTabletMode: true, hasDoorbellCamera: true, isRestricted: false))
        XCTAssertFalse(EntityResolver.shouldShowDoorbellPopup(config: disabled, isTabletMode: false, hasDoorbellCamera: true, isRestricted: false))
    }

    func testDoorbellEntityConfigBackwardCompatibleAndRoundTrips() throws {
        let legacyData = Data(#"{"doorbellCamera":"camera.front_doorbell"}"#.utf8)
        let legacy = try JSONDecoder().decode(EntityConfig.self, from: legacyData)
        XCTAssertEqual(legacy.doorbellCamera, "camera.front_doorbell")
        XCTAssertEqual(legacy.doorbellTrigger, "")
        XCTAssertTrue(legacy.doorbellPopupEnabled)
        XCTAssertTrue(legacy.doorbellPopupOnPhones)
        XCTAssertTrue(legacy.doorbellAutoUnmuteOnAnswer)
        XCTAssertTrue(legacy.doorbellTwoWayTalk)
        XCTAssertTrue(legacy.doorbellRingSound)
        XCTAssertEqual(legacy.doorbellAutoDismissSec, 60)

        var custom = EntityConfig()
        custom.doorbellCamera = "camera.entry_pro"
        custom.doorbellTrigger = "binary_sensor.entry_ring"
        custom.doorbellPopupEnabled = true
        custom.doorbellPopupOnPhones = false
        custom.doorbellAutoUnmuteOnAnswer = false
        custom.doorbellTwoWayTalk = true
        custom.doorbellRingSound = false
        custom.doorbellAutoDismissSec = 120

        let encoded = try JSONEncoder().encode(custom)
        let decoded = try JSONDecoder().decode(EntityConfig.self, from: encoded)
        XCTAssertEqual(decoded, custom)
    }

    // MARK: - AC Auto-Off Timer Discovery & Live Countdown

    func testClimateAutoOffTimerDiscoveryAndCountdownFormatting() {
        let nowMs: Int64 = 1_797_472_800_000 // 2026-12-17T02:00:00Z
        let livingAc = Entity(id: "climate.living_room_ac", state: "cool", attrs: ["friendly_name": "Living Room AC"])
        let livingTimer = Entity(
            id: "timer.living_room_ac_auto_off",
            state: "active",
            attrs: ["finishes_at": "2026-12-17T02:42:15Z", "remaining": "0:42:15"]
        )
        let officeAc = Entity(id: "climate.office_ac", state: "cool", attrs: ["friendly_name": "Office AC"])
        let officeTimer = Entity(
            id: "timer.office_auto_off",
            state: "paused",
            attrs: ["remaining": "0:25:00"]
        )
        let idleTimer = Entity(id: "timer.guest_ac_auto_off", state: "idle")
        let guestAc = Entity(id: "climate.guest_ac", state: "off")

        let entities = [
            livingAc.id: livingAc,
            livingTimer.id: livingTimer,
            officeAc.id: officeAc,
            officeTimer.id: officeTimer,
            guestAc.id: guestAc,
            idleTimer.id: idleTimer,
        ]

        let livingInfo = ClimateIntelligence.autoOffTimerInfo(climateId: livingAc.id, entities: entities, nowMs: nowMs)
        XCTAssertNotNil(livingInfo)
        XCTAssertEqual(livingInfo?.timerId, "timer.living_room_ac_auto_off")
        XCTAssertEqual(livingInfo?.remainingSec, 42 * 60 + 15)
        XCTAssertEqual(livingInfo?.paused, false)
        XCTAssertEqual(ClimateIntelligence.formatAutoOffRemaining(livingInfo?.remainingSec ?? 0), "42m 15s")

        let officeInfo = ClimateIntelligence.autoOffTimerInfo(climateId: officeAc.id, entities: entities, nowMs: nowMs)
        XCTAssertNotNil(officeInfo)
        XCTAssertEqual(officeInfo?.paused, true)
        XCTAssertEqual(officeInfo?.remainingSec, 25 * 60)

        XCTAssertNil(ClimateIntelligence.autoOffTimerInfo(climateId: guestAc.id, entities: entities, nowMs: nowMs))
        XCTAssertEqual(ClimateIntelligence.formatAutoOffRemaining(4440), "1h 14m")
        XCTAssertEqual(ClimateIntelligence.formatAutoOffRemaining(38), "38s")
        XCTAssertNil(ClimateIntelligence.parseDurationSec("none"))
    }
}

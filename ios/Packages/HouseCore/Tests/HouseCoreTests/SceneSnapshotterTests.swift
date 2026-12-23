import XCTest
@testable import HouseCore

final class SceneSnapshotterTests: XCTestCase {
    private func ent(_ id: String, _ state: String, attrs: JSONObject = [:]) -> Entity {
        Entity(id: id, state: state, attrs: attrs, lastChanged: 1000.0)
    }

    func testCapturesAndRestoresColorTempLightWithoutRgbConflict() {
        let light = ent("light.living_ceiling", "on", attrs: [
            "brightness": 180,
            "color_mode": "color_temp",
            "color_temp_kelvin": 2700,
            "rgb_color": [255, 200, 140],
            "effect": "none",
        ])
        let snap = SceneSnapshotter.capture(light)
        XCTAssertNotNil(snap)
        XCTAssertEqual(snap?.state, "on")
        XCTAssertEqual(snap?.brightness, 180)
        XCTAssertEqual(snap?.colorTempKelvin, 2700)
        XCTAssertNil(snap?.effect)

        let calls = SceneSnapshotter.buildRestoreCalls([snap!])
        XCTAssertEqual(calls.count, 1)
        let c = calls[0]
        XCTAssertEqual(c.domain, "light")
        XCTAssertEqual(c.service, "turn_on")
        XCTAssertEqual(c.entityId, "light.living_ceiling")
        XCTAssertEqual(c.data["brightness"], .int(180))
        XCTAssertEqual(c.data["color_temp_kelvin"], .int(2700))
        XCTAssertNil(c.data["rgb_color"])
    }

    func testCapturesAndRestoresRgbEffectLightWithoutKelvinConflict() {
        let strip = ent("light.media_strip", "on", attrs: [
            "brightness": 255,
            "color_mode": "rgb",
            "color_temp_kelvin": 4000,
            "rgb_color": [255, 64, 12],
            "effect": "Aurora",
        ])
        let snap = SceneSnapshotter.capture(strip)!
        let calls = SceneSnapshotter.buildRestoreCalls([snap])
        XCTAssertEqual(calls.count, 1)
        XCTAssertNotNil(calls[0].data["rgb_color"])
        XCTAssertNil(calls[0].data["color_temp_kelvin"])
        XCTAssertEqual(calls[0].data["effect"], .string("Aurora"))
        XCTAssertEqual(SceneSnapshotter.describeState(snap), "100% · Color · Aurora")
    }

    func testConvertsLegacyMiredsToKelvinAndRestoresOffLights() {
        let warm = ent("light.lamp", "on", attrs: [
            "brightness": 128,
            "color_mode": "color_temp",
            "color_temp": 370,
        ])
        let offLight = ent("light.hallway", "off")
        let snaps = SceneSnapshotter.captureAll([warm, offLight])
        XCTAssertEqual(snaps.count, 2)
        XCTAssertEqual(snaps[0].colorTempKelvin, 2703)
        XCTAssertEqual(snaps[1].state, "off")

        let calls = SceneSnapshotter.buildRestoreCalls(snaps)
        XCTAssertEqual(calls[0].service, "turn_on")
        XCTAssertEqual(calls[0].data["color_temp_kelvin"], .int(2703))
        XCTAssertEqual(calls[1].service, "turn_off")
        XCTAssertEqual(calls[1].entityId, "light.hallway")
    }

    func testCapturesAndRestoresCoverClimateAndSwitch() {
        let blind = ent("cover.living_blind", "open", attrs: ["current_position": 35])
        let garage = ent("cover.garage_door", "closed")
        let fan = ent("fan.bedroom_fan", "on")
        let ac = ent("climate.living_ac", "cool", attrs: ["temperature": 22.5])

        let calls = SceneSnapshotter.buildRestoreCalls(SceneSnapshotter.captureAll([blind, garage, fan, ac]))
        XCTAssertEqual(calls.count, 5)
        XCTAssertEqual(calls[0].service, "set_cover_position")
        XCTAssertEqual(calls[0].data["position"], .int(35))
        XCTAssertEqual(calls[1].service, "close_cover")
        XCTAssertEqual(calls[2].service, "turn_on")
        XCTAssertEqual(calls[3].service, "set_hvac_mode")
        XCTAssertEqual(calls[3].data["hvac_mode"], .string("cool"))
        XCTAssertEqual(calls[4].service, "set_temperature")
        XCTAssertEqual(calls[4].data["temperature"], .double(22.5))
    }

    func testResolvesIntercomSpeakersAheadOfTvsAndAutoDetectsPorchLight() {
        let entities: [String: Entity] = [
            "media_player.living_tv": ent("media_player.living_tv", "idle", attrs: ["device_class": "tv", "friendly_name": "Living TV"]),
            "media_player.kitchen_speaker": ent("media_player.kitchen_speaker", "idle", attrs: ["device_class": "speaker", "friendly_name": "Kitchen Speaker"]),
            "light.front_porch": ent("light.front_porch", "off", attrs: ["friendly_name": "Front Porch"]),
            "light.bedroom": ent("light.bedroom", "on", attrs: ["friendly_name": "Bedroom"]),
        ]
        let cfg = AppConfig()
        let speakers = EntityResolver.intercomSpeakers(config: cfg, entities: entities)
        XCTAssertEqual(speakers.map(\.id), ["media_player.kitchen_speaker", "media_player.living_tv"])
        XCTAssertEqual(EntityResolver.doorbellLight(config: cfg, entities: entities)?.id, "light.front_porch")
        XCTAssertEqual(EntityResolver.doorbellQuickReplies(config: cfg), SceneSnapshotter.defaultDoorbellReplies)
    }
}

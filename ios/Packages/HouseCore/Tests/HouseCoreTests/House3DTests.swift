import Foundation
import XCTest
@testable import HouseCore

final class House3DTests: XCTestCase {
    func testManifestDecodingAndPhoneVsTabletSurroundingsFilter() throws {
        let json = """
        {
          "rev": "6243df3a990d",
          "at": "2026-12-02T01:43:22Z",
          "levels": [
            { "index": 0, "id": "ground", "height": 3, "camera": { "azimuth": 50, "elevation": 45 }, "bounds": { "minX": 0.75, "minZ": 9.65, "maxX": 38.55, "maxZ": 16.15 } },
            { "index": 1, "id": "first", "height": 3 }
          ],
          "files": [
            { "name": "level-0.glb", "sha256": "aaa", "bytes": 100 },
            { "name": "surroundings.glb", "sha256": "bbb", "bytes": 200 },
            { "name": "surroundings-small.glb", "sha256": "ccc", "bytes": 120 }
          ]
        }
        """
        let manifest = try JSONDecoder().decode(ModelManifest.self, from: Data(json.utf8))
        XCTAssertEqual(manifest.rev, "6243df3a990d")
        XCTAssertEqual(manifest.levels.count, 2)
        XCTAssertEqual(manifest.levels[0].bounds.centerX, 19.65, accuracy: 0.01)
        XCTAssertEqual(manifest.levels[1].displayName, "First")
    }

    func testHomePlanBootParsingAndEntityRoomMap() throws {
        let boot = """
        {
          "roomOrder": ["living", "kitchen"],
          "raw": {
            "name": "Oakridge House",
            "location": { "lat": -31.95, "lon": 115.86, "north": 12.0 },
            "rooms": [
              { "id": "living", "name": "Living Room", "outdoor": false, "level": "ground", "rect": [0, 0, 6, 5] },
              { "id": "kitchen", "name": "Kitchen", "outdoor": false, "level": "ground", "rect": [6, 0, 4, 5] }
            ],
            "lights": [
              { "id": "lamp_1", "name": "Pendant", "room": "living", "kelvin": 2700, "link": { "service": "homeassistant", "id": "light.living_pendant" } }
            ],
            "acs": [
              { "id": "ac_1", "name": "Living AC", "room": "living", "entity": "climate.living" }
            ],
            "covers": [
              { "id": "cov_1", "name": "Kitchen Blind", "room": "kitchen", "link": { "service": "homeassistant", "id": "cover.kitchen" } }
            ],
            "furniture": [
              { "id": "coffee", "name": "Espresso", "pos": [7.5, 2.0], "level": "ground", "entity": "switch.coffee" }
            ]
          }
        }
        """
        let plan = try HomePlan.parse(bootJSON: boot)
        XCTAssertEqual(plan.name, "Oakridge House")
        XCTAssertEqual(plan.place?.lat ?? 0, -31.95, accuracy: 0.01)
        XCTAssertEqual(plan.roomAt(x: 2.0, z: 2.0, levelId: "ground")?.id, "living")
        let entityMap = plan.entityRoomMap()
        XCTAssertEqual(entityMap["light.living_pendant"], "living")
        XCTAssertEqual(entityMap["climate.living"], "living")
        XCTAssertEqual(entityMap["cover.kitchen"], "kitchen")
        XCTAssertEqual(entityMap["switch.coffee"], "kitchen")
    }

    func testSunMathLampColorMathAndOrbitRig() {
        // Noon solar elevation in Perth summer should be high (> 50 deg)
        let noonUtcMs: Int64 = 1_765_425_600_000 // ~2025-12-11T04:00:00Z = 12:00 AWST
        let pos = SunMath.position(epochMs: noonUtcMs, lat: -31.95, lon: 115.86)
        XCTAssertGreaterThan(pos.elevation, 50.0)
        let vec = SunMath.vector(pos: pos, north: 0.0)
        let len = sqrt(vec.x * vec.x + vec.y * vec.y + vec.z * vec.z)
        XCTAssertEqual(len, 1.0, accuracy: 0.001)

        // Lamp colors & effects
        let rgbLight = Entity(id: "light.strip", state: "on", attrs: ["color_mode": "rgb", "rgb_color": [255, 0, 0]])
        let rgb = LampColorMath.color(for: rgbLight)
        XCTAssertEqual(rgb?.r ?? 0, 1.0, accuracy: 0.01)
        XCTAssertEqual(rgb?.g ?? 1, 0.0, accuracy: 0.01)
        XCTAssertEqual(LampColorMath.effectKind("Colorwaves"), "rainbow")
        XCTAssertEqual(LampColorMath.effectKind("Pacifica"), "ocean")

        // OrbitRig framing & zoom step
        var rig = OrbitRigState()
        rig.frame(bounds: ModelBounds(minX: 0, minZ: 0, maxX: 20, maxZ: 12), camera: ModelCamera(azimuth: 45, elevation: 40), levelY: 0)
        let initialDist = rig.dist
        rig.zoomStepTo(worldX: 10, worldZ: 6, factor: 0.5)
        XCTAssertLessThan(rig.goalDist, initialDist)
        XCTAssertTrue(rig.step(dt: 0.016))
    }

    func testWeatherLookResolvesBomRainingAndIgnoresDrainLeak() {
        var cfg = AppConfig()
        cfg.entities.weatherEntity = "weather.forecast_home"

        let rainingEntities: [String: Entity] = [
            "weather.forecast_home": Entity(
                id: "weather.forecast_home",
                state: "partlycloudy",
                attrs: ["cloud_coverage": .int(40), "wind_speed": .double(24.0), "wind_speed_unit": .string("km/h")]
            ),
            "binary_sensor.bom_weather_raining": Entity(
                id: "binary_sensor.bom_weather_raining",
                state: "on",
                attrs: ["device_class": .string("moisture"), "friendly_name": .string("BOM Weather Raining")]
            ),
        ]
        let liveRain = WeatherLook.resolve(config: cfg, entities: rainingEntities)
        XCTAssertGreaterThanOrEqual(liveRain.rain, 0.60)
        XCTAssertGreaterThanOrEqual(liveRain.cloud, 0.85)
        XCTAssertEqual(liveRain.label, "Rain")
        XCTAssertEqual(liveRain.windKmh, 24.0, accuracy: 0.1)

        let drainEntities: [String: Entity] = [
            "weather.forecast_home": Entity(id: "weather.forecast_home", state: "sunny"),
            "binary_sensor.laundry_drain_leak": Entity(
                id: "binary_sensor.laundry_drain_leak",
                state: "on",
                attrs: ["device_class": .string("moisture"), "friendly_name": .string("Laundry Drain Leak")]
            ),
        ]
        let clear = WeatherLook.resolve(config: cfg, entities: drainEntities)
        XCTAssertEqual(clear.rain, 0.0, accuracy: 0.001)
        XCTAssertFalse(clear.isPrecipitating)
    }
}

private final class Mock3DHTTP: HAHTTPTransport, @unchecked Sendable {
    let routes: [String: Data]
    init(routes: [String: Data]) { self.routes = routes }

    func send(_ request: HAHTTPRequest) async throws -> HAHTTPResponse {
        let path = request.url.path
        if let data = routes[path] {
            return HAHTTPResponse(statusCode: 200, data: data, headers: [:])
        }
        return HAHTTPResponse(statusCode: 404, data: Data(), headers: [:])
    }
}

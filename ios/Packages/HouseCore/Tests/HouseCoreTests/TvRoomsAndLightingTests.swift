import XCTest
@testable import HouseCore

final class TvRoomsAndLightingTests: XCTestCase {
    func testTvPowerTruthAndPlaybackGuard() {
        let appleTv = TvRoomsAndLighting.TvRoomSpec(
            roomId: "living_tv",
            areaId: "living",
            name: "Living Room TV",
            streamerType: "apple_tv",
            tvEntity: "media_player.lg_oled",
            streamerMedia: "media_player.apple_tv"
        )
        let truth = TvRoomsAndLighting.resolveTvPowerTruth(room: appleTv, screenState: "off", streamerState: "idle")
        XCTAssertEqual(truth.isOn, false)
        XCTAssertTrue(truth.streamerAwakeWhileTvOff)
        XCTAssertEqual(truth.statusLabel, "TV off · Streamer awake")

        var guardObj = TvRoomsAndLighting.ApplePlaybackGuard(monitorSeconds: 0.0, resumeLimit: 2, resumeCooldown: 6.0)
        XCTAssertEqual(guardObj.observe(state: "paused", nowSec: 1.0, appActive: true), "wait")
        XCTAssertEqual(guardObj.observe(state: "paused", nowSec: 2.0, appActive: true), "resume")
        XCTAssertEqual(guardObj.observe(state: "paused", nowSec: 3.0, appActive: true), "wait")
        XCTAssertEqual(guardObj.observe(state: "paused", nowSec: 4.0, appActive: true), "wait") // cooldown enforced
        XCTAssertEqual(guardObj.resumeCount, 1)
    }

    func testVoiceRoutingAndWledHardeningAndNightMinGlow() {
        let living = TvRoomsAndLighting.TvRoomSpec(roomId: "living", areaId: "living", name: "Living Room TV")
        let bed = TvRoomsAndLighting.TvRoomSpec(roomId: "bed", areaId: "bedroom", name: "Bedroom TV")
        let amb = TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "turn off the tv", rooms: [living, bed], occupiedAreaIds: ["living", "bedroom"])
        XCTAssertEqual(amb?.ok, false)

        let det = TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "pause tv", rooms: [living, bed], detectedAreaId: "bedroom")
        XCTAssertEqual(det?.ok, true)
        XCTAssertEqual(det?.roomId, "bed")

        XCTAssertTrue(TvRoomsAndLighting.isStrictPrivateIPv4("192.168.1.44"))
        XCTAssertFalse(TvRoomsAndLighting.isStrictPrivateIPv4("100.64.0.10"))
        XCTAssertFalse(TvRoomsAndLighting.isStrictPrivateIPv4("127.0.0.1"))
        XCTAssertEqual(TvRoomsAndLighting.resolveWledReachability(powerOn: false, reachable: false), .offlineUnreachable)
        XCTAssertFalse(TvRoomsAndLighting.isGentleWledEffect("Police Strobe"))
        XCTAssertEqual(TvRoomsAndLighting.computeNightMinStep(currentPct: 10, deltaPct: -10, minFloorPct: 3), 3)
        XCTAssertEqual(TvRoomsAndLighting.computeNightMinStep(currentPct: 3, deltaPct: -10, minFloorPct: 3), 0)

        let darkGlow = TvRoomsAndLighting.lowLumaConfidenceGlow(r: 2, g: 2, b: 2)
        XCTAssertEqual(darkGlow.0, 240)
        XCTAssertEqual(darkGlow.1, 198)
        XCTAssertEqual(darkGlow.2, 148)
    }

    func testSecurityHardeningOnEndpointsAndExpiredAccessPolicy() {
        XCTAssertFalse(Endpoints.isLocalAddress("http://100.64.10.2:8123"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://user:pass@192.168.1.20:8123"))
        XCTAssertTrue(Endpoints.isLocalAddress("http://192.168.1.20:8123"))

        let expired = UserAccessPolicy(
            userId: "u_guest",
            enabled: true,
            allowedTabs: ["Lights"],
            expiresAtMs: 1_000,
            allowedSubViews: ["lights"]
        )
        XCTAssertTrue(UserAccessControl.allowedSubViews(policy: expired, nowMs: 2_000).isEmpty)
        XCTAssertTrue(HouseControlProtocol.expectedCapabilities.contains("tv_rooms"))

        // Additional hardening regressions
        XCTAssertFalse(Endpoints.isLocalAddress("http://10.0.0.1.evil.com:8123"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://169.254.169.254/latest/meta-data"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://mybox:8123"))
        XCTAssertFalse(TvRoomsAndLighting.isStrictPrivateIPv4("169.254.169.254"))
        XCTAssertFalse(Endpoints.isLocalAddress("http://[::ffff:8.8.8.8]:8123"))
        let ent = Entity(id: "light.kitchen", state: "on")
        XCTAssertFalse(UserAccessControl.isEntityAllowed(ent, areaOf: ["light.kitchen": "kitchen"], policy: expired))
        XCTAssertTrue(UserAccessControl.filterEntities(["light.kitchen": ent], areaOf: ["light.kitchen": "kitchen"], policy: expired).isEmpty)
        XCTAssertFalse(HouseControlProtocol.isRestrictedHaImagePathAllowed("/api/camera_proxy/camera.front/../../local/secret.png", sameOrigin: true) { _ in true })
        XCTAssertFalse(HouseControlProtocol.isRestrictedHaImagePathAllowed("/api/camera_proxy/camera.front/%2e%2e/local/secret.png", sameOrigin: true) { _ in true })
        let living = TvRoomsAndLighting.TvRoomSpec(roomId: "living", areaId: "living", name: "Living Room TV")
        XCTAssertEqual(TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "unmute living room tv", rooms: [living])?.action, "mute")
        XCTAssertEqual(TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "unmute living room tv", rooms: [living])?.param, "false")
        XCTAssertEqual(TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "cancel sleep timer on living room tv", rooms: [living])?.action, "clear_sleep_timer")
        XCTAssertEqual(TvRoomsAndLighting.resolveTvVoiceCommand(utterance: "turn off living room tv in 30 minutes", rooms: [living])?.action, "sleep_timer")

        // Unassigned EV security entities must require BOTH Security and Cars.
        let carsOnly = UserAccessPolicy(
            userId: "u_cars",
            enabled: true,
            allowedTabs: ["Cars"]
        )
        let carsAndSec = UserAccessPolicy(
            userId: "u_cars_sec",
            enabled: true,
            allowedTabs: ["Cars", "Security"]
        )
        let evLock = Entity(id: "lock.ev_doors", state: "locked")
        let evClimate = Entity(id: "climate.ev_cabin", state: "off")
        let evCfg = AppConfig(entities: EntityConfig(evLock: "lock.ev_doors", evClimate: "climate.ev_cabin"))
        XCTAssertFalse(UserAccessControl.isEntityAllowed(evLock, areaOf: [:], policy: carsOnly, config: evCfg))
        XCTAssertTrue(UserAccessControl.isEntityAllowed(evClimate, areaOf: [:], policy: carsOnly, config: evCfg))
        XCTAssertTrue(UserAccessControl.isEntityAllowed(evLock, areaOf: [:], policy: carsAndSec, config: evCfg))
        XCTAssertTrue(UserAccessControl.isEntityAllowed(evClimate, areaOf: [:], policy: carsAndSec, config: evCfg))
    }
}

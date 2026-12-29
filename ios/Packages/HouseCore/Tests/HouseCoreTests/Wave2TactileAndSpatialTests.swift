import XCTest
@testable import HouseCore

final class Wave2TactileAndSpatialTests: XCTestCase {

    func testAmbientOpticsApproachBloomAndDominoWaveParity() {
        let off = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: 5, sunAzimuthDeg: 270, avgRoomKelvin: 2700,
            isDark: true, enabled: false, isStill: false
        )
        XCTAssertEqual(off.alpha, 0, accuracy: 0.0001)

        let golden = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: 6, sunAzimuthDeg: 250, avgRoomKelvin: 2700,
            isDark: true, enabled: true, isStill: false
        )
        let nightStill = AmbientOpticsEngine.computeSurfaceRimTint(
            sunElevationDeg: -18, sunAzimuthDeg: -45, avgRoomKelvin: nil,
            isDark: true, enabled: true, isStill: true
        )
        XCTAssertEqual(golden.alpha, 0.11, accuracy: 0.001)
        XCTAssertEqual(nightStill.alpha, 0.08, accuracy: 0.001)
        XCTAssertEqual(nightStill.lightAngleDeg, 315, accuracy: 0.01)
        XCTAssertNotEqual(golden.tintRgbHex, nightStill.tintRgbHex)

        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: true, hasFace: true, faceConfidence: 0.9, bleNearestRssiDbm: -50, lastApproachAgoMs: 0, ambientActive: false),
            .fullConsole
        )
        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: false, hasFace: true, faceConfidence: 0.6, bleNearestRssiDbm: nil, lastApproachAgoMs: 2_000, ambientActive: true),
            .nearBloom
        )
        XCTAssertEqual(
            ApproachBloomEngine.evaluateTier(hasMotion: true, hasFace: false, faceConfidence: 0, bleNearestRssiDbm: -80, lastApproachAgoMs: 25_000, ambientActive: true),
            .farGallery
        )
        let controls = ApproachBloomEngine.selectPersonalControls(
            personName: "Sam", areaName: "Kitchen", lightsOnInRoom: 2, tempC: 21.5, playingMediaTitle: "Jazz", frontDoorLocked: true
        )
        XCTAssertEqual(controls.count, 3)
        XCTAssertEqual(controls.map(\.id), ["lights", "media", "open_console"])

        let nodes = [
            DominoLightWavePlanner.RoomNode(areaId: "living", centerX: 0.1, centerY: 0.5, lightEntityIds: ["light.living"]),
            DominoLightWavePlanner.RoomNode(areaId: "kitchen", centerX: 0.5, centerY: 0.5, lightEntityIds: ["light.kitchen"]),
            DominoLightWavePlanner.RoomNode(areaId: "empty", centerX: 0.9, centerY: 0.5, lightEntityIds: []),
            DominoLightWavePlanner.RoomNode(areaId: "patio", centerX: 1.0, centerY: 0.5, lightEntityIds: ["light.patio"]),
        ]
        let wave = DominoLightWavePlanner.planDominoWave(originX: 0.1, originY: 0.5, rooms: nodes, floorSpanMeters: 10, msPerMeter: 140, maxDelayMs: 1_600, isStill: false)
        XCTAssertEqual(wave.map(\.areaId), ["living", "kitchen", "patio"])
        XCTAssertEqual(wave[0].delayMs, 0)
        XCTAssertEqual(wave[1].delayMs, 560)
        XCTAssertEqual(wave[2].delayMs, 1_260)

        let stillWave = DominoLightWavePlanner.planDominoWave(originX: 0.1, originY: 0.5, rooms: nodes, isStill: true)
        XCTAssertTrue(stillWave.allSatisfy { $0.delayMs == 0 })
    }
}

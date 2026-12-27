import XCTest
@testable import HouseCore

final class NvrClipModelsTests: XCTestCase {
    func testTimelineAndUrlValidation() {
        let nowMs: Int64 = 1_700_000_000_000
        let startSec = Double(nowMs - 300_000) / 1000.0
        let json = """
        [
          {"id":"e1","camera":"front_door","label":"person","start_time":\(startSec),"end_time":\(startSec + 15),"has_clip":true,"zones":["porch"]},
          {"id":"e2","camera":"garage","label":"car","start_time":\(startSec),"end_time":\(startSec + 15),"has_clip":true}
        ]
        """
        let clips = FrigateApiParser.parseEventsJson(json, cameraEntityId: "camera.front_door", haBaseUrl: "https://ha.local:8123", nowMs: nowMs)
        XCTAssertEqual(clips.count, 1)
        XCTAssertEqual(clips.first?.kind, .person)
        XCTAssertNotNil(NvrTimelineMath.clipNearEpoch(clips: clips, targetMs: nowMs - 295_000))

        XCTAssertNil(FrigateApiParser.normalizeClipUrl("file:///var/mobile/test.mp4", haBaseUrl: "https://ha.local:8123"))
        XCTAssertNil(FrigateApiParser.normalizeClipUrl("https://attacker.invalid/clip.mp4", haBaseUrl: "https://ha.local:8123"))
        XCTAssertNil(FrigateApiParser.normalizeClipUrl("https://u:p@ha.local:8123/api/clip.mp4", haBaseUrl: "https://ha.local:8123"))
        XCTAssertNotNil(FrigateApiParser.normalizeClipUrl("http://192.168.1.25:5000/api/events/1/clip.mp4", haBaseUrl: "https://ha.local:8123", pinnedFrigateBaseUrl: "http://192.168.1.25:5000"))
    }
}

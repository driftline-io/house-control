import XCTest
@testable import HouseCore

final class FamilyMessagingVoiceTests: XCTestCase {
    func testVoiceMessageRoundTripAndBase64StrippingAfterPromotion() throws {
        let inlineMsg = FamilyMessage(
            id: "ios_v1",
            ts: 100_000,
            senderPersonId: "person.alex",
            senderName: "Alex",
            recipientPersonId: "person.sam",
            recipientName: "Sam",
            text: FamilyMessaging.voiceNoteSummaryText(durationSec: 9),
            audioBase64: "AAAA",
            audioDurationSec: 9,
            audioWaveform: [12, 48, 92, 35]
        )
        XCTAssertTrue(inlineMsg.isVoiceNote)

        var promoted = inlineMsg
        promoted.audioMediaId = "media-source://media_source/local/fmsg_100000.m4a"
        promoted.audioBase64 = ""
        promoted.pushSent = true

        let merged = FamilyMessaging.mergeMessages(local: [inlineMsg], remote: [promoted])
        XCTAssertEqual(merged.count, 1)
        XCTAssertEqual(merged.first?.audioMediaId, "media-source://media_source/local/fmsg_100000.m4a")
        XCTAssertEqual(merged.first?.audioBase64, "")

        var withRedundantB64 = promoted
        withRedundantB64.audioBase64 = "SHOULD_CLEAR"
        let doc = FamilyMessaging.buildLovelaceDoc(messages: [withRedundantB64], updatedAt: 101_000)
        let parsed = FamilyMessaging.parseFromLovelaceDoc(doc)
        XCTAssertEqual(parsed.count, 1)
        XCTAssertEqual(parsed.first?.isVoiceNote, true)
        XCTAssertEqual(parsed.first?.audioBase64, "")
        XCTAssertEqual(parsed.first?.audioDurationSec, 9)
        XCTAssertEqual(parsed.first?.audioWaveform, [12, 48, 92, 35])
    }

    func testLegacyTextMessageDecodesWithoutVoiceFields() throws {
        let raw = """
        {"id":"legacy1","ts":5000,"senderPersonId":"person.alex","senderName":"Alex","recipientPersonId":"family","text":"Hello!"}
        """
        let decoded = try JSONDecoder().decode(FamilyMessage.self, from: Data(raw.utf8))
        XCTAssertFalse(decoded.isVoiceNote)
        XCTAssertEqual(decoded.audioMediaId, "")
        XCTAssertEqual(decoded.audioDurationSec, 0)
        XCTAssertEqual(decoded.audioWaveform, [])
    }
}

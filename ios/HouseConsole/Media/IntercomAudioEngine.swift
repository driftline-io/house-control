import Foundation
import AVFoundation
import AudioToolbox
import Observation
import UIKit
import HouseCore

/// Captured voice recording with duration & normalized waveform bars for preview & chat bubbles.
struct RecordedVoiceClip: Equatable {
    let data: Data
    let mimeType: String
    let fileExtension: String
    let durationMs: Int64
    let waveform: [Int]

    var durationSec: Int { max(1, Int((durationMs + 500) / 1000)) }
}

/// Native iOS AAC (.m4a) voice note recorder, optional PA chime synthesizer, and playback engine
/// matching Android `IntercomAudio.kt`.
@MainActor
@Observable
final class IntercomAudioEngine {
    var isRecording = false
    var recordingSeconds: Double = 0
    var normalizedLevel: Double = 0.08
    var permissionDenied = false
    var isPlayingIncoming = false
    var activePlaybackKey: String?
    var playbackProgress: Double = 0

    let deviceId: String
    let senderName: String

    private var recorder: AVAudioRecorder?
    private var recordingURL: URL?
    private var startedAt: Date?
    private var rawSamples: [Double] = []
    private var meterTask: Task<Void, Never>?
    private var playbackProgressTask: Task<Void, Never>?
    private var player: AVPlayer?
    private var activeTempPlaybackURL: URL?
    private let synthesizer = AVSpeechSynthesizer()
    private var lastIncomingPlaybackAt: Date = .distantPast
    private static let incomingCooldownSec: TimeInterval = 3.0

    private static let deviceIdKey = "house_console.intercom_device_id"
    private static let maxDurationSec: Double = 60.0

    init() {
        let defaults = UserDefaults.standard
        if let saved = defaults.string(forKey: Self.deviceIdKey), !saved.isEmpty {
            self.deviceId = saved
        } else {
            let fresh = String(UUID().uuidString.prefix(12))
            defaults.set(fresh, forKey: Self.deviceIdKey)
            self.deviceId = fresh
        }
        let name = UIDevice.current.name.trimmingCharacters(in: .whitespacesAndNewlines)
        self.senderName = name.isEmpty ? (UIDevice.current.userInterfaceIdiom == .pad ? "iPad Console" : "iPhone") : name
    }

    // MARK: - Voice Recording

    func startRecording(onAutoFinish: @escaping @MainActor (RecordedVoiceClip?) -> Void) async -> Bool {
        let granted = await AVAudioApplication.requestRecordPermission()
        guard granted else {
            permissionDenied = true
            return false
        }
        permissionDenied = false
        stopPlayback()
        cancelRecording()

        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetooth])
            try session.setActive(true)

            let fileURL = FileManager.default.temporaryDirectory
                .appendingPathComponent("intercom_\(Int64(Date().timeIntervalSince1970 * 1000)).m4a")

            let settings: [String: Any] = [
                AVFormatIDKey: Int(kAudioFormatMPEG4AAC),
                AVSampleRateKey: 22_050,
                AVNumberOfChannelsKey: 1,
                AVEncoderBitRateKey: 32_000,
                AVEncoderAudioQualityKey: AVAudioQuality.medium.rawValue,
            ]

            let rec = try AVAudioRecorder(url: fileURL, settings: settings)
            rec.isMeteringEnabled = true
            guard rec.record() else { return false }

            recorder = rec
            recordingURL = fileURL
            startedAt = Date()
            rawSamples = []
            isRecording = true
            recordingSeconds = 0
            normalizedLevel = 0.12

            meterTask = Task { [weak self] in
                while !Task.isCancelled {
                    try? await Task.sleep(nanoseconds: 85_000_000)
                    guard let self, let rec = self.recorder, self.isRecording else { break }
                    rec.updateMeters()
                    let db = rec.averagePower(forChannel: 0) // -160..0
                    let norm = min(max(Double((db + 50.0) / 50.0), 0.08), 1.0)
                    self.normalizedLevel = norm
                    if self.rawSamples.count < 700 { self.rawSamples.append(norm) }
                    let elapsed = Date().timeIntervalSince(self.startedAt ?? Date())
                    self.recordingSeconds = elapsed
                    if elapsed >= Self.maxDurationSec {
                        let clip = self.stopRecordingClip()
                        onAutoFinish(clip)
                        break
                    }
                }
            }
            return true
        } catch {
            cancelRecording()
            return false
        }
    }

    func stopRecordingClip() -> RecordedVoiceClip? {
        meterTask?.cancel()
        meterTask = nil
        guard let rec = recorder else { return nil }
        let url = recordingURL
        let elapsed = max(0, Date().timeIntervalSince(startedAt ?? Date()))
        let samples = rawSamples
        recorder = nil
        recordingURL = nil
        startedAt = nil
        rawSamples = []
        isRecording = false
        normalizedLevel = 0.08
        recordingSeconds = 0

        rec.stop()
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)

        guard elapsed >= 0.35, let url, let data = try? Data(contentsOf: url), data.count >= 256 else {
            if let url { try? FileManager.default.removeItem(at: url) }
            return nil
        }
        try? FileManager.default.removeItem(at: url)
        return RecordedVoiceClip(
            data: data,
            mimeType: "audio/mp4",
            fileExtension: "m4a",
            durationMs: Int64(elapsed * 1000.0),
            waveform: Self.resampleWaveform(samples, targetBars: 20)
        )
    }

    func stopRecording() -> Data? {
        stopRecordingClip()?.data
    }

    func cancelRecording() {
        meterTask?.cancel()
        meterTask = nil
        if let rec = recorder {
            rec.stop()
            recorder = nil
        }
        if let url = recordingURL {
            try? FileManager.default.removeItem(at: url)
            recordingURL = nil
        }
        startedAt = nil
        rawSamples = []
        isRecording = false
        normalizedLevel = 0.08
        recordingSeconds = 0
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    // MARK: - Pre-Broadcast Chime Prepender (Single Seamless WAV for Smart Speakers)

    /// Decodes an `.m4a` voice clip via `AVAudioFile`, prepends a warm 480ms C5→G5 PA chime,
    /// and returns a standard mono 16-bit PCM WAV (`audio/wav`) so Cast/Sonos/AirPlay play
    /// chime + voice as a single seamless stream. Falls back cleanly to `.m4a` on error.
    static func prependChimeToM4aAsWav(_ m4aData: Data) -> (data: Data, mimeType: String, ext: String) {
        guard m4aData.count >= 256, m4aData.count <= 160_000 else {
            return (m4aData, "audio/mp4", "m4a")
        }
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("chime_in_\(UUID().uuidString).m4a")
        defer { try? FileManager.default.removeItem(at: tmp) }
        do {
            try m4aData.write(to: tmp)
            let file = try AVAudioFile(forReading: tmp)
            let sampleRate = Int(file.processingFormat.sampleRate.rounded())
            let frameCount = AVAudioFrameCount(file.length)
            guard frameCount > 0,
                  let pcmFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: Double(sampleRate), channels: 1, interleaved: true),
                  let buffer = AVAudioPCMBuffer(pcmFormat: pcmFormat, frameCapacity: frameCount) else {
                return (m4aData, "audio/mp4", "m4a")
            }
            try file.read(into: buffer)
            guard let ptr = buffer.int16ChannelData?[0] else {
                return (m4aData, "audio/mp4", "m4a")
            }
            let voiceSamples = Array(UnsafeBufferPointer(start: ptr, count: Int(buffer.frameLength)))
            let chime = generateChimePcm16(sampleRate: sampleRate)
            var combined = [Int16]()
            combined.reserveCapacity(chime.count + voiceSamples.count)
            combined.append(contentsOf: chime)
            combined.append(contentsOf: voiceSamples)
            return (encodePcm16ToWav(combined, sampleRate: sampleRate), "audio/wav", "wav")
        } catch {
            return (m4aData, "audio/mp4", "m4a")
        }
    }

    static func generateChimePcm16(sampleRate: Int = 22_050) -> [Int16] {
        let sr = min(max(sampleRate, 8000), 48_000)
        let total = Int((Double(sr) * 0.48).rounded())
        var out = [Int16](repeating: 0, count: total)
        let f1 = 523.25
        let f2 = 783.99
        let t2Start = 0.145
        let maxAmp = 0.44 * Double(Int16.max)
        for i in 0..<total {
            let t = Double(i) / Double(sr)
            var v = 0.0
            if t < 0.24 {
                let attack = min(1.0, t / 0.010)
                let decay = exp(-t * 12.5)
                v += (0.78 * sin(2.0 * .pi * f1 * t) + 0.22 * sin(2.0 * .pi * f1 * 2.0 * t)) * attack * decay
            }
            if t >= t2Start && t < 0.41 {
                let lt = t - t2Start
                let attack = min(1.0, lt / 0.010)
                let decay = exp(-lt * 10.0)
                v += (0.78 * sin(2.0 * .pi * f2 * lt) + 0.22 * sin(2.0 * .pi * f2 * 2.0 * lt)) * attack * decay
            }
            let clamped = min(max(Int((v * maxAmp).rounded()), Int(Int16.min)), Int(Int16.max))
            out[i] = Int16(clamped)
        }
        return out
    }

    static func encodePcm16ToWav(_ pcm: [Int16], sampleRate: Int = 22_050) -> Data {
        let dataSize = UInt32(pcm.count * 2)
        let sr = UInt32(sampleRate)
        let byteRate = sr * 2
        var data = Data(capacity: 44 + Int(dataSize))
        func appendU32(_ v: UInt32) { var le = v.littleEndian; data.append(Data(bytes: &le, count: 4)) }
        func appendU16(_ v: UInt16) { var le = v.littleEndian; data.append(Data(bytes: &le, count: 2)) }
        data.append(contentsOf: [0x52, 0x49, 0x46, 0x46]) // RIFF
        appendU32(36 + dataSize)
        data.append(contentsOf: [0x57, 0x41, 0x56, 0x45]) // WAVE
        data.append(contentsOf: [0x66, 0x6D, 0x74, 0x20]) // fmt 
        appendU32(16)
        appendU16(1) // PCM
        appendU16(1) // mono
        appendU32(sr)
        appendU32(byteRate)
        appendU16(2) // block align
        appendU16(16) // bits per sample
        data.append(contentsOf: [0x64, 0x61, 0x74, 0x61]) // data
        appendU32(dataSize)
        pcm.withUnsafeBufferPointer { buf in
            for s in buf {
                var le = s.littleEndian
                data.append(Data(bytes: &le, count: 2))
            }
        }
        return data
    }

    static func resampleWaveform(_ raw: [Double], targetBars: Int = 20) -> [Int] {
        guard targetBars > 0 else { return [] }
        if raw.isEmpty {
            return (0..<targetBars).map { i in
                let phase = sin(Double(i + 1) * 0.65) * 0.5 + 0.5
                return min(max(18 + Int((phase * 44).rounded()), 10), 95)
            }
        }
        let clean = raw.map { min(max($0, 0), 1) }
        let peak = max(clean.max() ?? 1.0, 0.18)
        return (0..<targetBars).map { i in
            let start = (i * clean.count) / targetBars
            let end = min(max(((i + 1) * clean.count) / targetBars, start + 1), clean.count)
            var sum = 0.0
            var mx = 0.0
            for k in start..<end {
                sum += clean[k]
                if clean[k] > mx { mx = clean[k] }
            }
            let avg = sum / Double(max(1, end - start))
            let blended = (avg * 0.45 + mx * 0.55) / peak
            return min(max(10 + Int((blended * 90.0).rounded()), 10), 100)
        }
    }

    // MARK: - Playback (Preview, Family Voice Bubbles & Incoming Intercom)

    func playLocalData(_ data: Data, key: String, fileExtension: String = "m4a", withChime: Bool = false) {
        stopPlayback()
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("voice_play_\(UUID().uuidString).\(fileExtension)")
        do {
            try data.write(to: tmp)
            activeTempPlaybackURL = tmp
            playURL(tmp, key: key, withChime: withChime)
        } catch {
            try? FileManager.default.removeItem(at: tmp)
        }
    }

    func playBase64(_ base64: String, key: String, withChime: Bool = false) {
        guard let data = Data(base64Encoded: base64), data.count >= 128 else { return }
        playLocalData(data, key: key, fileExtension: "m4a", withChime: withChime)
    }

    func playURL(_ url: URL, key: String, withChime: Bool = false) {
        stopPlayback()
        if withChime { AudioServicesPlaySystemSound(1007) }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? AVAudioSession.sharedInstance().setActive(true)

        activePlaybackKey = key
        playbackProgress = 0
        isPlayingIncoming = true
        let item = AVPlayerItem(url: url)
        let avPlayer = AVPlayer(playerItem: item)
        self.player = avPlayer
        avPlayer.play()

        playbackProgressTask = Task { [weak self] in
            var idleTicks = 0
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 80_000_000)
                guard let self, self.player === avPlayer else { break }
                let cur = avPlayer.currentTime().seconds
                let dur = avPlayer.currentItem?.duration.seconds ?? 0
                if dur.isFinite && dur > 0.1 {
                    self.playbackProgress = min(max(cur / dur, 0), 1)
                    if cur >= dur - 0.05 {
                        self.stopPlayback()
                        break
                    }
                }
                if avPlayer.currentItem?.status == .failed {
                    self.stopPlayback()
                    break
                }
                if avPlayer.timeControlStatus == .paused {
                    idleTicks += 1
                    if idleTicks > 15 {
                        self.stopPlayback()
                        break
                    }
                } else {
                    idleTicks = 0
                }
            }
        }
    }

    func stopPlayback() {
        playbackProgressTask?.cancel()
        playbackProgressTask = nil
        player?.pause()
        player = nil
        activePlaybackKey = nil
        playbackProgress = 0
        isPlayingIncoming = false
        if let tmp = activeTempPlaybackURL {
            try? FileManager.default.removeItem(at: tmp)
            activeTempPlaybackURL = nil
        }
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }

    func playIncoming(event: IntercomEvent, ha: HaSocket) async {
        if !event.senderId.isEmpty && event.senderId == deviceId { return }
        let now = Date()
        if now.timeIntervalSince(lastIncomingPlaybackAt) < Self.incomingCooldownSec { return }
        lastIncomingPlaybackAt = now

        if let mediaId = event.mediaContentId, !mediaId.isBlank,
           let resolved = await ha.resolveTrustedIntercomMediaURL(mediaContentId: mediaId),
           let url = URL(string: resolved) {
            playURL(url, key: event.id, withChime: true)
            return
        }

        AudioServicesPlaySystemSound(1007)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? AVAudioSession.sharedInstance().setActive(true)
        let spoken = event.message.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !spoken.isEmpty else { return }
        let utterance = AVSpeechUtterance(string: "\(event.sender) says: \(spoken)")
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate
        synthesizer.stopSpeaking(at: .immediate)
        synthesizer.speak(utterance)
    }
}

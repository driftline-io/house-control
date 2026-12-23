import SwiftUI
import HouseCore

/// Intercom & Voice Broadcast sheet matching Android `IntercomUi.kt` (Multi-Room + Family Voice).
/// Supports multi-speaker & family member targeting, pre-broadcast PA chime, broadcast volume override
/// with auto-restore, duck/resume, and tap-to-record with local playback preview before sending.
struct IntercomSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var presetTargetId = "all"
    @State private var pickedSpeakers: Set<String> = []
    @State private var pickedPeople: Set<String> = []
    @State private var includeDevices = false
    @State private var playChime = true
    @State private var duckAndResume = true
    @State private var useCustomVolume = false
    @State private var broadcastVolume: Double = 0.65
    @State private var pendingClip: RecordedVoiceClip?
    @State private var messageText = ""
    @State private var sending = false

    private static let quickPhrases = [
        "Dinner's ready!",
        "Time to leave",
        "Can you come here?",
        "Bedtime in 10 minutes",
        "Anyone need a drink?",
    ]

    private var speakers: [Entity] {
        EntityResolver.intercomSpeakers(
            config: app.config,
            entities: app.visibleEntities,
            platformOf: app.haState.platformOf,
            deviceOf: app.haState.deviceOf,
            areaOf: app.haState.areaOf
        )
    }

    private var people: [Entity] {
        EntityResolver.people(entities: app.haState.entities).filter { p in
            p.id.caseInsensitiveCompare(app.familySenderId) != .orderedSame
        }
    }

    private var isCustomMulti: Bool {
        !pickedSpeakers.isEmpty || !pickedPeople.isEmpty || includeDevices
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        targetPickerCard
                        broadcastOptionsCard
                        voiceRecorderCard
                        textBroadcastCard
                        if !app.recentIntercoms.isEmpty {
                            recentFeedCard
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: 680)
                    .frame(maxWidth: .infinity)
                }
            }
            .navigationTitle("Intercom & Broadcast")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") {
                        app.intercomAudio.cancelRecording()
                        app.intercomAudio.stopPlayback()
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
            .onDisappear {
                app.intercomAudio.cancelRecording()
                app.intercomAudio.stopPlayback()
            }
        }
    }

    // MARK: - Multi-Target Selector (Speakers + Consoles + Family)

    private var targetPickerCard: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Destinations", subtitle: "Pick a preset or multi-select speakers & family")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        WcChip("All Speakers", symbol: "megaphone.fill", active: !isCustomMulti && presetTargetId == "all") {
                            pickedSpeakers.removeAll(); pickedPeople.removeAll(); includeDevices = false
                            presetTargetId = "all"
                        }
                        WcChip("Consoles Only", symbol: "ipad.and.iphone", active: (!isCustomMulti && presetTargetId == "devices") || includeDevices) {
                            if isCustomMulti {
                                includeDevices.toggle()
                            } else {
                                pickedSpeakers.removeAll(); pickedPeople.removeAll(); includeDevices = false
                                presetTargetId = "devices"
                            }
                        }
                        if !people.isEmpty {
                            WcChip("Family Chat", symbol: "person.3.fill", active: !isCustomMulti && presetTargetId == "family") {
                                pickedSpeakers.removeAll(); pickedPeople.removeAll(); includeDevices = false
                                presetTargetId = "family"
                            }
                        }
                        ForEach(speakers.prefix(12)) { spk in
                            let on = pickedSpeakers.contains(spk.id)
                            WcChip(spk.name, symbol: on ? "checkmark" : "hifispeaker.fill", active: on) {
                                if on { pickedSpeakers.remove(spk.id) } else { pickedSpeakers.insert(spk.id) }
                            }
                        }
                        ForEach(people.prefix(8)) { p in
                            let on = pickedPeople.contains(p.id)
                            let first = p.name.split(separator: " ").first.map(String.init) ?? p.name
                            WcChip(first, symbol: on ? "checkmark" : "person.fill", active: on) {
                                if on { pickedPeople.remove(p.id) } else { pickedPeople.insert(p.id) }
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Broadcast Options (Chime, Volume Override, Duck & Resume)

    private var broadcastOptionsCard: some View {
        WcCard(padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        WcChip(playChime ? "Chime: ON" : "No chime", symbol: "bell.and.waves.left.and.right", active: playChime) {
                            playChime.toggle()
                        }
                        WcChip(
                            useCustomVolume ? "Vol \(Int((broadcastVolume * 100).rounded()))%" : "Vol: Auto",
                            symbol: "speaker.wave.2.fill",
                            active: useCustomVolume
                        ) {
                            useCustomVolume.toggle()
                        }
                        WcChip(duckAndResume ? "Resume media" : "No resume", symbol: "playpause.fill", active: duckAndResume) {
                            duckAndResume.toggle()
                        }
                    }
                }
                if useCustomVolume {
                    HStack(spacing: 10) {
                        Text("Broadcast volume")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                        Slider(value: $broadcastVolume, in: 0.20...1.0)
                            .tint(t.accent)
                        Text("\(Int((broadcastVolume * 100).rounded()))%")
                            .font(WcFont.micro)
                            .monospacedDigit()
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                }
            }
        }
    }

    // MARK: - AAC Voice Recorder + Preview Review

    private var voiceRecorderCard: some View {
        let recording = app.intercomAudio.isRecording
        let level = app.intercomAudio.normalizedLevel

        return WcCard(padding: 20, activeTint: recording ? t.alert : nil) {
            VStack(spacing: 14) {
                WcSectionHeader(
                    "Voice Broadcast",
                    subtitle: recording
                        ? String(format: "Recording %.1fs / 60s — stop to preview or send now", app.intercomAudio.recordingSeconds)
                        : (pendingClip != nil ? "Listen back before broadcasting, or discard" : "Record up to 60s of voice played on speakers & family devices")
                )

                if let clip = pendingClip, !recording {
                    let isPlayingPreview = app.intercomAudio.activePlaybackKey == "ios_intercom_preview"
                    HStack(spacing: 12) {
                        Button {
                            app.intercomAudio.stopPlayback()
                            pendingClip = nil
                        } label: {
                            Image(systemName: "trash")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(t.inkMuted)
                                .frame(width: 40, height: 40)
                                .background(Circle().fill(t.sunken))
                        }
                        .buttonStyle(.plain)

                        Button {
                            if isPlayingPreview {
                                app.intercomAudio.stopPlayback()
                            } else {
                                app.intercomAudio.playLocalData(clip.data, key: "ios_intercom_preview", fileExtension: clip.fileExtension)
                            }
                        } label: {
                            Image(systemName: isPlayingPreview ? "stop.fill" : "play.fill")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 40, height: 40)
                                .background(Circle().fill(t.accent))
                        }
                        .buttonStyle(.plain)

                        HStack(spacing: 3) {
                            ForEach(Array(clip.waveform.prefix(18).enumerated()), id: \.offset) { idx, bar in
                                let frac = Double(idx + 1) / Double(max(1, min(18, clip.waveform.count)))
                                let filled = isPlayingPreview && frac <= app.intercomAudio.playbackProgress
                                Capsule()
                                    .fill(filled ? t.accent : t.accent.opacity(0.35))
                                    .frame(maxWidth: .infinity)
                                    .frame(height: max(4, CGFloat(bar) * 0.28))
                            }
                        }
                        .frame(height: 30)

                        Button {
                            Task { await sendVoice(clip) }
                        } label: {
                            HStack(spacing: 6) {
                                if sending { ProgressView().tint(.white) }
                                else { Image(systemName: "paperplane.fill") }
                                Text("Send")
                                    .font(WcFont.bodySmSemi)
                                    .lineLimit(1)
                            }
                            .foregroundStyle(.white)
                            .fixedSize(horizontal: true, vertical: false)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 10)
                            .background(Capsule().fill(t.accent))
                        }
                        .buttonStyle(.plain)
                        .disabled(sending)
                    }
                } else {
                    // Live animated waveform bars
                    HStack(spacing: 5) {
                        ForEach(0..<18, id: \.self) { idx in
                            let phase = abs(sin(Double(idx) * 0.7 + app.intercomAudio.recordingSeconds * 6.0))
                            let h = recording ? max(6, CGFloat((level * 0.65 + phase * 0.35) * 44.0)) : 6
                            Capsule()
                                .fill(recording ? t.alert : t.inkDim.opacity(0.35))
                                .frame(width: 5, height: h)
                                .animation(.easeOut(duration: 0.08), value: h)
                        }
                    }
                    .frame(height: 46)

                    WcFlowLayout(spacing: 10, lineSpacing: 10) {
                        if recording {
                            Button {
                                Haptics.light()
                                app.intercomAudio.cancelRecording()
                            } label: {
                                Text("Cancel")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.inkMuted)
                                    .lineLimit(1)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)
                                    .background(Capsule().fill(t.sunken))
                            }
                            .buttonStyle(.plain)

                            Button {
                                Haptics.light()
                                pendingClip = app.intercomAudio.stopRecordingClip()
                            } label: {
                                Text("Preview")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)
                                    .background(Capsule().fill(t.sunken))
                            }
                            .buttonStyle(.plain)
                        }

                        Button {
                            Task { await toggleVoiceRecording() }
                        } label: {
                            HStack(spacing: 10) {
                                if sending {
                                    ProgressView().tint(.white)
                                } else {
                                    Image(systemName: recording ? "paperplane.fill" : "mic.fill")
                                        .font(.system(size: 17, weight: .bold))
                                }
                                Text(sending ? "Sending…" : (recording ? "Send Now" : "Record Voice Note"))
                                    .font(WcFont.bodySmSemi)
                                    .lineLimit(1)
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 22)
                            .padding(.vertical, 14)
                            .background(Capsule().fill(recording ? t.alert : t.accent))
                        }
                        .buttonStyle(.plain)
                        .disabled(sending)
                    }
                }

                if app.intercomAudio.permissionDenied {
                    Text("Microphone access is disabled. Enable it in iOS Settings → House Console.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.alert)
                        .multilineTextAlignment(.center)
                }
            }
            .frame(maxWidth: .infinity)
        }
    }

    // MARK: - Text Broadcast & Quick Phrases

    private var textBroadcastCard: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Text Announcement")

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(Self.quickPhrases, id: \.self) { phrase in
                        WcChip(phrase, symbol: "waveform") {
                            Task { await sendText(phrase) }
                        }
                    }
                }

                HStack(spacing: 8) {
                    TextField("Type a message to announce…", text: $messageText)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        .onSubmit {
                            let txt = messageText
                            Task { await sendText(txt) }
                        }

                    Button {
                        let txt = messageText
                        Task { await sendText(txt) }
                    } label: {
                        Image(systemName: "paperplane.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 42, height: 42)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(sending || messageText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }

    // MARK: - Recent Feed

    private var recentFeedCard: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Recent Intercoms")
                ForEach(app.recentIntercoms.prefix(8)) { ev in
                    let dt = Date(timeIntervalSince1970: Double(ev.timestamp) / 1000.0)
                    HStack(spacing: 10) {
                        Image(systemName: ev.mediaContentId != nil ? "waveform.circle.fill" : "message.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(t.accent)
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(ev.sender.isEmpty ? "House" : ev.sender)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                if !ev.target.isEmpty {
                                    Text("→ \(ev.target)")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkDim)
                                        .lineLimit(1)
                                }
                            }
                            Text(ev.message.isEmpty ? "Voice note" : ev.message)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer(minLength: 6)
                        if let mediaId = ev.mediaContentId, !mediaId.isEmpty {
                            Button {
                                Task {
                                    if let resolved = await app.ha.resolveTrustedIntercomMediaURL(mediaContentId: mediaId),
                                       let url = URL(string: resolved) {
                                        app.intercomAudio.playURL(url, key: ev.id, withChime: false)
                                    }
                                }
                            } label: {
                                Image(systemName: app.intercomAudio.activePlaybackKey == ev.id ? "stop.circle.fill" : "play.circle.fill")
                                    .font(.system(size: 22))
                                    .foregroundStyle(t.accent)
                            }
                            .buttonStyle(.plain)
                        }
                        Text(dt, format: .dateTime.hour().minute())
                            .font(WcFont.micro)
                            .monospacedDigit()
                            .foregroundStyle(t.inkDim)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                }
            }
        }
    }

    // MARK: - Actions

    private func toggleVoiceRecording() async {
        if app.intercomAudio.isRecording {
            Haptics.medium()
            let clip = app.intercomAudio.stopRecordingClip()
            await sendVoice(clip)
        } else {
            Haptics.medium()
            pendingClip = nil
            _ = await app.intercomAudio.startRecording { clip in
                pendingClip = clip
            }
        }
    }

    private func sendVoice(_ clip: RecordedVoiceClip?) async {
        guard let clip else {
            app.showToast("Recording too short — speak a bit longer")
            return
        }
        app.intercomAudio.stopPlayback()
        pendingClip = nil
        sending = true
        defer { sending = false }
        await app.sendVoiceIntercom(
            targetId: presetTargetId,
            speakerIds: Array(pickedSpeakers),
            personIds: Array(pickedPeople),
            includeDevices: includeDevices,
            playChime: playChime,
            volumeLevel: useCustomVolume ? broadcastVolume : nil,
            duckAndResume: duckAndResume,
            clip: clip
        )
    }

    private func sendText(_ raw: String) async {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        messageText = ""
        sending = true
        defer { sending = false }
        await app.sendTextIntercom(
            targetId: presetTargetId,
            speakerIds: Array(pickedSpeakers),
            personIds: Array(pickedPeople),
            includeDevices: includeDevices,
            volumeLevel: useCustomVolume ? broadcastVolume : nil,
            duckAndResume: duckAndResume,
            message: trimmed
        )
    }
}

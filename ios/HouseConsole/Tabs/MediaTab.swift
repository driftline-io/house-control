import SwiftUI
import UIKit
import HouseCore

/// Media Players, Artwork, Volume/Source/Group controls, Media Library Browser & Quick TTS Announce
/// matching Android `Media.kt` + `MediaLibraryAndLyrics.kt`.
struct MediaTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var browsingPlayer: MediaDeviceItem?
    @State private var announceText = ""
    @State private var selectedSpeakerId = "all"

    private var devices: [MediaDeviceItem] {
        MediaHelpers.discoverMediaDevices(
            config: app.config,
            entities: app.visibleEntities,
            deviceOf: app.haState.deviceOf
        )
    }

    private var intercomSpeakers: [Entity] {
        EntityResolver.intercomSpeakers(
            config: app.config,
            entities: app.visibleEntities,
            platformOf: app.haState.platformOf,
            deviceOf: app.haState.deviceOf,
            areaOf: app.haState.areaOf
        )
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if !intercomSpeakers.isEmpty {
                    quickAnnounceCard
                }

                MediaSkinAndMusicAssistantCardView(activePlayers: devices.filter { app.visibleEntities[$0.id]?.state == "playing" })

                if devices.isEmpty {
                    EmptyStateCard(
                        symbol: "play.rectangle.on.rectangle",
                        title: "No Media Players Found",
                        message: "Smart speakers, TVs, and streaming players from Home Assistant will appear here."
                    )
                } else {
                    WcSectionHeader(
                        "Speakers & TVs",
                        subtitle: "\(devices.filter { app.visibleEntities[$0.id]?.state == "playing" }.count) playing · \(devices.count) devices"
                    )

                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 310, maximum: 540), spacing: 12)], spacing: 12) {
                        ForEach(devices) { device in
                            if let entity = app.visibleEntities[device.id] {
                                MediaPlayerCard(device: device, entity: entity) {
                                    browsingPlayer = device
                                }
                            }
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .sheet(item: $browsingPlayer) { device in
            MediaLibrarySheet(device: device)
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - Quick TTS Announce Card

    private var quickAnnounceCard: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Quick Broadcast", subtitle: "Speak to household speakers via Home Assistant TTS")

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        WcChip("All Speakers", symbol: "megaphone.fill", active: selectedSpeakerId == "all") {
                            selectedSpeakerId = "all"
                        }
                        ForEach(intercomSpeakers.prefix(8)) { spk in
                            WcChip(spk.name, active: selectedSpeakerId == spk.id) {
                                selectedSpeakerId = spk.id
                            }
                        }
                    }
                }

                HStack(spacing: 8) {
                    TextField("Type an announcement…", text: $announceText)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(11)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        .onSubmit { sendAnnouncement() }

                    Button {
                        sendAnnouncement()
                    } label: {
                        Image(systemName: "paperplane.fill")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 42, height: 42)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(announceText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }

    private func sendAnnouncement() {
        let msg = announceText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !msg.isEmpty else { return }
        announceText = ""
        Haptics.medium()
        let targets: [String] = selectedSpeakerId == "all"
            ? intercomSpeakers.map(\.id)
            : [selectedSpeakerId]
        let tts = EntityResolver.primaryTtsEntity(entities: app.haState.entities)?.id
        Task {
            try? await app.ha.speakTts(speakerIds: targets, message: msg, ttsEntityId: tts)
            app.showToast("Broadcast sent to \(targets.count) speaker(s)")
        }
    }
}

// MARK: - Media Player Card

private struct MediaPlayerCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let device: MediaDeviceItem
    let entity: Entity
    let onBrowse: () -> Void

    @State private var artwork: UIImage?
    @State private var volumeDraft: Double?
    @State private var showSources = false

    private var isPlaying: Bool { entity.state == "playing" }
    private var isActive: Bool { ["playing", "paused", "buffering", "on"].contains(entity.state) }

    var body: some View {
        let title = entity.str("media_title")?.nilIfBlank ?? entity.str("app_name")?.nilIfBlank ?? entity.state.capitalized
        let artist = entity.str("media_artist") ?? entity.str("media_series_title") ?? entity.str("source")
        let vol = entity.double("volume_level")
        let muted = entity.attrs["is_volume_muted"]?.boolValue ?? false
        let sources = entity.strings("source_list")
        let curSource = entity.str("source")
        let picPath = entity.str("entity_picture")

        WcCard(padding: 16, cornerRadius: 22, activeTint: isPlaying ? t.accent : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .fill(t.sunken)
                            .frame(width: 56, height: 56)
                        if let artwork {
                            Image(uiImage: artwork)
                                .resizable()
                                .scaledToFill()
                                .frame(width: 56, height: 56)
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        } else {
                            Image(systemName: device.kind == .tv ? "tv.fill" : "hifispeaker.fill")
                                .font(.system(size: 22, weight: .semibold))
                                .foregroundStyle(isPlaying ? t.accent : t.inkMuted)
                        }
                    }

                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 6) {
                            Text(device.name)
                                .font(WcFont.micro)
                                .tracking(0.5)
                                .foregroundStyle(isPlaying ? t.accent : t.inkDim)
                                .lineLimit(1)
                            if isPlaying {
                                StatusBadge(text: "PLAYING", color: t.accent2)
                            }
                        }
                        Text(title)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        if let artist, !artist.isEmpty {
                            Text(artist)
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                                .lineLimit(1)
                        }
                    }

                    Spacer()

                    Button {
                        Haptics.light()
                        onBrowse()
                    } label: {
                        Image(systemName: "music.note.list")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.sunken))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Browse media library")
                }

                // Playback progress bar when duration known
                if let dur = entity.double("media_duration"), dur > 0,
                   let pos = entity.double("media_position") {
                    let frac = min(max(pos / dur, 0), 1)
                    VStack(spacing: 4) {
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                Capsule().fill(t.accent).frame(width: max(4, geo.size.width * frac))
                            }
                        }
                        .frame(height: 4)
                        HStack {
                            Text(fmtSecs(Int(pos)))
                            Spacer()
                            Text(fmtSecs(Int(dur)))
                        }
                        .font(WcFont.micro)
                        .monospacedDigit()
                        .foregroundStyle(t.inkDim)
                    }
                }

                // Transport controls
                HStack(spacing: 10) {
                    transportButton("backward.fill") { sendService("media_previous_track") }
                    transportButton(isPlaying ? "pause.fill" : "play.fill", prominent: true) { sendService("media_play_pause") }
                    transportButton("forward.fill") { sendService("media_next_track") }
                    Spacer()
                    if !sources.isEmpty {
                        Button {
                            Haptics.selection()
                            withAnimation(.spring(response: 0.25, dampingFraction: 0.85)) {
                                showSources.toggle()
                            }
                        } label: {
                            HStack(spacing: 4) {
                                Image(systemName: "tv.and.mediabox")
                                Text(curSource ?? "Sources")
                                    .lineLimit(1)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                            .font(WcFont.micro)
                            .foregroundStyle(showSources ? t.accent : t.inkMuted)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(t.sunken))
                        }
                        .buttonStyle(.plain)
                    }
                    transportButton("power") { sendService(isActive ? "turn_off" : "turn_on") }
                }

                // #4 Follow-Me Audio Handoff ("Throw Music to Another Room")
                if isPlaying {
                    let handoffTargets = ChoreographyEngine.discoverHandoffTargets(entities: app.visibleEntities, excludeId: entity.id)
                    if !handoffTargets.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("THROW AUDIO TO ANOTHER ROOM")
                                .font(WcFont.micro)
                                .tracking(0.8)
                                .foregroundStyle(t.inkDim)
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 6) {
                                    ForEach(handoffTargets.prefix(6)) { target in
                                        Button {
                                            Haptics.medium()
                                            app.handoffAudio(sourceSpeakerId: entity.id, targetSpeakerId: target.id)
                                        } label: {
                                            HStack(spacing: 5) {
                                                Image(systemName: "arrow.up.right.circle.fill")
                                                    .font(.system(size: 12, weight: .semibold))
                                                Text(target.name)
                                                    .font(WcFont.micro)
                                                    .lineLimit(1)
                                            }
                                            .foregroundStyle(t.accent)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(Capsule().fill(t.accent.opacity(0.14)))
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }
                    }
                }

                // Volume slider
                if let vol {
                    HStack(spacing: 10) {
                        Button {
                            Haptics.selection()
                            Task {
                                try? await app.ha.callService(
                                    domain: "media_player",
                                    service: "volume_mute",
                                    entityId: entity.id,
                                    data: ["is_volume_muted": .bool(!muted)]
                                )
                            }
                        } label: {
                            Image(systemName: muted ? "speaker.slash.fill" : "speaker.wave.2.fill")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(muted ? t.alert : t.inkMuted)
                                .frame(width: 24)
                        }
                        .buttonStyle(.plain)

                        Slider(
                            value: Binding(
                                get: { volumeDraft ?? vol },
                                set: { volumeDraft = $0 }
                            ),
                            in: 0...1,
                            onEditingChanged: { editing in
                                if !editing, let v = volumeDraft {
                                    volumeDraft = nil
                                    Task {
                                        try? await app.ha.callService(
                                            domain: "media_player",
                                            service: "volume_set",
                                            entityId: entity.id,
                                            data: ["volume_level": .double(v)]
                                        )
                                    }
                                }
                            }
                        )
                        .tint(t.accent)

                        Text("\(Int(((volumeDraft ?? vol) * 100.0).rounded()))%")
                            .font(WcFont.micro)
                            .monospacedDigit()
                            .foregroundStyle(t.inkDim)
                            .frame(width: 34, alignment: .trailing)
                    }
                }

                // Expandable Source picker
                if showSources && !sources.isEmpty {
                    Divider().overlay(t.border)
                    WcFlowLayout(spacing: 6, lineSpacing: 6) {
                        ForEach(sources, id: \.self) { src in
                            WcChip(src, active: src == curSource) {
                                Task {
                                    try? await app.ha.callService(
                                        domain: "media_player",
                                        service: "select_source",
                                        entityId: entity.id,
                                        data: ["source": .string(src)]
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        .task(id: picPath) {
            await loadArtwork(path: picPath)
        }
    }

    private func transportButton(_ symbol: String, prominent: Bool = false, action: @escaping () -> Void) -> some View {
        Button {
            Haptics.light()
            action()
        } label: {
            Image(systemName: symbol)
                .font(.system(size: prominent ? 16 : 14, weight: .semibold))
                .foregroundStyle(prominent ? .white : t.ink)
                .frame(width: prominent ? 44 : 36, height: prominent ? 44 : 36)
                .background(Circle().fill(prominent ? t.accent : t.sunken))
        }
        .buttonStyle(.plain)
    }

    private func sendService(_ svc: String) {
        Task {
            try? await app.ha.callService(domain: "media_player", service: svc, entityId: entity.id)
        }
    }

    private func loadArtwork(path: String?) async {
        guard let path, !path.isBlank else {
            artwork = nil
            return
        }
        if let cached = MediaArtworkCache.shared.get(path) {
            artwork = cached
            return
        }
        if let data = try? await app.ha.proxyImage(path: path),
           let img = UIImage(data: data) {
            MediaArtworkCache.shared.set(path, image: img)
            artwork = img
        }
    }

    private func fmtSecs(_ total: Int) -> String {
        let s = max(0, total)
        let h = s / 3600
        let m = (s % 3600) / 60
        let rem = s % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, rem) : String(format: "%d:%02d", m, rem)
    }
}

@MainActor
private final class MediaArtworkCache {
    static let shared = MediaArtworkCache()
    private let cache = NSCache<NSString, UIImage>()

    private init() {
        cache.countLimit = 24
    }

    func get(_ key: String) -> UIImage? {
        cache.object(forKey: key as NSString)
    }

    func set(_ key: String, image: UIImage) {
        cache.setObject(image, forKey: key as NSString)
    }
}

// MARK: - Media Library Browser Sheet

private struct MediaLibrarySheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let device: MediaDeviceItem

    @State private var stack: [MediaBrowseItem] = []
    @State private var loading = false
    @State private var errorMsg: String?

    private var current: MediaBrowseItem? { stack.last }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                if loading && current == nil {
                    ProgressView("Loading library…")
                } else if let errorMsg {
                    EmptyStateCard(symbol: "music.note", title: "Library Unavailable", message: errorMsg)
                        .padding(16)
                } else if let current {
                    if current.children.isEmpty {
                        EmptyStateCard(
                            symbol: "folder",
                            title: "Empty Folder",
                            message: "No playable media items were returned for this folder."
                        )
                        .padding(16)
                    } else {
                        ScrollView {
                            LazyVStack(spacing: 8) {
                                ForEach(Array(current.children.enumerated()), id: \.offset) { _, item in
                                    HStack(spacing: 12) {
                                        Image(systemName: item.canExpand ? "folder.fill" : "music.note")
                                            .foregroundStyle(item.canExpand ? t.amber : t.accent)
                                            .frame(width: 24)
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(item.title)
                                                .font(WcFont.bodyMedium)
                                                .foregroundStyle(t.ink)
                                                .lineLimit(1)
                                            Text(item.mediaClass.replacingOccurrences(of: "_", with: " ").capitalized)
                                                .font(WcFont.micro)
                                                .foregroundStyle(t.inkDim)
                                                .lineLimit(1)
                                        }
                                        Spacer()
                                        if item.canPlay {
                                            Button {
                                                Haptics.medium()
                                                Task {
                                                    try? await app.ha.playMedia(
                                                        entityId: device.id,
                                                        mediaContentType: item.mediaContentType,
                                                        mediaContentId: item.mediaContentId
                                                    )
                                                    app.showToast("Playing \(item.title)")
                                                    dismiss()
                                                }
                                            } label: {
                                                Image(systemName: "play.fill")
                                                    .font(.system(size: 13, weight: .bold))
                                                    .foregroundStyle(.white)
                                                    .frame(width: 34, height: 34)
                                                    .background(Circle().fill(t.accent))
                                            }
                                            .buttonStyle(.plain)
                                        }
                                        if item.canExpand {
                                            Button {
                                                Task { await load(type: item.mediaContentType, id: item.mediaContentId) }
                                            } label: {
                                                Image(systemName: "chevron.right")
                                                    .font(.system(size: 13, weight: .semibold))
                                                    .foregroundStyle(t.inkMuted)
                                                    .padding(8)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                    }
                                    .padding(12)
                                    .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.surface))
                                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                                }
                            }
                            .padding(16)
                        }
                    }
                }
            }
            .navigationTitle(current?.title ?? device.name)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    if stack.count > 1 {
                        Button("Back") {
                            _ = stack.popLast()
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
            .task {
                await load(type: nil, id: nil)
            }
        }
    }

    private func load(type: String?, id: String?) async {
        loading = true
        errorMsg = nil
        defer { loading = false }
        do {
            if let root = try await app.ha.browseMedia(entityId: device.id, mediaContentType: type, mediaContentId: id) {
                stack.append(root)
            } else {
                errorMsg = "This media player does not expose a browsable library."
            }
        } catch {
            errorMsg = error.localizedDescription
        }
    }
}

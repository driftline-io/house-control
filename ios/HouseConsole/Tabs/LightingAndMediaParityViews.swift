import SwiftUI
import HouseCore

/// SwiftUI parity cards for Fixture Roles / WLED safety / Music Mood Sync (`LightsTab`),
/// Retro Display Skins / Music Assistant / Party Queue (`MediaTab`),
/// and Weather Ensemble Confidence (`WeatherTab`).

struct FixtureRolesAndWledCardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let lights: [Entity]

    @State private var expanded = false
    @State private var musicMoodSync = false

    var body: some View {
        let wledCount = lights.filter {
            let effs = $0.strings("effect_list")
            return !effs.isEmpty || $0.id.lowercased().contains("wled") || $0.name.lowercased().contains("wled")
        }.count
        let gentleCount = lights.flatMap { $0.strings("effect_list") }.filter { TvRoomsAndLighting.isGentleWledEffect($0) }.count

        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                Button {
                    Haptics.selection()
                    expanded.toggle()
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "wand.and.stars.inverse")
                            .foregroundStyle(t.accent)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("WLED, Roles & Music Mood Sync")
                                .font(WcFont.title)
                                .foregroundStyle(t.ink)
                            Text("\(wledCount) addressable strip(s) · \(gentleCount) calm effect(s) ready")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        Image(systemName: expanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .buttonStyle(.plain)

                if expanded {
                    Toggle(isOn: $musicMoodSync) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Music Mood Sync")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            Text("Gently adapts accent strips to active playback (never touches overheads or pathways)")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                    }
                    .tint(t.accent)

                    Divider().overlay(t.border)
                    Text("FIXTURE ROLES")
                        .font(WcFont.micro)
                        .foregroundStyle(t.inkDim)

                    ForEach(lights.prefix(12)) { light in
                        let assigned = TvRoomsAndLighting.inferFixtureRole(
                            entityId: light.id,
                            name: light.name,
                            explicitRoles: app.config.entities.fixtureRoles
                        )
                        HStack(spacing: 8) {
                            Text(light.name)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                            Spacer()
                            Menu {
                                ForEach(TvRoomsAndLighting.FixtureRole.allCases, id: \.rawValue) { role in
                                    Button(roleLabel(role)) {
                                        app.updateEntityConfigAndSync { ec in
                                            ec.fixtureRoles[light.id] = role.rawValue
                                        }
                                    }
                                }
                            } label: {
                                StatusBadge(text: roleLabel(assigned), color: t.accent)
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            }
        }
    }

    private func roleLabel(_ role: TvRoomsAndLighting.FixtureRole) -> String {
        switch role {
        case .overhead: return "Overhead"
        case .tvBias: return "TV Bias"
        case .stripAccent: return "Strip Accent"
        case .pathway: return "Pathway"
        case .task: return "Task"
        }
    }
}

struct MediaSkinAndMusicAssistantCardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let activePlayers: [MediaDeviceItem]

    @State private var showPartyQueue = false

    private let skins: [(String, String)] = [
        ("modern", "Modern"),
        ("led", "LED Bar"),
        ("vfd", "VFD Retro"),
        ("vu", "VU Meter"),
    ]

    private var skinAccent: Color {
        switch app.config.mediaDisplaySkin {
        case "led": return Color(hex: 0x22C55E)
        case "vfd": return Color(hex: 0x2DD4BF)
        case "vu": return Color(hex: 0xF59E0B)
        default: return t.accent
        }
    }

    var body: some View {
        WcCard(padding: 16, activeTint: app.config.musicAssistantEnabled ? skinAccent : nil) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Display Skin & Music Assistant", subtitle: "Optional retro bars & direct Music Assistant link") {
                    WcChip("Party Queue", symbol: "party.popper.fill", active: !activePlayers.isEmpty, activeColor: skinAccent) {
                        showPartyQueue = true
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(skins, id: \.0) { id, label in
                        WcChip(label, active: app.config.mediaDisplaySkin == id, activeColor: skinAccent) {
                            app.configStore.update { $0.mediaDisplaySkin = id }
                            app.config = app.configStore.current
                        }
                    }
                }

                HStack(spacing: 4) {
                    ForEach(0..<12, id: \.self) { idx in
                        let height: CGFloat = CGFloat(((idx * 7) % 14) + 6)
                        RoundedRectangle(cornerRadius: app.config.mediaDisplaySkin == "modern" ? 3 : 1, style: .continuous)
                            .fill(skinAccent.opacity(0.4 + Double(idx % 5) * 0.14))
                            .frame(maxWidth: .infinity)
                            .frame(height: height)
                    }
                }
                .frame(height: 22, alignment: .bottom)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(Color.black.opacity(t.isDark ? 0.35 : 0.08)))

                Toggle(isOn: Binding(
                    get: { app.config.musicAssistantEnabled },
                    set: { on in
                        app.configStore.update { $0.musicAssistantEnabled = on }
                        app.config = app.configStore.current
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Direct Music Assistant Mode")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                        Text(app.config.musicAssistantUrl.isBlank ? "Uses Home Assistant media players until a server URL is set" : app.config.musicAssistantUrl)
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                    }
                }
                .tint(skinAccent)
            }
        }
        .sheet(isPresented: $showPartyQueue) {
            NavigationStack {
                ZStack {
                    t.canvas.ignoresSafeArea()
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            if activePlayers.isEmpty {
                                EmptyStateCard(symbol: "music.note", title: "Queue Ready", message: "Start playback on any speaker to manage party volume & skipping here.")
                            } else {
                                ForEach(activePlayers) { dev in
                                    if let ent = app.visibleEntities[dev.id] {
                                        WcCard(padding: 14) {
                                            HStack {
                                                VStack(alignment: .leading, spacing: 2) {
                                                    Text(dev.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                    Text(ent.str("media_title") ?? ent.state.capitalized).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                                }
                                                Spacer()
                                                WcChip("Next", symbol: "forward.fill") {
                                                    Task { try? await app.ha.callService(domain: "media_player", service: "media_next_track", entityId: dev.id) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        .padding(16)
                    }
                }
                .navigationTitle("Party Queue")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Done") { showPartyQueue = false }
                    }
                }
            }
            .environment(\.wcTokens, t)
        }
    }
}

struct WeatherEnsembleConfidenceCardView: View {
    @Environment(\.wcTokens) private var t

    let daily: [ForecastDay]

    var body: some View {
        let first = daily.first
        let highs = daily.prefix(3).compactMap(\.high)
        let precips = daily.prefix(3).compactMap(\.rainChance)
        let conf = EnergyArbiterAndReliability.computeEnsembleConfidence(
            dateIso: first.map { AppState.isoDayFormatter.string(from: Date(timeIntervalSince1970: Double($0.timeMs) / 1000.0)) } ?? "",
            deterministicMaxTemps: highs,
            ensembleMaxTemps: highs,
            ensemblePrecipMm: precips.map { $0 >= 40 ? 1.0 : 0.0 }
        )
        let badgeColor: Color = {
            switch conf.confidence {
            case .high: return t.accent2
            case .medium: return t.amber
            case .low: return t.alert
            }
        }()
        let soften = EnergyArbiterAndReliability.shouldSoftenAutomation(conf)

        WcCard(padding: 16, activeTint: soften ? t.amber : nil) {
            HStack(spacing: 12) {
                Image(systemName: soften ? "exclamationmark.triangle.fill" : "checkmark.seal.fill")
                    .foregroundStyle(badgeColor)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text("Forecast Confidence")
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                        StatusBadge(text: conf.confidence.rawValue.uppercased(), color: badgeColor)
                    }
                    Text(soften
                        ? "High temperature swing across upcoming days — weather automations are softened."
                        : "Outlook spread looks steady across the next 3 days.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                }
                Spacer()
            }
        }
    }
}

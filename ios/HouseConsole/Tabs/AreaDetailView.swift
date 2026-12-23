import SwiftUI
import HouseCore

/// Detailed control screen for a single Home Assistant Area (room), matching Android `AreaDetail.kt`.
struct AreaDetailView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let areaId: String

    @State private var showSaveMoodAlert = false
    @State private var moodName = ""
    @State private var lightsExpanded = false
    @State private var showLightsSheet = false
    @State private var showMoodPainter = false

    private var summary: AreaSummary? {
        app.areaSummaries.first(where: { $0.area.id == areaId })
    }

    private var areaEntities: [Entity] {
        app.visibleEntities.values
            .filter { app.haState.areaOf[$0.id] == areaId }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    private var lights: [Entity] {
        areaEntities.filter { $0.domain == "light" && $0.attrs["entity_id"] == nil }
    }

    private var roomScenes: [Entity] {
        areaEntities.filter { $0.domain == "scene" && $0.available }
    }

    private var climates: [Entity] {
        areaEntities.filter { $0.domain == "climate" && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
    }

    private var covers: [Entity] {
        areaEntities.filter { $0.domain == "cover" && !EntityResolver.isEvEntity(config: app.config, entityId: $0.id) }
    }

    private var fansAndSwitches: [Entity] {
        areaEntities.filter { ["fan", "switch", "input_boolean", "lock"].contains($0.domain) }
    }

    private var mediaPlayers: [Entity] {
        areaEntities.filter { $0.domain == "media_player" }
    }

    private var sensors: [Entity] {
        areaEntities.filter {
            ($0.domain == "sensor" || $0.domain == "binary_sensor") && $0.available
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                roomHeaderCard

                if let roomMould = app.visibleMouldRisks.first(where: { $0.areaId == areaId }) {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Humidity & Condensation")
                        RoomMouldRiskCard(risk: roomMould)
                    }
                }

                if !lights.isEmpty {
                    let onCount = lights.filter(\.isOn).count
                    let since = DomainHelpers.formatLightSince(lights)
                    let roomName = summary?.area.name ?? "Room"
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Text("LIGHTS")
                                .font(WcFont.label)
                                .tracking(1.1)
                                .foregroundStyle(t.inkMuted)
                            Spacer()
                            Button {
                                Haptics.selection()
                                showMoodPainter = true
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "paintpalette.fill")
                                        .font(.system(size: 11, weight: .semibold))
                                    Text("Mood")
                                        .font(WcFont.semiBold(12))
                                        .lineLimit(1)
                                }
                                .foregroundStyle(Color(hex: 0x8B5CF6))
                                .fixedSize(horizontal: true, vertical: false)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(Color(hex: 0x8B5CF6).opacity(t.isDark ? 0.18 : 0.11)))
                                .overlay(Capsule().strokeBorder(Color(hex: 0x8B5CF6).opacity(0.35), lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                            let pillTint = onCount > 0 ? t.amber : t.inkMuted
                            Button {
                                Haptics.selection()
                                showLightsSheet = true
                            } label: {
                                HStack(spacing: 3) {
                                    Text(onCount > 0 ? "\(onCount) of \(lights.count) on" : "Scenes")
                                        .font(WcFont.semiBold(12))
                                        .foregroundStyle(pillTint)
                                        .lineLimit(1)
                                    Image(systemName: "chevron.right")
                                        .font(.system(size: 10.5, weight: .semibold))
                                        .foregroundStyle(pillTint)
                                }
                                .fixedSize(horizontal: true, vertical: false)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(onCount > 0 ? t.amber.opacity(t.isDark ? 0.18 : 0.12) : t.sunken))
                                .overlay(Capsule().strokeBorder(onCount > 0 ? t.amber.opacity(0.35) : t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }

                        if lights.count == 1, let single = lights.first {
                            LightEntityCard(entity: single)
                        } else {
                            RoomLightsControlCard(
                                title: "All",
                                subtitle: onCount > 0 ? (since.map { "On · \($0)" } ?? "On") : "Off",
                                roomName: roomName,
                                lights: lights,
                                expanded: $lightsExpanded
                            )
                        }
                    }
                    .sheet(isPresented: $showLightsSheet) {
                        RoomLightsSheet(
                            title: "Lights",
                            roomName: roomName,
                            lights: lights,
                            haScenes: roomScenes
                        )
                    }
                    .sheet(isPresented: $showMoodPainter) {
                        MoodPainterSheet(
                            roomName: roomName,
                            lights: lights,
                            covers: covers
                        ) { palette, calls in
                            app.executeServiceCalls(calls, undoLabel: "Painted \(roomName) · \(palette.name)")
                        }
                        .environment(\.wcTokens, t)
                    }
                }

                if !climates.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Climate")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 300, maximum: 520), spacing: 12)], spacing: 12) {
                            ForEach(climates) { climate in
                                ClimateEntityCard(entity: climate)
                            }
                        }
                    }
                }

                if !covers.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Blinds & Covers")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 280, maximum: 480), spacing: 12)], spacing: 12) {
                            ForEach(covers) { cover in
                                CoverEntityCard(entity: cover)
                            }
                        }
                    }
                }

                if !fansAndSwitches.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Switches, Fans & Locks")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 240, maximum: 440), spacing: 10)], spacing: 10) {
                            ForEach(fansAndSwitches) { entity in
                                DeviceEntityRowCard(entity: entity)
                            }
                        }
                    }
                }

                if !mediaPlayers.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Media")
                        ForEach(mediaPlayers) { mp in
                            mediaRow(mp)
                        }
                    }
                }

                if !sensors.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Sensors")
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 145, maximum: 220), spacing: 10)], spacing: 10) {
                            ForEach(sensors.prefix(16)) { sensor in
                                sensorTile(sensor)
                            }
                        }
                    }
                }

                if lights.isEmpty && climates.isEmpty && covers.isEmpty && fansAndSwitches.isEmpty && mediaPlayers.isEmpty && sensors.isEmpty && roomMould == nil {
                    EmptyStateCard(
                        symbol: "tray",
                        title: "No Entities in This Room",
                        message: "No visible Home Assistant entities are assigned to this area yet."
                    )
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .alert("Save Room Mood", isPresented: $showSaveMoodAlert) {
            TextField("Mood name", text: $moodName)
            Button("Save") {
                app.captureMood(name: moodName, areaId: areaId)
                moodName = ""
            }
            Button("Cancel", role: .cancel) { moodName = "" }
        } message: {
            Text("Captures this room's lights, blinds, fans, and switches as a reusable household mood.")
        }
    }

    private var roomHeaderCard: some View {
        let lit = (summary?.lightsOn ?? 0) > 0
        let roomName = summary?.area.name ?? "Room"
        return WcCard(padding: 18, activeTint: lit ? t.amber : nil) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    if let temp = summary?.tempText {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(temp)
                                .font(WcFont.headlineLg)
                                .foregroundStyle(t.ink)
                            Text("TEMPERATURE")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                        }
                    }
                    if let hum = summary?.humidity {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(Int(hum))%")
                                .font(WcFont.headlineLg)
                                .foregroundStyle(t.ink)
                            Text("HUMIDITY")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                        }
                        .padding(.leading, 12)
                    }
                    Spacer()
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    if let summary, summary.lights > 0 {
                        WcChip(
                            lit ? "Turn Lights Off" : "Turn Lights On",
                            symbol: lit ? "lightbulb.slash.fill" : "lightbulb.fill",
                            active: lit,
                            activeColor: t.amber
                        ) {
                            app.setRoomLights(roomName: roomName, lightIds: summary.lightIds, turnOn: !lit)
                        }
                    }

                    WcChip("Save Room Mood", symbol: "sparkles") {
                        moodName = "\(roomName) Mood"
                        showSaveMoodAlert = true
                    }

                }
            }
        }
    }

    private func mediaRow(_ mp: Entity) -> some View {
        let playing = mp.state == "playing"
        return WcCard(padding: 14, cornerRadius: 18, activeTint: playing ? t.accent : nil) {
            HStack(spacing: 12) {
                Image(systemName: playing ? "speaker.wave.3.fill" : "speaker.fill")
                    .font(.system(size: 18))
                    .foregroundStyle(playing ? t.accent : t.inkMuted)
                VStack(alignment: .leading, spacing: 2) {
                    Text(mp.name)
                        .font(WcFont.bodyMedium)
                        .foregroundStyle(t.ink)
                    Text(mp.str("media_title") ?? mp.state.capitalized)
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                        .lineLimit(1)
                }
                Spacer()
                Button {
                    Haptics.light()
                    Task {
                        try? await app.ha.callService(
                            domain: "media_player",
                            service: "media_play_pause",
                            entityId: mp.id
                        )
                    }
                } label: {
                    Image(systemName: playing ? "pause.fill" : "play.fill")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(t.ink)
                        .frame(width: 36, height: 36)
                        .background(Circle().fill(t.sunken))
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func sensorTile(_ sensor: Entity) -> some View {
        let unit = sensor.str("unit_of_measurement") ?? ""
        let valText = unit.isEmpty ? sensor.state.replacingOccurrences(of: "_", with: " ").capitalized : "\(sensor.state) \(unit)"
        return WcCard(padding: 12, cornerRadius: 16) {
            VStack(alignment: .leading, spacing: 4) {
                Text(sensor.name)
                    .font(WcFont.micro)
                    .foregroundStyle(t.inkMuted)
                    .lineLimit(2)
                Text(valText)
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(t.ink)
                    .lineLimit(1)
            }
        }
    }
}

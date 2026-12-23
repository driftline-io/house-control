import SwiftUI
import HouseCore

/// Floor-grouped adaptive Bento room grid matching Android `Areas.kt`.
struct AreasTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @State private var activeLens: SpatialLens = .standard
    @State private var show2dFloorplan = false

    private struct FloorGroup: Identifiable {
        let id: String
        let title: String
        let level: Int
        let rooms: [AreaSummary]
    }

    private var lensSnapshots: [String: AreaLensSnapshot] {
        guard activeLens != .standard else { return [:] }
        return SpatialLensEngine.evaluateAreas(
            lens: activeLens,
            config: app.config,
            entities: app.visibleEntities,
            areas: app.haState.areas,
            areaOf: app.haState.areaOf
        )
    }

    private var floorGroups: [FloorGroup] {
        let hidePrivate = LifeEventModesEngine.shouldHidePrivateAreasOnWall(config: app.config)
        let filtered = hidePrivate
            ? app.areaSummaries.filter { !($0.area.name.lowercased().contains("bed") || $0.area.name.lowercased().contains("master") || $0.area.name.lowercased().contains("nursery")) }
            : app.areaSummaries
        let grouped = Dictionary(grouping: filtered) { $0.area.floor ?? "Rooms" }
        return grouped.map { key, items in
            let level = items.map(\.area.floorLevel).min() ?? 99
            return FloorGroup(
                id: key,
                title: key,
                level: level,
                rooms: items.sorted { $0.area.name.lowercased() < $1.area.name.lowercased() }
            )
        }.sorted { lhs, rhs in
            if lhs.level != rhs.level { return lhs.level < rhs.level }
            return lhs.title.lowercased() < rhs.title.lowercased()
        }
    }

    var body: some View {
        let snapshots = lensSnapshots
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if !app.areaSummaries.isEmpty {
                    HStack(spacing: 8) {
                        WcChip("Room Grid", symbol: "square.grid.2x2", active: !show2dFloorplan) {
                            Haptics.selection()
                            show2dFloorplan = false
                        }
                        WcChip("2D Floorplan", symbol: "map.fill", active: show2dFloorplan) {
                            Haptics.selection()
                            show2dFloorplan = true
                        }
                    }
                }

                if show2dFloorplan {
                    SpatialFloorplanView()
                } else {
                // #9 Switchable Live Data Lenses bar
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(SpatialLens.allCases) { lens in
                            let selected = activeLens == lens
                            WcChip(lens.label, symbol: lens.symbol, active: selected) {
                                Haptics.selection()
                                activeLens = lens
                            }
                        }
                    }
                }

                if floorGroups.isEmpty {
                    EmptyStateCard(
                        symbol: "square.grid.2x2",
                        title: app.areaSummaries.isEmpty ? "No Areas Found" : "All Areas Hidden",
                        message: app.areaSummaries.isEmpty
                            ? "Assign devices and entities to Areas in Home Assistant to see your rooms here."
                            : "Private bedrooms are currently hidden on this wall console."
                    )
                } else {
                    ForEach(floorGroups) { group in
                        VStack(alignment: .leading, spacing: 10) {
                            WcSectionHeader(group.title, subtitle: "\(group.rooms.count) rooms")
                            LazyVGrid(
                                columns: [GridItem(.adaptive(minimum: 165, maximum: 280), spacing: 12)],
                                spacing: 12
                            ) {
                                ForEach(group.rooms) { summary in
                                    let snap = snapshots[summary.area.id]
                                    AreaSummaryCard(summary: summary, lensSnapshot: snap) {
                                        if activeLens == .audio,
                                           let s = snap,
                                           s.canReceiveAudioHandoff,
                                           let src = s.activeSourceSpeakerId,
                                           let dst = s.roomSpeakerId {
                                            Haptics.medium()
                                            app.handoffAudio(sourceSpeakerId: src, targetSpeakerId: dst)
                                        } else {
                                            Haptics.selection()
                                            app.focusedAreaId = summary.area.id
                                        }
                                    } onToggleLights: {
                                        app.setRoomLights(
                                            roomName: summary.area.name,
                                            lightIds: summary.lightIds,
                                            turnOn: summary.lightsOn == 0
                                        )
                                    }
                                }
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
    }
}

// MARK: - Reusable Area Summary Card

struct AreaSummaryCard: View {
    @Environment(\.wcTokens) private var t

    let summary: AreaSummary
    var lensSnapshot: AreaLensSnapshot? = nil
    let onOpen: () -> Void
    let onToggleLights: () -> Void

    private var lensAccent: Color {
        guard let snap = lensSnapshot else { return summary.lightsOn > 0 ? t.amber : t.inkMuted }
        switch snap.tone {
        case 1: return WcTokens.skyHex
        case 2: return t.amber
        case 3: return t.alert
        case 4: return Color(hex: 0x8B5CF6)
        case 5: return t.accent2
        default: return t.inkMuted
        }
    }

    var body: some View {
        let lit = lensSnapshot != nil ? (lensSnapshot?.tone ?? 0) != 0 : summary.lightsOn > 0
        let accent = lensAccent

        Button(action: onOpen) {
            WcCard(padding: 16, cornerRadius: 22, activeTint: lit ? accent : nil) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .top) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 12, style: .continuous)
                                .fill((lit ? accent : t.accent).opacity(0.16))
                                .frame(width: 38, height: 38)
                            Image(systemName: Self.roomSymbol(summary.area.name))
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundStyle(lit ? accent : t.inkMuted)
                        }

                        Spacer(minLength: 6)

                        if let snap = lensSnapshot, !snap.badgeText.isEmpty {
                            StatusBadge(text: snap.badgeText, color: lit ? accent : t.inkDim)
                        } else if summary.lights > 0 {
                            Button {
                                onToggleLights()
                            } label: {
                                Image(systemName: lit ? "lightbulb.fill" : "lightbulb")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(lit ? Color(hex: 0x111315) : t.inkMuted)
                                    .frame(width: 32, height: 32)
                                    .background(Circle().fill(lit ? t.amber : t.sunken))
                            }
                            .buttonStyle(.plain)
                            .accessibilityLabel("Toggle \(summary.area.name) lights")
                        }
                    }

                    VStack(alignment: .leading, spacing: 3) {
                        Text(summary.area.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)

                        if let snap = lensSnapshot {
                            Text(snap.subText)
                                .font(WcFont.bodySm)
                                .foregroundStyle(lit ? t.ink.opacity(0.8) : t.inkMuted)
                                .lineLimit(1)
                        } else {
                            HStack(spacing: 8) {
                                if let temp = summary.tempText {
                                    Label(temp, systemImage: "thermometer.medium")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                }
                                if let hum = summary.humidity {
                                    Text("\(Int(hum))%")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkDim)
                                        .lineLimit(1)
                                }
                            }
                        }
                    }

                    if let snap = lensSnapshot {
                        let clampedIntensity = min(max(snap.intensity, 0), 1)
                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule().fill(t.sunken)
                                if clampedIntensity > 0 {
                                    Capsule().fill(accent).frame(width: min(geo.size.width, max(4, geo.size.width * clampedIntensity)))
                                }
                            }
                        }
                        .frame(height: 4)
                    } else {
                        HStack(spacing: 6) {
                            if summary.lights > 0 {
                                StatusBadge(
                                    text: lit ? "\(summary.lightsOn)/\(summary.lights) ON" : "OFF",
                                    color: lit ? t.amber : t.inkDim
                                )
                            }
                            if summary.climatesActive > 0 {
                                StatusBadge(text: "AC", color: WcTokens.skyHex)
                            }
                            if !summary.coverText.isEmpty {
                                Text(summary.coverText)
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                                    .lineLimit(1)
                            }
                        }
                    }
                }
            }
        }
        .buttonStyle(.plain)
    }

    static func roomSymbol(_ name: String) -> String {
        let low = name.lowercased()
        if low.contains("kitchen") { return "fork.knife" }
        if low.contains("bed") || low.contains("master") || low.contains("guest") { return "bed.double.fill" }
        if low.contains("bath") || low.contains("ensuite") || low.contains("toilet") { return "shower.fill" }
        if low.contains("living") || low.contains("lounge") || low.contains("family") || low.contains("theatre") { return "sofa.fill" }
        if low.contains("office") || low.contains("study") { return "desktopcomputer" }
        if low.contains("garage") || low.contains("car") { return "car.fill" }
        if low.contains("laundry") { return "washer.fill" }
        if low.contains("pool") || low.contains("patio") || low.contains("deck") || low.contains("alfresco") || low.contains("garden") || low.contains("yard") || low.contains("outdoor") {
            return "leaf.fill"
        }
        if low.contains("hall") || low.contains("entry") || low.contains("porch") || low.contains("stair") {
            return "door.left.hand.open"
        }
        if low.contains("dining") { return "chair.lounge.fill" }
        return "square.grid.2x2.fill"
    }
}

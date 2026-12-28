import SwiftUI
import HouseCore

/// Blinds, shades & garage covers tab matching Android `Covers.kt` with Recent / A–Z sort,
/// Open/Stop/Close controls, and live position sliders.
struct CoversTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    private var sortMode: TabSortMode {
        app.sortMode(for: "covers")
    }

    private var sortedCovers: [Entity] {
        TabSort.sortByMode(
            app.houseCovers,
            mode: sortMode,
            nameOf: \.name,
            lastUsedSecOf: { entity in
                TabSort.effectiveLastUsedSec(
                    entity: entity,
                    localTouches: app.recencyTouches,
                    historyTimes: app.recencyHistoryTimes
                )
            }
        )
    }

    private var openCount: Int {
        app.houseCovers.filter { $0.state == "open" || $0.state == "opening" }.count
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if sortedCovers.isEmpty {
                    EmptyStateCard(
                        symbol: "blinds.horizontal.closed",
                        title: "No Covers Found",
                        message: "Motorized blinds, curtains, shutters, and garage doors from Home Assistant will appear here."
                    )
                } else {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 8) {
                            Text(openCount == 0 ? "All closed" : "\(openCount) of \(app.houseCovers.count) open")
                                .font(WcFont.bodyMedium)
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                            Spacer(minLength: 6)
                            TabSortPill(mode: sortMode) {
                                app.toggleSortMode(for: "covers")
                            }
                        }
                        WcFlowLayout(spacing: 8, lineSpacing: 8) {
                            WcChip("Open All", symbol: "chevron.up") {
                                app.setAllCovers(open: true)
                            }
                            WcChip("Close All", symbol: "chevron.down") {
                                app.setAllCovers(open: false)
                            }
                        }
                    }

                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 290, maximum: 500), spacing: 12)],
                        spacing: 12
                    ) {
                        ForEach(sortedCovers) { cover in
                            CoverEntityCard(entity: cover)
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

// MARK: - Reusable Cover Card

struct CoverEntityCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let entity: Entity

    @State private var positionDraft: Double?
    @State private var confirmOpenGarage: Bool = false

    private var isOpen: Bool {
        entity.state == "open" || entity.state == "opening"
    }

    var body: some View {
        let currentPos = entity.int("current_position")
        let shownPos = positionDraft.map { Int($0.rounded()) } ?? currentPos
        let status = DomainHelpers.coverStatus(entity)

        WcCard(padding: 18, cornerRadius: 22, activeTint: isOpen ? t.accent : nil) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill((isOpen ? t.accent : t.inkMuted).opacity(0.16))
                            .frame(width: 40, height: 40)
                        Image(systemName: symbolForCover)
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(isOpen ? t.accent : t.inkMuted)
                    }

                    VStack(alignment: .leading, spacing: 2) {
                        Text(entity.name)
                            .font(WcFont.title)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text({
                            if let pos = shownPos, positionDraft != nil { return "\(pos)% open" }
                            return status
                        }())
                            .font(WcFont.bodySm)
                            .foregroundStyle(isOpen ? t.accent : t.inkMuted)
                            .lineLimit(1)
                    }

                    Spacer()
                }

                // Open / Stop / Close segmented actions
                HStack(spacing: 8) {
                    coverActionButton("Open", symbol: "chevron.up", active: entity.state == "open") {
                        if DomainHelpers.coverRequiresHoldToOpen(entity) {
                            confirmOpenGarage = true
                        } else {
                            app.controlCover(entity, service: "open_cover")
                        }
                    }
                    .confirmationDialog(
                        "Open \(entity.name)?",
                        isPresented: $confirmOpenGarage,
                        titleVisibility: .visible
                    ) {
                        Button("Open \(entity.name)", role: .destructive) {
                            app.controlCover(entity, service: "open_cover")
                        }
                        Button("Cancel", role: .cancel) {}
                    } message: {
                        Text("Confirm before opening a garage, gate, or entry door.")
                    }
                    coverActionButton("Stop", symbol: "stop.fill", active: false) {
                        app.controlCover(entity, service: "stop_cover")
                    }
                    coverActionButton("Close", symbol: "chevron.down", active: entity.state == "closed") {
                        app.controlCover(entity, service: "close_cover")
                    }
                }

                // Position slider if supported
                if let currentPos {
                    VStack(spacing: 4) {
                        HStack {
                            Text("POSITION")
                                .font(WcFont.label)
                                .tracking(0.8)
                                .foregroundStyle(t.inkDim)
                            Spacer()
                            Text("\(shownPos ?? currentPos)%")
                                .font(WcFont.bodySmSemi)
                                .monospacedDigit()
                                .foregroundStyle(t.inkMuted)
                        }
                        Slider(
                            value: Binding(
                                get: { positionDraft ?? Double(currentPos) },
                                set: { positionDraft = $0 }
                            ),
                            in: 0...100,
                            step: 5,
                            onEditingChanged: { editing in
                                if !editing, let committed = positionDraft {
                                    positionDraft = nil
                                    app.setCoverPosition(entity, position: Int(committed.rounded()))
                                }
                            }
                        )
                        .tint(t.accent)
                    }
                }
            }
        }
    }

    private var symbolForCover: String {
        let dc = (entity.str("device_class") ?? "").lowercased()
        if dc == "garage" {
            return isOpen ? "door.garage.open" : "door.garage.closed"
        }
        return isOpen ? "blinds.horizontal.open" : "blinds.horizontal.closed"
    }

    private func coverActionButton(
        _ title: String,
        symbol: String,
        active: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            action()
        } label: {
            HStack(spacing: 5) {
                Image(systemName: symbol)
                    .font(.system(size: 12, weight: .bold))
                Text(title)
                    .font(WcFont.bodySmSemi)
            }
            .foregroundStyle(active ? .white : t.ink)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(active ? t.accent : t.sunken))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(active ? Color.clear : t.border, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .disabled(!entity.available)
    }
}

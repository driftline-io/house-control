import SwiftUI
import HouseCore

/// Instant searchable entity launcher across all visible Home Assistant entities.
struct QuickSearchView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var query = ""
    @State private var compoundRan = false
    @FocusState private var searchFocused: Bool

    private var compoundPlan: CompoundConciergeEngine.CompoundPlan? {
        guard !app.forcedKidMode, app.activeAccessPolicy == nil, query.trimmingCharacters(in: .whitespacesAndNewlines).count >= 5 else {
            return nil
        }
        let plan = CompoundConciergeEngine.parse(
            query: query,
            config: app.config,
            entities: app.visibleEntities,
            areas: app.haState.areas,
            areaOf: app.haState.areaOf
        )
        return plan.steps.isEmpty ? nil : plan
    }

    private static let controllableDomains: Set<String> = [
        "light", "switch", "fan", "cover", "climate", "lock", "vacuum", "scene", "script", "input_boolean", "button",
    ]

    private var results: [Entity] {
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let pool = app.visibleEntities.values.filter { e in
            if q.isEmpty {
                return Self.controllableDomains.contains(e.domain)
            }
            let areaName = app.haState.areaOf[e.id]
                .flatMap { aid in app.haState.areas.first(where: { $0.id == aid })?.name } ?? ""
            return e.name.lowercased().contains(q)
                || e.id.lowercased().contains(q)
                || areaName.lowercased().contains(q)
        }
        return pool
            .sorted { lhs, rhs in
                let la = lhs.isOn ? 0 : 1
                let ra = rhs.isOn ? 0 : 1
                if q.isEmpty && la != ra { return la < ra }
                return lhs.name.lowercased() < rhs.name.lowercased()
            }
            .prefix(60)
            .map { $0 }
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                VStack(spacing: 12) {
                    HStack(spacing: 10) {
                        Image(systemName: "magnifyingglass")
                            .foregroundStyle(t.inkMuted)
                        TextField("Search lights, rooms, blinds, switches…", text: $query)
                            .focused($searchFocused)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        if !query.isEmpty {
                            Button {
                                query = ""
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .foregroundStyle(t.inkDim)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(12)
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
                    .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                    .padding(.horizontal, 16)
                    .padding(.top, 8)

                    ScrollView {
                        LazyVStack(spacing: 8) {
                            if let plan = compoundPlan {
                                CompoundActionPlanCardView(plan: plan, alreadyRan: compoundRan) {
                                    app.executeCompoundPlan(plan)
                                    compoundRan = true
                                }
                                .padding(.bottom, 6)
                            }
                            if results.isEmpty && compoundPlan == nil {
                                EmptyStateCard(
                                    symbol: "magnifyingglass",
                                    title: query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                        ? "No Controllable Devices"
                                        : "No Matching Devices",
                                    message: query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                        ? "Lights, switches, blinds, and scenes from Home Assistant will appear here."
                                        : "Try searching by room name, device name, or entity ID."
                                )
                                .padding(.top, 12)
                            } else {
                                ForEach(results) { entity in
                                    searchRow(entity)
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 24)
                    }
                }
            }
            .onChange(of: query) { _, _ in compoundRan = false }
            .navigationTitle("Quick Search")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
            .onAppear { searchFocused = true }
        }
    }

    private func searchRow(_ entity: Entity) -> some View {
        let pinned = app.config.entities.pinnedFavorites.contains(entity.id)
        let areaId = app.haState.areaOf[entity.id]
        let areaName = areaId.flatMap { aid in app.haState.areas.first(where: { $0.id == aid })?.name }
        let controllable = Self.controllableDomains.contains(entity.domain)

        return HStack(spacing: 12) {
            ZStack {
                Circle()
                    .fill((entity.isOn ? t.amber : t.accent).opacity(0.16))
                    .frame(width: 38, height: 38)
                Image(systemName: symbolForDomain(entity.domain, isOn: entity.isOn))
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(entity.isOn ? t.amber : t.inkMuted)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(entity.name)
                    .font(WcFont.bodyMedium)
                    .foregroundStyle(t.ink)
                    .lineLimit(1)
                HStack(spacing: 6) {
                    Text(entity.state.replacingOccurrences(of: "_", with: " ").capitalized)
                        .font(WcFont.bodySm)
                        .foregroundStyle(entity.isOn ? t.amber : t.inkMuted)
                        .lineLimit(1)
                    if let areaName, !areaName.isEmpty {
                        Text("· \(areaName)")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkDim)
                            .lineLimit(1)
                    }
                }
            }

            Spacer(minLength: 6)

            Button {
                app.togglePinnedFavorite(entity.id)
            } label: {
                Image(systemName: pinned ? "star.fill" : "star")
                    .font(.system(size: 15))
                    .foregroundStyle(pinned ? t.amber : t.inkDim)
                    .frame(width: 34, height: 34)
            }
            .buttonStyle(.plain)

            if controllable {
                let risky = (entity.domain == "lock" && entity.state != "unlocked") ||
                    (entity.domain == "cover" && entity.state != "open" && ["garage", "gate"].contains(entity.str("device_class") ?? ""))
                if risky {
                    Text("Hold to \(actionLabel(for: entity))")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(t.sunken))
                        .onLongPressGesture(minimumDuration: 0.7) { app.toggleEntity(entity) }
                } else {
                    Button {
                        app.toggleEntity(entity)
                    } label: {
                        Text(actionLabel(for: entity))
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(entity.isOn ? Color(hex: 0x111315) : t.ink)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .background(Capsule().fill(entity.isOn ? t.amber : t.sunken))
                    }
                    .buttonStyle(.plain)
                }
            } else if let areaId {
                Button {
                    app.focusedAreaId = areaId
                    app.activeTab = .areas
                    dismiss()
                } label: {
                    Text("Room")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.accent)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(Capsule().fill(t.accent.opacity(0.14)))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: 1))
    }

    private func actionLabel(for entity: Entity) -> String {
        switch entity.domain {
        case "scene", "script", "button": return "Run"
        case "lock": return entity.state == "locked" ? "Unlock" : "Lock"
        case "cover": return (entity.state == "open" || entity.state == "opening") ? "Close" : "Open"
        default: return entity.isOn ? "Off" : "On"
        }
    }

    private func symbolForDomain(_ domain: String, isOn: Bool) -> String {
        switch domain {
        case "light": return isOn ? "lightbulb.fill" : "lightbulb"
        case "climate": return "thermometer.medium"
        case "cover": return "blinds.horizontal.closed"
        case "fan": return "fan.fill"
        case "lock": return "lock.fill"
        case "vacuum": return "bubbles.and.sparkles.fill"
        case "scene", "script": return "sparkles"
        case "switch", "input_boolean": return "power"
        default: return "sensor.fill"
        }
    }
}

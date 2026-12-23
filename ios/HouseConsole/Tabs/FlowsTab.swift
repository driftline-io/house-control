import SwiftUI
import HouseCore

/// Unified Flows, House Activity Timeline & Home Assistant Automations tab
/// matching Android `FlowsAndTimelineUi.kt`.
struct FlowsTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    private enum Section: Int, CaseIterable, Identifiable {
        case timeline = 0
        case flows = 1
        case automations = 2

        var id: Int { rawValue }
    }

    @State private var section: Section = .timeline
    @State private var logbook: [LogbookEntry] = []
    @State private var loadingLog = false
    @State private var timelineFilter = "All"
    @State private var timelineQuery = ""
    @State private var autoQuery = ""
    @State private var showNewFlowSheet = false
    @State private var dismissedGhostIds: Set<String> = Set(UserDefaults.standard.stringArray(forKey: "dismissed_ghost_automations") ?? [])

    private var automations: [Entity] {
        let q = autoQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return app.visibleEntities.values
            .filter { e in
                guard e.domain == "automation" else { return false }
                if !q.isEmpty && !e.name.lowercased().contains(q) && !e.id.lowercased().contains(q) {
                    return false
                }
                return true
            }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                sectionSwitcher

                switch section {
                case .timeline:
                    timelineSection
                case .flows:
                    flowsSection
                case .automations:
                    automationsSection
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .task(id: app.haState.link) {
            if app.haState.link == .online && logbook.isEmpty {
                await refreshLogbook()
            }
        }
        .sheet(isPresented: $showNewFlowSheet) {
            NewHouseFlowSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }

    // MARK: - Section Switcher

    private var sectionSwitcher: some View {
        let labels: [(Section, String)] = [
            (.timeline, "Timeline"),
            (.flows, "Flows (\(app.config.entities.flows.count))"),
            (.automations, "Automations (\(automations.count))"),
        ]
        return WcCard(padding: 6, cornerRadius: 18) {
            HStack(spacing: 4) {
                ForEach(labels, id: \.0.id) { item, label in
                    let active = section == item
                    Button {
                        Haptics.selection()
                        section = item
                    } label: {
                        Text(label)
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(active ? t.ink : t.inkMuted)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 9)
                            .background(
                                RoundedRectangle(cornerRadius: 13, style: .continuous)
                                    .fill(active ? t.sunken : Color.clear)
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Timeline Section

    private struct UnifiedTimelineRow: Identifiable {
        let id: String
        let whenMs: Int64
        let title: String
        let detail: String
        let category: String
        let entityId: String?
        let contextName: String?
        let brainEntry: BrainLogEntry?
    }

    private var timelineSection: some View {
        let filters = ["All", "Brain", "Lights", "Climate", "Covers", "Security", "Automations"]
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let brainWindowMs: Int64 = timelineFilter == "Brain" ? 7 * 86_400_000 : 24 * 3_600_000

        var merged: [UnifiedTimelineRow] = app.brainLog
            .filter { nowMs - $0.ts <= brainWindowMs }
            .map { b in
                let sub = [
                    "House Brain · \(BrainLogSync.kindLabel(b.kind))",
                    b.areaName.isEmpty ? nil : b.areaName,
                    b.device.isEmpty ? nil : b.device,
                ].compactMap { $0 }.joined(separator: " · ")
                return UnifiedTimelineRow(
                    id: "brain:\(b.id):\(b.ts)",
                    whenMs: b.ts,
                    title: b.title,
                    detail: sub,
                    category: "Brain",
                    entityId: b.entityIds.first,
                    contextName: nil,
                    brainEntry: b
                )
            }

        merged.append(contentsOf: logbook
            .filter { $0.name.caseInsensitiveCompare("House Brain") != .orderedSame }
            .enumerated()
            .map { idx, entry in
                let dom = (entry.domain ?? "").lowercased()
                let cat: String = {
                    switch dom {
                    case "light": return "Lights"
                    case "climate": return "Climate"
                    case "cover": return "Covers"
                    case "lock", "alarm_control_panel", "binary_sensor": return "Security"
                    case "automation", "script": return "Automations"
                    default: return "All"
                    }
                }()
                return UnifiedTimelineRow(
                    id: "lb:\(idx):\(entry.whenMs)",
                    whenMs: entry.whenMs,
                    title: entry.name,
                    detail: entry.message,
                    category: cat,
                    entityId: entry.entityId,
                    contextName: entry.contextName,
                    brainEntry: nil
                )
            }
        )
        merged.sort { $0.whenMs > $1.whenMs }

        let q = timelineQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = merged.filter { row in
            if timelineFilter != "All" && row.category != timelineFilter { return false }
            if !q.isEmpty {
                let hit = row.title.lowercased().contains(q)
                    || row.detail.lowercased().contains(q)
                    || (row.entityId?.lowercased().contains(q) == true)
                    || (row.brainEntry?.reason.lowercased().contains(q) == true)
                    || (row.brainEntry?.actions.contains { $0.lowercased().contains(q) } == true)
                if !hit { return false }
            }
            return true
        }

        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 8) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(filters, id: \.self) { f in
                            WcChip(f, active: timelineFilter == f, activeColor: f == "Brain" ? Color(hex: 0x6366F1) : t.accent) {
                                timelineFilter = f
                            }
                        }
                    }
                }
                WcChip("Full Log", symbol: "brain.head.profile", active: true, activeColor: Color(hex: 0x6366F1)) {
                    app.openBrainLog()
                }
                .fixedSize(horizontal: true, vertical: false)
                Button {
                    Task {
                        await refreshLogbook()
                        await app.refreshBrainLog()
                    }
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(t.ink)
                        .frame(width: 36, height: 36)
                        .background(Circle().fill(t.surface))
                        .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                }
                .buttonStyle(.plain)
            }

            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(t.inkMuted)
                TextField("Search activity, device, or why…", text: $timelineQuery)
                    .font(WcFont.body)
                    .foregroundStyle(t.ink)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            }
            .padding(11)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.border, lineWidth: 1))

            WcCard(padding: 16) {
                if loadingLog && filtered.isEmpty {
                    ProgressView().frame(maxWidth: .infinity).padding(.vertical, 20)
                } else if filtered.isEmpty {
                    Text(timelineFilter == "Brain" ? "No House Brain actions recorded in the last 7 days." : "No activity entries match your filter.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .padding(.vertical, 16)
                } else {
                    VStack(spacing: 10) {
                        ForEach(Array(filtered.prefix(60).enumerated()), id: \.element.id) { idx, row in
                            let dt = Date(timeIntervalSince1970: Double(row.whenMs) / 1000.0)
                            HStack(alignment: .top, spacing: 10) {
                                Text(dt, format: .dateTime.hour().minute())
                                    .font(WcFont.micro)
                                    .monospacedDigit()
                                    .foregroundStyle(t.inkDim)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.85)
                                    .frame(width: 52, alignment: .leading)
                                    .padding(.top, 2)

                                VStack(alignment: .leading, spacing: 3) {
                                    Text(row.title)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(2)
                                    Text(row.detail)
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                    if let brain = row.brainEntry, !brain.reason.isEmpty {
                                        Text("Why: \(brain.reason)")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.ink)
                                            .padding(.horizontal, 8)
                                            .padding(.vertical, 5)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                            .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(Color(hex: 0x6366F1).opacity(0.11)))
                                    }
                                    if let brain = row.brainEntry, !brain.actions.isEmpty {
                                        Text(brain.actions.prefix(4).joined(separator: " · "))
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.inkDim)
                                            .lineLimit(2)
                                    }
                                    if let ctx = row.contextName, !ctx.isEmpty {
                                        Text("Triggered by \(ctx)")
                                            .font(WcFont.micro)
                                            .foregroundStyle(t.inkDim)
                                    }
                                }
                                Spacer()
                                if let brain = row.brainEntry, !brain.undo.isEmpty {
                                    Button {
                                        app.undoBrainEntry(brain)
                                    } label: {
                                        Image(systemName: "arrow.uturn.backward")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundStyle(Color(hex: 0x6366F1))
                                            .frame(width: 30, height: 30)
                                            .background(Circle().fill(Color(hex: 0x6366F1).opacity(0.14)))
                                    }
                                    .buttonStyle(.plain)
                                } else if let eid = row.entityId, let entity = app.haState.entities[eid],
                                   ["light", "switch", "fan", "cover"].contains(entity.domain) {
                                    Button {
                                        app.toggleEntity(entity)
                                    } label: {
                                        Image(systemName: "arrow.uturn.backward")
                                            .font(.system(size: 12, weight: .semibold))
                                            .foregroundStyle(t.accent)
                                            .frame(width: 30, height: 30)
                                            .background(Circle().fill(t.accent.opacity(0.14)))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            if idx < min(filtered.count, 60) - 1 {
                                Divider().overlay(t.border)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Household Flows Section

    private var flowsSection: some View {
        let ghosts = GhostAutomationEngine.suggestGhosts(
            habitSuggestions: app.habitSuggestions,
            entities: app.visibleEntities,
            existingFlows: app.config.entities.flows,
            dismissedIds: dismissedGhostIds
        )
        return VStack(alignment: .leading, spacing: 12) {
            if !ghosts.isEmpty && !app.isRestrictedSession {
                WcCard(padding: 16, activeTint: t.accent2) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("GHOST AUTOMATIONS · LEARNED HABITS")
                            .font(WcFont.micro)
                            .foregroundStyle(t.accent2)
                        ForEach(ghosts) { g in
                            VStack(alignment: .leading, spacing: 8) {
                                Text(g.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                Text(g.subtitle).font(WcFont.micro).foregroundStyle(t.inkMuted)
                                HStack(spacing: 8) {
                                    WcChip("Try 3 days", active: true, activeColor: t.accent) {
                                        var ec = app.config.entities
                                        ec.flows.append(GhostAutomationEngine.buildTrialFlow(g))
                                        app.saveEntityConfig(ec)
                                    }
                                    WcChip("Keep Always", active: true, activeColor: t.accent2) {
                                        var ec = app.config.entities
                                        ec.flows.append(GhostAutomationEngine.buildPermanentFlow(g))
                                        app.saveEntityConfig(ec)
                                    }
                                    WcChip("Dismiss") {
                                        dismissedGhostIds.insert(g.id)
                                        UserDefaults.standard.set(Array(dismissedGhostIds), forKey: "dismissed_ghost_automations")
                                    }
                                }
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        }
                    }
                }
            }

            HStack {
                WcSectionHeader("Household Flows", subtitle: "Synced via shared Home Assistant config")
                WcChip("New Flow", symbol: "plus", active: true, activeColor: t.accent) {
                    showNewFlowSheet = true
                }
                .fixedSize(horizontal: true, vertical: false)
            }

            if app.config.entities.flows.isEmpty {
                EmptyStateCard(
                    symbol: "wand.and.stars",
                    title: "No Household Flows Yet",
                    message: "Build quick When → Then flows that sync across every iOS and Android console in your home.",
                    actionTitle: "Create First Flow",
                    action: { showNewFlowSheet = true }
                )
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 300, maximum: 520), spacing: 12)], spacing: 12) {
                    ForEach(app.config.entities.flows) { flow in
                        flowCard(flow)
                    }
                }
            }
        }
    }

    private func flowCard(_ flow: HouseFlow) -> some View {
        let targetName = app.haState.entities[flow.actionEntityId]?.name ?? flow.actionEntityId
        let triggerName = app.haState.entities[flow.triggerEntityId]?.name ?? flow.triggerEntityId

        return WcCard(padding: 16, activeTint: flow.enabled ? t.accent : nil) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    Image(systemName: "wand.and.stars")
                        .foregroundStyle(flow.enabled ? t.accent : t.inkDim)
                    Text(flow.name)
                        .font(WcFont.title)
                        .foregroundStyle(t.ink)
                        .lineLimit(1)
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { flow.enabled },
                        set: { enabled in
                            app.configStore.update { cfg in
                                if let i = cfg.entities.flows.firstIndex(where: { $0.id == flow.id }) {
                                    cfg.entities.flows[i].enabled = enabled
                                }
                            }
                        }
                    ))
                    .labelsHidden()
                    .tint(t.accent)
                }

                WcFlowLayout(spacing: 6, lineSpacing: 6) {
                    let whenTarget = triggerName.isEmpty ? flow.triggerValue : triggerName
                    let whenText = "WHEN: \(flow.triggerKind.uppercased())\(whenTarget.isEmpty ? "" : " \(whenTarget)")"
                    StatusBadge(text: whenText, color: t.amber)
                    if flow.conditionKind != "none" && !flow.conditionKind.isEmpty {
                        StatusBadge(text: "IF: \(flow.conditionKind.uppercased())", color: Color(hex: 0x6366F1))
                    }
                    let thenText = "THEN: \(flow.actionKind.replacingOccurrences(of: "_", with: " ").uppercased())\(targetName.isEmpty ? "" : " \(targetName)")"
                    StatusBadge(text: thenText, color: t.accent2)
                }

                HStack(spacing: 8) {
                    WcChip("Run Now", symbol: "play.fill", active: true, activeColor: t.accent2) {
                        runHouseFlow(flow)
                    }
                    Spacer()
                    Button(role: .destructive) {
                        app.configStore.update { cfg in
                            cfg.entities.flows.removeAll { $0.id == flow.id }
                        }
                    } label: {
                        Image(systemName: "trash")
                            .font(.system(size: 14))
                            .foregroundStyle(t.alert)
                            .padding(8)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func runHouseFlow(_ flow: HouseFlow) {
        guard !flow.actionEntityId.isBlank else { return }
        let domain = flow.actionEntityId.split(separator: ".").first.map(String.init) ?? "homeassistant"
        let call = ServiceCallSpec(domain: domain, service: flow.actionKind, entityId: flow.actionEntityId)
        app.executeServiceCalls([call], undoLabel: "Flow \"\(flow.name)\"")
    }

    // MARK: - Home Assistant Automations Section

    private var automationsSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(t.inkMuted)
                TextField("Filter Home Assistant automations…", text: $autoQuery)
                    .font(WcFont.body)
                    .foregroundStyle(t.ink)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
            }
            .padding(11)
            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.surface))
            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(t.border, lineWidth: 1))

            if automations.isEmpty {
                EmptyStateCard(
                    symbol: "gearshape.2",
                    title: "No Automations Found",
                    message: "Home Assistant automation entities will appear here when connected."
                )
            } else {
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 290, maximum: 500), spacing: 10)], spacing: 10) {
                    ForEach(automations) { auto in
                        WcCard(padding: 15, cornerRadius: 20, activeTint: auto.isOn ? t.accent : nil) {
                            HStack(spacing: 10) {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(auto.name)
                                        .font(WcFont.bodyMedium)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(2)
                                    Text(auto.isOn ? "Enabled" : "Disabled")
                                        .font(WcFont.micro)
                                        .foregroundStyle(auto.isOn ? t.accent2 : t.inkDim)
                                }
                                Spacer()
                                Button {
                                    Haptics.medium()
                                    Task {
                                        try? await app.ha.callService(domain: "automation", service: "trigger", entityId: auto.id)
                                        app.showToast("Triggered \(auto.name)")
                                    }
                                } label: {
                                    Image(systemName: "play.fill")
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundStyle(.white)
                                        .frame(width: 34, height: 34)
                                        .background(Circle().fill(t.accent))
                                }
                                .buttonStyle(.plain)

                                Toggle("", isOn: Binding(
                                    get: { auto.isOn },
                                    set: { on in
                                        Haptics.light()
                                        Task {
                                            try? await app.ha.callService(
                                                domain: "automation",
                                                service: on ? "turn_on" : "turn_off",
                                                entityId: auto.id
                                            )
                                        }
                                    }
                                ))
                                .labelsHidden()
                                .tint(t.accent)
                            }
                        }
                    }
                }
            }
        }
    }

    private func refreshLogbook() async {
        loadingLog = true
        defer { loadingLog = false }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let startMs = nowMs - 24 * 3_600_000
        if let entries = try? await app.ha.logbookEvents(startMs: startMs, endMs: nowMs) {
            logbook = entries.reversed()
        }
    }
}

// MARK: - Create Flow Sheet

private struct NewHouseFlowSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var name = ""
    @State private var triggerKind = "time"
    @State private var triggerValue = "22:00"
    @State private var actionKind = "turn_off"
    @State private var selectedEntityId = ""

    private var controllableEntities: [Entity] {
        app.visibleEntities.values
            .filter { ["light", "switch", "cover", "fan", "climate", "scene", "script"].contains($0.domain) }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Flow Name") {
                    TextField("e.g. Lights off at 10pm", text: $name)
                }
                Section("When (Trigger)") {
                    Picker("Trigger Type", selection: $triggerKind) {
                        Text("Time of Day").tag("time")
                        Text("Sunset").tag("sunset")
                        Text("Sunrise").tag("sunrise")
                        Text("Entity Turns On").tag("entity_state")
                    }
                    if triggerKind == "time" {
                        TextField("HH:mm (e.g. 22:00)", text: $triggerValue)
                    }
                }
                Section("Then (Action)") {
                    Picker("Action", selection: $actionKind) {
                        Text("Turn On").tag("turn_on")
                        Text("Turn Off").tag("turn_off")
                        Text("Toggle").tag("toggle")
                        Text("Close Cover").tag("close_cover")
                        Text("Open Cover").tag("open_cover")
                    }
                    Picker("Target Entity", selection: $selectedEntityId) {
                        Text("Choose entity…").tag("")
                        ForEach(controllableEntities) { e in
                            Text(e.name).tag(e.id)
                        }
                    }
                }
            }
            .navigationTitle("New Flow")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Save") {
                        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
                        let flow = HouseFlow(
                            id: "flow_\(Int64(Date().timeIntervalSince1970 * 1000))",
                            name: cleanName.isEmpty ? "New Flow" : cleanName,
                            enabled: true,
                            triggerKind: triggerKind,
                            triggerValue: triggerValue,
                            actionKind: actionKind,
                            actionEntityId: selectedEntityId
                        )
                        app.configStore.update { cfg in
                            cfg.entities.flows.append(flow)
                        }
                        Haptics.success()
                        app.showToast("Saved flow \"\(flow.name)\"")
                        dismiss()
                    }
                    .disabled(selectedEntityId.isEmpty)
                    .font(WcFont.bodySmSemi)
                }
            }
        }
    }
}

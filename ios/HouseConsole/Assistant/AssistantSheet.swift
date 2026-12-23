import SwiftUI
import HouseCore

/// Household Assistant sheet matching Android `AssistantUi.kt` + `AssistantCards.kt`:
/// Live Home Assistant Assist chat, Day Planner, Learned Habits, Promises & Maintenance, and Home Health Scanner.
struct AssistantSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    private enum Section: String, CaseIterable, Identifiable {
        case assist = "Assist"
        case plan = "Day Plan"
        case brainLog = "Brain Log"
        case tasks = "Tasks"
        case health = "Health"

        var id: String { rawValue }
    }

    private struct ChatTurn: Identifiable {
        let id = UUID()
        let isUser: Bool
        let text: String
        let createdAt = Date()
    }

    @State private var section: Section = .assist
    @State private var promptText = ""
    @State private var busy = false
    @State private var chatHistory: [ChatTurn] = []

    @State private var newMaintenanceTitle = ""
    @State private var newMaintenanceDays = 30
    @State private var newPromiseNote = ""

    @State private var brainQuery = ""
    @State private var brainActionsOnly = true
    @State private var brainKindFilter = "all"
    @State private var refreshingBrainLog = false

    private static let quickPrompts = [
        "Turn off all lights",
        "What is the temperature inside?",
        "Are all doors locked?",
        "Close the blinds",
    ]

    private var healthReport: HomeHealthReport {
        HomeHealthScanner.scan(config: app.config, entities: app.visibleEntities)
    }

    private var dayPlan: DayPlan? {
        DayPlanner.build(entities: app.visibleEntities, config: app.config)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                VStack(spacing: 12) {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(Section.allCases) { sec in
                                WcChip(sec.rawValue, active: section == sec) {
                                    section = sec
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                    .padding(.top, 8)

                    ScrollView {
                        VStack(alignment: .leading, spacing: 16) {
                            switch section {
                            case .assist: assistSection
                            case .plan: dayPlanSection
                            case .brainLog: brainLogSection
                            case .tasks: tasksAndPromisesSection
                            case .health: healthSection
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.bottom, 28)
                        .frame(maxWidth: 720)
                        .frame(maxWidth: .infinity)
                    }
                }
            }
            .onAppear {
                if let initial = app.assistantInitialSection, let match = Section(rawValue: initial) {
                    section = match
                    app.assistantInitialSection = nil
                }
            }
            .task(id: section) {
                if section == .brainLog && app.brainLog.isEmpty {
                    refreshingBrainLog = true
                    await app.refreshBrainLog()
                    refreshingBrainLog = false
                }
            }
            .navigationTitle("House Assistant")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
        }
    }

    // MARK: - Home Assistant Assist + NL Flow Parser

    private var assistSection: some View {
        VStack(alignment: .leading, spacing: 14) {
            WcCard(padding: 16) {
                VStack(alignment: .leading, spacing: 12) {
                    WcSectionHeader("Ask Home Assistant", subtitle: "Runs your Home Assistant Assist pipeline or creates a Flow")

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        ForEach(Self.quickPrompts, id: \.self) { prompt in
                            WcChip(prompt, symbol: "sparkles") {
                                Task { await sendAssist(prompt) }
                            }
                        }
                    }

                    HStack(spacing: 8) {
                        TextField("Ask or command your house…", text: $promptText)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .padding(11)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                            .onSubmit {
                                let txt = promptText
                                Task { await sendAssist(txt) }
                            }

                        Button {
                            let txt = promptText
                            Task { await sendAssist(txt) }
                        } label: {
                            Group {
                                if busy {
                                    ProgressView().tint(.white)
                                } else {
                                    Image(systemName: "arrow.up")
                                        .font(.system(size: 16, weight: .bold))
                                }
                            }
                            .foregroundStyle(.white)
                            .frame(width: 42, height: 42)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                        }
                        .buttonStyle(.plain)
                        .disabled(busy || promptText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }

                    if !promptText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Button {
                            savePromptAsFlow()
                        } label: {
                            Label("Parse & Save as Household Flow", systemImage: "wand.and.stars")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.accent)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            // Learned Right-Now Habit Suggestions (paused while Vacation Mode is active)
            let habits = app.isVacationActive ? [] : app.habitSuggestions
            if !habits.isEmpty {
                WcCard(padding: 16) {
                    VStack(alignment: .leading, spacing: 10) {
                        WcSectionHeader("Usual For This Hour", subtitle: "Learned from your household's routines")
                        WcFlowLayout(spacing: 8, lineSpacing: 8) {
                            ForEach(habits) { sug in
                                if let entity = app.haState.entities[sug.entityId] {
                                    let verb = sug.service == "turn_off" ? "Off" : (sug.service == "turn_on" ? "On" : sug.service.capitalized)
                                    WcChip("\(entity.name) · \(verb)", symbol: "clock.badge.checkmark") {
                                        let call = ServiceCallSpec(domain: sug.domain, service: sug.service, entityId: sug.entityId)
                                        app.executeServiceCalls([call], undoLabel: entity.name)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Conversation transcript
            if !chatHistory.isEmpty {
                VStack(spacing: 10) {
                    ForEach(chatHistory) { turn in
                        HStack {
                            if turn.isUser { Spacer(minLength: 40) }
                            Text(turn.text)
                                .font(WcFont.body)
                                .foregroundStyle(turn.isUser ? .white : t.ink)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 10)
                                .background(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .fill(turn.isUser ? t.accent : t.surface)
                                )
                                .overlay(
                                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                                        .strokeBorder(turn.isUser ? Color.clear : t.border, lineWidth: 1)
                                )
                            if !turn.isUser { Spacer(minLength: 40) }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Day Planner

    private var dayPlanSection: some View {
        VStack(alignment: .leading, spacing: 14) {
            if let plan = dayPlan {
                let approved = app.config.entities.dayPlanApproval.dateIso == plan.dateIso
                    && app.config.entities.dayPlanApproval.approved
                WcCard(padding: 18, activeTint: approved ? t.accent2 : t.accent) {
                    VStack(alignment: .leading, spacing: 12) {
                        WcSectionHeader("Today's House Plan", subtitle: plan.headline) {
                            StatusBadge(
                                text: approved ? "APPROVED" : "PROPOSED",
                                color: approved ? t.accent2 : t.amber
                            )
                        }

                        ForEach(plan.steps) { step in
                            HStack(alignment: .top, spacing: 12) {
                                Text(step.timeLabel)
                                    .font(WcFont.micro)
                                    .monospacedDigit()
                                    .foregroundStyle(t.inkDim)
                                    .frame(width: 56, alignment: .leading)
                                    .padding(.top, 3)

                                Image(systemName: step.symbol)
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundStyle(t.accent)
                                    .frame(width: 22)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(step.title)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    Text(step.note)
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                }

                                Spacer()

                                if !step.calls.isEmpty {
                                    Button {
                                        app.executeServiceCalls(step.calls, undoLabel: step.title)
                                    } label: {
                                        Text("Run")
                                            .font(WcFont.micro)
                                            .foregroundStyle(.white)
                                            .lineLimit(1)
                                            .fixedSize(horizontal: true, vertical: false)
                                            .padding(.horizontal, 10)
                                            .padding(.vertical, 6)
                                            .background(Capsule().fill(t.accent))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            if step.id != plan.steps.last?.id {
                                Divider().overlay(t.border)
                            }
                        }

                        if !approved {
                            Button {
                                Haptics.success()
                                app.configStore.update { cfg in
                                    cfg.entities.dayPlanApproval = DayPlanApproval(
                                        dateIso: plan.dateIso,
                                        approved: true,
                                        approvedBy: app.haState.currentUser?.name ?? app.intercomAudio.senderName
                                    )
                                }
                                app.showToast("Approved today's house plan")
                            } label: {
                                Text("Approve Today's Plan")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 12)
                                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent2))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            } else {
                EmptyStateCard(
                    symbol: app.isVacationActive ? "airplane.departure" : "calendar.day.timeline.left",
                    title: app.isVacationActive ? "Vacation Mode Active" : "No Plan Yet",
                    message: app.isVacationActive
                        ? "Today's house plan and routine suggestions are paused while Vacation Mode is on."
                        : "Connect to Home Assistant with climate, solar, or lighting entities to generate today's proactive schedule."
                )
            }
        }
    }

    // MARK: - Maintenance Tasks & Promises

    private var tasksAndPromisesSection: some View {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        return VStack(alignment: .leading, spacing: 14) {
            WcCard(padding: 16) {
                VStack(alignment: .leading, spacing: 12) {
                    WcSectionHeader("Household Maintenance", subtitle: "Synced across every console")

                    HStack(spacing: 8) {
                        TextField("Add maintenance task (e.g. Clean AC filters)", text: $newMaintenanceTitle)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                        Button {
                            let title = newMaintenanceTitle.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !title.isEmpty else { return }
                            newMaintenanceTitle = ""
                            app.configStore.update { cfg in
                                cfg.entities.maintenanceTasks.append(
                                    MaintenanceTask(
                                        id: "maint_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                        title: title,
                                        intervalDays: newMaintenanceDays,
                                        lastDoneMs: nowMs
                                    )
                                )
                            }
                            Haptics.success()
                        } label: {
                            Image(systemName: "plus")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 40, height: 40)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    }

                    if app.config.entities.maintenanceTasks.isEmpty {
                        Text("No recurring maintenance items tracked yet.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkDim)
                    } else {
                        ForEach(app.config.entities.maintenanceTasks) { task in
                            let due = task.isDue(nowMs: nowMs)
                            let daysLeft = task.daysUntilDue(nowMs: nowMs)
                            HStack(spacing: 10) {
                                Image(systemName: due ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                                    .foregroundStyle(due ? t.amber : t.accent2)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(task.title)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    Text(due ? "Due now · every \(task.intervalDays)d" : "Due in \(daysLeft) days")
                                        .font(WcFont.micro)
                                        .foregroundStyle(due ? t.amber : t.inkDim)
                                }
                                Spacer()
                                Button {
                                    Haptics.success()
                                    app.configStore.update { cfg in
                                        if let idx = cfg.entities.maintenanceTasks.firstIndex(where: { $0.id == task.id }) {
                                            cfg.entities.maintenanceTasks[idx].lastDoneMs = Int64(Date().timeIntervalSince1970 * 1000)
                                        }
                                    }
                                } label: {
                                    Text("Done")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.accent2)
                                        .lineLimit(1)
                                        .fixedSize(horizontal: true, vertical: false)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 6)
                                        .background(Capsule().fill(t.accent2.opacity(0.16)))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }

            WcCard(padding: 16) {
                VStack(alignment: .leading, spacing: 12) {
                    WcSectionHeader("Active House Promises", subtitle: "Reminders & one-shot household rules")

                    HStack(spacing: 8) {
                        TextField("Add a reminder or promise…", text: $newPromiseNote)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                        Button {
                            let label = newPromiseNote.trimmingCharacters(in: .whitespacesAndNewlines)
                            guard !label.isEmpty else { return }
                            newPromiseNote = ""
                            app.configStore.update { cfg in
                                cfg.entities.promises.append(
                                    HousePromise(
                                        id: "promise_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                        label: label,
                                        entityId: "",
                                        domain: "",
                                        service: "",
                                        triggerKind: "at_time",
                                        notifyOnly: true,
                                        createdAt: nowMs
                                    )
                                )
                            }
                            Haptics.success()
                        } label: {
                            Image(systemName: "plus")
                                .font(.system(size: 16, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 40, height: 40)
                                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                        }
                        .buttonStyle(.plain)
                    }

                    if app.config.entities.promises.isEmpty {
                        Text("No active promises.")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkDim)
                    } else {
                        ForEach(app.config.entities.promises) { promise in
                            HStack {
                                Image(systemName: "pin.fill")
                                    .foregroundStyle(t.amber)
                                Text(promise.label)
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.ink)
                                Spacer()
                                Button {
                                    app.configStore.update { cfg in
                                        cfg.entities.promises.removeAll { $0.id == promise.id }
                                    }
                                } label: {
                                    Image(systemName: "checkmark")
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundStyle(t.accent2)
                                        .padding(6)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Home Health Scanner

    private var healthSection: some View {
        let report = healthReport
        let scoreColor = report.score >= 85 ? t.accent2 : (report.score >= 60 ? t.amber : t.alert)

        return VStack(alignment: .leading, spacing: 14) {
            if app.visibleEntities.isEmpty {
                EmptyStateCard(
                    symbol: "heart.text.square",
                    title: "No Devices Synced",
                    message: "Connect to Home Assistant to scan battery levels, offline devices, and pending firmware updates."
                )
            } else {
                WcCard(padding: 18, activeTint: scoreColor) {
                    HStack(spacing: 16) {
                        ZStack {
                            Circle()
                                .stroke(t.sunken, lineWidth: 8)
                                .frame(width: 66, height: 66)
                            Circle()
                                .trim(from: 0, to: CGFloat(report.score) / 100.0)
                                .stroke(scoreColor, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                                .rotationEffect(.degrees(-90))
                                .frame(width: 66, height: 66)
                            Text("\(report.score)")
                                .font(WcFont.headlineSm)
                                .foregroundStyle(t.ink)
                        }
                        VStack(alignment: .leading, spacing: 3) {
                            Text("Home Health Score")
                                .font(WcFont.title)
                                .foregroundStyle(t.ink)
                            Text(report.totalIssues == 0
                                ? "All batteries, devices, and firmware look great."
                                : "\(report.lowBatteries.count) low batteries · \(report.offlineDevices.count) offline · \(report.pendingUpdates.count) updates")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                    }
                }

                if !report.lowBatteries.isEmpty {
                    healthIssueGroup(title: "Low Batteries", symbol: "battery.25percent", color: t.alert, issues: report.lowBatteries)
                }
                if !report.offlineDevices.isEmpty {
                    healthIssueGroup(title: "Offline Devices", symbol: "wifi.exclamationmark", color: t.amber, issues: report.offlineDevices)
                }
                if !report.pendingUpdates.isEmpty {
                    healthIssueGroup(title: "Pending Updates", symbol: "arrow.down.circle.fill", color: t.accent, issues: report.pendingUpdates)
                }
            }
        }
    }

    private func healthIssueGroup(title: String, symbol: String, color: Color, issues: [HomeHealthIssue]) -> some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader(title, subtitle: "\(issues.count) item(s)")
                ForEach(issues) { issue in
                    HStack(spacing: 10) {
                        Image(systemName: symbol)
                            .foregroundStyle(color)
                            .frame(width: 22)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(issue.title)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            Text(issue.detail)
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                    }
                }
            }
        }
    }

    // MARK: - Actions

    private func sendAssist(_ raw: String) async {
        guard !app.isRestrictedSession else {
            chatHistory.append(ChatTurn(isUser: false, text: "Assist is restricted for this account."))
            return
        }
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        promptText = ""
        chatHistory.append(ChatTurn(isUser: true, text: trimmed))
        busy = true
        defer { busy = false }

        do {
            let res = try await app.ha.runAssist(text: trimmed)
            Haptics.light()
            chatHistory.append(ChatTurn(isUser: false, text: res.speech.isEmpty ? "Done." : res.speech))
        } catch {
            Haptics.warning()
            chatHistory.append(ChatTurn(isUser: false, text: "Assist error: \(error.localizedDescription)"))
        }
    }

    private func savePromptAsFlow() {
        let trimmed = promptText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let flow = NaturalFlowParser.parse(
            prompt: trimmed,
            entities: app.haState.entities,
            areas: app.haState.areas,
            config: app.config
        ) else {
            app.showToast("Could not parse that sentence into a Flow")
            return
        }
        promptText = ""
        app.configStore.update { cfg in
            cfg.entities.flows.append(flow)
        }
        Haptics.success()
        chatHistory.append(ChatTurn(isUser: false, text: "Saved household flow \"\(flow.name)\" (\(flow.triggerKind) → \(flow.actionKind))."))
    }

    // MARK: - House Brain Activity Log

    private func brainKindTint(_ kind: String) -> Color {
        switch kind {
        case "auto": return Color(hex: 0x6366F1)
        case "plan": return Color(hex: 0x119B67)
        case "flow": return Color(hex: 0x8B5CF6)
        case "circadian": return t.amber
        case "vacation": return Color(hex: 0x1684C4)
        case "energy": return Color(hex: 0x13A46D)
        case "promise", "hold": return Color(hex: 0x14B8A6)
        case "notify": return Color(hex: 0x588DFF)
        case "emergency": return t.alert
        case "anomaly": return t.amber
        default: return Color(hex: 0x63625D)
        }
    }

    private var brainLogSection: some View {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let sorted = app.brainLog.sorted { $0.ts > $1.ts }
        let count24h = sorted.filter { nowMs - $0.ts <= 86_400_000 && BrainLogSync.isBrainAction($0) }.count
        let presentKinds = Set(sorted.map(\.kind))
        let orderedKinds = ["auto", "plan", "flow", "circadian", "vacation", "energy", "promise", "hold", "notify", "accepted", "anomaly", "emergency", "appliance"]
        let coreKinds: Set<String> = ["auto", "plan", "flow", "circadian", "vacation", "energy"]
        let filters: [(String, String)] = [("all", "All")] + orderedKinds
            .filter { presentKinds.contains($0) || coreKinds.contains($0) }
            .map { ($0, BrainLogSync.kindLabel($0)) }

        let q = brainQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let filtered = sorted.filter { entry in
            if brainActionsOnly && !BrainLogSync.isBrainAction(entry) { return false }
            if brainKindFilter != "all" && entry.kind != brainKindFilter { return false }
            if !q.isEmpty {
                let hit = entry.title.lowercased().contains(q)
                    || entry.reason.lowercased().contains(q)
                    || entry.areaName.lowercased().contains(q)
                    || entry.device.lowercased().contains(q)
                    || entry.actions.contains { $0.lowercased().contains(q) }
                if !hit { return false }
            }
            return true
        }

        return VStack(alignment: .leading, spacing: 12) {
            WcCard(padding: 16) {
                VStack(alignment: .leading, spacing: 10) {
                    HStack(spacing: 10) {
                        Image(systemName: "brain.head.profile")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundStyle(Color(hex: 0x6366F1))
                        VStack(alignment: .leading, spacing: 2) {
                            Text("House Brain Activity Log")
                                .font(WcFont.title)
                                .foregroundStyle(t.ink)
                            Text(app.brainStatusSummary)
                                .font(WcFont.micro)
                                .foregroundStyle(t.accent)
                        }
                        Spacer()
                        Button {
                            Task {
                                refreshingBrainLog = true
                                await app.refreshBrainLog()
                                refreshingBrainLog = false
                            }
                        } label: {
                            Group {
                                if refreshingBrainLog {
                                    ProgressView().controlSize(.small)
                                } else {
                                    Image(systemName: "arrow.clockwise")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(t.ink)
                                }
                            }
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.sunken))
                            .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }

                    HStack(spacing: 10) {
                        StatusBadge(text: "\(count24h) IN 24H", color: Color(hex: 0x6366F1))
                        StatusBadge(text: "\(sorted.count) TOTAL", color: t.inkMuted)
                    }

                    HStack(spacing: 8) {
                        Image(systemName: "magnifyingglass").foregroundStyle(t.inkMuted)
                        TextField("Search action, why, device, or room…", text: $brainQuery)
                            .font(WcFont.body)
                            .foregroundStyle(t.ink)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                        WcChip("Brain actions only", active: brainActionsOnly, activeColor: Color(hex: 0x6366F1)) {
                            brainActionsOnly = true
                        }
                        WcChip("All activity", active: !brainActionsOnly, activeColor: Color(hex: 0x6366F1)) {
                            brainActionsOnly = false
                        }
                    }

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(filters, id: \.0) { key, label in
                                WcChip(label, active: brainKindFilter == key, activeColor: key == "all" ? t.accent : brainKindTint(key)) {
                                    brainKindFilter = key
                                }
                            }
                        }
                    }
                }
            }

            if filtered.isEmpty {
                EmptyStateCard(
                    symbol: "brain.head.profile",
                    title: sorted.isEmpty ? "No Brain Activity Yet" : "No Matching Entries",
                    message: sorted.isEmpty
                        ? "When the House Brain runs trusted automations, today's plan, flows, circadian lighting, vacation lights, energy schedules, or promises, each decision and why it happened will sync here."
                        : "Try switching to All activity or clearing your filter."
                )
            } else {
                ForEach(filtered.prefix(120)) { entry in
                    brainLogCard(entry)
                }
            }
        }
    }

    private func brainLogCard(_ entry: BrainLogEntry) -> some View {
        let tint = brainKindTint(entry.kind)
        let dt = Date(timeIntervalSince1970: Double(entry.ts) / 1000.0)
        return WcCard(padding: 14) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    StatusBadge(text: BrainLogSync.kindLabel(entry.kind).uppercased(), color: tint)
                    Text(dt, format: .dateTime.month(.abbreviated).day().hour().minute())
                        .font(WcFont.micro)
                        .monospacedDigit()
                        .foregroundStyle(t.inkDim)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                    if !entry.areaName.isEmpty {
                        Text("· \(entry.areaName)")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)
                    if entry.savedDollars >= 0.05 {
                        Text(String(format: "~%@%.2f", app.config.entities.tariff.currencySymbol, entry.savedDollars))
                            .font(WcFont.micro)
                            .foregroundStyle(t.accent2)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                    }
                }

                Text(entry.title)
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(t.ink)

                if !entry.reason.isEmpty {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("WHY")
                            .font(.system(size: 9.5, weight: .bold))
                            .tracking(0.8)
                            .foregroundStyle(tint)
                        Text(entry.reason)
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.ink)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 11, style: .continuous).fill(tint.opacity(0.11)))
                    .overlay(RoundedRectangle(cornerRadius: 11, style: .continuous).strokeBorder(tint.opacity(0.24), lineWidth: 1))
                }

                if !entry.actions.isEmpty {
                    WcFlowLayout(spacing: 6, lineSpacing: 6) {
                        ForEach(Array(entry.actions.prefix(6).enumerated()), id: \.offset) { _, act in
                            Text(act)
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(RoundedRectangle(cornerRadius: 8, style: .continuous).fill(t.sunken))
                                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        }
                    }
                }

                if !entry.device.isEmpty || !entry.undo.isEmpty {
                    HStack {
                        if !entry.device.isEmpty {
                            Text(BrainLogSync.isBrainAction(entry) ? "By \(entry.device)" : "On \(entry.device)")
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkDim)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 8)
                        if !entry.undo.isEmpty {
                            WcChip("Undo", symbol: "arrow.uturn.backward") {
                                app.undoBrainEntry(entry)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                        }
                    }
                }
            }
        }
    }
}

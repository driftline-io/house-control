import SwiftUI
import HouseCore

/// Multi-calendar Agenda + Event Creator + Home Assistant To-Do / Shopping Lists tab
/// matching Android `Calendar.kt`.
struct CalendarTab: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    private static let palette: [Color] = [
        Color(hex: 0x588DFF), Color(hex: 0x06B6D4), Color(hex: 0xDF840C),
        Color(hex: 0x6C5CE0), Color(hex: 0xCE4D69), Color(hex: 0x13A46D),
        Color(hex: 0xF97316), Color(hex: 0xD93832), Color(hex: 0x84CC16),
    ]

    private struct DaySection: Identifiable {
        let id: Date
        let date: Date
        let events: [CalendarEventItem]
    }

    private struct TodoItemModel: Identifiable {
        let id: String
        let summary: String
        let completed: Bool
    }

    @State private var hiddenCalendarIds: Set<String> = []
    @State private var events: [CalendarEventItem] = []
    @State private var loadingEvents = false
    @State private var showNewEventSheet = false

    @State private var selectedTodoId: String = ""
    @State private var todoItems: [TodoItemModel] = []
    @State private var newTodoText = ""
    @State private var loadingTodos = false

    private var calendars: [CalendarInfo] {
        CalendarHelpers.discoveredCalendars(entities: app.haState.entities)
    }

    private var todoEntities: [Entity] {
        app.visibleEntities.values
            .filter { $0.domain == "todo" }
            .sorted { $0.name.lowercased() < $1.name.lowercased() }
    }

    private var groupedDays: [DaySection] {
        let visibleEvents = events.filter { ev in
            ev.sharedCalendars.contains { !hiddenCalendarIds.contains($0.id) }
        }
        let cal = Calendar.current
        let grouped = Dictionary(grouping: visibleEvents) { ev in
            cal.startOfDay(for: ev.startDate)
        }
        return grouped.keys.sorted().map { day in
            DaySection(id: day, date: day, events: grouped[day] ?? [])
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                headerControls

                if calendars.isEmpty && todoEntities.isEmpty {
                    EmptyStateCard(
                        symbol: "calendar.badge.exclamationmark",
                        title: "No Calendars or Lists Found",
                        message: "Connect a Calendar (Google, CalDAV, Local) or To-Do list integration in Home Assistant to see your household schedule."
                    )
                } else {
                    if !calendars.isEmpty {
                        calendarFilterStrip
                        agendaSection
                    }
                    if !todoEntities.isEmpty {
                        todoListsSection
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 14)
            .padding(.bottom, 90)
        }
        .task(id: calendars.map(\.id).joined(separator: ",")) {
            await loadUpcomingEvents()
        }
        .task(id: selectedTodoId) {
            if selectedTodoId.isEmpty, let first = todoEntities.first?.id {
                selectedTodoId = first
            }
            if !selectedTodoId.isEmpty {
                await loadTodoItems(for: selectedTodoId)
            }
        }
        .sheet(isPresented: $showNewEventSheet) {
            NewCalendarEventSheet(calendars: calendars) {
                Task { await loadUpcomingEvents() }
            }
            .environment(app)
            .environment(\.wcTokens, t)
        }
    }

    // MARK: - Header & Calendar Filter Pills

    private var headerControls: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text(Date(), format: .dateTime.weekday(.wide).day().month(.wide))
                    .font(WcFont.title)
                    .foregroundStyle(t.ink)
                    .lineLimit(1)
                    .minimumScaleFactor(0.85)
                Text(calendars.isEmpty ? "No calendars connected" : "Next 14 days · \(events.count) events")
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
                    .lineLimit(1)
            }
            Spacer(minLength: 4)
            Button {
                Task { await loadUpcomingEvents() }
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(t.ink)
                    .frame(width: 36, height: 36)
                    .background(Circle().fill(t.surface))
                    .overlay(Circle().strokeBorder(t.border, lineWidth: 1))
            }
            .buttonStyle(.plain)

            if !calendars.isEmpty {
                WcChip("New Event", symbol: "plus", active: true, activeColor: t.accent) {
                    showNewEventSheet = true
                }
                .fixedSize(horizontal: true, vertical: false)
            }
        }
    }

    private var calendarFilterStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(calendars) { cal in
                    let enabled = !hiddenCalendarIds.contains(cal.id)
                    let col = colorFor(cal)
                    WcChip(cal.label, symbol: enabled ? "checkmark.circle.fill" : "circle", active: enabled, activeColor: col) {
                        if enabled { hiddenCalendarIds.insert(cal.id) }
                        else { hiddenCalendarIds.remove(cal.id) }
                    }
                }
            }
        }
    }

    // MARK: - Agenda Section

    private var agendaSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            if loadingEvents && events.isEmpty {
                WcCard(padding: 24) {
                    ProgressView().frame(maxWidth: .infinity)
                }
            } else if groupedDays.isEmpty {
                EmptyStateCard(
                    symbol: "calendar",
                    title: "Clear Schedule Ahead",
                    message: "No events scheduled over the next 14 days for the selected calendars."
                )
            } else {
                ForEach(groupedDays) { section in
                    let cal = Calendar.current
                    let now = Date()
                    let isToday = cal.isDate(section.date, inSameDayAs: now)
                    let isTomorrow = cal.date(byAdding: .day, value: 1, to: now).map { cal.isDate(section.date, inSameDayAs: $0) } ?? false
                    let headerTitle: String = {
                        if isToday { return "Today · \(section.date.formatted(.dateTime.weekday(.wide).day().month(.abbreviated)))" }
                        if isTomorrow { return "Tomorrow · \(section.date.formatted(.dateTime.weekday(.wide).day().month(.abbreviated)))" }
                        return section.date.formatted(.dateTime.weekday(.wide).day().month(.abbreviated))
                    }()

                    WcCard(padding: 16, activeTint: isToday ? t.accent : nil) {
                        VStack(alignment: .leading, spacing: 10) {
                            WcSectionHeader(headerTitle)
                            ForEach(Array(section.events.enumerated()), id: \.element.id) { idx, ev in
                                eventRow(ev)
                                if idx < section.events.count - 1 {
                                    Divider().overlay(t.border)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private func eventRow(_ ev: CalendarEventItem) -> some View {
        HStack(alignment: .top, spacing: 12) {
            // Split-color stripe for shared events
            VStack(spacing: 2) {
                ForEach(ev.sharedCalendars.prefix(3)) { cal in
                    RoundedRectangle(cornerRadius: 2)
                        .fill(colorFor(cal))
                        .frame(width: 4)
                }
            }
            .frame(height: 36)

            VStack(alignment: .leading, spacing: 4) {
                Text(ev.summary)
                    .font(WcFont.bodyMedium)
                    .foregroundStyle(t.ink)
                    .lineLimit(2)
                HStack(spacing: 8) {
                    Text(ev.allDay ? "All day" : "\(ev.startDate.formatted(.dateTime.hour().minute())) – \(ev.endDate.formatted(.dateTime.hour().minute()))")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                        .lineLimit(1)
                    if !ev.location.isEmpty {
                        Label(ev.location, systemImage: "mappin.and.ellipse")
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkDim)
                            .lineLimit(1)
                    }
                }
                if !ev.sharedCalendars.isEmpty {
                    WcFlowLayout(spacing: 4, lineSpacing: 4) {
                        ForEach(ev.sharedCalendars.prefix(3)) { cal in
                            StatusBadge(text: cal.label, color: colorFor(cal))
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    // MARK: - To-Do & Shopping Lists

    private var todoListsSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Lists & Tasks")

                if todoEntities.count > 1 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(todoEntities) { list in
                                WcChip(list.name, active: selectedTodoId == list.id) {
                                    selectedTodoId = list.id
                                }
                            }
                        }
                    }
                }

                HStack(spacing: 8) {
                    TextField("Add item…", text: $newTodoText)
                        .font(WcFont.body)
                        .foregroundStyle(t.ink)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                        .onSubmit { addTodoItem() }

                    Button {
                        addTodoItem()
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 40, height: 40)
                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)
                    .disabled(newTodoText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }

                if loadingTodos && todoItems.isEmpty {
                    ProgressView().frame(maxWidth: .infinity).padding(.vertical, 8)
                } else if todoItems.isEmpty {
                    Text("No open items on this list.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkDim)
                } else {
                    ForEach(todoItems) { item in
                        Button {
                            toggleTodoItem(item)
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: item.completed ? "checkmark.circle.fill" : "circle")
                                    .font(.system(size: 18))
                                    .foregroundStyle(item.completed ? t.accent2 : t.inkMuted)
                                Text(item.summary)
                                    .font(WcFont.body)
                                    .strikethrough(item.completed)
                                    .foregroundStyle(item.completed ? t.inkDim : t.ink)
                                Spacer()
                            }
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    // MARK: - Networking

    private func colorFor(_ cal: CalendarInfo) -> Color {
        Self.palette[cal.colorIndex % Self.palette.count]
    }

    private func loadUpcomingEvents() async {
        guard !calendars.isEmpty else { return }
        loadingEvents = true
        defer { loadingEvents = false }

        let now = Calendar.current.startOfDay(for: Date())
        let end = now.addingTimeInterval(14 * 86_400)
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime]
        let startStr = iso.string(from: now)
        let endStr = iso.string(from: end)

        var collected: [CalendarEventItem] = []
        for cal in calendars {
            let path = "calendars/\(cal.id)?start=\(startStr)&end=\(endStr)"
            if let json = try? await app.ha.rest(path: path) {
                collected.append(contentsOf: CalendarHelpers.parseEvents(calendar: cal, json: json))
            }
        }
        events = CalendarHelpers.deduplicateSharedEvents(collected)
    }

    private func loadTodoItems(for entityId: String) async {
        loadingTodos = true
        defer { loadingTodos = false }
        let res = try? await app.ha.call("call_service", extra: [
            "domain": .string("todo"),
            "service": .string("get_items"),
            "service_data": .object(["status": .array([.string("needs_action")])]),
            "target": .object(["entity_id": .string(entityId)]),
            "return_response": .bool(true),
        ])
        let rawItems = res?.objectValue?.obj("response")?.obj(entityId)?.arr("items")?.compactMap(\.objectValue) ?? []
        todoItems = rawItems.enumerated().compactMap { idx, o in
            guard let summary = o.str("summary") else { return nil }
            let uid = o.str("uid") ?? "\(idx)_\(summary)"
            let done = o.str("status") == "completed"
            return TodoItemModel(id: uid, summary: summary, completed: done)
        }
    }

    private func addTodoItem() {
        let item = newTodoText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !item.isEmpty, !selectedTodoId.isEmpty else { return }
        newTodoText = ""
        Haptics.light()
        let listId = selectedTodoId
        Task {
            try? await app.ha.callService(
                domain: "todo",
                service: "add_item",
                entityId: listId,
                data: ["item": .string(item)]
            )
            await loadTodoItems(for: listId)
        }
    }

    private func toggleTodoItem(_ item: TodoItemModel) {
        guard !selectedTodoId.isEmpty else { return }
        Haptics.selection()
        let listId = selectedTodoId
        let nextStatus = item.completed ? "needs_action" : "completed"
        Task {
            try? await app.ha.callService(
                domain: "todo",
                service: "update_item",
                entityId: listId,
                data: [
                    "item": .string(item.summary),
                    "status": .string(nextStatus),
                ]
            )
            await loadTodoItems(for: listId)
        }
    }
}

// MARK: - Create Calendar Event Sheet

private struct NewCalendarEventSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.dismiss) private var dismiss

    let calendars: [CalendarInfo]
    let onCreated: () -> Void

    @State private var selectedCalId = ""
    @State private var summary = ""
    @State private var location = ""
    @State private var allDay = false
    @State private var startDate = Date().addingTimeInterval(3600)
    @State private var endDate = Date().addingTimeInterval(7200)
    @State private var saving = false

    var body: some View {
        NavigationStack {
            Form {
                Section("Event") {
                    if calendars.count > 1 {
                        Picker("Calendar", selection: $selectedCalId) {
                            ForEach(calendars) { cal in
                                Text(cal.label).tag(cal.id)
                            }
                        }
                    }
                    TextField("Title", text: $summary)
                    TextField("Location (optional)", text: $location)
                }
                Section("Schedule") {
                    Toggle("All Day", isOn: $allDay)
                    DatePicker("Starts", selection: $startDate, displayedComponents: allDay ? [.date] : [.date, .hourAndMinute])
                    DatePicker("Ends", selection: $endDate, in: startDate..., displayedComponents: allDay ? [.date] : [.date, .hourAndMinute])
                }
            }
            .navigationTitle("New Event")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button(saving ? "Saving…" : "Add") {
                        Task { await create() }
                    }
                    .disabled(saving || summary.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .font(WcFont.bodySmSemi)
                }
            }
            .onAppear {
                if selectedCalId.isEmpty { selectedCalId = calendars.first?.id ?? "" }
            }
        }
    }

    private func create() async {
        guard !selectedCalId.isEmpty else { return }
        saving = true
        defer { saving = false }
        let startStr: String
        let endStr: String
        if allDay {
            let fmt = DateFormatter()
            fmt.locale = Locale(identifier: "en_US_POSIX")
            fmt.dateFormat = "yyyy-MM-dd"
            startStr = fmt.string(from: startDate)
            let endDay = max(endDate, startDate.addingTimeInterval(86_400))
            endStr = fmt.string(from: endDay)
        } else {
            let iso = ISO8601DateFormatter()
            iso.formatOptions = [.withInternetDateTime]
            startStr = iso.string(from: startDate)
            endStr = iso.string(from: max(endDate, startDate.addingTimeInterval(1800)))
        }
        try? await app.ha.createCalendarEvent(
            calendarId: selectedCalId,
            summary: summary.trimmingCharacters(in: .whitespacesAndNewlines),
            start: startStr,
            end: endStr,
            allDay: allDay,
            location: location.trimmingCharacters(in: .whitespacesAndNewlines)
        )
        Haptics.success()
        app.showToast("Added \"\(summary)\"")
        onCreated()
        dismiss()
    }
}

import SwiftUI
import PhotosUI
import CoreGraphics
import UIKit
import HouseCore

// ============================================================================
// #1 PREDICTIVE "RIGHT NOW" ACTION BAR
// ============================================================================

struct PredictiveActionBarView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let actions: [PredictiveActionEngine.PredictedAction]

    var body: some View {
        if !actions.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 5) {
                    Image(systemName: "sparkles")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(t.accent)
                    Text("RIGHT NOW · PREDICTED FOR YOU")
                        .font(WcFont.label)
                        .tracking(1.1)
                        .foregroundStyle(t.inkDim)
                }
                .padding(.horizontal, 4)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(actions) { action in
                            let accent = Color(hex: action.accentHex)
                            HStack(spacing: 10) {
                                Button {
                                    app.runPredictedAction(action)
                                } label: {
                                    HStack(spacing: 10) {
                                        ZStack {
                                            RoundedRectangle(cornerRadius: 11, style: .continuous)
                                                .fill(accent.opacity(t.isDark ? 0.22 : 0.14))
                                                .frame(width: 34, height: 34)
                                            Image(systemName: action.symbol)
                                                .font(.system(size: 15, weight: .semibold))
                                                .foregroundStyle(accent)
                                        }
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(action.title)
                                                .font(WcFont.bodySmSemi)
                                                .foregroundStyle(t.ink)
                                                .lineLimit(1)
                                            Text(action.subtitle)
                                                .font(WcFont.label)
                                                .foregroundStyle(t.inkMuted)
                                                .lineLimit(1)
                                        }
                                    }
                                }
                                .buttonStyle(.plain)

                                Button {
                                    app.dismissPredictedAction(action)
                                } label: {
                                    Image(systemName: "xmark")
                                        .font(.system(size: 10, weight: .bold))
                                        .foregroundStyle(t.inkDim)
                                        .frame(width: 24, height: 24)
                                        .background(Circle().fill(t.sunken))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel("Dismiss \(action.title)")
                            }
                            .padding(.leading, 10)
                            .padding(.trailing, 8)
                            .padding(.vertical, 9)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(
                                RoundedRectangle(cornerRadius: 18, style: .continuous)
                                    .strokeBorder(accent.opacity(t.isDark ? 0.40 : 0.28), lineWidth: 1)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// #3 SITUATIONAL LIFE-EVENT MODES CARD + SHEETS
// ============================================================================

struct LifeEventModesCardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var activatingKind: String?
    @State private var showStormSheet = false

    private struct ModeMeta: Identifiable {
        let id: String
        let title: String
        let symbol: String
        let hex: UInt32
    }

    private static let catalog: [ModeMeta] = [
        ModeMeta(id: LifeEventModesEngine.kindNap, title: "Nap", symbol: "moon.zzz.fill", hex: 0x818CF8),
        ModeMeta(id: LifeEventModesEngine.kindHosting, title: "Hosting", symbol: "sparkles", hex: 0xDF840C),
        ModeMeta(id: LifeEventModesEngine.kindSickDay, title: "Rest", symbol: "heart.text.square.fill", hex: 0xCE4D69),
        ModeMeta(id: LifeEventModesEngine.kindFocusCall, title: "Focus", symbol: "headphones", hex: 0x1684C4),
        ModeMeta(id: LifeEventModesEngine.kindStormOutage, title: "Storm", symbol: "bolt.shield.fill", hex: 0xD93832),
    ]

    var body: some View {
        let active = app.activeLifeEventModes
        let storm = app.stormSurvivalStatus
        let activeKinds = Set(active.map(\.kind))
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("HOUSE MODES")
                            .font(WcFont.label)
                            .tracking(1.2)
                            .foregroundStyle(t.inkDim)
                        Text(active.isEmpty ? "Adapt the house to what's happening" : "\(active.count) active mode\(active.count == 1 ? "" : "s")")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                    }
                    Spacer()
                }

                if storm.gridOutageDetected || storm.modeArmed {
                    Button {
                        showStormSheet = true
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "bolt.trianglebadge.exclamationmark.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(Color(hex: 0xD93832))
                            VStack(alignment: .leading, spacing: 2) {
                                Text(storm.gridOutageDetected ? "Grid Outage Detected" : "Storm Survival Armed")
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(Color(hex: 0xD93832))
                                if let hrs = storm.survivalHours {
                                    Text("Est. \(LifeEventModesEngine.formatDurationHours(hrs)) left · Tap to shed load")
                                        .font(WcFont.label)
                                        .foregroundStyle(t.inkMuted)
                                }
                            }
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundStyle(Color(hex: 0xD93832))
                        }
                        .padding(12)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(hex: 0xD93832).opacity(0.14)))
                    }
                    .buttonStyle(.plain)
                }

                if !active.isEmpty {
                    VStack(spacing: 8) {
                        ForEach(active) { mode in
                            let remMin = mode.untilMs > 0 ? max(Int((mode.untilMs - nowMs) / 60_000), 1) : 0
                            HStack(spacing: 10) {
                                Circle()
                                    .fill(t.accent)
                                    .frame(width: 8, height: 8)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(mode.label.isBlank ? mode.kind.capitalized : mode.label)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    Text(remMin > 0 ? "\(remMin)m left · auto-restores" : "Active until ended")
                                        .font(WcFont.label)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 4)
                                Button {
                                    app.endLifeEventMode(mode)
                                } label: {
                                    Text("End & Restore")
                                        .font(WcFont.label)
                                        .lineLimit(1)
                                        .fixedSize(horizontal: true, vertical: false)
                                        .foregroundStyle(t.accent)
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 5)
                                        .background(Capsule().fill(t.accent.opacity(0.14)))
                                }
                                .buttonStyle(.plain)
                            }
                            .padding(10)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                        }
                    }
                }

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(Self.catalog) { item in
                            let isOn = activeKinds.contains(item.id)
                            let tint = Color(hex: item.hex)
                            Button {
                                Haptics.selection()
                                if item.id == LifeEventModesEngine.kindStormOutage {
                                    showStormSheet = true
                                } else {
                                    activatingKind = item.id
                                }
                            } label: {
                                HStack(spacing: 6) {
                                    Image(systemName: item.symbol)
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundStyle(isOn ? .white : tint)
                                    Text(item.title)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(isOn ? .white : t.ink)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(Capsule().fill(isOn ? tint : t.sunken))
                                .overlay(Capsule().strokeBorder(isOn ? tint : t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
        .sheet(isPresented: Binding(
            get: { activatingKind != nil },
            set: { if !$0 { activatingKind = nil } }
        )) {
            if let kind = activatingKind {
                ActivateLifeModeSheet(kind: kind) { areaId, mins in
                    app.activateLifeEventMode(kind: kind, areaId: areaId, durationMinutes: mins)
                    activatingKind = nil
                }
                .environment(app)
                .environment(\.wcTokens, t)
            }
        }
        .sheet(isPresented: $showStormSheet) {
            StormSurvivalSheet()
                .environment(app)
                .environment(\.wcTokens, t)
        }
    }
}

private struct ActivateLifeModeSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let kind: String
    let onConfirm: (String, Int) -> Void

    @State private var selectedAreaId: String = ""
    @State private var durationMinutes: Int = 90

    private var needsRoom: Bool {
        kind == LifeEventModesEngine.kindNap || kind == LifeEventModesEngine.kindSickDay || kind == LifeEventModesEngine.kindFocusCall
    }

    private var titleText: String {
        switch kind {
        case LifeEventModesEngine.kindNap: return "Start Nap Mode"
        case LifeEventModesEngine.kindHosting: return "Start Hosting Mode"
        case LifeEventModesEngine.kindSickDay: return "Start Rest & Sick Day"
        case LifeEventModesEngine.kindFocusCall: return "Start Focus / On a Call"
        default: return "Start Mode"
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                if needsRoom {
                    Section("Target Room") {
                        if app.haState.areas.isEmpty {
                            Text("No rooms found in Home Assistant.")
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                        } else {
                            Picker("Room", selection: $selectedAreaId) {
                                ForEach(app.haState.areas) { area in
                                    Text(area.name).tag(area.id)
                                }
                            }
                        }
                    }
                }
                Section("Auto-Restore After") {
                    Picker("Duration", selection: $durationMinutes) {
                        Text("45 min").tag(45)
                        Text("1 hour").tag(60)
                        Text("90 min").tag(90)
                        Text("2 hours").tag(120)
                        Text("4 hours").tag(240)
                        Text("Until I turn it off").tag(0)
                    }
                    .pickerStyle(.inline)
                }
                Section {
                    Button {
                        onConfirm(needsRoom ? selectedAreaId : "", durationMinutes)
                        dismiss()
                    } label: {
                        HStack {
                            Spacer()
                            Text("Activate Mode")
                                .font(WcFont.semiBold(15))
                            Spacer()
                        }
                    }
                    .disabled(needsRoom && selectedAreaId.isEmpty)
                }
            }
            .navigationTitle(titleText)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .onAppear {
                durationMinutes = LifeEventModesEngine.defaultDurationMinutes(kind: kind)
                if selectedAreaId.isEmpty {
                    selectedAreaId = app.haState.areas.first(where: { a in
                        let n = a.name.lowercased()
                        if kind == LifeEventModesEngine.kindNap { return n.contains("nursery") || n.contains("bed") || n.contains("kid") }
                        if kind == LifeEventModesEngine.kindFocusCall { return n.contains("office") || n.contains("study") }
                        return n.contains("bed")
                    })?.id ?? app.haState.areas.first?.id ?? ""
                }
            }
        }
    }
}

private struct StormSurvivalSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let storm = app.stormSurvivalStatus
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    WcCard(padding: 16) {
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("ESTIMATED BATTERY RUNWAY")
                                    .font(WcFont.label)
                                    .foregroundStyle(t.inkDim)
                                Text(storm.survivalHours.map(LifeEventModesEngine.formatDurationHours) ?? "—")
                                    .font(WcFont.headlineLg)
                                    .foregroundStyle(Color(hex: 0xD93832))
                                if let soc = storm.batterySocPct, let w = storm.currentLoadWatts {
                                    Text("\(Int(soc.rounded()))% battery · \(Int(w.rounded())) W live draw")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                }
                            }
                            Spacer()
                            if let after = storm.survivalHoursAfterShed, storm.totalSheddableWatts >= 200 {
                                VStack(alignment: .trailing, spacing: 2) {
                                    Text("AFTER SHED")
                                        .font(WcFont.label)
                                        .foregroundStyle(Color(hex: 0x119B67))
                                    Text(LifeEventModesEngine.formatDurationHours(after))
                                        .font(WcFont.headlineSm)
                                        .foregroundStyle(Color(hex: 0x119B67))
                                }
                            }
                        }
                    }

                    if !storm.loadShedCandidates.isEmpty {
                        WcSectionHeader("High-Draw Loads to Shed")
                        ForEach(storm.loadShedCandidates) { cand in
                            WcCard(padding: 14) {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(cand.name)
                                            .font(WcFont.bodyMedium)
                                            .foregroundStyle(t.ink)
                                            .lineLimit(1)
                                        let gain = cand.extraHoursGained >= 0.08 ? " · +\(LifeEventModesEngine.formatDurationHours(cand.extraHoursGained))" : ""
                                        Text("~\(Int(cand.estimatedWatts)) W\(gain)")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                            .lineLimit(1)
                                    }
                                    Spacer(minLength: 4)
                                    Button {
                                        app.executeServiceCalls([cand.shutoffCall], undoLabel: "Shed \(cand.name)")
                                    } label: {
                                        Text("Turn Off")
                                            .font(WcFont.bodySmSemi)
                                            .lineLimit(1)
                                            .fixedSize(horizontal: true, vertical: false)
                                            .foregroundStyle(.white)
                                            .padding(.horizontal, 12)
                                            .padding(.vertical, 6)
                                            .background(Capsule().fill(Color(hex: 0xD93832)))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    HStack(spacing: 10) {
                        Button {
                            app.activateLifeEventMode(kind: LifeEventModesEngine.kindStormOutage, areaId: "", durationMinutes: 240)
                            dismiss()
                        } label: {
                            Text(storm.modeArmed ? "Re-Run Load Shed" : "Shed All & Arm Storm Mode")
                                .font(WcFont.bodySmSemi)
                                .lineLimit(2)
                                .multilineTextAlignment(.center)
                                .foregroundStyle(.white)
                                .frame(maxWidth: .infinity)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 12)
                                .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(hex: 0xD93832)))
                        }
                        .buttonStyle(.plain)

                        if let activeStorm = app.activeLifeEventModes.first(where: { $0.kind == LifeEventModesEngine.kindStormOutage }) {
                            Button {
                                app.endLifeEventMode(activeStorm)
                                dismiss()
                            } label: {
                                Text("Disarm")
                                    .font(WcFont.bodySmSemi)
                                    .lineLimit(1)
                                    .fixedSize(horizontal: true, vertical: false)
                                    .foregroundStyle(t.ink)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 12)
                                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.sunken))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(16)
            }
            .background(t.canvas.ignoresSafeArea())
            .navigationTitle("Storm Survival")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

// ============================================================================
// #6 KITCHEN FRIDGE BOARD (DOODLES + HA SHOPPING TODO + WEEKLY MEALS)
// ============================================================================

struct KitchenFridgeBoardCardView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var selectedTab = 0 // 0 = Doodles, 1 = Shopping, 2 = Meals
    @State private var showSketchSheet = false
    @State private var newShoppingText = ""
    @State private var editingDay: Int?
    @State private var mealTitleDraft = ""

    private static let dayNames = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]

    private var todayIsoDay: Int {
        let wd = app.homeCalendar.component(.weekday, from: Date()) // 1 = Sun .. 7 = Sat
        return wd == 1 ? 7 : wd - 1
    }

    var body: some View {
        let board = app.config.entities.fridgeBoard
        let todayMeal = board.meals.first(where: { $0.dayOfWeek == todayIsoDay })?.title.nilIfBlank

        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("KITCHEN FRIDGE BOARD")
                            .font(WcFont.label)
                            .tracking(1.2)
                            .foregroundStyle(t.inkDim)
                        Text(todayMeal.map { "Tonight: \($0)" } ?? "Doodles, shopping list & weekly meals")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                    }
                    Spacer()
                }

                Picker("Fridge Tab", selection: $selectedTab) {
                    Text("Doodles").tag(0)
                    Text("Shopping (\(app.fridgeShoppingItems.count))").tag(1)
                    Text("Meals").tag(2)
                }
                .pickerStyle(.segmented)

                if selectedTab == 0 {
                    doodlesSection(board.sketches)
                } else if selectedTab == 1 {
                    shoppingSection
                } else {
                    mealsSection(board.meals)
                }
            }
        }
        .sheet(isPresented: $showSketchSheet) {
            FridgeSketchSheet { note in
                app.addFridgeSketch(note)
                showSketchSheet = false
            }
            .environment(\.wcTokens, t)
        }
        .alert("Dinner for \(editingDay.flatMap { Self.dayNames.indices.contains($0 - 1) ? Self.dayNames[$0 - 1] : nil } ?? "")", isPresented: Binding(
            get: { editingDay != nil },
            set: { if !$0 { editingDay = nil } }
        )) {
            TextField("e.g. Tacos, Roast Chicken…", text: $mealTitleDraft)
            Button("Save") {
                if let day = editingDay {
                    app.saveFridgeMeal(MealPlanEntry(dayOfWeek: day, title: mealTitleDraft.trimmingCharacters(in: .whitespacesAndNewlines)))
                }
                editingDay = nil
            }
            Button("Cancel", role: .cancel) { editingDay = nil }
        }
    }

    @ViewBuilder
    private func doodlesSection(_ sketches: [FridgeSketchNote]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                Button {
                    showSketchSheet = true
                } label: {
                    VStack(spacing: 6) {
                        Image(systemName: "scribble.variable")
                            .font(.system(size: 22, weight: .semibold))
                            .foregroundStyle(t.accent)
                        Text("Draw Note")
                            .font(WcFont.label)
                            .foregroundStyle(t.ink)
                    }
                    .frame(width: 110, height: 110)
                    .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.sunken))
                    .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(t.border, style: StrokeStyle(lineWidth: 1, dash: [5, 4])))
                }
                .buttonStyle(.plain)

                ForEach(sketches) { note in
                    VStack(alignment: .leading, spacing: 4) {
                        ZStack(alignment: .topTrailing) {
                            FridgeSketchCanvasPreview(strokes: note.strokes)
                                .frame(width: 120, height: 84)
                            Button {
                                app.deleteFridgeSketch(note.id)
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.system(size: 14))
                                    .foregroundStyle(Color.black.opacity(0.45))
                            }
                            .buttonStyle(.plain)
                            .padding(4)
                        }
                        Text(note.caption.nilIfBlank ?? note.author.nilIfBlank ?? "Note")
                            .font(WcFont.label)
                            .foregroundStyle(Color(hex: 0x111315))
                            .lineLimit(1)
                            .padding(.horizontal, 6)
                            .padding(.bottom, 5)
                    }
                    .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(Color(hex: UInt32(truncatingIfNeeded: note.bgHex & 0xFFFFFF))))
                }
            }
        }
    }

    @ViewBuilder
    private var shoppingSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            if app.fridgeShoppingTodoEntity == nil {
                Text("Add a Home Assistant To-do integration (e.g. Shopping List) to sync items here.")
                    .font(WcFont.bodySm)
                    .foregroundStyle(t.inkMuted)
            } else {
                HStack(spacing: 8) {
                    TextField("Add milk, eggs, coffee…", text: $newShoppingText)
                        .font(WcFont.bodySm)
                        .padding(9)
                        .background(RoundedRectangle(cornerRadius: 11, style: .continuous).fill(t.sunken))
                        .onSubmit { commitShoppingItem() }
                    Button {
                        commitShoppingItem()
                    } label: {
                        Image(systemName: "plus")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundStyle(.white)
                            .frame(width: 34, height: 34)
                            .background(Circle().fill(t.accent))
                    }
                    .buttonStyle(.plain)
                }

                if app.fridgeShoppingItems.isEmpty {
                    Text("Shopping list is clear.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkMuted)
                } else {
                    ForEach(app.fridgeShoppingItems.prefix(8), id: \.self) { item in
                        Button {
                            app.completeFridgeShoppingItem(item)
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "circle")
                                    .font(.system(size: 15))
                                    .foregroundStyle(t.accent)
                                Text(item)
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.ink)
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

    private func commitShoppingItem() {
        let trimmed = newShoppingText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        newShoppingText = ""
        app.addFridgeShoppingItem(trimmed)
    }

    @ViewBuilder
    private func mealsSection(_ meals: [MealPlanEntry]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(1...7, id: \.self) { dow in
                    let isToday = dow == todayIsoDay
                    let entry = meals.first(where: { $0.dayOfWeek == dow })
                    Button {
                        editingDay = dow
                        mealTitleDraft = entry?.title ?? ""
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(Self.dayNames[dow - 1].uppercased())
                                .font(WcFont.label)
                                .foregroundStyle(isToday ? t.accent : t.inkDim)
                            Text(entry?.title.nilIfBlank ?? "Tap to plan")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(entry?.title.nilIfBlank != nil ? t.ink : t.inkMuted)
                                .lineLimit(2)
                        }
                        .frame(width: 96, alignment: .leading)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(isToday ? t.accent.opacity(0.14) : t.sunken))
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(isToday ? t.accent : t.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }
}

struct FridgeSketchCanvasPreview: View {
    let strokes: [FridgeSketchStroke]

    var body: some View {
        Canvas { ctx, size in
            for stroke in strokes where stroke.points.count >= 4 {
                var path = Path()
                path.move(to: CGPoint(x: CGFloat(stroke.points[0]) * size.width, y: CGFloat(stroke.points[1]) * size.height))
                var i = 2
                while i + 1 < stroke.points.count {
                    path.addLine(to: CGPoint(x: CGFloat(stroke.points[i]) * size.width, y: CGFloat(stroke.points[i + 1]) * size.height))
                    i += 2
                }
                let col = Color(hex: UInt32(truncatingIfNeeded: stroke.colorHex & 0xFFFFFF))
                ctx.stroke(path, with: .color(col), style: StrokeStyle(lineWidth: max(1.5, CGFloat(stroke.widthNorm) * size.width), lineCap: .round, lineJoin: .round))
            }
        }
    }
}

private struct FridgeSketchSheet: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let onSave: (FridgeSketchNote) -> Void

    @State private var strokes: [FridgeSketchStroke] = []
    @State private var currentPoints: [Float] = []
    @State private var selectedInk: Int64 = 0xFF111315
    @State private var selectedBg: Int64 = 0xFFFEF3C7
    @State private var caption = ""

    private static let inks: [Int64] = [0xFF111315, 0xFFC22F29, 0xFF2155DB, 0xFF0E8256, 0xFF7C3AED]
    private static let stickyBgs: [Int64] = [0xFFFEF3C7, 0xFFDBEAFE, 0xFFFCE7F3, 0xFFD1FAE5]

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                GeometryReader { geo in
                    let size = geo.size
                    ZStack {
                        RoundedRectangle(cornerRadius: 20, style: .continuous)
                            .fill(Color(hex: UInt32(truncatingIfNeeded: selectedBg & 0xFFFFFF)))
                        FridgeSketchCanvasPreview(strokes: strokes + (currentPoints.count >= 4 ? [FridgeSketchStroke(colorHex: selectedInk, points: currentPoints)] : []))
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { val in
                                guard size.width > 1, size.height > 1 else { return }
                                let nx = Float(min(max(val.location.x / size.width, 0), 1))
                                let ny = Float(min(max(val.location.y / size.height, 0), 1))
                                if currentPoints.count < 160 {
                                    currentPoints.append(nx)
                                    currentPoints.append(ny)
                                }
                            }
                            .onEnded { _ in
                                if currentPoints.count >= 4 {
                                    strokes.append(FridgeSketchStroke(colorHex: selectedInk, points: currentPoints))
                                }
                                currentPoints = []
                            }
                    )
                }
                .frame(height: 260)

                HStack {
                    ForEach(Self.inks, id: \.self) { ink in
                        Circle()
                            .fill(Color(hex: UInt32(truncatingIfNeeded: ink & 0xFFFFFF)))
                            .frame(width: 28, height: 28)
                            .overlay(Circle().strokeBorder(Color.white, lineWidth: selectedInk == ink ? 3 : 0))
                            .onTapGesture { selectedInk = ink }
                    }
                    Spacer()
                    ForEach(Self.stickyBgs, id: \.self) { bg in
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(Color(hex: UInt32(truncatingIfNeeded: bg & 0xFFFFFF)))
                            .frame(width: 26, height: 26)
                            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous).strokeBorder(t.accent, lineWidth: selectedBg == bg ? 2 : 0))
                            .onTapGesture { selectedBg = bg }
                    }
                }

                TextField("Short caption (optional)", text: $caption)
                    .font(WcFont.body)
                    .padding(11)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))

                Spacer()
            }
            .padding(16)
            .background(t.canvas.ignoresSafeArea())
            .navigationTitle("Sticky Sketch")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Pin") {
                        let note = FridgeSketchNote(
                            id: "sk_\(Int64(Date().timeIntervalSince1970 * 1000))",
                            author: "Family",
                            bgHex: selectedBg,
                            caption: caption.trimmingCharacters(in: .whitespacesAndNewlines),
                            strokes: strokes,
                            createdAtMs: Int64(Date().timeIntervalSince1970 * 1000)
                        )
                        onSave(note)
                    }
                    .disabled(strokes.isEmpty && caption.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
        }
    }
}

// ============================================================================
// #8A PHOTO-TO-ROOM MOOD PAINTER SHEET
// ============================================================================

struct MoodPainterSheet: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    let roomName: String
    let lights: [Entity]
    let covers: [Entity]
    let onApply: (MoodPainterEngine.MoodPalette, [ServiceCallSpec]) -> Void

    @State private var selected: MoodPainterEngine.MoodPalette = MoodPainterEngine.presets[0]
    @State private var photoItem: PhotosPickerItem?
    @State private var includeCovers = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    // Live gradient preview banner
                    let pCol = Color(red: Double(selected.primaryRgb.r) / 255, green: Double(selected.primaryRgb.g) / 255, blue: Double(selected.primaryRgb.b) / 255)
                    let aCol = Color(red: Double(selected.accentRgb.r) / 255, green: Double(selected.accentRgb.g) / 255, blue: Double(selected.accentRgb.b) / 255)
                    ZStack(alignment: .bottomLeading) {
                        LinearGradient(colors: [pCol, aCol], startPoint: .topLeading, endPoint: .bottomTrailing)
                            .frame(height: 116)
                            .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(selected.name)
                                .font(WcFont.headlineSm)
                                .foregroundStyle(.white)
                            Text("\(selected.tagline) · \(selected.brightnessPct)% · \(selected.kelvin)K")
                                .font(WcFont.label)
                                .foregroundStyle(Color.white.opacity(0.9))
                        }
                        .padding(14)
                    }

                    PhotosPicker(selection: $photoItem, matching: .images) {
                        HStack(spacing: 8) {
                            Image(systemName: "photo.on.rectangle.angled")
                                .foregroundStyle(t.accent)
                            Text("Extract Palette from Photo")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            Spacer()
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12))
                                .foregroundStyle(t.inkDim)
                        }
                        .padding(14)
                        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.surface))
                        .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(t.border, lineWidth: 1))
                    }
                    .buttonStyle(.plain)

                    WcSectionHeader("Curated Atmospheres")
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 145), spacing: 10)], spacing: 10) {
                        ForEach(MoodPainterEngine.presets) { preset in
                            let isSel = preset.id == selected.id
                            let c1 = Color(red: Double(preset.primaryRgb.r) / 255, green: Double(preset.primaryRgb.g) / 255, blue: Double(preset.primaryRgb.b) / 255)
                            let c2 = Color(red: Double(preset.accentRgb.r) / 255, green: Double(preset.accentRgb.g) / 255, blue: Double(preset.accentRgb.b) / 255)
                            Button {
                                Haptics.selection()
                                selected = preset
                            } label: {
                                VStack(alignment: .leading, spacing: 6) {
                                    LinearGradient(colors: [c1, c2], startPoint: .leading, endPoint: .trailing)
                                        .frame(height: 36)
                                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                                    Text(preset.name)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                    Text(preset.tagline)
                                        .font(WcFont.label)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                }
                                .padding(10)
                                .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.surface))
                                .overlay(RoundedRectangle(cornerRadius: 16, style: .continuous).strokeBorder(isSel ? t.accent : t.border, lineWidth: isSel ? 2 : 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if !covers.isEmpty && selected.suggestedCoverPct != nil {
                        Toggle("Also position \(covers.count) room blind\(covers.count == 1 ? "" : "s")", isOn: $includeCovers)
                            .font(WcFont.bodySm)
                            .padding(.horizontal, 4)
                    }

                    Button {
                        let calls = MoodPainterEngine.buildRoomPaintCalls(
                            palette: selected,
                            lights: lights,
                            covers: covers,
                            includeCovers: includeCovers
                        )
                        onApply(selected, calls)
                        dismiss()
                    } label: {
                        Text("Paint \(roomName) (\(lights.count) light\(lights.count == 1 ? "" : "s"))")
                            .font(WcFont.semiBold(15))
                            .foregroundStyle(.white)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 14)
                            .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(t.accent))
                    }
                    .buttonStyle(.plain)
                }
                .padding(16)
            }
            .background(t.canvas.ignoresSafeArea())
            .navigationTitle("Mood Painter")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
            .onChange(of: photoItem) { _, newItem in
                guard let newItem else { return }
                Task {
                    if let data = try? await newItem.loadTransferable(type: Data.self),
                       let bytes = Self.sampleRgbaBytes(from: data) {
                        await MainActor.run {
                            selected = MoodPainterEngine.extractPaletteFromRgbaBytes(bytes, name: "Your Photo")
                        }
                    }
                }
            }
        }
    }

    private static func sampleRgbaBytes(from data: Data) -> [UInt8]? {
        guard let image = UIImage(data: data), let cg = image.cgImage else { return nil }
        let w = 24
        let h = 24
        var bytes = [UInt8](repeating: 0, count: w * h * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        guard let ctx = CGContext(
            data: &bytes,
            width: w,
            height: h,
            bitsPerComponent: 8,
            bytesPerRow: w * 4,
            space: colorSpace,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else { return nil }
        ctx.draw(cg, in: CGRect(x: 0, y: 0, width: w, height: h))
        return bytes
    }
}

// ============================================================================
// #8B COMPOUND CONCIERGE ACTION PLAN CARD
// ============================================================================

struct CompoundActionPlanCardView: View {
    @Environment(\.wcTokens) private var t

    let plan: CompoundConciergeEngine.CompoundPlan
    let alreadyRan: Bool
    let onRunAll: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Image(systemName: "sparkles")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(t.accent)
                Text("COMPOUND PLAN · \(plan.steps.count) STEP\(plan.steps.count == 1 ? "" : "S")")
                    .font(WcFont.label)
                    .tracking(1.0)
                    .foregroundStyle(t.accent)
                Spacer()
                if plan.whisperRecommended {
                    Label("Whisper", systemImage: "speaker.wave.1.fill")
                        .font(WcFont.label)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .foregroundStyle(t.inkMuted)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Capsule().fill(t.surface))
                }
            }

            VStack(spacing: 6) {
                ForEach(plan.steps) { step in
                    HStack(spacing: 10) {
                        Text(step.badge)
                            .font(.system(size: 9, weight: .bold))
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .foregroundStyle(t.accent)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 3)
                            .background(Capsule().fill(t.accent.opacity(0.14)))
                        VStack(alignment: .leading, spacing: 1) {
                            Text(step.title)
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                                .lineLimit(2)
                            Text(step.detail)
                                .font(WcFont.label)
                                .foregroundStyle(t.inkMuted)
                                .lineLimit(2)
                        }
                        Spacer()
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.surface))
                }
            }

            Button {
                onRunAll()
            } label: {
                HStack {
                    Spacer()
                    Text(alreadyRan ? "✓ Plan Executed" : "Run All \(plan.steps.count) Action\(plan.steps.count == 1 ? "" : "s")")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(.white)
                    Spacer()
                }
                .padding(.vertical, 10)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(alreadyRan ? Color(hex: 0x119B67) : t.accent))
            }
            .buttonStyle(.plain)
            .disabled(alreadyRan)
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.accent.opacity(t.isDark ? 0.14 : 0.09)))
        .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.accent.opacity(0.36), lineWidth: 1))
    }
}

import SwiftUI
import UIKit
import CoreImage
import CoreImage.CIFilterBuiltins
import HouseCore

// MARK: - #2 Pass the Baton (Shared Household Micro-States)

struct PassTheBatonCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let statuses: [HouseholdLivingEngine.BatonStatus]

    var body: some View {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let overdueCount = statuses.filter(\.isOverdue).count
        let doneCount = statuses.filter(\.isDone).count
        let snoozed = app.config.entities.batons.nudgesSnoozedUntilMs > nowMs
        let tint: Color = overdueCount > 0 ? t.amber : t.accent2

        WcCard(padding: 16, activeTint: overdueCount > 0 ? t.amber : nil) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(tint.opacity(t.isDark ? 0.18 : 0.12))
                            .frame(width: 34, height: 34)
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(tint)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Household Batons")
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text(
                            overdueCount > 0
                                ? "\(overdueCount) overdue · \(doneCount)/\(statuses.count) done"
                                : "\(doneCount) of \(statuses.count) done this cycle"
                        )
                        .font(WcFont.bodySm)
                        .foregroundStyle(overdueCount > 0 ? t.amber : t.inkMuted)
                    }
                    Spacer(minLength: 6)
                    if overdueCount > 0 && !snoozed {
                        WcChip("Snooze 1h", symbol: "bell.slash") {
                            app.snoozeBatons()
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    } else if snoozed {
                        StatusBadge(text: "Snoozed", color: t.inkMuted)
                    }
                    WcChip("Care Log", symbol: "list.bullet.clipboard") {
                        app.showCareLogSheet = true
                    }
                    .fixedSize(horizontal: true, vertical: false)
                    if !app.forcedKidMode {
                        Button {
                            Haptics.light()
                            app.showBatonsSheet = true
                        } label: {
                            Image(systemName: "slider.horizontal.3")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(t.inkMuted)
                                .padding(7)
                                .background(Circle().fill(t.sunken))
                        }
                        .buttonStyle(.plain)
                    }
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(statuses) { bs in
                        let col: Color = bs.isDone ? t.accent2 : (bs.isOverdue ? t.amber : t.ink)
                        Button {
                            Haptics.medium()
                            app.toggleBaton(bs)
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: bs.isDone ? "checkmark.circle.fill" : (bs.isOverdue ? "exclamationmark.circle.fill" : "circle"))
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundStyle(col)
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(bs.baton.title)
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(t.ink)
                                        .lineLimit(1)
                                    Text(bs.subtitle)
                                        .font(WcFont.micro)
                                        .foregroundStyle(bs.isDone ? t.accent2 : (bs.isOverdue ? t.amber : t.inkMuted))
                                        .lineLimit(1)
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .fill(bs.isDone ? t.accent2.opacity(0.14) : (bs.isOverdue ? t.amber.opacity(0.14) : t.sunken))
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                    .strokeBorder(bs.isDone ? t.accent2.opacity(0.4) : (bs.isOverdue ? t.amber.opacity(0.45) : t.border), lineWidth: 1)
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

struct BatonManagerSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var batons: [HouseholdBaton] = []
    @State private var newName: String = ""
    @State private var newSchedule: String = "daily"

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Starter Presets")
                                WcChip("Load Starter Batons (Pets, Dishwasher, Meds, Bins)", symbol: "sparkles", active: true) {
                                    let existingIds = Set(batons.map(\.id))
                                    batons += HouseholdLivingEngine.starterBatons().filter { !existingIds.contains($0.id) }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Add Custom Baton")
                                TextField("Name (e.g. Water Herbs, Take Vitamins)", text: $newName)
                                    .textFieldStyle(.roundedBorder)
                                Picker("Reset schedule", selection: $newSchedule) {
                                    Text("Daily").tag("daily")
                                    Text("Twice Daily").tag("twice_daily")
                                    Text("Weekly").tag("weekly")
                                    Text("Manual").tag("manual")
                                }
                                .pickerStyle(.segmented)
                                Button {
                                    let clean = newName.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !clean.isEmpty else { return }
                                    batons.append(
                                        HouseholdBaton(
                                            id: "baton_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                            title: clean,
                                            resetSchedule: newSchedule
                                        )
                                    )
                                    newName = ""
                                } label: {
                                    Label("Add Baton", systemImage: "plus.circle.fill")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        if !batons.isEmpty {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 8) {
                                    WcSectionHeader("Active Batons (\(batons.count))")
                                    ForEach(batons) { b in
                                        HStack {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(b.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                                Text(b.resetSchedule.replacingOccurrences(of: "_", with: " ").capitalized)
                                                    .font(WcFont.micro).foregroundStyle(t.inkMuted)
                                            }
                                            Spacer()
                                            Button(role: .destructive) {
                                                batons.removeAll { $0.id == b.id }
                                            } label: {
                                                Image(systemName: "trash")
                                                    .font(.system(size: 14))
                                                    .foregroundStyle(t.alert)
                                            }
                                            .buttonStyle(.plain)
                                        }
                                        .padding(.vertical, 6)
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Pass the Baton")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        app.saveBatons(batons)
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
            .onAppear {
                batons = app.config.entities.batons.batons
            }
        }
    }
}

// MARK: - #3 Pre-Flight Leaving Check & Split-Arrival Choreography

struct PreFlightLeavingSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let hour = app.homeCalendar.component(.hour, from: Date())
        let report = HouseholdLivingEngine.evaluatePreFlightCheck(
            config: app.config,
            entities: app.haState.entities,
            rainSoon: false,
            nowMs: nowMs
        )
        let arrival = HouseholdLivingEngine.buildArrivalChoreography(
            config: app.config,
            entities: app.haState.entities,
            isFirstHome: true,
            hourOfDay: hour
        )

        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 18, activeTint: report.allClear ? t.accent2 : t.amber) {
                            VStack(alignment: .leading, spacing: 10) {
                                HStack(spacing: 10) {
                                    Image(systemName: report.allClear ? "checkmark.shield.fill" : "exclamationmark.shield.fill")
                                        .font(.system(size: 26))
                                        .foregroundStyle(report.allClear ? t.accent2 : t.amber)
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(report.headline)
                                            .font(WcFont.headlineSm)
                                            .foregroundStyle(t.ink)
                                        Text(report.allClear ? "Nothing left open, unlocked, or unsafe." : "Review exceptions before heading out.")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                    }
                                }
                                if !report.allFixCalls.isEmpty {
                                    Button {
                                        app.executeServiceCalls(report.allFixCalls, undoLabel: "Fix All & Lock Up")
                                        dismiss()
                                    } label: {
                                        Label("Fix All & Lock Up (\(report.allFixCalls.count))", systemImage: "lock.shield.fill")
                                            .font(WcFont.bodyMedium)
                                            .foregroundStyle(.white)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 12)
                                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(t.accent))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }

                        if !report.items.isEmpty {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("Exceptions (\(report.items.count))")
                                    ForEach(report.items) { item in
                                        let col: Color = item.severity == "urgent" ? t.alert : (item.severity == "warn" ? t.amber : t.accent)
                                        HStack(spacing: 10) {
                                            Circle().fill(col).frame(width: 9, height: 9)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(item.title)
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(t.ink)
                                                    .lineLimit(2)
                                                Text(item.detail)
                                                    .font(WcFont.micro)
                                                    .foregroundStyle(t.inkMuted)
                                                    .lineLimit(2)
                                            }
                                            Spacer(minLength: 6)
                                            if !item.fixCalls.isEmpty, let label = item.fixLabel {
                                                WcChip(label, active: true, activeColor: col) {
                                                    app.executeServiceCalls(item.fixCalls, undoLabel: item.title)
                                                }
                                                .fixedSize(horizontal: true, vertical: false)
                                            }
                                        }
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 8) {
                                WcSectionHeader("Split-Arrival Lighting", subtitle: arrival.label)
                                Text(
                                    arrival.isQuietLateArrival
                                        ? "Quiet late-night mode: dims pathway lights to 15% warm glow without waking anyone."
                                        : "First-home welcome mode: gently illuminates entry lights to 65%."
                                )
                                .font(WcFont.bodySm)
                                .foregroundStyle(t.inkMuted)
                                if !arrival.calls.isEmpty {
                                    WcChip("Test Arrival Now", symbol: "figure.walk.arrival") {
                                        app.executeServiceCalls(arrival.calls, undoLabel: arrival.label)
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Pre-Flight Leaving Check")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

// MARK: - #4 Pet Thermal & Alone-at-Home Safety Guardian

struct PetGuardianCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let status: HouseholdLivingEngine.PetGuardianStatus

    var body: some View {
        let isUrgent = status.alertState == .tooHot || status.alertState == .tooCold
        let tint: Color = isUrgent ? t.alert : (status.alertState == .needsSunsetLight ? t.amber : t.accent2)

        WcCard(padding: 16, activeTint: tint) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 10) {
                    ZStack {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(tint.opacity(0.18))
                            .frame(width: 36, height: 36)
                        Image(systemName: "pawprint.fill")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundStyle(tint)
                    }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(status.headline)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                        Text(status.detail)
                            .font(WcFont.bodySm)
                            .foregroundStyle(isUrgent ? t.alert : t.inkMuted)
                    }
                    Spacer()
                    if let temp = status.indoorTempC {
                        Text(HouseUnits.formatCanonicalTempC(temp, prefs: app.unitPrefs, includeUnit: false))
                            .font(WcFont.headlineSm)
                            .foregroundStyle(tint)
                    }
                }
                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    if !status.recoveryCalls.isEmpty, let label = status.recoveryLabel {
                        WcChip(label, symbol: "thermometer.medium", active: true, activeColor: tint) {
                            app.executeServiceCalls(status.recoveryCalls, undoLabel: label)
                        }
                    }
                    WcChip(app.config.entities.petGuardian.manualArmed ? "Disarm Manual" : "Arm Manual", symbol: "shield") {
                        app.togglePetManualArm()
                    }
                }
            }
        }
    }
}

// MARK: - #7 Kids' Visual Morning & Bedtime Launchpad

struct KidRoutineCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let status: HouseholdLivingEngine.KidRoutineStatus

    var body: some View {
        let progress = status.totalCount > 0 ? Double(status.doneCount) / Double(status.totalCount) : 0
        let accent: Color = status.allDone ? t.accent2 : Color(hex: 0x6366F1)

        WcCard(padding: 16, activeTint: accent) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(status.routine.name)
                            .font(WcFont.bodyMedium)
                            .foregroundStyle(t.ink)
                            .lineLimit(1)
                        Text(
                            status.allDone
                                ? "All done! Streak: \(status.routine.streakDays) day\(status.routine.streakDays == 1 ? "" : "s")"
                                : "\(status.doneCount)/\(status.totalCount) done · \(max(0, status.minutesToTarget))m to go"
                        )
                        .font(WcFont.bodySm)
                        .foregroundStyle(status.allDone ? t.accent2 : t.inkMuted)
                        .lineLimit(2)
                    }
                    Spacer()
                    if status.routine.streakDays > 0 {
                        StatusBadge(text: "🔥 \(status.routine.streakDays)", color: t.amber)
                    }
                }

                ProgressView(value: progress)
                    .tint(accent)

                if let hint = status.weatherHint {
                    Label(hint, systemImage: "cloud.sun.fill")
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.accent)
                }

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(status.steps) { st in
                        Button {
                            Haptics.medium()
                            app.toggleKidRoutineStep(routineId: status.routine.id, stepId: st.step.id)
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: st.isDone ? "checkmark.circle.fill" : "circle")
                                    .foregroundStyle(st.isDone ? t.accent2 : t.inkMuted)
                                Text(st.step.title)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                if st.autoTicked {
                                    Text("AUTO")
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.accent2)
                                }
                            }
                            .padding(.horizontal, 12)
                            .padding(.vertical, 8)
                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(st.isDone ? t.accent2.opacity(0.15) : t.sunken))
                            .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).strokeBorder(st.isDone ? t.accent2.opacity(0.45) : t.border, lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

// MARK: - #5 Adaptive Interface Modes (Simple Companion & Senior High-Contrast Large)

struct AdaptiveHomeView: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let mode: String // "simple" | "senior"

    private var isSenior: Bool { mode == AppConfig.uiModeSenior }

    var body: some View {
        let tileMinHeight: CGFloat = isSenior ? 84 : 68
        let titleFont: Font = isSenior ? .system(size: 24, weight: .bold) : WcFont.headlineSm
        let labelFont: Font = isSenior ? .system(size: 18, weight: .semibold) : WcFont.bodyMedium

        ZStack {
            t.canvas.ignoresSafeArea()
            ScrollView {
                VStack(alignment: .leading, spacing: isSenior ? 18 : 14) {
                    HStack(alignment: .center) {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(app.homeName)
                                .font(titleFont)
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                                .minimumScaleFactor(0.85)
                            if let tempC = app.currentWeatherTempC {
                                let condLabel = app.currentWeatherCondition.flatMap { c -> String? in
                                    let lbl = DomainHelpers.weatherLabel(c)
                                    return lbl.isBlank || lbl == "—" ? nil : lbl
                                }
                                let tStr = HouseUnits.formatCanonicalTempC(tempC, prefs: app.unitPrefs, decimals: 0, includeUnit: false)
                                Text(condLabel.map { "\(tStr) · \($0)" } ?? tStr)
                                    .font(isSenior ? .system(size: 18, weight: .medium) : WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                                    .lineLimit(1)
                            }
                        }
                        Spacer(minLength: 6)
                        if app.activeAccessPolicy?.uiMode.isEmpty ?? true {
                            WcChip("Full View", symbol: "square.grid.2x2") {
                                app.setDeviceUiMode(AppConfig.uiModeStandard)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                        }
                        Button {
                            app.showSettings = true
                        } label: {
                            Image(systemName: "gearshape.fill")
                                .font(.system(size: isSenior ? 22 : 18))
                                .foregroundStyle(t.ink)
                                .padding(10)
                                .background(Circle().fill(t.surface))
                        }
                        .buttonStyle(.plain)
                    }

                    // Prominent Call Family Intercom Button for Senior Mode
                    Button {
                        Haptics.warning()
                        app.callFamilyAlert()
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "phone.fill")
                                .font(.system(size: isSenior ? 26 : 20, weight: .bold))
                            Text("Call Family")
                                .font(isSenior ? .system(size: 22, weight: .bold) : WcFont.headlineSm)
                            Spacer()
                            Text("TAP TO ALERT")
                                .font(WcFont.label)
                                .opacity(0.9)
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 20)
                        .frame(minHeight: tileMinHeight)
                        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(t.alert))
                    }
                    .buttonStyle(.plain)

                    // Quick Home Actions
                    HStack(spacing: 12) {
                        Button {
                            app.showPreFlightSheet = true
                        } label: {
                            VStack(spacing: 6) {
                                Image(systemName: "checkmark.shield.fill").font(.system(size: isSenior ? 24 : 20))
                                Text("Leaving Check").font(labelFont)
                            }
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity, minHeight: tileMinHeight)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: isSenior ? 2 : 1))
                        }
                        .buttonStyle(.plain)

                        Button {
                            app.turnOffAllLights()
                        } label: {
                            VStack(spacing: 6) {
                                Image(systemName: "lightbulb.slash.fill").font(.system(size: isSenior ? 24 : 20))
                                Text("All Lights OFF").font(labelFont)
                            }
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity, minHeight: tileMinHeight)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: isSenior ? 2 : 1))
                        }
                        .buttonStyle(.plain)
                    }

                    HStack(spacing: 12) {
                        Button {
                            app.openFamilyChat()
                        } label: {
                            VStack(spacing: 6) {
                                Image(systemName: "bubble.left.and.bubble.right.fill").font(.system(size: isSenior ? 24 : 20))
                                Text("Family Chat").font(labelFont)
                            }
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity, minHeight: tileMinHeight)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: isSenior ? 2 : 1))
                        }
                        .buttonStyle(.plain)

                        Button {
                            app.showSeniorScheduleSheet = true
                        } label: {
                            VStack(spacing: 6) {
                                Image(systemName: "calendar").font(.system(size: isSenior ? 24 : 20))
                                Text("Schedule").font(labelFont)
                            }
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity, minHeight: tileMinHeight)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: isSenior ? 2 : 1))
                        }
                        .buttonStyle(.plain)

                        Button {
                            app.turnOffAllClimates()
                        } label: {
                            VStack(spacing: 6) {
                                Image(systemName: "snowflake.slash").font(.system(size: isSenior ? 24 : 20))
                                Text("All AC OFF").font(labelFont)
                            }
                            .foregroundStyle(t.ink)
                            .frame(maxWidth: .infinity, minHeight: tileMinHeight)
                            .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(t.surface))
                            .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(t.border, lineWidth: isSenior ? 2 : 1))
                        }
                        .buttonStyle(.plain)
                    }

                    // Daily Meds / Batons
                    if !app.batonStatuses.isEmpty {
                        PassTheBatonCard(statuses: app.batonStatuses)
                    }

                    // Plain-English Rooms
                    let litCapableRooms = app.areaSummaries.filter { $0.lights > 0 }
                    Text("ROOMS")
                        .font(WcFont.label)
                        .foregroundStyle(t.inkMuted)
                    if litCapableRooms.isEmpty {
                        EmptyStateCard(
                            symbol: "lightbulb.slash",
                            title: "No Room Lights Found",
                            message: "Rooms with lights in Home Assistant will appear here as large one-tap buttons."
                        )
                    } else {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: isSenior ? 260 : 170), spacing: 12)], spacing: 12) {
                            ForEach(litCapableRooms) { summary in
                                let on = summary.lightsOn > 0
                                Button {
                                    Haptics.medium()
                                    app.toggleAreaLights(summary)
                                } label: {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 4) {
                                            Text(summary.area.name)
                                                .font(labelFont)
                                                .foregroundStyle(t.ink)
                                                .lineLimit(1)
                                            Text(on ? "Lights ON · Tap to Turn OFF" : "Lights OFF · Tap to Turn ON")
                                                .font(isSenior ? .system(size: 15, weight: .medium) : WcFont.bodySm)
                                                .foregroundStyle(on ? t.amber : t.inkMuted)
                                                .lineLimit(2)
                                        }
                                        Spacer(minLength: 6)
                                        Image(systemName: on ? "lightbulb.fill" : "lightbulb")
                                            .font(.system(size: isSenior ? 28 : 22))
                                            .foregroundStyle(on ? t.amber : t.inkDim)
                                    }
                                    .padding(.horizontal, 16)
                                    .frame(minHeight: tileMinHeight)
                                    .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(on ? t.amber.opacity(0.16) : t.surface))
                                    .overlay(RoundedRectangle(cornerRadius: 18, style: .continuous).strokeBorder(on ? t.amber : t.border, lineWidth: isSenior ? 2 : 1))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .padding(18)
            }
        }
    }
}

// MARK: - #6 Multi-Home Switcher & Care-Home Peace of Mind

struct CareHomeGlanceStrip: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var orbPulse = false

    let glances: [HousingModesEngine.CareHomeGlance]

    var body: some View {
        WcCard(padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Label("CARE-HOME PEACE OF MIND", systemImage: "heart.text.square.fill")
                        .font(WcFont.label)
                        .foregroundStyle(t.accent2)
                    Spacer()
                    Button {
                        Task { await app.refreshCareHomeGlances() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(t.inkMuted)
                    }
                    .buttonStyle(.plain)
                }

                ForEach(glances) { g in
                    let col: Color = g.level == .normal ? t.accent2 : (g.level == .quietCheck ? t.amber : t.inkMuted)
                    HStack(spacing: 10) {
                        ZStack {
                            Circle()
                                .fill(col.opacity(0.22))
                                .frame(width: 24, height: 24)
                                .scaleEffect(orbPulse ? 1.15 : 0.88)
                            Circle()
                                .fill(col)
                                .frame(width: 10, height: 10)
                        }
                        .onAppear {
                            guard motionLevel == .full, !reduceMotion else { orbPulse = false; return }
                            withAnimation(HouseMotion.easeBreath(duration: 2.2).repeatForever(autoreverses: true)) {
                                orbPulse = true
                            }
                        }
                        .onChange(of: motionLevel) { _, lvl in
                            if lvl != .full || reduceMotion {
                                orbPulse = false
                            } else {
                                withAnimation(HouseMotion.easeBreath(duration: 2.2).repeatForever(autoreverses: true)) {
                                    orbPulse = true
                                }
                            }
                        }
                        .onChange(of: reduceMotion) { _, reduced in
                            if reduced || motionLevel != .full {
                                orbPulse = false
                            } else {
                                withAnimation(HouseMotion.easeBreath(duration: 2.2).repeatForever(autoreverses: true)) {
                                    orbPulse = true
                                }
                            }
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text("\(g.homeName) · \(g.headline)")
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(t.ink)
                            Text(g.detail)
                                .font(WcFont.micro)
                                .foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        if let temp = g.indoorTempC {
                            Text(HouseUnits.formatCanonicalTempC(temp, prefs: app.unitPrefs, includeUnit: false))
                                .font(WcFont.bodySmSemi)
                                .foregroundStyle(col)
                        }
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }
            }
        }
    }
}

struct HomeSwitcherSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var name = ""
    @State private var role = "holiday"
    @State private var localUrl = ""
    @State private var remoteUrl = ""
    @State private var token = ""
    @State private var careExpectedHour = 10
    @State private var careKeywords = "kitchen, kettle, fridge, living, hall, motion"
    @State private var careTempEntityId = ""

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Saved Homes")
                                if app.config.savedHomes.isEmpty {
                                    Text("Active: \(app.homeName). Add a holiday home, rental, or elderly parent's care home below.")
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                } else {
                                    ForEach(app.config.savedHomes) { prof in
                                        let active = prof.id == app.config.activeHomeId
                                        HStack {
                                            let urlStr = prof.haRemoteUrl.isEmpty ? prof.haLocalUrl : prof.haRemoteUrl
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(prof.name)
                                                    .font(WcFont.bodySmSemi)
                                                    .foregroundStyle(t.ink)
                                                    .lineLimit(1)
                                                Text(urlStr.isEmpty ? prof.role.capitalized : "\(prof.role.capitalized) · \(urlStr)")
                                                    .font(WcFont.micro)
                                                    .foregroundStyle(t.inkMuted)
                                                    .lineLimit(1)
                                                    .truncationMode(.middle)
                                            }
                                            Spacer(minLength: 4)
                                            if active {
                                                StatusBadge(text: "Active", color: t.accent2)
                                            } else {
                                                WcChip("Switch", active: true) {
                                                    Task { await app.switchHomeProfile(prof) }
                                                    dismiss()
                                                }
                                                .fixedSize(horizontal: true, vertical: false)
                                            }
                                            if !active {
                                                Button(role: .destructive) {
                                                    Task { await app.deleteHomeProfile(prof.id) }
                                                } label: {
                                                    Image(systemName: "trash").foregroundStyle(t.alert)
                                                }
                                                .buttonStyle(.plain)
                                            }
                                        }
                                        .padding(10)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Add Home or Care Profile", subtitle: "Tokens stay in this device's Keychain only")
                                TextField("Home Name (e.g. Mum's House, Beach House)", text: $name)
                                    .textFieldStyle(.roundedBorder)
                                Picker("Role", selection: $role) {
                                    Text("Holiday").tag("holiday")
                                    Text("Care Home").tag("care")
                                    Text("Rental").tag("rental")
                                    Text("Studio").tag("studio")
                                }
                                .pickerStyle(.segmented)
                                TextField("Local URL (optional, http://homeassistant.local:8123)", text: $localUrl)
                                    .textFieldStyle(.roundedBorder)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                TextField("Remote HTTPS URL (optional)", text: $remoteUrl)
                                    .textFieldStyle(.roundedBorder)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                SecureField("Long-Lived Access Token", text: $token)
                                    .textFieldStyle(.roundedBorder)
                                if role == "care" {
                                    Stepper("Morning activity by \(String(format: "%02d:00", careExpectedHour))", value: $careExpectedHour, in: 6...14)
                                        .font(WcFont.bodySm)
                                    TextField("Activity keywords (comma-separated)", text: $careKeywords)
                                        .textFieldStyle(.roundedBorder)
                                    TextField("Room temp sensor entity ID (optional)", text: $careTempEntityId)
                                        .textFieldStyle(.roundedBorder)
                                        .textInputAutocapitalization(.never)
                                        .autocorrectionDisabled()
                                }

                                Button {
                                    let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
                                    let cleanTok = token.trimmingCharacters(in: .whitespacesAndNewlines)
                                    guard !cleanName.isEmpty, !cleanTok.isEmpty, (!localUrl.isEmpty || !remoteUrl.isEmpty) else { return }
                                    let parsedKw = careKeywords
                                        .split(separator: ",")
                                        .map { $0.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() }
                                        .filter { !$0.isEmpty }
                                    let prof = HomeProfile(
                                        id: "home_\(Int64(Date().timeIntervalSince1970 * 1000))",
                                        name: cleanName,
                                        role: role,
                                        haLocalUrl: AppConfig.normalizeUrl(localUrl, defaultHttps: false),
                                        haRemoteUrl: AppConfig.normalizeUrl(remoteUrl, defaultHttps: true),
                                        careActivityKeywords: parsedKw.isEmpty ? ["kitchen", "kettle", "fridge", "living", "hall", "motion"] : parsedKw,
                                        careExpectedByHour: careExpectedHour,
                                        careTempEntityId: careTempEntityId.trimmingCharacters(in: .whitespacesAndNewlines)
                                    )
                                    Task { await app.addHomeProfile(prof, token: cleanTok) }
                                    name = ""; localUrl = ""; remoteUrl = ""; token = ""; careTempEntityId = ""
                                } label: {
                                    Label("Save Home Profile", systemImage: "plus.circle.fill")
                                        .font(WcFont.bodySmSemi)
                                        .foregroundStyle(.white)
                                        .frame(maxWidth: .infinity)
                                        .padding(.vertical, 11)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Homes & Care Check")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

// MARK: - #8 Renter & Apartment Mode Views

struct RenterSafetyAlertBanner: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let alerts: [HousingModesEngine.SafetyPlugAlert]

    var body: some View {
        WcCard(padding: 14, activeTint: t.alert) {
            VStack(alignment: .leading, spacing: 8) {
                Label("SAFETY PLUG GUARD", systemImage: "flame.fill")
                    .font(WcFont.label)
                    .foregroundStyle(t.alert)
                ForEach(alerts) { al in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(al.displayName).font(WcFont.bodySmSemi).foregroundStyle(t.ink).lineLimit(1)
                            Text(al.reason).font(WcFont.micro).foregroundStyle(t.alert).lineLimit(2)
                        }
                        Spacer(minLength: 4)
                        WcChip("Turn OFF", symbol: "power", active: true, activeColor: t.alert) {
                            app.executeServiceCalls([al.shutoffCall], undoLabel: "Turn off \(al.displayName)")
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    }
                }
            }
        }
    }
}

struct RunningPlugCostsCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let costs: [HousingModesEngine.RunningPlugCost]

    var body: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Live Plug Running Costs", subtitle: "Estimated cost per hour at current tariff")
                ForEach(costs) { c in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(c.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink).lineLimit(1)
                            Text("\(Int(c.watts.rounded())) W · \(c.rateLabel)")
                                .font(WcFont.micro).foregroundStyle(t.inkMuted).lineLimit(1)
                        }
                        Spacer(minLength: 4)
                        WcChip("Off", symbol: "power") {
                            app.turnOffEntity(c.entityId)
                        }
                        .fixedSize(horizontal: true, vertical: false)
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }
            }
        }
    }
}

struct VirtualThermostatCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let state: HousingModesEngine.VirtualThermostatState

    var body: some View {
        let activeTint: Color = !state.config.enabled ? t.inkMuted : (state.config.mode == "cool" ? WcTokens.skyHex : t.amber)
        WcCard(padding: 16, activeTint: state.switchOn ? activeTint : nil) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.config.name).font(WcFont.bodyMedium).foregroundStyle(t.ink)
                        Text(state.statusText).font(WcFont.bodySm).foregroundStyle(activeTint)
                    }
                    Spacer()
                    Toggle("", isOn: Binding(
                        get: { state.config.enabled },
                        set: { _ in app.toggleVirtualThermostat(state.config.id) }
                    ))
                    .labelsHidden()
                    .tint(activeTint)
                }
                HStack {
                    if let cur = state.currentTempC {
                        Text("Now \(String(format: "%.1f", cur))°")
                            .font(WcFont.bodySm)
                            .foregroundStyle(t.inkMuted)
                    }
                    Spacer()
                    HStack(spacing: 10) {
                        Button {
                            app.setVirtualThermostatTarget(state.config.id, targetC: max(12, state.config.targetTempC - 0.5))
                        } label: {
                            Image(systemName: "minus.circle.fill").font(.system(size: 24)).foregroundStyle(t.inkMuted)
                        }.buttonStyle(.plain)
                        Text("\(String(format: "%.1f", state.config.targetTempC))°")
                            .font(WcFont.headlineSm)
                            .foregroundStyle(t.ink)
                        Button {
                            app.setVirtualThermostatTarget(state.config.id, targetC: min(30, state.config.targetTempC + 0.5))
                        } label: {
                            Image(systemName: "plus.circle.fill").font(.system(size: 24)).foregroundStyle(activeTint)
                        }.buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

// MARK: - #9 Guest & Short-Stay Welcome Pack + Offline Wi-Fi QR

private func generateOfflineQrImage(_ payload: String) -> UIImage? {
    let context = CIContext()
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(payload.utf8)
    filter.correctionLevel = "M"
    guard let output = filter.outputImage else { return nil }
    let scaled = output.transformed(by: CGAffineTransform(scaleX: 10, y: 10))
    guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
    return UIImage(cgImage: cgImage)
}

struct GuestWelcomePackSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var draft = GuestStayConfig()
    @State private var checkedCheckout: Set<String> = []

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        if !draft.wifiSsid.isEmpty {
                            let qrPayload = HousingModesEngine.buildWifiQrString(ssid: draft.wifiSsid, password: draft.wifiPassword)
                            WcCard(padding: 18) {
                                VStack(spacing: 12) {
                                    Text("SCAN TO JOIN WI-FI")
                                        .font(WcFont.label)
                                        .foregroundStyle(t.inkMuted)
                                    if let qr = generateOfflineQrImage(qrPayload) {
                                        Image(uiImage: qr)
                                            .interpolation(.none)
                                            .resizable()
                                            .scaledToFit()
                                            .frame(width: 180, height: 180)
                                            .padding(10)
                                            .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(.white))
                                    }
                                    Text(draft.wifiSsid).font(WcFont.bodyMedium).foregroundStyle(t.ink)
                                    if !draft.wifiPassword.isEmpty {
                                        Text("Password: \(draft.wifiPassword)")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.inkMuted)
                                    }
                                }
                                .frame(maxWidth: .infinity)
                            }
                        }

                        if !draft.guideItems.isEmpty {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("House Manual")
                                    ForEach(draft.guideItems) { item in
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(item.title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                                            Text(item.body).font(WcFont.bodySm).foregroundStyle(t.inkMuted)
                                        }
                                        .padding(10)
                                        .frame(maxWidth: .infinity, alignment: .leading)
                                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                                    }
                                }
                            }
                        }

                        if !draft.checkoutChecklist.isEmpty {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 8) {
                                    WcSectionHeader("Checkout Checklist")
                                    ForEach(draft.checkoutChecklist, id: \.self) { step in
                                        let done = checkedCheckout.contains(step)
                                        Button {
                                            if done {
                                                checkedCheckout.remove(step)
                                            } else {
                                                checkedCheckout.insert(step)
                                            }
                                        } label: {
                                            HStack(spacing: 10) {
                                                Image(systemName: done ? "checkmark.circle.fill" : "circle")
                                                    .foregroundStyle(done ? t.accent2 : t.inkMuted)
                                                Text(step).font(WcFont.bodySm).foregroundStyle(t.ink)
                                                Spacer()
                                            }
                                            .padding(.vertical, 5)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                            }
                        }

                        if app.haState.isAdmin {
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("Host Settings & Stay Guardrails")
                                    Toggle("Guest Stay Mode Active", isOn: $draft.enabled).tint(t.accent)
                                    Toggle("Suppress Away Automations", isOn: $draft.suppressAwayAutomations).tint(t.accent)
                                    TextField("Guest Wi-Fi SSID", text: $draft.wifiSsid).textFieldStyle(.roundedBorder)
                                    SecureField("Guest Wi-Fi Password", text: $draft.wifiPassword).textFieldStyle(.roundedBorder)
                                    TextField("Emergency Contacts", text: $draft.emergencyContacts).textFieldStyle(.roundedBorder)
                                    WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                        ForEach([1, 2, 3, 7], id: \.self) { days in
                                            WcChip("\(days)d Stay") {
                                                draft.enabled = true
                                                draft.checkoutAtMs = Int64(Date().timeIntervalSince1970 * 1000) + Int64(days) * 86_400_000
                                                if draft.guideItems.isEmpty { draft.guideItems = HousingModesEngine.starterHouseGuide() }
                                            }
                                        }
                                    }
                                    Button {
                                        app.saveGuestStay(draft)
                                        dismiss()
                                    } label: {
                                        Text("Save Welcome Pack")
                                            .font(WcFont.bodySmSemi)
                                            .foregroundStyle(.white)
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 11)
                                            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            WcCard(padding: 16) {
                                VStack(alignment: .leading, spacing: 10) {
                                    WcSectionHeader("Ephemeral Scoped Guest Pass", subtitle: "Auto-expiring QR & policy (blocks locks, alarms & cameras)")
                                    ScopedGuestPassCreatorCard()
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Guest Welcome Pack")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .onAppear {
                draft = app.config.entities.guestStay
                if draft.guideItems.isEmpty {
                    draft.guideItems = HousingModesEngine.starterHouseGuide()
                }
            }
        }
    }
}

private struct ScopedGuestPassCreatorCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    @State private var passName = "Weekend Guest"
    @State private var passHours = 24
    @State private var allowLights = true
    @State private var allowClimate = true
    @State private var allowCovers = false
    @State private var selectedAreas: Set<String> = []
    @State private var savedPassNotice: String? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            TextField("Guest label (matches HA account)", text: $passName)
                .textFieldStyle(.roundedBorder)
            WcFlowLayout(spacing: 6, lineSpacing: 6) {
                ForEach([12, 24, 48, 168], id: \.self) { h in
                    WcChip(h == 168 ? "7 days" : "\(h)h", active: passHours == h) {
                        passHours = h
                    }
                }
            }
            WcFlowLayout(spacing: 6, lineSpacing: 6) {
                ForEach(app.visibleAreas.sorted(by: { $0.name < $1.name }), id: \.id) { area in
                    let sel = selectedAreas.contains(area.id)
                    WcChip(area.name, active: sel) {
                        if sel { selectedAreas.remove(area.id) } else { selectedAreas.insert(area.id) }
                    }
                }
            }
            WcFlowLayout(spacing: 6, lineSpacing: 6) {
                WcChip("Lights", active: allowLights, activeColor: t.accent2) { allowLights.toggle() }
                WcChip("Climate", active: allowClimate, activeColor: t.accent2) { allowClimate.toggle() }
                WcChip("Blinds", active: allowCovers, activeColor: t.accent2) { allowCovers.toggle() }
            }
            Button {
                let targetAreas = selectedAreas.isEmpty ? app.visibleAreas.map(\.id) : Array(selectedAreas)
                let policy = GuestPassEngine.createScopedGuestPolicy(
                    displayName: passName,
                    allowedAreaIds: targetAreas,
                    entities: app.visibleEntities,
                    areaOf: app.haState.areaOf,
                    allowLights: allowLights,
                    allowClimate: allowClimate,
                    allowCovers: allowCovers,
                    durationHours: passHours
                )
                var ec = app.config.entities
                ec.userAccessPolicies.removeAll { $0.displayName.caseInsensitiveCompare(policy.displayName) == .orderedSame }
                ec.userAccessPolicies.append(policy)
                app.saveEntityConfig(ec)
                savedPassNotice = "Pass saved for \"\(policy.displayName)\" (\(passHours)h). Locks, alarms & cameras are blocked when signed into a matching HA account."
            } label: {
                Text("Generate Scoped Guest Pass")
                    .font(WcFont.bodySmSemi)
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.accent))
            }
            .buttonStyle(.plain)

            if let notice = savedPassNotice {
                Text(notice)
                    .font(WcFont.micro)
                    .foregroundStyle(t.accent2)
            }
        }
    }
}

// MARK: - #10 Shared Appliance Queue & Sub-Meter Split Cards

struct SharedApplianceQueueCard: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t

    let slots: [HousingModesEngine.SharedApplianceSlot]

    var body: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Shared Appliance Queue", subtitle: "Claim a cycle, call next, or nudge when finished")
                ForEach(slots) { slot in
                    HStack(spacing: 10) {
                        Image(systemName: "washer.fill")
                            .font(.system(size: 18))
                            .foregroundStyle(slot.isRunning ? t.accent : (slot.isFinishedWaiting ? t.amber : t.inkMuted))
                        VStack(alignment: .leading, spacing: 2) {
                            Text(slot.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink).lineLimit(1)
                            Text(
                                [
                                    slot.stateLabel,
                                    slot.claimedBy.isEmpty ? nil : "By \(slot.claimedBy)",
                                    slot.nextInQueue.isEmpty ? nil : "Next: \(slot.nextInQueue)",
                                ].compactMap { $0 }.joined(separator: " · ")
                            )
                            .font(WcFont.micro)
                            .foregroundStyle(t.inkMuted)
                            .lineLimit(2)
                        }
                        Spacer(minLength: 4)
                        if slot.canPoliteNudge {
                            WcChip("Nudge", symbol: "bell.fill", active: true, activeColor: t.amber) {
                                app.nudgeSharedAppliance(slot)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                        } else if slot.claimedBy.isEmpty {
                            WcChip("Claim", active: true) {
                                app.claimSharedAppliance(entityId: slot.entityId, name: slot.name, asNext: false)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                        } else if slot.nextInQueue.isEmpty && slot.claimedBy != app.familySenderName {
                            WcChip("Next") {
                                app.claimSharedAppliance(entityId: slot.entityId, name: slot.name, asNext: true)
                            }
                            .fixedSize(horizontal: true, vertical: false)
                        }
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }
            }
        }
    }
}

struct SubMeterSplitCard: View {
    @Environment(\.wcTokens) private var t
    let splits: [HousingModesEngine.SubMeterUsage]

    var body: some View {
        WcCard(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                WcSectionHeader("Zone & Granny-Flat Sub-Meters")
                ForEach(splits) { s in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(s.group.name).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                            Text(String(format: "Live %.0f W · %.1f kWh today", s.liveWatts, s.dailyKwh))
                                .font(WcFont.micro).foregroundStyle(t.inkMuted)
                        }
                        Spacer()
                        VStack(alignment: .trailing, spacing: 2) {
                            Text(String(format: "%@%.2f", s.currencySymbol, s.dailyCost))
                                .font(WcFont.bodyMedium).foregroundStyle(t.accent2)
                            Text("\(TariffCalculator.formatCents(s.liveCostPerHour, symbol: s.currencySymbol))/hr")
                                .font(WcFont.micro).foregroundStyle(t.inkMuted)
                        }
                    }
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                }
            }
        }
    }
}

// MARK: - Unified Living Modes Hub Sheet (from Settings)

struct LivingModesHubSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var showDepartureEditor = false
    @State private var showPetEditor = false
    @State private var showKidEditor = false
    @State private var showRenterEditor = false
    @State private var showSubMeterEditor = false
    @State private var showTariffClimateEditor = false
    @State private var showChoreoEditor = false

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Interface Mode (This Device)", subtitle: "Adaptive ergonomics for every family member")
                                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                    ForEach([
                                        (AppConfig.uiModeStandard, "Standard"),
                                        (AppConfig.uiModeSimple, "Simple"),
                                        (AppConfig.uiModeSenior, "Senior Large"),
                                    ], id: \.0) { modeId, label in
                                        WcChip(label, active: app.config.uiMode == modeId) {
                                            app.setDeviceUiMode(modeId)
                                        }
                                    }
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Household & Housing Features")
                                hubButton("Pass the Baton", subtitle: "Shared pet feeding, meds, dishwasher & bin tracking", symbol: "checkmark.circle.fill") {
                                    dismiss(); app.showBatonsSheet = true
                                }
                                hubButton("Pre-Flight Leaving Check", subtitle: "One-tap lock-up & split-arrival lighting", symbol: "checkmark.shield.fill") {
                                    dismiss(); app.showPreFlightSheet = true
                                }
                                hubButton("Multi-Home & Care-Home", subtitle: "Switch homes or monitor elderly parent passively", symbol: "house.and.flag.fill") {
                                    dismiss(); app.showHomeSwitcher = true
                                }
                                hubButton("Guest & Short-Stay Welcome Pack", subtitle: "Offline Wi-Fi QR, manual, checkout & stay guardrails", symbol: "qrcode") {
                                    dismiss(); app.showGuestWelcomePack = true
                                }
                                hubButton("Pre-Flight & Arrival Rules", subtitle: "Safety check toggles, EV range & quiet late-arrival lights", symbol: "airplane.departure") {
                                    showDepartureEditor = true
                                }
                                hubButton("Tariff & Solar Climate Rules", subtitle: "Peak shift Δ°C & free-power pre-cooling/heating targets", symbol: "thermometer.sun.fill") {
                                    showTariffClimateEditor = true
                                }
                                hubButton("Choreography, Focus & Fridge", subtitle: "Movie dim, TV PiP, focus plug & Kitchen todo list", symbol: "film.fill") {
                                    showChoreoEditor = true
                                }
                            }
                        }

                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 10) {
                                WcSectionHeader("Household Feature Builders")
                                Toggle("Pet Thermal Guardian", isOn: Binding(
                                    get: { app.config.entities.petGuardian.enabled },
                                    set: { on in app.setPetGuardianEnabled(on) }
                                )).tint(t.accent)
                                Toggle("Shared Appliance Queue", isOn: Binding(
                                    get: { app.config.entities.sharedLiving.enabled },
                                    set: { on in app.setSharedApplianceQueueEnabled(on) }
                                )).tint(t.accent)
                                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                                    WcChip("Configure Pets", symbol: "pawprint.fill") { showPetEditor = true }
                                    WcChip("Kids' Routines", symbol: "star.fill") { showKidEditor = true }
                                    WcChip("Renter Plugs & Thermostats", symbol: "bolt.shield.fill") { showRenterEditor = true }
                                    WcChip("Sub-Meters", symbol: "chart.pie.fill") { showSubMeterEditor = true }
                                    if app.config.entities.kidRoutines.isEmpty {
                                        WcChip("Add Starter Kid Routines", active: true) {
                                            app.enableStarterKidRoutines()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Household & Living Modes")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .sheet(isPresented: $showDepartureEditor) {
            DepartureArrivalEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showPetEditor) {
            PetGuardianEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showKidEditor) {
            KidRoutinesEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showRenterEditor) {
            RenterEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showSubMeterEditor) {
            SubMetersEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showTariffClimateEditor) {
            TariffClimateEditorSheet().environment(app).environment(\.wcTokens, t)
        }
        .sheet(isPresented: $showChoreoEditor) {
            ChoreographyLivingEditorSheet().environment(app).environment(\.wcTokens, t)
        }
    }

    private func hubButton(_ title: String, subtitle: String, symbol: String, action: @escaping () -> Void) -> some View {
        Button {
            Haptics.light()
            action()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: symbol)
                    .font(.system(size: 18))
                    .foregroundStyle(t.accent)
                    .frame(width: 28)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(WcFont.bodySmSemi).foregroundStyle(t.ink)
                    Text(subtitle).font(WcFont.micro).foregroundStyle(t.inkMuted)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(t.inkDim)
            }
            .padding(10)
            .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
        }
        .buttonStyle(.plain)
    }
}

struct ExplainEntityTarget: Identifiable {
    let id: String
}

struct CareLogSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let entries = HouseholdDFeatures.buildCareLog(batons: app.config.entities.batons.batons)
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if entries.isEmpty {
                            EmptyStateCard(
                                symbol: "list.bullet.clipboard",
                                title: "No Care Items Configured",
                                message: "Add meds, pet feedings, or daily check-ins under Pass-the-Baton to log shared family completion."
                            )
                        } else {
                            ForEach(entries) { entry in
                                WcCard(padding: 14, activeTint: entry.isDue ? t.amber : t.accent2) {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 3) {
                                            Text(entry.title).font(WcFont.bodyMedium).foregroundStyle(t.ink)
                                            let whenStr = entry.timestampMs > 0
                                                ? Date(timeIntervalSince1970: Double(entry.timestampMs) / 1000.0).formatted(date: .abbreviated, time: .shortened)
                                                : "No entries yet"
                                            Text("\(entry.actorName) · \(whenStr)")
                                                .font(WcFont.bodySm)
                                                .foregroundStyle(t.inkMuted)
                                        }
                                        Spacer()
                                        StatusBadge(text: entry.isDue ? "DUE" : "LOGGED", color: entry.isDue ? t.amber : t.accent2)
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Care & Meds Log")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

struct WhoCanSeeMeSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        let selfPersonId = FamilyLocatorEngine.resolveSelfMemberId(
            haUserId: app.haState.currentUser?.id,
            haUserName: app.haState.currentUser?.name,
            entities: app.haState.entities
        )
        let summary = HouseholdDFeatures.buildPrivacySummary(
            config: app.config,
            entities: app.haState.entities,
            selfPersonId: selfPersonId
        )
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        WcCard(padding: 16) {
                            VStack(alignment: .leading, spacing: 8) {
                                WcSectionHeader("Location & Visibility", subtitle: summary.isLocationPaused ? "Location sharing paused on your profile" : "Active on household consoles")
                                Text(summary.locationSharedWith.isEmpty ? "No other family profiles visible." : "Shared with: \(summary.locationSharedWith.joined(separator: ", "))")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.ink)
                                Text("External address lookups: \(summary.externalMapLookupsOn ? "Enabled" : "Local zones only")")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                                Text("Screen-share hardware ID masking: \(app.config.redactHardwareIds ? "On" : "Off")")
                                    .font(WcFont.bodySm)
                                    .foregroundStyle(t.inkMuted)
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Who Can See Me")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

struct SeniorScheduleSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss
    @State private var events: [CalendarEventItem] = []
    @State private var loading = false

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if loading {
                            ProgressView("Loading today's schedule…")
                                .padding()
                        } else if events.isEmpty {
                            EmptyStateCard(
                                symbol: "calendar",
                                title: "Nothing Scheduled Soon",
                                message: "Upcoming Home Assistant calendar events for the next 7 days appear here."
                            )
                        } else {
                            ForEach(events) { ev in
                                WcCard(padding: 14) {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(ev.summary).font(WcFont.headlineSm).foregroundStyle(t.ink)
                                        Text(ev.allDay
                                             ? ev.startDate.formatted(date: .abbreviated, time: .omitted)
                                             : "\(ev.startDate.formatted(date: .abbreviated, time: .shortened)) – \(ev.endDate.formatted(date: .omitted, time: .shortened))")
                                            .font(WcFont.bodySm)
                                            .foregroundStyle(t.accent)
                                        if !ev.location.isEmpty {
                                            Text(ev.location).font(WcFont.bodySm).foregroundStyle(t.inkMuted)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Today's Schedule")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .task {
                let cals = CalendarHelpers.discoveredCalendars(entities: app.haState.entities)
                guard !cals.isEmpty else { return }
                loading = true
                defer { loading = false }
                let now = Calendar.current.startOfDay(for: Date())
                let end = now.addingTimeInterval(7 * 86_400)
                let startStr = DomainFormatterCache.shared.formatISO8601(now, fractional: false)
                let endStr = DomainFormatterCache.shared.formatISO8601(end, fractional: false)
                var collected: [CalendarEventItem] = []
                for cal in cals {
                    let path = "calendars/\(cal.id)?start=\(startStr)&end=\(endStr)"
                    if let json = try? await app.ha.rest(path: path) {
                        collected.append(contentsOf: CalendarHelpers.parseEvents(calendar: cal, json: json))
                    }
                }
                events = CalendarHelpers.deduplicateSharedEvents(collected).prefix(15).map { $0 }
            }
        }
    }
}

struct WhyDidThisHappenSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss
    let entityId: String

    var body: some View {
        let explanation = HouseholdDFeatures.explainEntityState(entityId: entityId, entities: app.haState.entities)
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                VStack(alignment: .leading, spacing: 14) {
                    WcCard(padding: 18) {
                        VStack(alignment: .leading, spacing: 8) {
                            WcSectionHeader(explanation.entityName, subtitle: app.redactId(explanation.entityId))
                            Text(explanation.summary)
                                .font(WcFont.body)
                                .foregroundStyle(t.ink)
                        }
                    }
                    Spacer()
                }
                .padding(16)
            }
            .navigationTitle("Why Did This Happen?")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}

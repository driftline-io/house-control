import SwiftUI
import HouseCore

/// Household Shared Timers & Local Device Alarms sheet matching Android `HouseholdTimersAlarms.kt`.
struct TimersAlarmsSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var timerLabel = ""
    @State private var customMinutes = 10
    @State private var showNewAlarm = false

    private static let presets: [(String, Int)] = [
        ("3m", 3), ("5m", 5), ("10m", 10), ("15m", 15), ("30m", 30), ("45m", 45), ("1h", 60),
    ]

    var body: some View {
        NavigationStack {
            ZStack {
                t.canvas.ignoresSafeArea()
                TimelineView(.periodic(from: .now, by: 1.0)) { ctx in
                    let nowMs = Int64(ctx.date.timeIntervalSince1970 * 1000)
                    ScrollView {
                        VStack(alignment: .leading, spacing: 16) {
                            quickTimerCard
                            if !app.config.entities.sharedTimers.isEmpty {
                                activeTimersSection(nowMs: nowMs)
                            }
                            alarmsSection
                        }
                        .padding(16)
                        .frame(maxWidth: 680)
                        .frame(maxWidth: .infinity)
                    }
                }
            }
            .navigationTitle("Timers & Alarms")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { dismiss() }
                        .font(WcFont.bodySmSemi)
                }
            }
            .sheet(isPresented: $showNewAlarm) {
                NewLocalAlarmSheet()
                    .environment(app)
                    .environment(\.wcTokens, t)
            }
        }
    }

    // MARK: - Quick Shared Timer Creator

    private var quickTimerCard: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Start Shared Timer", subtitle: "Visible across all consoles in the house")

                TextField("Label (optional, e.g. Pasta, Oven)", text: $timerLabel)
                    .font(WcFont.body)
                    .foregroundStyle(t.ink)
                    .padding(11)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(t.sunken))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(t.border, lineWidth: 1))

                WcFlowLayout(spacing: 8, lineSpacing: 8) {
                    ForEach(Self.presets, id: \.0) { title, mins in
                        WcChip(title, symbol: "timer") {
                            startTimer(minutes: mins)
                        }
                    }
                }

                HStack {
                    Stepper("Custom: \(customMinutes) min", value: $customMinutes, in: 1...180)
                        .font(WcFont.bodySmSemi)
                        .foregroundStyle(t.ink)
                    Button {
                        startTimer(minutes: customMinutes)
                    } label: {
                        Text("Start")
                            .font(WcFont.bodySmSemi)
                            .foregroundStyle(.white)
                            .lineLimit(1)
                            .fixedSize(horizontal: true, vertical: false)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                            .background(Capsule().fill(t.amber))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    // MARK: - Active Shared Timers

    private func activeTimersSection(nowMs: Int64) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            WcSectionHeader("Active Timers")
            ForEach(app.config.entities.sharedTimers) { timer in
                let remSec = TimerMath.remainingSeconds(for: timer, nowMs: nowMs)
                let finished = TimerMath.isFinished(timer, nowMs: nowMs)
                let totalSec = max(1, Int64(timer.durationSec))
                let progress = min(max(Double(remSec) / Double(totalSec), 0.0), 1.0)

                WcCard(padding: 16, activeTint: finished ? t.alert : t.amber) {
                    HStack(spacing: 14) {
                        ZStack {
                            Circle()
                                .stroke(t.sunken, lineWidth: 6)
                                .frame(width: 56, height: 56)
                            Circle()
                                .trim(from: 0, to: progress)
                                .stroke(finished ? t.alert : t.amber, style: StrokeStyle(lineWidth: 6, lineCap: .round))
                                .rotationEffect(.degrees(-90))
                                .frame(width: 56, height: 56)
                            Image(systemName: finished ? "bell.and.waves.left.and.right.fill" : "timer")
                                .foregroundStyle(finished ? t.alert : t.amber)
                        }

                        VStack(alignment: .leading, spacing: 2) {
                            Text(timer.label.isEmpty ? "Timer" : timer.label)
                                .font(WcFont.title)
                                .foregroundStyle(t.ink)
                                .lineLimit(1)
                            Text(finished ? "Finished!" : TimerMath.formatCountdown(seconds: remSec))
                                .font(WcFont.headlineSm)
                                .monospacedDigit()
                                .foregroundStyle(finished ? t.alert : t.amber)
                                .lineLimit(1)
                        }

                        Spacer()

                        HStack(spacing: 8) {
                            if !finished {
                                Button {
                                    app.togglePauseSharedTimer(timer.id, nowMs: nowMs)
                                } label: {
                                    Image(systemName: timer.isPaused ? "play.fill" : "pause.fill")
                                        .font(.system(size: 14, weight: .bold))
                                        .foregroundStyle(t.ink)
                                        .frame(width: 36, height: 36)
                                        .background(Circle().fill(t.sunken))
                                }
                                .buttonStyle(.plain)
                            }
                            Button {
                                app.deleteSharedTimer(timer.id)
                            } label: {
                                Image(systemName: finished ? "checkmark" : "xmark")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundStyle(.white)
                                    .frame(width: 36, height: 36)
                                    .background(Circle().fill(finished ? t.alert : t.inkDim))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
        }
    }

    // MARK: - Local Device Alarms

    private var alarmsSection: some View {
        WcCard(padding: 18) {
            VStack(alignment: .leading, spacing: 12) {
                WcSectionHeader("Device Alarms", subtitle: "Local wake alarms with optional sunrise ramp") {
                    WcChip("New Alarm", symbol: "plus", active: true, activeColor: t.accent) {
                        showNewAlarm = true
                    }
                }

                if app.localAlarms.isEmpty {
                    Text("No alarms set on this device.")
                        .font(WcFont.bodySm)
                        .foregroundStyle(t.inkDim)
                } else {
                    ForEach(app.localAlarms) { alarm in
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(String(format: "%02d:%02d", alarm.hour, alarm.minute))
                                    .font(WcFont.headlineSm)
                                    .monospacedDigit()
                                    .foregroundStyle(alarm.enabled ? t.ink : t.inkDim)
                                HStack(spacing: 6) {
                                    Text(alarm.label.isEmpty ? "Alarm" : alarm.label)
                                        .font(WcFont.bodySm)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(1)
                                    if alarm.sunriseMinutes > 0 {
                                        StatusBadge(text: "SUNRISE \(alarm.sunriseMinutes)M", color: t.amber)
                                    }
                                }
                                Text(weekdaySummary(alarm.weekdays))
                                    .font(WcFont.micro)
                                    .foregroundStyle(t.inkDim)
                                    .lineLimit(1)
                            }

                            Spacer()

                            Toggle("", isOn: Binding(
                                get: { alarm.enabled },
                                set: { on in app.setLocalAlarmEnabled(alarm.id, enabled: on) }
                            ))
                            .labelsHidden()
                            .tint(t.accent)

                            Button {
                                app.deleteLocalAlarm(alarm.id)
                            } label: {
                                Image(systemName: "trash")
                                    .font(.system(size: 13))
                                    .foregroundStyle(t.alert)
                                    .padding(6)
                            }
                            .buttonStyle(.plain)
                        }
                        if alarm.id != app.localAlarms.last?.id {
                            Divider().overlay(t.border)
                        }
                    }
                }
            }
        }
    }

    private func startTimer(minutes: Int) {
        let lbl = timerLabel.trimmingCharacters(in: .whitespacesAndNewlines)
        app.addSharedTimer(label: lbl.isEmpty ? "\(minutes)m Timer" : lbl, durationSec: minutes * 60)
        timerLabel = ""
    }

    private func weekdaySummary(_ days: [Int]) -> String {
        if days.isEmpty { return "Once" }
        let sorted = Set(days).sorted()
        if sorted == [1, 2, 3, 4, 5, 6, 7] { return "Every day" }
        if sorted == [1, 2, 3, 4, 5] { return "Weekdays" }
        if sorted == [6, 7] { return "Weekends" }
        let names = [1: "Mon", 2: "Tue", 3: "Wed", 4: "Thu", 5: "Fri", 6: "Sat", 7: "Sun"]
        return sorted.compactMap { names[$0] }.joined(separator: " · ")
    }
}

// MARK: - Create Alarm Sheet

private struct NewLocalAlarmSheet: View {
    @Environment(AppState.self) private var app
    @Environment(\.wcTokens) private var t
    @Environment(\.dismiss) private var dismiss

    @State private var label = "Morning Alarm"
    @State private var time = Calendar.current.date(bySettingHour: 7, minute: 0, second: 0, of: Date()) ?? Date()
    @State private var weekdays: Set<Int> = [1, 2, 3, 4, 5]
    @State private var sunriseMinutes = 15

    private static let dayPairs: [(Int, String)] = [
        (1, "M"), (2, "T"), (3, "W"), (4, "T"), (5, "F"), (6, "S"), (7, "S"),
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section("Time") {
                    DatePicker("Alarm Time", selection: $time, displayedComponents: .hourAndMinute)
                    TextField("Label", text: $label)
                }
                Section("Repeat") {
                    HStack(spacing: 6) {
                        ForEach(Self.dayPairs, id: \.0) { day, letter in
                            let on = weekdays.contains(day)
                            Button {
                                if on { weekdays.remove(day) } else { weekdays.insert(day) }
                            } label: {
                                Text(letter)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(on ? .white : t.inkMuted)
                                    .frame(maxWidth: .infinity)
                                    .frame(height: 34)
                                    .background(Circle().fill(on ? t.accent : t.sunken))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .frame(maxWidth: .infinity)
                }
                Section("Ambient Sunrise Ramp") {
                    Picker("Brighten Before Alarm", selection: $sunriseMinutes) {
                        Text("Off").tag(0)
                        Text("10 minutes").tag(10)
                        Text("15 minutes").tag(15)
                        Text("20 minutes").tag(20)
                        Text("30 minutes").tag(30)
                    }
                }
            }
            .navigationTitle("New Alarm")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Save") {
                        let comps = Calendar.current.dateComponents([.hour, .minute], from: time)
                        let alarm = LocalAlarm(
                            id: "alarm_\(Int64(Date().timeIntervalSince1970 * 1000))",
                            label: label.trimmingCharacters(in: .whitespacesAndNewlines),
                            hour: comps.hour ?? 7,
                            minute: comps.minute ?? 0,
                            weekdays: weekdays.sorted(),
                            enabled: true,
                            sunriseMinutes: sunriseMinutes
                        )
                        app.addLocalAlarm(alarm)
                        dismiss()
                    }
                    .font(WcFont.bodySmSemi)
                }
            }
        }
    }
}

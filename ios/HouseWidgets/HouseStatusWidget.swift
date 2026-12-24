import AppIntents
import SwiftUI
import WidgetKit
import HouseCore

// MARK: - Timeline Entry & Provider

struct HouseStatusEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot
}

struct HouseStatusProvider: TimelineProvider {
    func placeholder(in context: Context) -> HouseStatusEntry {
        HouseStatusEntry(date: Date(), snapshot: .placeholder)
    }

    func getSnapshot(in context: Context, completion: @escaping (HouseStatusEntry) -> Void) {
        let snap = context.isPreview ? .placeholder : HouseIntentRuntime.loadSnapshot()
        completion(HouseStatusEntry(date: Date(), snapshot: snap))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<HouseStatusEntry>) -> Void) {
        let now = Date()
        let snap = HouseIntentRuntime.loadSnapshot()
        let entry = HouseStatusEntry(date: now, snapshot: snap)
        let nextRefresh = Calendar.current.date(byAdding: .minute, value: 15, to: now) ?? now.addingTimeInterval(900)
        completion(Timeline(entries: [entry], policy: .after(nextRefresh)))
    }
}

// MARK: - Widget Definition

struct HouseStatusWidget: Widget {
    static let kind = "HouseStatusWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: HouseStatusProvider()) { entry in
            HouseStatusWidgetView(entry: entry)
        }
        .configurationDisplayName("House Status")
        .description("Live lights, indoor climate, door lock, and 1-tap routines.")
        .supportedFamilies([
            .systemSmall,
            .systemMedium,
            .systemLarge,
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryInline,
        ])
    }
}

// MARK: - Adaptive Views

private struct HouseStatusWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: HouseStatusEntry

    private var snap: WidgetSnapshot { entry.snapshot }

    private var cardBg: LinearGradient {
        LinearGradient(
            colors: [
                Color(red: 0.06, green: 0.09, blue: 0.16),
                Color(red: 0.09, green: 0.13, blue: 0.22),
            ],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }

    var body: some View {
        switch family {
        case .systemSmall:
            smallView
                .containerBackground(for: .widget) { cardBg }
                .widgetURL(URL(string: "housecontrol://console/overview"))
        case .systemMedium:
            mediumView
                .containerBackground(for: .widget) { cardBg }
                .widgetURL(URL(string: "housecontrol://console/overview"))
        case .systemLarge:
            largeView
                .containerBackground(for: .widget) { cardBg }
                .widgetURL(URL(string: "housecontrol://console/overview"))
        case .accessoryCircular:
            circularAccessory
                .containerBackground(for: .widget) { Color.clear }
        case .accessoryRectangular:
            rectangularAccessory
                .containerBackground(for: .widget) { Color.clear }
        case .accessoryInline:
            inlineAccessory
                .containerBackground(for: .widget) { Color.clear }
        default:
            smallView
                .containerBackground(for: .widget) { cardBg }
        }
    }

    // MARK: - Home Screen Small

    private var smallView: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 5) {
                Circle()
                    .fill(snap.isOnline ? Color.green : Color.orange)
                    .frame(width: 6, height: 6)
                Text(snap.homeName)
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.9))
                    .lineLimit(1)
                Spacer(minLength: 0)
            }

            if let alert = snap.activeAlertTitle {
                HStack(spacing: 4) {
                    Image(systemName: snap.activeAlertIsLeak ? "drop.fill" : "exclamationmark.triangle.fill")
                        .font(.system(size: 10, weight: .bold))
                    Text(snap.activeAlertArea ?? alert)
                        .font(.caption2.weight(.bold))
                        .lineLimit(1)
                }
                .foregroundStyle(.white)
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(
                    Capsule().fill(snap.activeAlertIsLeak ? Color.cyan : Color.red)
                )
            }

            Spacer(minLength: 0)

            HStack(alignment: .firstTextBaseline, spacing: 4) {
                Image(systemName: snap.lightsOn > 0 ? "lightbulb.fill" : "lightbulb")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(snap.lightsOn > 0 ? Color.yellow : Color.white.opacity(0.45))
                Text("\(snap.lightsOn)")
                    .font(.system(size: 28, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
                Text("on")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.white.opacity(0.65))
            }

            HStack(spacing: 8) {
                if let temp = snap.formattedIndoorTemp(decimals: 0, includeUnit: false) {
                    Label(temp, systemImage: "thermometer.medium")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.cyan)
                }
                if let locked = snap.primaryLockLocked {
                    Label(locked ? "Locked" : "Open", systemImage: locked ? "lock.fill" : "lock.open.fill")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(locked ? Color.green : Color.orange)
                        .privacySensitive()
                }
            }
        }
        .padding(2)
    }

    // MARK: - Home Screen Medium

    private var mediumView: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(snap.isOnline ? Color.green : Color.orange)
                        .frame(width: 6, height: 6)
                    Text(snap.homeName)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                }

                if let alert = snap.activeAlertTitle {
                    HStack(spacing: 5) {
                        Image(systemName: snap.activeAlertIsLeak ? "drop.fill" : "exclamationmark.triangle.fill")
                            .font(.system(size: 10, weight: .bold))
                        Text(snap.activeAlertArea.map { "\(alert) · \($0)" } ?? alert)
                            .font(.caption2.weight(.semibold))
                            .lineLimit(1)
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Capsule().fill(snap.activeAlertIsLeak ? Color.cyan.opacity(0.85) : Color.red.opacity(0.85)))
                } else if !snap.peopleHome.isEmpty {
                    Text("\(snap.peopleHome.joined(separator: ", ")) home")
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.65))
                        .lineLimit(1)
                }

                Spacer(minLength: 0)

                HStack(spacing: 8) {
                    miniStatTile(
                        symbol: snap.lightsOn > 0 ? "lightbulb.fill" : "lightbulb",
                        tint: snap.lightsOn > 0 ? .yellow : .gray,
                        value: "\(snap.lightsOn)",
                        label: "Lights"
                    )
                    miniStatTile(
                        symbol: "thermometer.medium",
                        tint: .cyan,
                        value: snap.formattedIndoorTemp(decimals: 0, includeUnit: false) ?? "—",
                        label: "Indoor"
                    )
                    if let soc = snap.batterySoc {
                        miniStatTile(
                            symbol: "battery.75percent",
                            tint: .green,
                            value: "\(Int(soc.rounded()))%",
                            label: "Battery"
                        )
                    } else if let locked = snap.primaryLockLocked {
                        miniStatTile(
                            symbol: locked ? "lock.fill" : "lock.open.fill",
                            tint: locked ? .green : .orange,
                            value: locked ? "Shut" : "Open",
                            label: "Door"
                        )
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            // Interactive 1-tap iOS 17+ Widget Buttons (suppressed on restricted accounts)
            if !snap.isRestricted {
                VStack(spacing: 7) {
                    Button(intent: AllLightsOffIntent()) {
                        widgetActionPill(
                            symbol: "lightbulb.slash.fill",
                            label: "Lights Off",
                            tint: snap.lightsOn > 0 ? .yellow : .white.opacity(0.75)
                        )
                    }
                    .buttonStyle(.plain)

                    Button(intent: TogglePrimaryLockIntent(forceLock: true)) {
                        widgetActionPill(
                            symbol: snap.primaryLockLocked == true ? "lock.fill" : "lock.open.fill",
                            label: snap.primaryLockLocked == true ? "Locked" : "Lock Door",
                            tint: snap.primaryLockLocked == true ? .green : .orange
                        )
                    }
                    .buttonStyle(.plain)

                    Button(intent: GoodnightRoutineIntent()) {
                        widgetActionPill(
                            symbol: "moon.stars.fill",
                            label: "Goodnight",
                            tint: .indigo
                        )
                    }
                    .buttonStyle(.plain)
                }
                .frame(width: 112)
            }
        }
        .padding(2)
    }

    // MARK: - Home Screen Large

    private var largeView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 6) {
                        Circle()
                            .fill(snap.isOnline ? Color.green : Color.orange)
                            .frame(width: 7, height: 7)
                        Text(snap.homeName)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(.white)
                    }
                    Text(subtitleLine)
                        .font(.caption)
                        .foregroundStyle(.white.opacity(0.68))
                        .lineLimit(1)
                }
                Spacer()
                if let temp = snap.formattedWeatherTemp(includeUnit: false) {
                    Text(temp)
                        .font(.title2.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.9))
                }
            }

            if let alert = snap.activeAlertTitle {
                HStack(spacing: 8) {
                    Image(systemName: snap.activeAlertIsLeak ? "drop.fill" : "exclamationmark.triangle.fill")
                        .foregroundStyle(.white)
                    Text(snap.activeAlertArea.map { "\(alert) in \($0)" } ?? alert)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white)
                    Spacer()
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(snap.activeAlertIsLeak ? Color.cyan.opacity(0.32) : Color.red.opacity(0.32))
                )
            }

            LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                largeTile(
                    symbol: snap.lightsOn > 0 ? "lightbulb.fill" : "lightbulb",
                    tint: snap.lightsOn > 0 ? .yellow : .gray,
                    title: "Lights",
                    value: snap.lightsOn == 0 ? "All Off" : "\(snap.lightsOn) of \(snap.lightsTotal) on"
                )
                largeTile(
                    symbol: "thermometer.medium",
                    tint: .cyan,
                    title: "Climate",
                    value: snap.formattedIndoorTemp(decimals: snap.isFahrenheit ? 0 : 1, includeUnit: false).map { "\($0) · \(snap.climatesActive) active" } ?? "\(snap.climatesActive) active"
                )
                largeTile(
                    symbol: snap.primaryLockLocked == false ? "lock.open.fill" : "lock.fill",
                    tint: snap.primaryLockLocked == false ? .orange : .green,
                    title: snap.primaryLockName ?? "Security",
                    value: snap.primaryLockLocked == false ? "Unlocked" : "Locked"
                )
                if snap.isRestricted {
                    largeTile(
                        symbol: "person.2.fill",
                        tint: .teal,
                        title: "Family",
                        value: "\(snap.peopleHomeCount) home"
                    )
                } else {
                    largeTile(
                        symbol: "bolt.fill",
                        tint: .green,
                        title: "Energy",
                        value: energySummaryValue
                    )
                }
            }

            Spacer(minLength: 0)

            if !snap.isRestricted {
                HStack(spacing: 8) {
                    Button(intent: AllLightsOffIntent()) {
                        widgetActionPill(symbol: "lightbulb.slash.fill", label: "Lights Off", tint: .yellow)
                    }
                    .buttonStyle(.plain)

                    Button(intent: GoodnightRoutineIntent()) {
                        widgetActionPill(symbol: "moon.stars.fill", label: "Goodnight", tint: .indigo)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .padding(2)
    }

    // MARK: - Lock Screen Accessories

    private var circularAccessory: some View {
        VStack(spacing: 2) {
            Image(systemName: snap.lightsOn > 0 ? "lightbulb.fill" : "house.fill")
                .font(.system(size: 16, weight: .semibold))
            Text("\(snap.lightsOn)")
                .font(.system(size: 13, weight: .bold, design: .rounded))
        }
    }

    private var rectangularAccessory: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 4) {
                Image(systemName: "house.fill")
                    .font(.caption2)
                Text(snap.homeName)
                    .font(.caption.weight(.bold))
                    .lineLimit(1)
            }
            Text("\(snap.lightsOn) lights on" + (snap.formattedIndoorTemp(decimals: 0, includeUnit: false).map { " · \($0)" } ?? ""))
                .font(.caption2)
            if let locked = snap.primaryLockLocked {
                Text(locked ? "Front door locked" : "Front door unlocked")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .privacySensitive()
            }
        }
    }

    private var inlineAccessory: some View {
        let tempText = snap.formattedIndoorTemp(decimals: 0, includeUnit: false).map { " · \($0)" } ?? ""
        return Label("\(snap.lightsOn) lights\(tempText)", systemImage: "house.fill")
    }

    // MARK: - Subcomponents

    private var subtitleLine: String {
        var parts: [String] = []
        if !snap.peopleHome.isEmpty {
            parts.append("\(snap.peopleHome.joined(separator: ", ")) home")
        }
        if let load = snap.loadKw {
            parts.append(String(format: "%.1f kW load", load))
        }
        return parts.isEmpty ? "Live Home Assistant console" : parts.joined(separator: " · ")
    }

    private var energySummaryValue: String {
        if let soc = snap.batterySoc, let solar = snap.solarKw {
            return String(format: "%.1f kW · %d%%", solar, Int(soc.rounded()))
        }
        if let soc = snap.batterySoc {
            return "\(Int(soc.rounded()))% · \(snap.batteryStateLabel)"
        }
        if let load = snap.loadKw {
            return String(format: "%.1f kW load", load)
        }
        return "—"
    }

    private func miniStatTile(symbol: String, tint: Color, value: String, label: String) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Image(systemName: symbol)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(tint)
            Text(value)
                .font(.system(size: 14, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
                .lineLimit(1)
            Text(label)
                .font(.system(size: 9, weight: .medium))
                .foregroundStyle(.white.opacity(0.6))
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(8)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(.white.opacity(0.08))
        )
    }

    private func largeTile(symbol: String, tint: Color, title: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Image(systemName: symbol)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(tint)
                Spacer()
                Text(title.uppercased())
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(.white.opacity(0.55))
            }
            Text(value)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(.white.opacity(0.08))
        )
    }

    private func widgetActionPill(symbol: String, label: String, tint: Color) -> some View {
        HStack(spacing: 6) {
            Image(systemName: symbol)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(tint)
            Text(label)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .padding(.horizontal, 8)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(.white.opacity(0.11))
        )
    }
}

import SwiftUI
import WidgetKit
import HouseCore

@main
struct HouseWatchWidgetsBundle: WidgetBundle {
    var body: some Widget {
        WatchEnergyComplication()
        WatchEvComplication()
        WatchHomeStatusComplication()
    }
}

// MARK: - Shared Timeline Provider

struct WatchWidgetEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot
}

struct WatchSnapshotProvider: TimelineProvider {
    private let store = WidgetSnapshotStore(
        store: UserDefaultsKeyValueStore(suiteName: HouseSharedGroup.suiteName)
    )

    func placeholder(in context: Context) -> WatchWidgetEntry {
        WatchWidgetEntry(date: .now, snapshot: .placeholder)
    }

    func getSnapshot(in context: Context, completion: @escaping (WatchWidgetEntry) -> Void) {
        let snap = store.load() ?? .placeholder
        completion(WatchWidgetEntry(date: .now, snapshot: snap))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<WatchWidgetEntry>) -> Void) {
        let snap = store.load() ?? .placeholder
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: .now) ?? .now.addingTimeInterval(900)
        completion(Timeline(entries: [WatchWidgetEntry(date: .now, snapshot: snap)], policy: .after(next)))
    }
}

// MARK: - 1. Energy Watch Face Complication & Smart Stack Widget

struct WatchEnergyComplication: Widget {
    static let kind = "WatchEnergyComplication"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: WatchSnapshotProvider()) { entry in
            WatchEnergyComplicationView(snapshot: entry.snapshot)
                .containerBackground(for: .widget) { Color.clear }
                .widgetURL(URL(string: "housecontrol://watch/energy"))
        }
        .configurationDisplayName("House Energy")
        .description("Live home battery charge, solar generation, and house load.")
        .supportedFamilies([
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryCorner,
            .accessoryInline,
        ])
    }
}

private struct WatchEnergyComplicationView: View {
    @Environment(\.widgetFamily) private var family
    let snapshot: WidgetSnapshot

    var body: some View {
        let soc = min(max((snapshot.batterySoc ?? 0) / 100.0, 0.0), 1.0)
        let socLabel = snapshot.batterySoc.map { "\(Int($0.rounded()))%" } ?? "—"
        let solLabel = snapshot.solarKw.map { EnergySnapshot.formatPowerKw($0) } ?? "—"
        let loadLabel = snapshot.loadKw.map { EnergySnapshot.formatPowerKw($0) } ?? "—"

        switch family {
        case .accessoryCircular:
            Gauge(value: soc) {
                Image(systemName: "bolt.fill")
            } currentValueLabel: {
                Text(snapshot.batterySoc.map { "\(Int($0.rounded()))" } ?? "—")
                    .font(.caption.weight(.bold))
            }
            .gaugeStyle(.accessoryCircular)
            .tint(.green)

        case .accessoryCorner:
            Text(socLabel)
                .font(.headline.weight(.bold))
                .foregroundStyle(.green)
                .widgetCurvesContent()
                .widgetLabel {
                    Gauge(value: soc) {
                        Text("Bat")
                    }
                    .tint(.green)
                }

        case .accessoryInline:
            Label("Bat \(socLabel) · Sol \(solLabel)", systemImage: "bolt.fill")

        default:
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Label("ENERGY", systemImage: "bolt.fill")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.green)
                    Spacer()
                    if snapshot.freePower {
                        Text("FREE")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(.green)
                    }
                }
                Text("Bat \(socLabel) · Sol \(solLabel)")
                    .font(.caption2.weight(.semibold))
                    .lineLimit(1)
                Text("Load \(loadLabel) · \(snapshot.batteryStateLabel)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
    }
}

// MARK: - 2. EV Watch Face Complication & Smart Stack Widget

struct WatchEvComplication: Widget {
    static let kind = "WatchEvComplication"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: WatchSnapshotProvider()) { entry in
            WatchEvComplicationView(snapshot: entry.snapshot)
                .containerBackground(for: .widget) { Color.clear }
                .widgetURL(URL(string: "housecontrol://watch/ev"))
        }
        .configurationDisplayName("House EV")
        .description("Live vehicle battery charge, range, and charging state.")
        .supportedFamilies([
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryCorner,
            .accessoryInline,
        ])
    }
}

private struct WatchEvComplicationView: View {
    @Environment(\.widgetFamily) private var family
    let snapshot: WidgetSnapshot

    var body: some View {
        let pct = min(max((snapshot.evBatteryPct ?? 0) / 100.0, 0.0), 1.0)
        let pctLabel = snapshot.evBatteryPct.map { "\(Int($0.rounded()))%" } ?? "—"
        let rangeLabel = snapshot.formattedEvRange() ?? (snapshot.evState ?? "—")
        let name = snapshot.evName ?? "EV"

        switch family {
        case .accessoryCircular:
            Gauge(value: pct) {
                Image(systemName: "car.fill")
            } currentValueLabel: {
                Text(snapshot.evBatteryPct.map { "\(Int($0.rounded()))" } ?? "—")
                    .font(.caption.weight(.bold))
            }
            .gaugeStyle(.accessoryCircular)
            .tint(snapshot.evState == "Charging" ? .green : .cyan)

        case .accessoryCorner:
            Text(pctLabel)
                .font(.headline.weight(.bold))
                .foregroundStyle(.cyan)
                .widgetCurvesContent()
                .widgetLabel {
                    Gauge(value: pct) {
                        Text(name)
                    }
                    .tint(.cyan)
                }

        case .accessoryInline:
            Label("\(name) \(pctLabel) · \(rangeLabel)", systemImage: "car.fill")

        default:
            VStack(alignment: .leading, spacing: 2) {
                Label(name.uppercased(), systemImage: "car.fill")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.cyan)
                Text("\(pctLabel) · \(rangeLabel)")
                    .font(.caption.weight(.semibold))
                    .lineLimit(1)
                Text(snapshot.evState ?? "Parked")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
    }
}

// MARK: - 3. Home Status Watch Face Complication & Smart Stack Widget

struct WatchHomeStatusComplication: Widget {
    static let kind = "WatchHomeStatusComplication"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: WatchSnapshotProvider()) { entry in
            WatchHomeStatusComplicationView(snapshot: entry.snapshot)
                .containerBackground(for: .widget) { Color.clear }
                .widgetURL(URL(string: "housecontrol://watch/home"))
        }
        .configurationDisplayName("House Status")
        .description("Indoor temperature, lights on, and primary door lock state.")
        .supportedFamilies([
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryCorner,
            .accessoryInline,
        ])
    }
}

private struct WatchHomeStatusComplicationView: View {
    @Environment(\.widgetFamily) private var family
    let snapshot: WidgetSnapshot

    var body: some View {
        let tempText = snapshot.formattedIndoorTemp(decimals: 0, includeUnit: false) ?? snapshot.formattedWeatherTemp(includeUnit: false) ?? "—"
        let lockText: String = {
            if let locked = snapshot.primaryLockLocked {
                return locked ? "Locked" : "Unlocked"
            }
            return "\(snapshot.lightsOn) lit"
        }()

        switch family {
        case .accessoryCircular:
            VStack(spacing: 1) {
                Image(systemName: snapshot.primaryLockLocked == false ? "lock.open.fill" : "house.fill")
                    .font(.caption2)
                    .foregroundStyle(snapshot.primaryLockLocked == false ? .red : .cyan)
                Text(tempText)
                    .font(.system(size: 14, weight: .bold, design: .rounded))
            }

        case .accessoryCorner:
            Text(tempText)
                .font(.headline.weight(.bold))
                .foregroundStyle(.cyan)
                .widgetCurvesContent()
                .widgetLabel("\(snapshot.lightsOn) lit · \(lockText)")

        case .accessoryInline:
            Label("\(tempText) · \(snapshot.lightsOn) lit · \(lockText)", systemImage: "house.fill")

        default:
            VStack(alignment: .leading, spacing: 2) {
                Label(snapshot.homeName.uppercased(), systemImage: "house.fill")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.cyan)
                    .lineLimit(1)
                Text("\(tempText) · \(snapshot.lightsOn) lights on")
                    .font(.caption.weight(.semibold))
                    .lineLimit(1)
                Text(lockText)
                    .font(.caption2)
                    .foregroundStyle(snapshot.primaryLockLocked == false ? .red : .green)
            }
        }
    }
}

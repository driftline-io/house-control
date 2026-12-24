import SwiftUI
import WidgetKit
import HouseCore

// MARK: - Energy Mini Widget (Solar, House Load & Home Battery)

struct HouseEnergyWidget: Widget {
    static let kind = "HouseEnergyWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: Self.kind, provider: HouseStatusProvider()) { entry in
            HouseEnergyWidgetView(entry: entry)
        }
        .configurationDisplayName("Home Energy")
        .description("Live solar generation, house load, and home battery charge.")
        .supportedFamilies([
            .systemSmall,
            .systemMedium,
            .accessoryCircular,
            .accessoryRectangular,
        ])
    }
}

private struct HouseEnergyWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: HouseStatusEntry

    private var snap: WidgetSnapshot { entry.snapshot }

    private var bg: LinearGradient {
        LinearGradient(
            colors: [
                Color(red: 0.05, green: 0.11, blue: 0.14),
                Color(red: 0.07, green: 0.16, blue: 0.18),
            ],
            startPoint: .topLeading,
            endPoint: .bottomTrailing
        )
    }

    var body: some View {
        switch family {
        case .systemSmall:
            smallEnergy
                .containerBackground(for: .widget) { bg }
                .widgetURL(URL(string: "housecontrol://console/energy"))
        case .systemMedium:
            mediumEnergy
                .containerBackground(for: .widget) { bg }
                .widgetURL(URL(string: "housecontrol://console/energy"))
        case .accessoryCircular:
            circularBattery
                .containerBackground(for: .widget) { Color.clear }
        case .accessoryRectangular:
            rectangularEnergy
                .containerBackground(for: .widget) { Color.clear }
        default:
            smallEnergy
                .containerBackground(for: .widget) { bg }
        }
    }

    private var smallEnergy: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Label("ENERGY", systemImage: "bolt.fill")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.green)
                Spacer()
                Text(snap.batteryStateLabel)
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(.white.opacity(0.65))
            }

            if let soc = snap.batterySoc {
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    Text("\(Int(soc.rounded()))%")
                        .font(.system(size: 30, weight: .bold, design: .rounded))
                        .foregroundStyle(.white)
                    Text("bat")
                        .font(.caption2)
                        .foregroundStyle(.white.opacity(0.6))
                }
            } else {
                Text(formatKw(snap.loadKw))
                    .font(.system(size: 26, weight: .bold, design: .rounded))
                    .foregroundStyle(.white)
            }

            Spacer(minLength: 0)

            HStack {
                VStack(alignment: .leading, spacing: 1) {
                    Text("SOLAR")
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.yellow.opacity(0.8))
                    Text(formatKw(snap.solarKw))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white)
                }
                Spacer()
                VStack(alignment: .trailing, spacing: 1) {
                    Text("LOAD")
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.cyan.opacity(0.85))
                    Text(formatKw(snap.loadKw))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white)
                }
            }
        }
        .padding(2)
    }

    private var mediumEnergy: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Label("\(snap.homeName) · Energy", systemImage: "bolt.fill")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.green)
                Spacer()
                Text(snap.batteryStateLabel)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(.white.opacity(0.75))
            }

            HStack(spacing: 10) {
                energyMetricCard(
                    symbol: "sun.max.fill",
                    tint: .yellow,
                    label: "Solar",
                    value: formatKw(snap.solarKw)
                )
                energyMetricCard(
                    symbol: "battery.100percent.bolt",
                    tint: .green,
                    label: "Battery",
                    value: snap.batterySoc.map { "\(Int($0.rounded()))%" } ?? "—"
                )
                energyMetricCard(
                    symbol: "house.fill",
                    tint: .cyan,
                    label: "House",
                    value: formatKw(snap.loadKw)
                )
            }
        }
        .padding(2)
    }

    private var circularBattery: some View {
        let soc = min(max((snap.batterySoc ?? 0) / 100.0, 0.0), 1.0)
        return Gauge(value: soc) {
            Image(systemName: "bolt.fill")
        } currentValueLabel: {
            Text(snap.batterySoc.map { "\(Int($0.rounded()))" } ?? "—")
                .font(.caption.weight(.bold))
        }
        .gaugeStyle(.accessoryCircular)
    }

    private var rectangularEnergy: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Solar \(formatKw(snap.solarKw)) · Load \(formatKw(snap.loadKw))")
                .font(.caption2.weight(.semibold))
                .lineLimit(1)
            if let soc = snap.batterySoc {
                Text("Battery \(Int(soc.rounded()))% · \(snap.batteryStateLabel)")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func energyMetricCard(symbol: String, tint: Color, label: String, value: String) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            Image(systemName: symbol)
                .font(.system(size: 14, weight: .semibold))
                .foregroundStyle(tint)
            Text(value)
                .font(.system(size: 17, weight: .bold, design: .rounded))
                .foregroundStyle(.white)
                .lineLimit(1)
            Text(label)
                .font(.caption2)
                .foregroundStyle(.white.opacity(0.65))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(.white.opacity(0.08))
        )
    }

    private func formatKw(_ kw: Double?) -> String {
        guard let kw else { return "—" }
        return String(format: "%.1f kW", max(kw, 0.0))
    }
}

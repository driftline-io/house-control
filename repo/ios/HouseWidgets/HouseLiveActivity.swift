import SwiftUI
import WidgetKit
#if canImport(ActivityKit)
import ActivityKit

@available(iOS 16.2, *)
struct HouseLiveActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: HouseActivityAttributes.self) { context in
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 10) {
                    Image(systemName: symbolForKind(context.attributes.kind))
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(tintForKind(context.attributes.kind))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(context.attributes.title)
                            .font(.headline)
                            .lineLimit(1)
                        Text(context.state.statusLine)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    if !context.state.badge.isEmpty {
                        Text(context.state.badge)
                            .font(.caption.weight(.bold))
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(tintForKind(context.attributes.kind).opacity(0.18), in: Capsule())
                            .foregroundStyle(tintForKind(context.attributes.kind))
                    }
                }
                if let p = context.state.progress {
                    ProgressView(value: min(max(p, 0), 1))
                        .tint(tintForKind(context.attributes.kind))
                }
                if !context.state.subtitle.isEmpty {
                    Text(context.state.subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            .padding(14)
            .widgetURL(URL(string: "houseconsole://console/\(context.attributes.deepLinkRoute)"))
        } dynamicIsland: { context in
            DynamicIsland {
                DynamicIslandExpandedRegion(.leading) {
                    Image(systemName: symbolForKind(context.attributes.kind))
                        .font(.title2)
                        .foregroundStyle(tintForKind(context.attributes.kind))
                }
                DynamicIslandExpandedRegion(.center) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(context.attributes.title)
                            .font(.headline)
                            .lineLimit(1)
                        Text(context.state.statusLine)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                DynamicIslandExpandedRegion(.trailing) {
                    if !context.state.badge.isEmpty {
                        Text(context.state.badge)
                            .font(.caption.weight(.bold))
                            .foregroundStyle(tintForKind(context.attributes.kind))
                    }
                }
                DynamicIslandExpandedRegion(.bottom) {
                    if let p = context.state.progress {
                        ProgressView(value: min(max(p, 0), 1))
                            .tint(tintForKind(context.attributes.kind))
                    } else if !context.state.subtitle.isEmpty {
                        Text(context.state.subtitle)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
            } compactLeading: {
                Image(systemName: symbolForKind(context.attributes.kind))
                    .foregroundStyle(tintForKind(context.attributes.kind))
            } compactTrailing: {
                if !context.state.badge.isEmpty {
                    Text(context.state.badge)
                        .font(.caption2.weight(.semibold))
                } else {
                    Text(context.attributes.title)
                        .font(.caption2)
                        .lineLimit(1)
                }
            } minimal: {
                Image(systemName: symbolForKind(context.attributes.kind))
                    .foregroundStyle(tintForKind(context.attributes.kind))
            }
            .widgetURL(URL(string: "houseconsole://console/\(context.attributes.deepLinkRoute)"))
        }
    }

    private func symbolForKind(_ kind: String) -> String {
        switch kind {
        case "ev_charging": return "bolt.car.fill"
        case "climate_override": return "thermometer.medium"
        default: return "washer.fill"
        }
    }

    private func tintForKind(_ kind: String) -> Color {
        switch kind {
        case "ev_charging": return .green
        case "climate_override": return .orange
        default: return .blue
        }
    }
}
#endif

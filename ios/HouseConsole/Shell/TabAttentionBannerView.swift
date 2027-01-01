import SwiftUI
import HouseCore

/// Calm, actionable banner shown at the top of a tab whenever that tab carries a navigation dot,
/// explaining why the dot is present with 1-tap View / Got it controls.
struct TabAttentionBannerView: View {
    @Environment(\.wcTokens) private var t
    @Environment(\.houseMotionLevel) private var motionLevel

    let items: [TabAttentionItem]
    let onOpenTarget: (TabAttentionItem) -> Void
    let onDismiss: (String) -> Void
    var currentSubView: String? = nil

    var body: some View {
        if !items.isEmpty {
            VStack(spacing: 8) {
                ForEach(items) { item in
                    let isCritical = item.severity == .critical
                    let accent = isCritical ? t.alert : t.amber
                    let canOpen = item.targetAreaId != nil
                        || item.targetChatPeerId != nil
                        || (item.targetSubView != nil && item.targetSubView != currentSubView)
                    HStack(spacing: 10) {
                        HStack(spacing: 10) {
                            Circle()
                                .fill(accent)
                                .frame(width: 8, height: 8)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.title)
                                    .font(WcFont.bodySmSemi)
                                    .foregroundStyle(t.ink)
                                    .lineLimit(1)
                                if !item.detail.isEmpty {
                                    Text(item.detail)
                                        .font(WcFont.micro)
                                        .foregroundStyle(t.inkMuted)
                                        .lineLimit(2)
                                }
                            }
                            Spacer(minLength: 4)
                        }
                        .contentShape(Rectangle())
                        .onTapGesture {
                            guard canOpen else { return }
                            Haptics.light()
                            onOpenTarget(item)
                        }
                        if canOpen {
                            Button {
                                Haptics.light()
                                onOpenTarget(item)
                            } label: {
                                Text("View")
                                    .font(WcFont.micro.weight(.semibold))
                                    .foregroundStyle(isCritical ? t.onAlert : Color(hex: 0x111315))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(accent))
                            }
                            .buttonStyle(.plain)
                        }
                        if !item.stickyUntilResolved {
                            Button {
                                Haptics.selection()
                                onDismiss(item.id)
                            } label: {
                                Text("Got it")
                                    .font(WcFont.micro.weight(.semibold))
                                    .foregroundStyle(t.ink)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(Capsule().fill(t.surface.opacity(0.85)))
                                    .overlay(Capsule().strokeBorder(t.border, lineWidth: 1))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .fill(accent.opacity(t.isDark ? 0.16 : 0.10))
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .strokeBorder(accent.opacity(0.42), lineWidth: 1)
                    )
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .animation(motionLevel == .still ? nil : HouseMotion.easeOut(duration: HouseMotion.fast), value: items.map(\.id))
        }
    }
}
